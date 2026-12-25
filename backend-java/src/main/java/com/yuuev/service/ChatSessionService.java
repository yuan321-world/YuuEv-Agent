package com.yuuev.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yuuev.common.BizException;
import com.yuuev.common.ErrorCode;
import com.yuuev.config.AppProperties;
import com.yuuev.dto.CreateSessionRequest;
import com.yuuev.dto.UpdateSessionRequest;
import com.yuuev.entity.ChatMessage;
import com.yuuev.entity.ChatSession;
import com.yuuev.mapper.ChatMessageMapper;
import com.yuuev.mapper.ChatSessionMapper;
import com.yuuev.vo.ChatAttachmentVO;
import com.yuuev.vo.ChatMessageVO;
import com.yuuev.vo.ChatSessionVO;
import com.yuuev.vo.ChatSourceVO;
import com.yuuev.vo.GeneratedImageVO;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class ChatSessionService {

    private static final String ATTACH_REDIS_PREFIX = "yuuev:chat:attach:";
    private static final long MAX_UPLOAD_BYTES = 8L * 1024 * 1024;
    private static final Set<String> ALLOWED_EFFORTS = Set.of("none", "low", "high", "xhigh");
    private static final Set<String> TEXT_EXTENSIONS = Set.of(
            "txt", "md", "markdown", "csv", "json", "xml", "yml", "yaml",
            "java", "py", "ts", "js", "vue", "html", "css", "sql", "log"
    );
    private static final Set<String> IMAGE_EXTENSIONS = Set.of("png", "jpg", "jpeg", "webp", "gif");
    private static final TypeReference<List<ChatAttachmentVO>> ATTACH_LIST_TYPE = new TypeReference<>() {};
    private static final TypeReference<List<ChatSourceVO>> SOURCE_LIST_TYPE = new TypeReference<>() {};
    private static final TypeReference<List<Long>> LONG_LIST_TYPE = new TypeReference<>() {};

    private final ChatSessionMapper sessionMapper;
    private final ChatMessageMapper messageMapper;
    private final ImageService imageService;
    private final ExtensionService extensionService;
    private final StringRedisTemplate redisTemplate;
    private final AppProperties properties;
    private final ObjectMapper objectMapper;

    public ChatSessionService(
            ChatSessionMapper sessionMapper,
            ChatMessageMapper messageMapper,
            ImageService imageService,
            ExtensionService extensionService,
            StringRedisTemplate redisTemplate,
            AppProperties properties,
            ObjectMapper objectMapper
    ) {
        this.sessionMapper = sessionMapper;
        this.messageMapper = messageMapper;
        this.imageService = imageService;
        this.extensionService = extensionService;
        this.redisTemplate = redisTemplate;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    public List<ChatSessionVO> listSessions(Long userId, String query) {
        return listSessions(userId, query, false);
    }

    public List<ChatSessionVO> listSessions(Long userId, String query, Boolean archived) {
        int archivedFlag = Boolean.TRUE.equals(archived) ? 1 : 0;
        LambdaQueryWrapper<ChatSession> wrapper = new LambdaQueryWrapper<ChatSession>()
                .eq(ChatSession::getUserId, userId)
                .eq(ChatSession::getIsArchived, archivedFlag);
        if (query != null && !query.isBlank()) {
            wrapper.like(ChatSession::getTitle, query.trim());
        }
        wrapper.orderByDesc(ChatSession::getIsPinned)
                .orderByDesc(ChatSession::getUpdatedAt)
                .orderByDesc(ChatSession::getId);

        return sessionMapper.selectList(wrapper).stream()
                .map(this::toSessionVO)
                .toList();
    }

    @Transactional
    public ChatSessionVO createSession(Long userId, CreateSessionRequest req) {
        ChatSession session = new ChatSession();
        session.setUserId(userId);
        session.setTitle(normalizeTitle(req != null ? req.getTitle() : null));
        session.setModelId(req != null && req.getModelId() != null && !req.getModelId().isBlank()
                ? req.getModelId().trim() : null);
        session.setReasoningEffort(normalizeEffort(req != null ? req.getReasoningEffort() : null));
        session.setIsPinned(0);
        session.setIsArchived(0);
        session.setSummaryUntilMsgId(0L);
        session.setCreatedAt(LocalDateTime.now());
        session.setUpdatedAt(LocalDateTime.now());
        sessionMapper.insert(session);
        return toSessionVO(session);
    }

    @Transactional
    public ChatSessionVO updateSession(Long userId, Long sessionId, UpdateSessionRequest req) {
        ChatSession session = requireOwnedSession(userId, sessionId);
        if (req.getTitle() != null && !req.getTitle().isBlank()) {
            session.setTitle(normalizeTitle(req.getTitle()));
        }
        if (req.getPinned() != null) {
            session.setIsPinned(req.getPinned() ? 1 : 0);
        }
        if (req.getArchived() != null) {
            if (Boolean.TRUE.equals(req.getArchived())) {
                session.setIsArchived(1);
                session.setIsPinned(0);
            } else {
                session.setIsArchived(0);
            }
        }
        if (req.getModelId() != null) {
            session.setModelId(req.getModelId().isBlank() ? null : req.getModelId().trim());
        }
        if (req.getReasoningEffort() != null && !req.getReasoningEffort().isBlank()) {
            session.setReasoningEffort(normalizeEffort(req.getReasoningEffort()));
        }
        session.setUpdatedAt(LocalDateTime.now());
        sessionMapper.updateById(session);
        return toSessionVO(session);
    }

    @Transactional
    public void deleteSession(Long userId, Long sessionId) {
        ChatSession session = requireOwnedSession(userId, sessionId);
        messageMapper.delete(new LambdaQueryWrapper<ChatMessage>()
                .eq(ChatMessage::getSessionId, session.getId())
                .eq(ChatMessage::getUserId, userId));
        sessionMapper.deleteById(session.getId());
    }

    public List<ChatMessageVO> listMessages(Long userId, Long sessionId) {
        requireOwnedSession(userId, sessionId);
        List<ChatMessage> rows = messageMapper.selectList(
                new LambdaQueryWrapper<ChatMessage>()
                        .eq(ChatMessage::getSessionId, sessionId)
                        .eq(ChatMessage::getUserId, userId)
                        .orderByAsc(ChatMessage::getId)
        );
        return rows.stream().map(this::toMessageVO).toList();
    }

    public ChatSession requireOwnedSession(Long userId, Long sessionId) {
        ChatSession session = sessionMapper.selectById(sessionId);
        if (session == null || !userId.equals(session.getUserId())) {
            throw new BizException(ErrorCode.FORBIDDEN, "未找到对应的对话会话或无权访问");
        }
        return session;
    }

    public ChatAttachmentVO uploadAttachment(Long userId, MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "上传文件不能为空");
        }
        if (file.getSize() > MAX_UPLOAD_BYTES) {
            throw new BizException(ErrorCode.BAD_REQUEST, "单个附件大小不能超过 8 MB");
        }

        String originalName = file.getOriginalFilename();
        String safeName = (originalName == null || originalName.isBlank())
                ? "attachment.txt"
                : Paths.get(originalName).getFileName().toString();
        String ext = extractExtension(safeName);
        boolean isImage = IMAGE_EXTENSIONS.contains(ext);
        boolean isText = TEXT_EXTENSIONS.contains(ext);
        if (!isImage && !isText) {
            throw new BizException(ErrorCode.BAD_REQUEST, "当前仅支持常见文本/代码文档及 PNG/JPG/WEBP 图片附件");
        }
        if (isImage && !extensionService.isPluginEnabled(userId, "vision_read")) {
            throw new BizException(ErrorCode.BAD_REQUEST, "你已在「插件与 Skill」中心停用「视觉识图理解」插件，请先重新启用");
        }

        String fileId = UUID.randomUUID().toString().replace("-", "");
        String mimeType = (file.getContentType() != null && !file.getContentType().isBlank())
                ? file.getContentType()
                : (isImage ? "image/" + ("jpg".equals(ext) ? "jpeg" : ext) : "text/plain");

        try {
            byte[] bytes = file.getBytes();
            Path dir = Paths.get(properties.getStorage().getLocalDir(), "uploads", String.valueOf(userId))
                    .toAbsolutePath()
                    .normalize();
            Files.createDirectories(dir);
            Path savedPath = dir.resolve(fileId + "." + ext);
            Files.write(savedPath, bytes);

            String textContent = isText ? new String(bytes, StandardCharsets.UTF_8) : null;
            if (textContent != null && textContent.length() > 16000) {
                textContent = textContent.substring(0, 16000);
            }
            String imageDataUrl = isImage
                    ? "data:" + mimeType + ";base64," + Base64.getEncoder().encodeToString(bytes)
                    : null;

            StoredAttachment stored = new StoredAttachment(
                    fileId,
                    userId,
                    safeName,
                    mimeType,
                    bytes.length,
                    isImage,
                    textContent,
                    imageDataUrl
            );
            redisTemplate.opsForValue().set(
                    ATTACH_REDIS_PREFIX + fileId,
                    objectMapper.writeValueAsString(stored),
                    Duration.ofHours(2)
            );

            return ChatAttachmentVO.builder()
                    .fileId(fileId)
                    .name(safeName)
                    .mimeType(mimeType)
                    .sizeBytes(bytes.length)
                    .isImage(isImage)
                    .build();
        } catch (IOException ex) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "保存附件失败");
        }
    }

    public List<StoredAttachment> resolveAttachmentsForUser(Long userId, List<String> attachmentIds) {
        if (userId == null || attachmentIds == null || attachmentIds.isEmpty()) {
            return List.of();
        }
        List<StoredAttachment> results = new ArrayList<>();
        for (String id : attachmentIds) {
            if (id == null || id.isBlank()) {
                continue;
            }
            String raw = redisTemplate.opsForValue().get(ATTACH_REDIS_PREFIX + id.trim());
            if (raw == null || raw.isBlank()) {
                continue;
            }
            try {
                StoredAttachment parsed = objectMapper.readValue(raw, StoredAttachment.class);
                if (userId.equals(parsed.userId())) {
                    results.add(parsed);
                }
            } catch (JsonProcessingException ignored) {
                // Skip corrupted cache item
            }
        }
        return results;
    }

    public List<Map<String, Object>> toPythonAttachmentPayloads(List<StoredAttachment> attachments) {
        return attachments.stream().map(att -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("file_id", att.fileId());
            item.put("name", att.name());
            item.put("mime_type", att.mimeType());
            if (att.textContent() != null) {
                item.put("text_content", att.textContent());
            }
            if (att.imageDataUrl() != null) {
                item.put("image_data_url", att.imageDataUrl());
            }
            return item;
        }).toList();
    }

    public String serializeAttachmentMetadata(List<StoredAttachment> attachments) {
        if (attachments == null || attachments.isEmpty()) {
            return null;
        }
        List<ChatAttachmentVO> meta = attachments.stream()
                .map(a -> ChatAttachmentVO.builder()
                        .fileId(a.fileId())
                        .name(a.name())
                        .mimeType(a.mimeType())
                        .sizeBytes(a.sizeBytes())
                        .isImage(a.isImage())
                        .build())
                .toList();
        try {
            return objectMapper.writeValueAsString(meta);
        } catch (JsonProcessingException ex) {
            return null;
        }
    }

    public String deriveTitleFromContent(String content) {
        if (content == null || content.isBlank()) {
            return "新对话";
        }
        String singleLine = content.replaceAll("\\s+", " ").trim();
        return singleLine.length() <= 28 ? singleLine : singleLine.substring(0, 28) + "…";
    }

    public String normalizeEffort(String effort) {
        if (effort == null || effort.isBlank()) {
            return "high";
        }
        String lower = effort.trim().toLowerCase(Locale.ROOT);
        return ALLOWED_EFFORTS.contains(lower) ? lower : "high";
    }

    public ChatSessionVO toSessionVO(ChatSession entity) {
        return ChatSessionVO.builder()
                .id(entity.getId())
                .title(entity.getTitle())
                .modelId(entity.getModelId())
                .reasoningEffort(entity.getReasoningEffort())
                .pinned(Integer.valueOf(1).equals(entity.getIsPinned()))
                .archived(Integer.valueOf(1).equals(entity.getIsArchived()))
                .contextSummary(entity.getContextSummary())
                .summaryUntilMsgId(entity.getSummaryUntilMsgId() != null ? entity.getSummaryUntilMsgId() : 0L)
                .createdAt(entity.getCreatedAt())
                .updatedAt(entity.getUpdatedAt())
                .build();
    }

    private ChatMessageVO toMessageVO(ChatMessage entity) {
        List<Long> imageIds = readImageIdsJson(entity.getImageIdsJson());
        List<GeneratedImageVO> images = (imageService != null && !imageIds.isEmpty())
                ? imageService.findByIdsForUser(entity.getUserId(), imageIds)
                : List.of();
        return ChatMessageVO.builder()
                .id(entity.getId())
                .sessionId(entity.getSessionId())
                .role(entity.getRole())
                .content(entity.getContent())
                .reasoningContent(entity.getReasoningContent())
                .attachments(readAttachmentsJson(entity.getAttachmentsJson()))
                .sources(readSourcesJson(entity.getSourcesJson()))
                .images(images)
                .promptTokens(entity.getPromptTokens())
                .completionTokens(entity.getCompletionTokens())
                .createdAt(entity.getCreatedAt())
                .build();
    }

    private List<ChatSourceVO> readSourcesJson(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, SOURCE_LIST_TYPE);
        } catch (JsonProcessingException ex) {
            return List.of();
        }
    }

    private List<Long> readImageIdsJson(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, LONG_LIST_TYPE);
        } catch (JsonProcessingException ex) {
            return List.of();
        }
    }

    private List<ChatAttachmentVO> readAttachmentsJson(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, ATTACH_LIST_TYPE);
        } catch (JsonProcessingException ex) {
            return List.of();
        }
    }

    private String normalizeTitle(String title) {
        if (title == null || title.isBlank()) {
            return "新对话";
        }
        String trimmed = title.trim();
        return trimmed.length() <= 128 ? trimmed : trimmed.substring(0, 128);
    }

    private String extractExtension(String filename) {
        int idx = filename.lastIndexOf('.');
        if (idx < 0 || idx == filename.length() - 1) {
            return "";
        }
        return filename.substring(idx + 1).toLowerCase(Locale.ROOT);
    }

    public record StoredAttachment(
            String fileId,
            Long userId,
            String name,
            String mimeType,
            long sizeBytes,
            boolean isImage,
            String textContent,
            String imageDataUrl
    ) {
    }
}
