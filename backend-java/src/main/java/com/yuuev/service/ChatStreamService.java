package com.yuuev.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yuuev.client.PythonEngineClient;
import com.yuuev.common.BizException;
import com.yuuev.common.ErrorCode;
import com.yuuev.config.AppProperties;
import com.yuuev.dto.ChatStreamRequest;
import com.yuuev.dto.GenerateImageRequest;
import com.yuuev.entity.ChatMessage;
import com.yuuev.entity.ChatSession;
import com.yuuev.entity.SysUser;
import com.yuuev.entity.UserMemory;
import com.yuuev.mapper.ChatMessageMapper;
import com.yuuev.mapper.ChatSessionMapper;
import com.yuuev.mapper.SysUserMapper;
import com.yuuev.vo.ChatSourceVO;
import com.yuuev.vo.ContextCompressVO;
import com.yuuev.vo.GeneratedImageVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import reactor.core.Disposable;

import java.io.IOException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

@Slf4j
@Service
public class ChatStreamService {

    public static final String GUEST_QUOTA_PREFIX = "yuuev:guest:quota:";
    private static final DateTimeFormatter DAY_FMT = DateTimeFormatter.BASIC_ISO_DATE;
    private static final int MAX_CONTEXT_MESSAGES = 20;
    private static final TypeReference<List<ChatSourceVO>> SOURCE_LIST_TYPE = new TypeReference<>() {};

    private final ChatSessionService chatSessionService;
    private final ChatSessionMapper sessionMapper;
    private final ChatMessageMapper messageMapper;
    private final SysUserMapper sysUserMapper;
    private final UserApiProviderService apiProviderService;
    private final FreeDefaultProviderService freeDefaultProviderService;
    private final ImageService imageService;
    private final ExtensionService extensionService;
    private final UserMemoryService userMemoryService;
    private final ContextCompressionService contextCompressionService;
    private final PythonEngineClient pythonEngineClient;
    private final StringRedisTemplate redisTemplate;
    private final AppProperties properties;
    private final ObjectMapper objectMapper;

    private final Map<String, ActiveStream> activeStreams = new ConcurrentHashMap<>();

    public ChatStreamService(
            ChatSessionService chatSessionService,
            ChatSessionMapper sessionMapper,
            ChatMessageMapper messageMapper,
            SysUserMapper sysUserMapper,
            UserApiProviderService apiProviderService,
            FreeDefaultProviderService freeDefaultProviderService,
            ImageService imageService,
            ExtensionService extensionService,
            UserMemoryService userMemoryService,
            ContextCompressionService contextCompressionService,
            PythonEngineClient pythonEngineClient,
            StringRedisTemplate redisTemplate,
            AppProperties properties,
            ObjectMapper objectMapper
    ) {
        this.chatSessionService = chatSessionService;
        this.sessionMapper = sessionMapper;
        this.messageMapper = messageMapper;
        this.sysUserMapper = sysUserMapper;
        this.apiProviderService = apiProviderService;
        this.freeDefaultProviderService = freeDefaultProviderService;
        this.imageService = imageService;
        this.extensionService = extensionService;
        this.userMemoryService = userMemoryService;
        this.contextCompressionService = contextCompressionService;
        this.pythonEngineClient = pythonEngineClient;
        this.redisTemplate = redisTemplate;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    public SseEmitter startStream(Long currentUserId, String clientIp, ChatStreamRequest req) {
        if (req.isEnableImageGen()) {
            if (currentUserId != null && !extensionService.isPluginEnabled(currentUserId, "image_gen")) {
                throw new BizException(ErrorCode.BAD_REQUEST, "你已在「插件与 Skill」中心停用 AI 文生图插件，请先重新启用");
            }
            return startChatImageGenerationStream(currentUserId, req);
        }

        if (req.isEnableWebSearch() && currentUserId != null
                && !extensionService.isPluginEnabled(currentUserId, "web_search")) {
            throw new BizException(ErrorCode.BAD_REQUEST, "你已在「插件与 Skill」中心停用联网实时检索插件，请先重新启用");
        }

        if (req.isEnableBrowserUse()) {
            if (currentUserId == null) {
                throw new BizException(ErrorCode.UNAUTHORIZED, "浏览器自主操控模式需要先登录账号");
            }
            if (!extensionService.isPluginEnabled(currentUserId, "browser_use")) {
                throw new BizException(ErrorCode.BAD_REQUEST, "你已在「插件与 Skill」中心停用「浏览器自主操作」插件，请先重新启用");
            }
        }

        Integer guestRemaining = null;
        if (currentUserId == null) {
            guestRemaining = consumeGuestQuota(clientIp);
        }

        ResolvedEndpoint endpoint = resolveEndpoint(currentUserId, req);
        String effort = chatSessionService.normalizeEffort(req.getReasoningEffort());
        String requestId = (req.getRequestId() != null && !req.getRequestId().isBlank())
                ? req.getRequestId().trim()
                : "req_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);

        boolean persist = (currentUserId != null && !req.isTemporary());
        List<ChatSessionService.StoredAttachment> attachments =
                chatSessionService.resolveAttachmentsForUser(currentUserId, req.getAttachmentIds());
        boolean hasImageAttachment = attachments.stream().anyMatch(ChatSessionService.StoredAttachment::isImage);
        if (hasImageAttachment && currentUserId != null
                && !extensionService.isPluginEnabled(currentUserId, "vision_read")) {
            throw new BizException(ErrorCode.BAD_REQUEST, "你已在「插件与 Skill」中心停用视觉识图理解插件，请先重新启用");
        }

        ChatSession persistedSession = null;
        Long persistedUserMessageId = null;
        List<Map<String, String>> contextMessages = new ArrayList<>();
        String preferenceText = null;
        boolean syncCompressed = false;

        if (currentUserId != null) {
            SysUser user = sysUserMapper.selectById(currentUserId);
            if (user != null) {
                preferenceText = user.getPreferenceText();
            }
        }

        if (persist) {

            if (req.getSessionId() != null) {
                persistedSession = chatSessionService.requireOwnedSession(currentUserId, req.getSessionId());
                if (req.getTruncateFromMessageId() != null) {
                    messageMapper.delete(new LambdaQueryWrapper<ChatMessage>()
                            .eq(ChatMessage::getSessionId, persistedSession.getId())
                            .eq(ChatMessage::getUserId, currentUserId)
                            .ge(ChatMessage::getId, req.getTruncateFromMessageId()));
                    Long summaryBoundary = persistedSession.getSummaryUntilMsgId();
                    if (summaryBoundary != null && summaryBoundary > 0L
                            && req.getTruncateFromMessageId() <= summaryBoundary) {
                        persistedSession.setContextSummary(null);
                        persistedSession.setSummaryUntilMsgId(0L);
                    }
                }
                List<ChatMessage> uncompressedRows =
                        contextCompressionService.listUncompressedMessages(currentUserId, persistedSession);
                if (contextCompressionService.needsCompression(uncompressedRows)) {
                    ContextCompressVO compressed = contextCompressionService.compressIfNeeded(
                            currentUserId,
                            persistedSession,
                            endpoint.baseUrl(),
                            endpoint.apiKey(),
                            endpoint.modelId(),
                            false
                    );
                    if (compressed != null && compressed.isCompressed()) {
                        syncCompressed = true;
                        uncompressedRows = contextCompressionService.listUncompressedMessages(currentUserId, persistedSession);
                    }
                }
                int startIdx = Math.max(0, uncompressedRows.size() - MAX_CONTEXT_MESSAGES);
                for (int i = startIdx; i < uncompressedRows.size(); i++) {
                    ChatMessage row = uncompressedRows.get(i);
                    contextMessages.add(Map.of("role", row.getRole(), "content", row.getContent()));
                }
                boolean hasNoHistory = uncompressedRows.isEmpty()
                        && (persistedSession.getContextSummary() == null || persistedSession.getContextSummary().isBlank());
                if ("新对话".equals(persistedSession.getTitle()) && hasNoHistory) {
                    persistedSession.setTitle(chatSessionService.deriveTitleFromContent(req.getContent()));
                }
                persistedSession.setModelId(endpoint.modelId());
                persistedSession.setReasoningEffort(effort);
                persistedSession.setIsArchived(0);
                persistedSession.setUpdatedAt(LocalDateTime.now());
                sessionMapper.updateById(persistedSession);
            } else {
                persistedSession = new ChatSession();
                persistedSession.setUserId(currentUserId);
                persistedSession.setTitle(chatSessionService.deriveTitleFromContent(req.getContent()));
                persistedSession.setModelId(endpoint.modelId());
                persistedSession.setReasoningEffort(effort);
                persistedSession.setIsPinned(0);
                persistedSession.setIsArchived(0);
                persistedSession.setSummaryUntilMsgId(0L);
                persistedSession.setCreatedAt(LocalDateTime.now());
                persistedSession.setUpdatedAt(LocalDateTime.now());
                sessionMapper.insert(persistedSession);
            }

            ChatMessage userMsg = new ChatMessage();
            userMsg.setSessionId(persistedSession.getId());
            userMsg.setUserId(currentUserId);
            userMsg.setRole("user");
            userMsg.setContent(req.getContent().trim());
            userMsg.setAttachmentsJson(chatSessionService.serializeAttachmentMetadata(attachments));
            userMsg.setPromptTokens(0);
            userMsg.setCompletionTokens(0);
            userMsg.setCreatedAt(LocalDateTime.now());
            messageMapper.insert(userMsg);
            persistedUserMessageId = userMsg.getId();
        } else if (req.getHistory() != null && !req.getHistory().isEmpty()) {
            int start = Math.max(0, req.getHistory().size() - MAX_CONTEXT_MESSAGES);
            for (int i = start; i < req.getHistory().size(); i++) {
                ChatStreamRequest.HistoryMessageInput h = req.getHistory().get(i);
                if (h != null && h.getContent() != null && ("user".equals(h.getRole()) || "assistant".equals(h.getRole()))) {
                    contextMessages.add(Map.of("role", h.getRole(), "content", h.getContent()));
                }
            }
        }

        String trimmedUserPrompt = req.getContent().trim();
        contextMessages.add(Map.of("role", "user", "content", trimmedUserPrompt));

        Map<String, Object> pythonPayload = new LinkedHashMap<>();
        pythonPayload.put("request_id", requestId);
        pythonPayload.put("provider_cfg", Map.of(
                "base_url", endpoint.baseUrl(),
                "api_key", endpoint.apiKey()
        ));
        pythonPayload.put("model_id", endpoint.modelId());
        pythonPayload.put("reasoning_effort", effort);
        pythonPayload.put("messages", contextMessages);
        if (preferenceText != null && !preferenceText.isBlank()) {
            pythonPayload.put("preference_text", preferenceText);
        }

        // Three-tier memory injection (strictly disabled for guests and temporary/incognito sessions)
        List<ChatSourceVO> memorySources = new ArrayList<>();
        if (persist) {
            if (persistedSession != null
                    && persistedSession.getContextSummary() != null
                    && !persistedSession.getContextSummary().isBlank()) {
                pythonPayload.put("context_summary", persistedSession.getContextSummary());
            }

            List<UserMemory> enabledMemories = userMemoryService.listEnabledMemories(currentUserId);
            if (enabledMemories != null && !enabledMemories.isEmpty()) {
                List<Map<String, String>> memPayload = enabledMemories.stream()
                        .map(m -> Map.of(
                                "category", m.getCategory() != null ? m.getCategory() : "FACT",
                                "content", m.getContent() != null ? m.getContent() : ""
                        ))
                        .toList();
                pythonPayload.put("long_term_memories", memPayload);
            }

            if (extensionService.isPluginEnabled(currentUserId, "memory_recall")) {
                List<UserMemoryService.HistoryRecallItem> recalls = userMemoryService.searchHistorySnippets(
                        currentUserId,
                        persistedSession != null ? persistedSession.getId() : null,
                        trimmedUserPrompt
                );
                if (recalls != null && !recalls.isEmpty()) {
                    List<Map<String, Object>> recallPayloads = new ArrayList<>();
                    Map<Long, ChatSourceVO> uniqueMemorySources = new LinkedHashMap<>();
                    for (UserMemoryService.HistoryRecallItem rec : recalls) {
                        Map<String, Object> item = new LinkedHashMap<>();
                        item.put("session_id", rec.sessionId());
                        item.put("session_title", rec.sessionTitle());
                        item.put("date_label", rec.dateLabel());
                        item.put("snippet", rec.snippet());
                        recallPayloads.add(item);

                        uniqueMemorySources.putIfAbsent(
                                rec.sessionId(),
                                ChatSourceVO.builder()
                                        .label("记忆库 · " + rec.sessionTitle())
                                        .url("")
                                        .sessionId(rec.sessionId())
                                        .kind("memory")
                                        .build()
                        );
                    }
                    pythonPayload.put("history_recalls", recallPayloads);
                    memorySources.addAll(uniqueMemorySources.values());
                }
            }
        }

        if (!attachments.isEmpty()) {
            pythonPayload.put("attachments", chatSessionService.toPythonAttachmentPayloads(attachments));
        }
        ExtensionService.ActiveChatExtensions activeExts =
                extensionService.resolveActiveChatExtensions(currentUserId, req.getSkillCodes());

        pythonPayload.put("enable_web_search", req.isEnableWebSearch());
        pythonPayload.put("enable_image_gen", req.isEnableImageGen());
        pythonPayload.put("enable_browser_use", req.isEnableBrowserUse());
        int browserMaxSteps = (req.getBrowserMaxSteps() != null)
                ? Math.max(1, Math.min(12, req.getBrowserMaxSteps()))
                : 12;
        pythonPayload.put("browser_max_steps", browserMaxSteps);
        pythonPayload.put("enabled_plugins", activeExts.enabledPlugins());
        if (!activeExts.activeSkills().isEmpty()) {
            pythonPayload.put("active_skills", activeExts.activeSkills());
        }
        if (!activeExts.mcpServers().isEmpty()) {
            pythonPayload.put("mcp_servers", activeExts.mcpServers());
        }

        SseEmitter emitter = new SseEmitter(0L);
        StringBuilder contentBuf = new StringBuilder();
        StringBuilder cotBuf = new StringBuilder();
        AtomicReference<String> sourcesJsonRef = new AtomicReference<>();
        AtomicInteger promptTokensRef = new AtomicInteger(0);
        AtomicInteger completionTokensRef = new AtomicInteger(0);
        AtomicBoolean finalized = new AtomicBoolean(false);
        AtomicReference<Disposable> subRef = new AtomicReference<>();

        final ChatSession finalSession = persistedSession;
        final Integer finalGuestRemaining = guestRemaining;
        final List<ChatSourceVO> finalMemorySources = List.copyOf(memorySources);

        Runnable persistPartialIfNeeded = () -> {
            if (!persist || finalSession == null) {
                return;
            }
            if (contentBuf.length() == 0 && cotBuf.length() == 0) {
                return;
            }
            saveAssistantMessage(
                    finalSession,
                    currentUserId,
                    contentBuf.toString(),
                    cotBuf.toString(),
                    sourcesJsonRef.get(),
                    promptTokensRef.get(),
                    completionTokensRef.get()
            );
        };

        ActiveStream active = new ActiveStream(emitter, subRef, finalized, persistPartialIfNeeded);
        activeStreams.put(requestId, active);

        emitter.onCompletion(() -> cleanupStream(requestId, false));
        emitter.onTimeout(() -> cleanupStream(requestId, true));
        emitter.onError(err -> cleanupStream(requestId, true));

        // Emit initial status frame carrying requestId & persisted session info
        Map<String, Object> initStatus = new LinkedHashMap<>();
        initStatus.put("requestId", requestId);
        initStatus.put("stage", "connecting");
        initStatus.put("text", "正在连接 " + endpoint.providerLabel() + " · " + endpoint.modelId() + "...");
        if (finalSession != null) {
            initStatus.put("sessionId", finalSession.getId());
            initStatus.put("sessionTitle", finalSession.getTitle());
        }
        if (persistedUserMessageId != null) {
            initStatus.put("userMessageId", persistedUserMessageId);
        }
        sendJsonEvent(emitter, "status", initStatus);

        if (syncCompressed) {
            Map<String, Object> compStatus = new LinkedHashMap<>();
            compStatus.put("requestId", requestId);
            compStatus.put("stage", "context_compressed");
            compStatus.put("text", "已自动压缩较早对话上下文，保留核心记忆与最近轮次");
            if (finalSession != null) {
                compStatus.put("sessionId", finalSession.getId());
            }
            sendJsonEvent(emitter, "status", compStatus);
        }

        if (!finalMemorySources.isEmpty()) {
            Map<String, Object> memStatus = new LinkedHashMap<>();
            memStatus.put("requestId", requestId);
            memStatus.put("stage", "memory_recall");
            memStatus.put("text", "已关联 " + finalMemorySources.size() + " 段历史对话记忆");
            if (finalSession != null) {
                memStatus.put("sessionId", finalSession.getId());
            }
            sendJsonEvent(emitter, "status", memStatus);

            String memSourcesJson = writeSourcesJson(finalMemorySources);
            if (memSourcesJson != null) {
                sourcesJsonRef.set(memSourcesJson);
                sendRawEvent(emitter, "sources", memSourcesJson);
            }
        }

        Disposable subscription = pythonEngineClient.streamChat(pythonPayload).subscribe(
                sse -> handleUpstreamEvent(
                        sse,
                        emitter,
                        requestId,
                        persist,
                        finalSession,
                        currentUserId,
                        trimmedUserPrompt,
                        endpoint,
                        finalMemorySources,
                        finalGuestRemaining,
                        contentBuf,
                        cotBuf,
                        sourcesJsonRef,
                        promptTokensRef,
                        completionTokensRef,
                        finalized
                ),
                err -> {
                    if (finalized.compareAndSet(false, true)) {
                        log.warn("SSE stream error for {}: {}", requestId, err.getMessage());
                        sendJsonEvent(emitter, "error", Map.of(
                                "code", ErrorCode.UPSTREAM_ERROR.getCode(),
                                "message", "AI 流式服务连接异常，请稍后重试"
                        ));
                        try {
                            emitter.complete();
                        } catch (Exception ignored) {
                            // Already closed
                        }
                    }
                    activeStreams.remove(requestId);
                },
                () -> {
                    if (finalized.compareAndSet(false, true)) {
                        Long msgId = null;
                        if (persist && finalSession != null && (contentBuf.length() > 0 || cotBuf.length() > 0)) {
                            msgId = saveAssistantMessage(
                                    finalSession,
                                    currentUserId,
                                    contentBuf.toString(),
                                    cotBuf.toString(),
                                    sourcesJsonRef.get(),
                                    promptTokensRef.get(),
                                    completionTokensRef.get()
                            );
                            triggerPostReplyMemoryTasks(
                                    currentUserId,
                                    finalSession,
                                    trimmedUserPrompt,
                                    contentBuf.toString(),
                                    endpoint
                            );
                        }
                        emitDoneFrame(emitter, msgId, finalSession, promptTokensRef.get(), completionTokensRef.get(), false, finalGuestRemaining);
                        try {
                            emitter.complete();
                        } catch (Exception ignored) {
                            // Already closed
                        }
                    }
                    activeStreams.remove(requestId);
                }
        );
        subRef.set(subscription);

        return emitter;
    }

    private SseEmitter startChatImageGenerationStream(Long currentUserId, ChatStreamRequest req) {
        if (currentUserId == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "对话生图与图片画廊同步需要先登录账号");
        }
        String requestId = (req.getRequestId() != null && !req.getRequestId().isBlank())
                ? req.getRequestId().trim()
                : "img_" + UUID.randomUUID().toString().replace("-", "").substring(0, 14);
        boolean persist = !req.isTemporary();

        ChatSession persistedSession = null;
        Long persistedUserMessageId = null;
        if (persist) {
            if (req.getSessionId() != null) {
                persistedSession = chatSessionService.requireOwnedSession(currentUserId, req.getSessionId());
                if (req.getTruncateFromMessageId() != null) {
                    messageMapper.delete(new LambdaQueryWrapper<ChatMessage>()
                            .eq(ChatMessage::getSessionId, persistedSession.getId())
                            .eq(ChatMessage::getUserId, currentUserId)
                            .ge(ChatMessage::getId, req.getTruncateFromMessageId()));
                }
                persistedSession.setIsArchived(0);
                persistedSession.setUpdatedAt(LocalDateTime.now());
                sessionMapper.updateById(persistedSession);
            } else {
                persistedSession = new ChatSession();
                persistedSession.setUserId(currentUserId);
                persistedSession.setTitle(chatSessionService.deriveTitleFromContent(req.getContent()));
                persistedSession.setModelId(FreeDefaultProviderService.FREE_ZHIPU_IMAGE_MODEL);
                persistedSession.setReasoningEffort("none");
                persistedSession.setIsPinned(0);
                persistedSession.setIsArchived(0);
                persistedSession.setSummaryUntilMsgId(0L);
                persistedSession.setCreatedAt(LocalDateTime.now());
                persistedSession.setUpdatedAt(LocalDateTime.now());
                sessionMapper.insert(persistedSession);
            }

            ChatMessage userMsg = new ChatMessage();
            userMsg.setSessionId(persistedSession.getId());
            userMsg.setUserId(currentUserId);
            userMsg.setRole("user");
            userMsg.setContent(req.getContent().trim());
            userMsg.setPromptTokens(0);
            userMsg.setCompletionTokens(0);
            userMsg.setCreatedAt(LocalDateTime.now());
            messageMapper.insert(userMsg);
            persistedUserMessageId = userMsg.getId();
        }

        SseEmitter emitter = new SseEmitter(0L);
        Map<String, Object> initStatus = new LinkedHashMap<>();
        initStatus.put("requestId", requestId);
        initStatus.put("stage", "generating_image");
        initStatus.put("text", "正在调用文生图模型绘制图片...");
        if (persistedSession != null) {
            initStatus.put("sessionId", persistedSession.getId());
            initStatus.put("sessionTitle", persistedSession.getTitle());
        }
        if (persistedUserMessageId != null) {
            initStatus.put("userMessageId", persistedUserMessageId);
        }
        sendJsonEvent(emitter, "status", initStatus);

        final ChatSession finalSession = persistedSession;
        CompletableFuture.runAsync(() -> {
            try {
                GenerateImageRequest imgReq = new GenerateImageRequest();
                imgReq.setPrompt(req.getContent().trim());
                imgReq.setAspectRatio(req.getImageAspectRatio() != null ? req.getImageAspectRatio() : "1:1");
                imgReq.setSessionId(finalSession != null ? finalSession.getId() : null);
                if (req.getImageProviderId() != null) {
                    imgReq.setProviderId(req.getImageProviderId());
                    imgReq.setModelId(req.getImageModelId());
                } else if (req.getImageFreeProviderCode() != null && !req.getImageFreeProviderCode().isBlank()) {
                    imgReq.setFreeProviderCode(req.getImageFreeProviderCode().trim());
                    imgReq.setModelId(req.getImageModelId());
                } else if (req.getFreeProviderCode() != null && !req.getFreeProviderCode().isBlank()) {
                    imgReq.setFreeProviderCode(req.getFreeProviderCode().trim());
                } else if (req.getImageModelId() != null && !req.getImageModelId().isBlank()) {
                    imgReq.setModelId(req.getImageModelId().trim());
                }
                GeneratedImageVO img = imageService.generateAndSave(currentUserId, imgReq);

                Map<String, Object> imgEvent = new LinkedHashMap<>();
                imgEvent.put("imageId", img.getId());
                imgEvent.put("url", img.getUrl());
                imgEvent.put("model", img.getModelId());
                imgEvent.put("ratio", img.getAspectRatio());
                imgEvent.put("prompt", img.getPrompt());
                sendJsonEvent(emitter, "image", imgEvent);

                String caption = String.format(
                        "已为你生成图片（模型：`%s` · 画幅 `%s`），并自动同步保存至左侧「图片」画廊。",
                        img.getModelId(),
                        img.getAspectRatio()
                );
                sendJsonEvent(emitter, "token", Map.of("delta", caption));

                Long assistantMsgId = null;
                if (persist && finalSession != null) {
                    assistantMsgId = saveAssistantMessageWithImages(
                            finalSession, currentUserId, caption, List.of(img.getId())
                    );
                }
                emitDoneFrame(emitter, assistantMsgId, finalSession, 0, 0, false, null);
                emitter.complete();
            } catch (BizException ex) {
                sendJsonEvent(emitter, "error", Map.of(
                        "code", ex.getErrorCode().getCode(),
                        "message", ex.getMessage()
                ));
                try {
                    emitter.complete();
                } catch (Exception ignored) {
                    // closed
                }
            } catch (Exception ex) {
                log.warn("Chat image generation failed: {}", ex.getMessage());
                sendJsonEvent(emitter, "error", Map.of(
                        "code", ErrorCode.UPSTREAM_ERROR.getCode(),
                        "message", "生成图片失败，请稍后重试"
                ));
                try {
                    emitter.complete();
                } catch (Exception ignored) {
                    // closed
                }
            }
        });

        return emitter;
    }

    private Long saveAssistantMessageWithImages(
            ChatSession session,
            Long userId,
            String content,
            List<Long> imageIds
    ) {
        ChatMessage assistantMsg = new ChatMessage();
        assistantMsg.setSessionId(session.getId());
        assistantMsg.setUserId(userId);
        assistantMsg.setRole("assistant");
        assistantMsg.setContent(content);
        try {
            assistantMsg.setImageIdsJson(objectMapper.writeValueAsString(imageIds));
        } catch (Exception ignored) {
            assistantMsg.setImageIdsJson(null);
        }
        assistantMsg.setPromptTokens(0);
        assistantMsg.setCompletionTokens(0);
        assistantMsg.setCreatedAt(LocalDateTime.now());
        messageMapper.insert(assistantMsg);

        session.setUpdatedAt(LocalDateTime.now());
        sessionMapper.updateById(session);
        return assistantMsg.getId();
    }

    public void stopStream(String requestId) {
        if (requestId == null || requestId.isBlank()) {
            return;
        }
        pythonEngineClient.stopChatStream(requestId);
        ActiveStream active = activeStreams.remove(requestId);
        if (active != null && active.finalized().compareAndSet(false, true)) {
            Disposable disposable = active.subscriptionRef().get();
            if (disposable != null && !disposable.isDisposed()) {
                disposable.dispose();
            }
            active.persistPartial().run();
            try {
                active.emitter().complete();
            } catch (Exception ignored) {
                // Already closed
            }
        }
    }

    int consumeGuestQuota(String clientIp) {
        int limit = Math.max(1, properties.getGuest().getDailyLimit());
        String normalizedIp = (clientIp == null || clientIp.isBlank()) ? "unknown" : clientIp.trim();
        String key = GUEST_QUOTA_PREFIX + normalizedIp + ":" + LocalDate.now().format(DAY_FMT);
        Long count = redisTemplate.opsForValue().increment(key);
        if (count == null) {
            return limit - 1;
        }
        if (count == 1L) {
            redisTemplate.expire(key, Duration.ofHours(24));
        }
        if (count > limit) {
            throw new BizException(
                    ErrorCode.TOO_MANY_REQUESTS,
                    "游客每日体验额度（" + limit + " 轮）已用完，请登录账号继续使用"
            );
        }
        return (int) Math.max(0L, limit - count);
    }

    private void handleUpstreamEvent(
            ServerSentEvent<String> sse,
            SseEmitter emitter,
            String requestId,
            boolean persist,
            ChatSession session,
            Long userId,
            String userPrompt,
            ResolvedEndpoint endpoint,
            List<ChatSourceVO> memorySources,
            Integer guestRemaining,
            StringBuilder contentBuf,
            StringBuilder cotBuf,
            AtomicReference<String> sourcesJsonRef,
            AtomicInteger promptTokensRef,
            AtomicInteger completionTokensRef,
            AtomicBoolean finalized
    ) {
        if (finalized.get()) {
            return;
        }
        String eventName = (sse.event() != null && !sse.event().isBlank()) ? sse.event() : "message";
        String rawData = sse.data();
        if (rawData == null) {
            return;
        }

        try {
            JsonNode node = objectMapper.readTree(rawData);
            switch (eventName) {
                case "cot" -> {
                    String delta = node.path("delta").asText("");
                    if (!delta.isEmpty()) {
                        cotBuf.append(delta);
                        sendRawEvent(emitter, "cot", rawData);
                    }
                }
                case "token" -> {
                    String delta = node.path("delta").asText("");
                    if (!delta.isEmpty()) {
                        contentBuf.append(delta);
                        sendRawEvent(emitter, "token", rawData);
                    }
                }
                case "status" -> {
                    Map<String, Object> statusObj = new LinkedHashMap<>();
                    statusObj.put("requestId", requestId);
                    statusObj.put("stage", node.path("stage").asText("generating"));
                    statusObj.put("text", node.path("text").asText(""));
                    if (session != null) {
                        statusObj.put("sessionId", session.getId());
                        statusObj.put("sessionTitle", session.getTitle());
                    }
                    sendJsonEvent(emitter, "status", statusObj);
                }
                case "sources" -> {
                    String mergedJson = mergeSourcesJson(rawData, memorySources);
                    sourcesJsonRef.set(mergedJson);
                    sendRawEvent(emitter, "sources", mergedJson);
                }
                case "image" -> sendRawEvent(emitter, "image", rawData);
                case "browser_frame" -> sendRawEvent(emitter, "browser_frame", rawData);
                case "error" -> {
                    if (finalized.compareAndSet(false, true)) {
                        sendRawEvent(emitter, "error", rawData);
                        emitter.complete();
                        activeStreams.remove(requestId);
                    }
                }
                case "done" -> {
                    JsonNode usage = node.path("usage");
                    int promptTokens = usage.path("promptTokens").asInt(0);
                    int completionTokens = usage.path("completionTokens").asInt(0);
                    boolean stopped = node.path("stopped").asBoolean(false);
                    promptTokensRef.set(promptTokens);
                    completionTokensRef.set(completionTokens);

                    if (finalized.compareAndSet(false, true)) {
                        Long messageId = null;
                        if (persist && session != null && (contentBuf.length() > 0 || cotBuf.length() > 0)) {
                            messageId = saveAssistantMessage(
                                    session,
                                    userId,
                                    contentBuf.toString(),
                                    cotBuf.toString(),
                                    sourcesJsonRef.get(),
                                    promptTokens,
                                    completionTokens
                            );
                            if (!stopped && contentBuf.length() > 0) {
                                triggerPostReplyMemoryTasks(
                                        userId,
                                        session,
                                        userPrompt,
                                        contentBuf.toString(),
                                        endpoint
                                );
                            }
                        }
                        emitDoneFrame(emitter, messageId, session, promptTokens, completionTokens, stopped, guestRemaining);
                        emitter.complete();
                        activeStreams.remove(requestId);
                    }
                }
                default -> {
                    // Ignore unknown internal events
                }
            }
        } catch (Exception ex) {
            log.debug("Failed to forward SSE frame {}: {}", eventName, ex.getMessage());
        }
    }

    private void triggerPostReplyMemoryTasks(
            Long userId,
            ChatSession session,
            String userPrompt,
            String assistantContent,
            ResolvedEndpoint endpoint
    ) {
        if (userId == null || session == null || session.getId() == null) {
            return;
        }
        userMemoryService.extractAndPersistAsync(
                userId,
                session.getId(),
                userPrompt,
                assistantContent,
                endpoint.baseUrl(),
                endpoint.apiKey(),
                endpoint.modelId()
        );
        contextCompressionService.compressInBackgroundIfNeeded(
                userId,
                session.getId(),
                endpoint.baseUrl(),
                endpoint.apiKey(),
                endpoint.modelId()
        );
    }

    private String mergeSourcesJson(String rawUpstreamJson, List<ChatSourceVO> memorySources) {
        if (memorySources == null || memorySources.isEmpty()) {
            return rawUpstreamJson;
        }
        try {
            List<ChatSourceVO> upstream = objectMapper.readValue(rawUpstreamJson, SOURCE_LIST_TYPE);
            List<ChatSourceVO> merged = new ArrayList<>();
            if (upstream != null) {
                for (ChatSourceVO src : upstream) {
                    if (src != null) {
                        if (src.getKind() == null || src.getKind().isBlank()) {
                            src.setKind("web");
                        }
                        merged.add(src);
                    }
                }
            }
            merged.addAll(memorySources);
            return objectMapper.writeValueAsString(merged);
        } catch (Exception ex) {
            return rawUpstreamJson;
        }
    }

    private String writeSourcesJson(List<ChatSourceVO> sources) {
        try {
            return objectMapper.writeValueAsString(sources);
        } catch (Exception ex) {
            return null;
        }
    }

    private Long saveAssistantMessage(
            ChatSession session,
            Long userId,
            String content,
            String reasoningContent,
            String sourcesJson,
            int promptTokens,
            int completionTokens
    ) {
        ChatMessage assistantMsg = new ChatMessage();
        assistantMsg.setSessionId(session.getId());
        assistantMsg.setUserId(userId);
        assistantMsg.setRole("assistant");
        assistantMsg.setContent(content);
        assistantMsg.setReasoningContent(reasoningContent.isEmpty() ? null : reasoningContent);
        assistantMsg.setSourcesJson(sourcesJson != null && !sourcesJson.isBlank() ? sourcesJson : null);
        assistantMsg.setPromptTokens(promptTokens);
        assistantMsg.setCompletionTokens(completionTokens);
        assistantMsg.setCreatedAt(LocalDateTime.now());
        messageMapper.insert(assistantMsg);

        session.setUpdatedAt(LocalDateTime.now());
        sessionMapper.updateById(session);

        int deltaTokens = Math.max(0, promptTokens) + Math.max(0, completionTokens);
        if (deltaTokens > 0) {
            sysUserMapper.update(
                    null,
                    new LambdaUpdateWrapper<SysUser>()
                            .eq(SysUser::getId, userId)
                            .setSql("total_tokens = total_tokens + " + deltaTokens)
            );
        }
        return assistantMsg.getId();
    }

    private ResolvedEndpoint resolveEndpoint(Long currentUserId, ChatStreamRequest req) {
        // Unauthenticated guests are strictly locked to the system primary default model
        if (currentUserId == null) {
            Optional<FreeDefaultProviderService.ResolvedFreeProvider> primary =
                    freeDefaultProviderService.resolvePrimaryDefaultProvider();
            if (primary.isPresent()) {
                FreeDefaultProviderService.ResolvedFreeProvider f = primary.get();
                return new ResolvedEndpoint(f.providerName(), f.baseUrl(), f.apiKey(), f.modelId());
            }
            throw new BizException(
                    ErrorCode.BAD_REQUEST,
                    "当前未启用默认体验模型，请登录后配置个人 API 或在后端 .env 中配置免费 Key"
            );
        }

        if (req.getFreeProviderCode() != null && !req.getFreeProviderCode().isBlank()) {
            Optional<FreeDefaultProviderService.ResolvedFreeProvider> free =
                    freeDefaultProviderService.resolveDefaultProvider(req.getFreeProviderCode(), req.getModelId());
            if (free.isPresent()) {
                FreeDefaultProviderService.ResolvedFreeProvider f = free.get();
                return new ResolvedEndpoint(f.providerName(), f.baseUrl(), f.apiKey(), f.modelId());
            }
            throw new BizException(ErrorCode.BAD_REQUEST, "所选内置免费模型源当前未启用");
        }

        UserApiProviderService.DecryptedProviderConfig active =
                apiProviderService.resolveActiveProviderForUser(currentUserId);
        if (active != null) {
            String modelId = (req.getModelId() != null && !req.getModelId().isBlank())
                    ? req.getModelId().trim()
                    : active.defaultChatModel();
            if (modelId == null || modelId.isBlank()) {
                throw new BizException(ErrorCode.BAD_REQUEST, "请先在「API 设置」中拉取并选择默认对话模型");
            }
            return new ResolvedEndpoint(active.providerName(), active.baseUrl(), active.apiKey(), modelId);
        }

        Optional<FreeDefaultProviderService.ResolvedFreeProvider> fallback =
                freeDefaultProviderService.resolveDefaultProvider(null, req.getModelId());
        if (fallback.isPresent()) {
            FreeDefaultProviderService.ResolvedFreeProvider f = fallback.get();
            return new ResolvedEndpoint(f.providerName(), f.baseUrl(), f.apiKey(), f.modelId());
        }

        throw new BizException(
                ErrorCode.BAD_REQUEST,
                "当前尚未配置可用模型，请点击左下角「API 设置」接入服务商，或在后端 .env 中填入硅基流动/智谱免费 Key"
        );
    }

    private void emitDoneFrame(
            SseEmitter emitter,
            Long messageId,
            ChatSession session,
            int promptTokens,
            int completionTokens,
            boolean stopped,
            Integer guestRemaining
    ) {
        Map<String, Object> payload = new LinkedHashMap<>();
        if (messageId != null) {
            payload.put("messageId", messageId);
        }
        if (session != null) {
            payload.put("sessionId", session.getId());
            payload.put("sessionTitle", session.getTitle());
            if (session.getContextSummary() != null && !session.getContextSummary().isBlank()) {
                payload.put("contextSummary", session.getContextSummary());
                payload.put("summaryUntilMsgId", session.getSummaryUntilMsgId() != null ? session.getSummaryUntilMsgId() : 0L);
            }
        }
        payload.put("usage", Map.of(
                "promptTokens", promptTokens,
                "completionTokens", completionTokens
        ));
        payload.put("stopped", stopped);
        if (guestRemaining != null) {
            payload.put("guestRemaining", guestRemaining);
        }
        sendJsonEvent(emitter, "done", payload);
    }

    private void sendJsonEvent(SseEmitter emitter, String eventName, Object data) {
        try {
            String json = objectMapper.writeValueAsString(data);
            emitter.send(SseEmitter.event().name(eventName).data(json));
        } catch (IOException | IllegalStateException ignored) {
            // Client already disconnected
        }
    }

    private void sendRawEvent(SseEmitter emitter, String eventName, String json) {
        try {
            emitter.send(SseEmitter.event().name(eventName).data(json));
        } catch (IOException | IllegalStateException ignored) {
            // Client already disconnected
        }
    }

    private void cleanupStream(String requestId, boolean notifyPythonStop) {
        ActiveStream active = activeStreams.remove(requestId);
        if (active == null) {
            return;
        }
        if (notifyPythonStop) {
            pythonEngineClient.stopChatStream(requestId);
        }
        Disposable disposable = active.subscriptionRef().get();
        if (disposable != null && !disposable.isDisposed()) {
            disposable.dispose();
        }
    }

    private record ResolvedEndpoint(
            String providerLabel,
            String baseUrl,
            String apiKey,
            String modelId
    ) {
    }

    private record ActiveStream(
            SseEmitter emitter,
            AtomicReference<Disposable> subscriptionRef,
            AtomicBoolean finalized,
            Runnable persistPartial
    ) {
    }
}
