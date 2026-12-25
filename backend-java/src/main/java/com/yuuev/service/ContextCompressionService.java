package com.yuuev.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yuuev.client.PythonEngineClient;
import com.yuuev.entity.ChatMessage;
import com.yuuev.entity.ChatSession;
import com.yuuev.mapper.ChatMessageMapper;
import com.yuuev.mapper.ChatSessionMapper;
import com.yuuev.vo.ContextCompressVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Service
public class ContextCompressionService {

    public static final int UNCOMPRESSED_MSG_THRESHOLD = 16;
    public static final int UNCOMPRESSED_CHAR_THRESHOLD = 12000;
    public static final int MIN_MSGS_FOR_CHAR_COMPRESS = 8;
    public static final int KEEP_RECENT_MESSAGES = 6;
    public static final int MIN_FORCE_MESSAGES = 4;

    private final ChatSessionMapper sessionMapper;
    private final ChatMessageMapper messageMapper;
    private final ChatSessionService chatSessionService;
    private final UserApiProviderService apiProviderService;
    private final FreeDefaultProviderService freeDefaultProviderService;
    private final PythonEngineClient pythonEngineClient;

    private final ConcurrentHashMap<Long, Boolean> inFlightSessions = new ConcurrentHashMap<>();

    public ContextCompressionService(
            ChatSessionMapper sessionMapper,
            ChatMessageMapper messageMapper,
            ChatSessionService chatSessionService,
            UserApiProviderService apiProviderService,
            FreeDefaultProviderService freeDefaultProviderService,
            PythonEngineClient pythonEngineClient
    ) {
        this.sessionMapper = sessionMapper;
        this.messageMapper = messageMapper;
        this.chatSessionService = chatSessionService;
        this.apiProviderService = apiProviderService;
        this.freeDefaultProviderService = freeDefaultProviderService;
        this.pythonEngineClient = pythonEngineClient;
    }

    public List<ChatMessage> listUncompressedMessages(Long userId, ChatSession session) {
        if (userId == null || session == null || session.getId() == null) {
            return List.of();
        }
        long afterId = session.getSummaryUntilMsgId() != null ? session.getSummaryUntilMsgId() : 0L;
        LambdaQueryWrapper<ChatMessage> wrapper = new LambdaQueryWrapper<ChatMessage>()
                .eq(ChatMessage::getSessionId, session.getId())
                .eq(ChatMessage::getUserId, userId)
                .orderByAsc(ChatMessage::getId);
        if (afterId > 0L) {
            wrapper.gt(ChatMessage::getId, afterId);
        }
        List<ChatMessage> rows = messageMapper.selectList(wrapper);
        return rows != null ? rows : List.of();
    }

    public boolean needsCompression(List<ChatMessage> uncompressed) {
        if (uncompressed == null || uncompressed.isEmpty()) {
            return false;
        }
        int size = uncompressed.size();
        if (size >= UNCOMPRESSED_MSG_THRESHOLD) {
            return true;
        }
        if (size >= MIN_MSGS_FOR_CHAR_COMPRESS) {
            int totalChars = 0;
            for (ChatMessage msg : uncompressed) {
                if (msg.getContent() != null) {
                    totalChars += msg.getContent().length();
                }
            }
            return totalChars >= UNCOMPRESSED_CHAR_THRESHOLD;
        }
        return false;
    }

    public ContextCompressVO compressSessionForUser(Long userId, Long sessionId) {
        return compressSessionForUser(userId, sessionId, null);
    }

    public ContextCompressVO compressSessionForUser(Long userId, Long sessionId, String focusInstruction) {
        ChatSession session = chatSessionService.requireOwnedSession(userId, sessionId);
        return compressIfNeeded(userId, session, null, null, null, true, focusInstruction);
    }

    public void compressInBackgroundIfNeeded(
            Long userId,
            Long sessionId,
            String fallbackBaseUrl,
            String fallbackApiKey,
            String fallbackModelId
    ) {
        if (userId == null || sessionId == null) {
            return;
        }
        CompletableFuture.runAsync(() -> {
            try {
                ChatSession fresh = sessionMapper.selectById(sessionId);
                if (fresh == null || !userId.equals(fresh.getUserId())) {
                    return;
                }
                compressIfNeeded(userId, fresh, fallbackBaseUrl, fallbackApiKey, fallbackModelId, false);
            } catch (Exception ex) {
                log.debug("Background context compression skipped for session {}: {}", sessionId, ex.getMessage());
            }
        });
    }

    public ContextCompressVO compressIfNeeded(
            Long userId,
            ChatSession session,
            String fallbackBaseUrl,
            String fallbackApiKey,
            String fallbackModelId,
            boolean force
    ) {
        return compressIfNeeded(userId, session, fallbackBaseUrl, fallbackApiKey, fallbackModelId, force, null);
    }

    public ContextCompressVO compressIfNeeded(
            Long userId,
            ChatSession session,
            String fallbackBaseUrl,
            String fallbackApiKey,
            String fallbackModelId,
            boolean force,
            String focusInstruction
    ) {
        Long sessionId = session.getId();
        if (sessionId == null) {
            return buildSkipped(session, 0, "无效的会话");
        }
        if (inFlightSessions.putIfAbsent(sessionId, Boolean.TRUE) != null) {
            return buildSkipped(session, 0, "当前会话正在压缩中，请稍候");
        }

        try {
            List<ChatMessage> uncompressed = listUncompressedMessages(userId, session);
            if (!force && !needsCompression(uncompressed)) {
                return buildSkipped(session, uncompressed.size(), "当前未压缩消息尚未达到自动压缩阈值");
            }
            if (force && uncompressed.size() < MIN_FORCE_MESSAGES) {
                return buildSkipped(
                        session,
                        uncompressed.size(),
                        "当前未压缩消息仅 " + uncompressed.size() + " 条，至少需要 " + MIN_FORCE_MESSAGES + " 条才可压缩"
                );
            }

            int keepCount = force
                    ? Math.min(KEEP_RECENT_MESSAGES, Math.max(2, uncompressed.size() - 2))
                    : KEEP_RECENT_MESSAGES;
            int compressCount = uncompressed.size() - keepCount;
            if (compressCount <= 0) {
                return buildSkipped(session, uncompressed.size(), "当前上下文已足够精简，暂无需压缩");
            }

            List<ChatMessage> toCompress = uncompressed.subList(0, compressCount);
            ResolvedCompressEndpoint endpoint = resolveEndpoint(userId, fallbackBaseUrl, fallbackApiKey, fallbackModelId);
            if (endpoint == null) {
                return buildSkipped(session, uncompressed.size(), "未检测到可用摘要模型，已保留原上下文");
            }

            List<Map<String, String>> msgPayloads = toCompress.stream()
                    .map(m -> Map.of(
                            "role", m.getRole() != null ? m.getRole() : "user",
                            "content", m.getContent() != null ? m.getContent() : ""
                    ))
                    .toList();

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("provider_cfg", Map.of(
                    "base_url", endpoint.baseUrl(),
                    "api_key", endpoint.apiKey()
            ));
            payload.put("model_id", endpoint.modelId());
            if (session.getContextSummary() != null && !session.getContextSummary().isBlank()) {
                payload.put("existing_summary", session.getContextSummary());
            }
            if (focusInstruction != null && !focusInstruction.isBlank()) {
                payload.put("focus_instruction", focusInstruction.trim());
            }
            payload.put("messages", msgPayloads);

            PythonEngineClient.PythonContextCompressResponse resp = pythonEngineClient.compressContext(payload);
            if (resp == null || resp.summary() == null || resp.summary().isBlank()) {
                return buildSkipped(session, uncompressed.size(), "上下文摘要生成失败，已保留原消息");
            }

            Long newBoundaryId = toCompress.get(toCompress.size() - 1).getId();
            String summary = resp.summary().trim();
            session.setContextSummary(summary);
            session.setSummaryUntilMsgId(newBoundaryId != null ? newBoundaryId : 0L);
            session.setUpdatedAt(LocalDateTime.now());
            sessionMapper.updateById(session);

            return ContextCompressVO.builder()
                    .sessionId(sessionId)
                    .compressed(true)
                    .contextSummary(summary)
                    .summaryUntilMsgId(session.getSummaryUntilMsgId())
                    .compressedCount(compressCount)
                    .keptRecentCount(keepCount)
                    .message("已将较早的 " + compressCount + " 条消息压缩为上下文摘要，保留最近 " + keepCount + " 条原文")
                    .build();
        } finally {
            inFlightSessions.remove(sessionId);
        }
    }

    private ResolvedCompressEndpoint resolveEndpoint(
            Long userId,
            String fallbackBaseUrl,
            String fallbackApiKey,
            String fallbackModelId
    ) {
        Optional<FreeDefaultProviderService.ResolvedFreeProvider> fastFree =
                freeDefaultProviderService.resolveFastMapProvider();
        if (fastFree.isPresent()) {
            FreeDefaultProviderService.ResolvedFreeProvider f = fastFree.get();
            return new ResolvedCompressEndpoint(f.baseUrl(), f.apiKey(), f.modelId());
        }
        if (notBlank(fallbackBaseUrl) && notBlank(fallbackApiKey) && notBlank(fallbackModelId)) {
            return new ResolvedCompressEndpoint(fallbackBaseUrl, fallbackApiKey, fallbackModelId);
        }
        if (userId != null) {
            UserApiProviderService.DecryptedProviderConfig active = apiProviderService.resolveActiveProviderForUser(userId);
            if (active != null && notBlank(active.baseUrl()) && notBlank(active.apiKey()) && notBlank(active.defaultChatModel())) {
                return new ResolvedCompressEndpoint(active.baseUrl(), active.apiKey(), active.defaultChatModel());
            }
        }
        Optional<FreeDefaultProviderService.ResolvedFreeProvider> primary =
                freeDefaultProviderService.resolvePrimaryDefaultProvider();
        return primary.map(f -> new ResolvedCompressEndpoint(f.baseUrl(), f.apiKey(), f.modelId())).orElse(null);
    }

    private ContextCompressVO buildSkipped(ChatSession session, int keptCount, String message) {
        return ContextCompressVO.builder()
                .sessionId(session.getId())
                .compressed(false)
                .contextSummary(session.getContextSummary())
                .summaryUntilMsgId(session.getSummaryUntilMsgId() != null ? session.getSummaryUntilMsgId() : 0L)
                .compressedCount(0)
                .keptRecentCount(keptCount)
                .message(message)
                .build();
    }

    private boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    private record ResolvedCompressEndpoint(String baseUrl, String apiKey, String modelId) {
    }
}
