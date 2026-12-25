package com.yuuev.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yuuev.client.PythonEngineClient;
import com.yuuev.common.BizException;
import com.yuuev.common.ErrorCode;
import com.yuuev.dto.CreateMemoryRequest;
import com.yuuev.dto.UpdateMemoryRequest;
import com.yuuev.entity.ChatMessage;
import com.yuuev.entity.ChatSession;
import com.yuuev.entity.UserMemory;
import com.yuuev.mapper.ChatMessageMapper;
import com.yuuev.mapper.ChatSessionMapper;
import com.yuuev.mapper.UserMemoryMapper;
import com.yuuev.vo.UserMemoryVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j
@Service
public class UserMemoryService {

    public static final int MAX_MEMORIES_PER_USER = 60;
    public static final int MAX_RECALL_ITEMS = 5;
    public static final int MAX_RECALL_TOTAL_CHARS = 1800;
    private static final int MAX_SCAN_MESSAGES = 400;
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("MM-dd");

    private static final Set<String> ALLOWED_CATEGORIES = Set.of("PROFILE", "PREFERENCE", "PROJECT", "FACT");

    private static final Set<String> TRIVIAL_QUERIES = Set.of(
            "你好", "您好", "嗨", "哈喽", "hi", "hello", "hey", "在吗", "在不在",
            "谢谢", "感谢", "多谢", "好的", "好", "ok", "okay", "收到", "明白", "了解",
            "嗯", "嗯嗯", "哦", "哈", "哈哈", "哈哈哈", "拜拜", "再见", "继续", "接着说"
    );

    private static final List<String> EXPLICIT_RECALL_MARKERS = List.of(
            "之前", "上次", "以前", "记得", "聊过", "历史", "我说过", "原来那个",
            "延续", "上回", "曾经", "前几天", "昨天", "上周", "记不记得", "提过",
            "帮我回忆", "之前说", "前面聊"
    );

    private static final Set<String> EN_STOPWORDS = Set.of(
            "the", "and", "for", "with", "this", "that", "from", "what", "when", "where",
            "how", "can", "you", "are", "was", "were", "have", "has", "had", "not", "but",
            "about", "into", "your", "please", "help", "make", "need", "want"
    );

    private static final Set<String> ZH_STOP_BIGRAMS = Set.of(
            "什么", "怎么", "可以", "帮我", "请问", "一下", "关于", "或者", "还是", "如果",
            "但是", "因为", "所以", "我们", "你们", "他们", "这个", "那个", "一个", "一些",
            "已经", "现在", "今天", "刚才", "不是", "没有", "需要", "应该", "觉得", "希望",
            "能否", "能不能", "是不是", "有没有", "怎么弄", "怎么做"
    );

    private static final Pattern EN_TOKEN_PATTERN = Pattern.compile("[a-zA-Z0-9][a-zA-Z0-9_+#.-]{1,31}");
    private static final Pattern CJK_SEQ_PATTERN = Pattern.compile("[\\u4e00-\\u9fa5]{2,}");
    private static final Pattern CJK_NOISE_CHARS = Pattern.compile("[的了呢吧吗呀啊哦嘛呢呢就在是我你他她它这那有和与及很都也就还把被给让对从到用按]+");

    private final UserMemoryMapper userMemoryMapper;
    private final ChatSessionMapper chatSessionMapper;
    private final ChatMessageMapper chatMessageMapper;
    private final ExtensionService extensionService;
    private final FreeDefaultProviderService freeDefaultProviderService;
    private final PythonEngineClient pythonEngineClient;

    public UserMemoryService(
            UserMemoryMapper userMemoryMapper,
            ChatSessionMapper chatSessionMapper,
            ChatMessageMapper chatMessageMapper,
            ExtensionService extensionService,
            FreeDefaultProviderService freeDefaultProviderService,
            PythonEngineClient pythonEngineClient
    ) {
        this.userMemoryMapper = userMemoryMapper;
        this.chatSessionMapper = chatSessionMapper;
        this.chatMessageMapper = chatMessageMapper;
        this.extensionService = extensionService;
        this.freeDefaultProviderService = freeDefaultProviderService;
        this.pythonEngineClient = pythonEngineClient;
    }

    public List<UserMemoryVO> listMemories(Long userId) {
        return listMemoriesRaw(userId).stream()
                .map(UserMemoryVO::from)
                .toList();
    }

    public List<UserMemory> listEnabledMemories(Long userId) {
        if (userId == null) {
            return List.of();
        }
        return userMemoryMapper.selectList(
                new LambdaQueryWrapper<UserMemory>()
                        .eq(UserMemory::getUserId, userId)
                        .eq(UserMemory::getEnabled, 1)
                        .orderByDesc(UserMemory::getUpdatedAt)
                        .orderByDesc(UserMemory::getId)
                        .last("LIMIT " + MAX_MEMORIES_PER_USER)
        );
    }

    @Transactional
    public UserMemoryVO createMemory(Long userId, CreateMemoryRequest req) {
        String content = cleanContent(req != null ? req.getContent() : null);
        if (content.isBlank()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "记忆内容不能为空");
        }
        String category = normalizeCategory(req != null ? req.getCategory() : null);

        List<UserMemory> existing = listMemoriesRaw(userId);
        for (UserMemory row : existing) {
            if (row.getContent() != null && row.getContent().trim().equalsIgnoreCase(content)) {
                throw new BizException(ErrorCode.BAD_REQUEST, "记忆库中已存在相同内容");
            }
        }
        if (existing.size() >= MAX_MEMORIES_PER_USER) {
            throw new BizException(ErrorCode.BAD_REQUEST, "个人记忆库已达到上限（" + MAX_MEMORIES_PER_USER + " 条），请先清理旧记忆后再添加");
        }

        LocalDateTime now = LocalDateTime.now();
        UserMemory entity = new UserMemory();
        entity.setUserId(userId);
        entity.setCategory(category);
        entity.setContent(content);
        entity.setSourceSessionId(null);
        entity.setEnabled(1);
        entity.setCreatedAt(now);
        entity.setUpdatedAt(now);
        userMemoryMapper.insert(entity);
        return UserMemoryVO.from(entity);
    }

    @Transactional
    public UserMemoryVO updateMemory(Long userId, Long memoryId, UpdateMemoryRequest req) {
        UserMemory row = requireOwned(userId, memoryId);
        if (req.getCategory() != null && !req.getCategory().isBlank()) {
            row.setCategory(normalizeCategory(req.getCategory()));
        }
        if (req.getContent() != null) {
            String content = cleanContent(req.getContent());
            if (content.isBlank()) {
                throw new BizException(ErrorCode.BAD_REQUEST, "记忆内容不能为空");
            }
            row.setContent(content);
        }
        if (req.getEnabled() != null) {
            row.setEnabled(req.getEnabled() ? 1 : 0);
        }
        row.setUpdatedAt(LocalDateTime.now());
        userMemoryMapper.updateById(row);
        return UserMemoryVO.from(row);
    }

    @Transactional
    public void deleteMemory(Long userId, Long memoryId) {
        UserMemory row = requireOwned(userId, memoryId);
        userMemoryMapper.deleteById(row.getId());
    }

    @Transactional
    public void clearAllMemories(Long userId) {
        userMemoryMapper.delete(
                new LambdaQueryWrapper<UserMemory>()
                        .eq(UserMemory::getUserId, userId)
        );
    }

    /**
     * Cross-session history database recall strictly isolated by userId.
     * Searches both active and archived sessions, excluding current session and deleted sessions.
     */
    public List<HistoryRecallItem> searchHistorySnippets(Long userId, Long excludeSessionId, String query) {
        if (userId == null || query == null) {
            return List.of();
        }
        String trimmed = query.trim();
        if (isTrivialQuery(trimmed)) {
            return List.of();
        }

        boolean explicitRecall = hasExplicitRecallIntent(trimmed);
        Set<String> terms = extractSearchTerms(trimmed);
        if (terms.isEmpty() && !explicitRecall) {
            return List.of();
        }

        LambdaQueryWrapper<ChatSession> sessionQuery = new LambdaQueryWrapper<ChatSession>()
                .eq(ChatSession::getUserId, userId)
                .orderByDesc(ChatSession::getUpdatedAt)
                .orderByDesc(ChatSession::getId)
                .last("LIMIT 120");
        if (excludeSessionId != null) {
            sessionQuery.ne(ChatSession::getId, excludeSessionId);
        }
        List<ChatSession> sessions = chatSessionMapper.selectList(sessionQuery);
        if (sessions == null || sessions.isEmpty()) {
            return List.of();
        }

        Map<Long, ChatSession> sessionMap = new LinkedHashMap<>();
        for (ChatSession s : sessions) {
            if (s.getId() != null) {
                sessionMap.put(s.getId(), s);
            }
        }

        LambdaQueryWrapper<ChatMessage> msgQuery = new LambdaQueryWrapper<ChatMessage>()
                .eq(ChatMessage::getUserId, userId)
                .orderByDesc(ChatMessage::getId)
                .last("LIMIT " + MAX_SCAN_MESSAGES);
        if (excludeSessionId != null) {
            msgQuery.ne(ChatMessage::getSessionId, excludeSessionId);
        }
        List<ChatMessage> recentMsgs = chatMessageMapper.selectList(msgQuery);
        if (recentMsgs == null || recentMsgs.isEmpty()) {
            return List.of();
        }

        // Group messages by existing sessions and sort chronologically within each session
        Map<Long, List<ChatMessage>> grouped = new HashMap<>();
        for (ChatMessage msg : recentMsgs) {
            if (msg.getSessionId() != null && sessionMap.containsKey(msg.getSessionId())) {
                grouped.computeIfAbsent(msg.getSessionId(), k -> new ArrayList<>()).add(msg);
            }
        }
        if (grouped.isEmpty()) {
            return List.of();
        }
        for (List<ChatMessage> list : grouped.values()) {
            list.sort(Comparator.comparing(m -> m.getId() != null ? m.getId() : 0L));
        }

        List<ScoredSnippet> candidates = new ArrayList<>();
        int sessionRank = 0;
        for (ChatSession session : sessions) {
            sessionRank++;
            List<ChatMessage> msgs = grouped.get(session.getId());
            if (msgs == null || msgs.isEmpty()) {
                continue;
            }
            String title = session.getTitle() != null ? session.getTitle() : "历史对话";
            String titleLower = title.toLowerCase(Locale.ROOT);
            double titleBoost = 0.0;
            for (String term : terms) {
                if (titleLower.contains(term)) {
                    titleBoost += term.length() >= 3 ? 2.5 : 1.2;
                }
            }

            // Evaluate user-assistant turns
            for (int i = 0; i < msgs.size(); i++) {
                ChatMessage current = msgs.get(i);
                if (current.getContent() == null || current.getContent().isBlank()) {
                    continue;
                }

                // Pair user message with immediate assistant reply to avoid duplicate snippets for same turn
                ChatMessage userMsg = null;
                ChatMessage assistantMsg = null;
                if ("user".equals(current.getRole())) {
                    userMsg = current;
                    if (i + 1 < msgs.size() && "assistant".equals(msgs.get(i + 1).getRole())) {
                        assistantMsg = msgs.get(i + 1);
                        i++;
                    }
                } else if ("assistant".equals(current.getRole())) {
                    assistantMsg = current;
                } else {
                    continue;
                }

                String userText = userMsg != null && userMsg.getContent() != null ? userMsg.getContent().trim() : "";
                String assistantText = assistantMsg != null && assistantMsg.getContent() != null ? assistantMsg.getContent().trim() : "";
                String combinedLower = (userText + "\n" + assistantText).toLowerCase(Locale.ROOT);

                double score = titleBoost;
                int strongHits = 0;
                int weakHits = 0;
                for (String term : terms) {
                    if (combinedLower.contains(term)) {
                        if (term.length() >= 3) {
                            score += 3.0;
                            strongHits++;
                        } else {
                            score += 1.4;
                            weakHits++;
                        }
                    }
                }

                boolean qualified = strongHits >= 1
                        || weakHits >= 2
                        || (titleBoost >= 2.0 && (strongHits + weakHits >= 1 || explicitRecall));

                if (!qualified && explicitRecall && sessionRank <= 4 && i >= msgs.size() - 2) {
                    // Explicit recall like "我上次聊了什么" -> gently surface latest cross-session turns
                    score += Math.max(0.8, 2.2 - sessionRank * 0.35);
                    qualified = true;
                }

                if (!qualified) {
                    continue;
                }

                // Slight recency bonus
                score += Math.max(0.0, 0.5 - sessionRank * 0.03);

                String snippet = buildTurnSnippet(userText, assistantText);
                if (snippet.isBlank()) {
                    continue;
                }

                LocalDateTime ts = userMsg != null && userMsg.getCreatedAt() != null
                        ? userMsg.getCreatedAt()
                        : (assistantMsg != null && assistantMsg.getCreatedAt() != null
                        ? assistantMsg.getCreatedAt()
                        : session.getUpdatedAt());
                String dateLabel = ts != null ? ts.format(DATE_FMT) : "";
                long anchorId = assistantMsg != null && assistantMsg.getId() != null
                        ? assistantMsg.getId()
                        : (userMsg != null && userMsg.getId() != null ? userMsg.getId() : 0L);

                candidates.add(new ScoredSnippet(
                        session.getId(),
                        title,
                        dateLabel,
                        snippet,
                        score,
                        anchorId
                ));
            }
        }

        candidates.sort(Comparator
                .comparingDouble(ScoredSnippet::score).reversed()
                .thenComparing(Comparator.comparingLong(ScoredSnippet::anchorId).reversed()));

        List<HistoryRecallItem> selected = new ArrayList<>();
        Map<Long, Integer> perSessionCount = new HashMap<>();
        int totalChars = 0;

        for (ScoredSnippet c : candidates) {
            if (selected.size() >= MAX_RECALL_ITEMS) {
                break;
            }
            int countForSession = perSessionCount.getOrDefault(c.sessionId(), 0);
            if (countForSession >= 2) {
                continue;
            }
            if (totalChars + c.snippet().length() > MAX_RECALL_TOTAL_CHARS && !selected.isEmpty()) {
                continue;
            }
            selected.add(new HistoryRecallItem(c.sessionId(), c.sessionTitle(), c.dateLabel(), c.snippet()));
            perSessionCount.put(c.sessionId(), countForSession + 1);
            totalChars += c.snippet().length();
        }
        return selected;
    }

    public void extractAndPersistAsync(
            Long userId,
            Long sessionId,
            String userText,
            String assistantText,
            String fallbackBaseUrl,
            String fallbackApiKey,
            String fallbackModelId
    ) {
        if (userId == null || userText == null) {
            return;
        }
        String trimmedUser = userText.trim();
        if (trimmedUser.length() < 6 || isTrivialQuery(trimmedUser)) {
            return;
        }
        CompletableFuture.runAsync(() -> {
            try {
                extractAndPersistSync(
                        userId,
                        sessionId,
                        trimmedUser,
                        assistantText != null ? assistantText.trim() : "",
                        fallbackBaseUrl,
                        fallbackApiKey,
                        fallbackModelId
                );
            } catch (Exception ex) {
                log.debug("Async memory extraction failed for user {}: {}", userId, ex.getMessage());
            }
        });
    }

    void extractAndPersistSync(
            Long userId,
            Long sessionId,
            String userText,
            String assistantText,
            String fallbackBaseUrl,
            String fallbackApiKey,
            String fallbackModelId
    ) {
        if (!extensionService.isPluginEnabled(userId, "memory_auto_save")) {
            return;
        }

        Optional<FreeDefaultProviderService.ResolvedFreeProvider> fastFree =
                freeDefaultProviderService.resolveFastMapProvider();

        String baseUrl = fastFree.map(FreeDefaultProviderService.ResolvedFreeProvider::baseUrl).orElse(fallbackBaseUrl);
        String apiKey = fastFree.map(FreeDefaultProviderService.ResolvedFreeProvider::apiKey).orElse(fallbackApiKey);
        String modelId = fastFree.map(FreeDefaultProviderService.ResolvedFreeProvider::modelId).orElse(fallbackModelId);

        if (baseUrl == null || baseUrl.isBlank() || apiKey == null || apiKey.isBlank() || modelId == null || modelId.isBlank()) {
            return;
        }

        List<UserMemory> existing = listMemoriesRaw(userId);
        List<Map<String, Object>> existingPayload = existing.stream()
                .map(m -> Map.<String, Object>of(
                        "id", m.getId(),
                        "category", m.getCategory() != null ? m.getCategory() : "FACT",
                        "content", m.getContent() != null ? m.getContent() : ""
                ))
                .toList();

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("provider_cfg", Map.of("base_url", baseUrl, "api_key", apiKey));
        payload.put("model_id", modelId);
        payload.put("user_message", truncate(userText, 4000));
        payload.put("assistant_message", truncate(assistantText, 3000));
        payload.put("existing_memories", existingPayload);

        PythonEngineClient.PythonMemoryExtractResponse resp = pythonEngineClient.extractMemories(payload);
        if (resp == null || resp.operations() == null || resp.operations().isEmpty()) {
            return;
        }

        Map<Long, UserMemory> existingById = new HashMap<>();
        Set<String> existingContentNorm = new HashSet<>();
        for (UserMemory row : existing) {
            if (row.getId() != null) {
                existingById.put(row.getId(), row);
            }
            if (row.getContent() != null) {
                existingContentNorm.add(row.getContent().trim().toLowerCase(Locale.ROOT));
            }
        }
        int currentCount = existing.size();
        LocalDateTime now = LocalDateTime.now();

        for (PythonEngineClient.PythonMemoryOp op : resp.operations()) {
            if (op == null || op.content() == null) {
                continue;
            }
            String clean = cleanContent(op.content());
            if (clean.length() < 4) {
                continue;
            }
            String category = normalizeCategory(op.category());
            String action = op.action() != null ? op.action().trim().toLowerCase(Locale.ROOT) : "add";

            if ("update".equals(action) && op.targetId() != null && existingById.containsKey(op.targetId())) {
                UserMemory target = existingById.get(op.targetId());
                if (userId.equals(target.getUserId())) {
                    if (target.getContent() != null) {
                        existingContentNorm.remove(target.getContent().trim().toLowerCase(Locale.ROOT));
                    }
                    target.setCategory(category);
                    target.setContent(clean);
                    if (sessionId != null) {
                        target.setSourceSessionId(sessionId);
                    }
                    target.setUpdatedAt(now);
                    userMemoryMapper.updateById(target);
                    existingContentNorm.add(clean.toLowerCase(Locale.ROOT));
                }
            } else if ("add".equals(action)) {
                String norm = clean.toLowerCase(Locale.ROOT);
                if (existingContentNorm.contains(norm) || currentCount >= MAX_MEMORIES_PER_USER) {
                    continue;
                }
                UserMemory entity = new UserMemory();
                entity.setUserId(userId);
                entity.setCategory(category);
                entity.setContent(clean);
                entity.setSourceSessionId(sessionId);
                entity.setEnabled(1);
                entity.setCreatedAt(now);
                entity.setUpdatedAt(now);
                userMemoryMapper.insert(entity);
                existingContentNorm.add(norm);
                currentCount++;
            }
        }
    }

    boolean isTrivialQuery(String query) {
        if (query == null) {
            return true;
        }
        String clean = query.trim().replaceAll("[\\s,.!?;:，。！？；：~～]+", "").toLowerCase(Locale.ROOT);
        if (clean.length() <= 2) {
            return true;
        }
        if (TRIVIAL_QUERIES.contains(clean)) {
            return true;
        }
        return clean.length() <= 3 && !hasExplicitRecallIntent(clean);
    }

    boolean hasExplicitRecallIntent(String query) {
        if (query == null || query.isBlank()) {
            return false;
        }
        String lower = query.toLowerCase(Locale.ROOT);
        for (String marker : EXPLICIT_RECALL_MARKERS) {
            if (lower.contains(marker)) {
                return true;
            }
        }
        return false;
    }

    Set<String> extractSearchTerms(String query) {
        Set<String> terms = new LinkedHashSet<>();
        if (query == null || query.isBlank()) {
            return terms;
        }

        Matcher enMatcher = EN_TOKEN_PATTERN.matcher(query);
        while (enMatcher.find()) {
            String tok = enMatcher.group().toLowerCase(Locale.ROOT);
            if (tok.length() >= 2 && !EN_STOPWORDS.contains(tok)) {
                terms.add(tok);
            }
        }

        String cleanedCjkSource = CJK_NOISE_CHARS.matcher(query).replaceAll(" ");
        Matcher cjkMatcher = CJK_SEQ_PATTERN.matcher(cleanedCjkSource);
        while (cjkMatcher.find()) {
            String seg = cjkMatcher.group();
            addCjkNgrams(terms, seg);
            if (terms.size() >= 40) {
                break;
            }
        }

        // Fallback if aggressive particle stripping left no terms
        if (terms.isEmpty()) {
            Matcher rawMatcher = CJK_SEQ_PATTERN.matcher(query);
            while (rawMatcher.find()) {
                addCjkNgrams(terms, rawMatcher.group());
                if (terms.size() >= 24) {
                    break;
                }
            }
        }
        return terms;
    }

    private void addCjkNgrams(Set<String> terms, String seg) {
        int len = seg.length();
        if (len < 2) {
            return;
        }
        if (len <= 6 && !ZH_STOP_BIGRAMS.contains(seg)) {
            terms.add(seg);
        }
        for (int i = 0; i <= len - 2 && terms.size() < 40; i++) {
            String bi = seg.substring(i, i + 2);
            if (!ZH_STOP_BIGRAMS.contains(bi)) {
                terms.add(bi);
            }
            if (i <= len - 3 && terms.size() < 40) {
                String tri = seg.substring(i, i + 3);
                terms.add(tri);
            }
        }
    }

    private String buildTurnSnippet(String userText, String assistantText) {
        StringBuilder sb = new StringBuilder();
        if (!userText.isBlank()) {
            sb.append("用户：").append(truncateSingleLine(userText, 140));
        }
        if (!assistantText.isBlank()) {
            if (!sb.isEmpty()) {
                sb.append("\n");
            }
            sb.append("助手：").append(truncateSingleLine(assistantText, 180));
        }
        return sb.toString();
    }

    private String truncateSingleLine(String text, int maxLen) {
        String normalized = text.replaceAll("\\s+", " ").trim();
        return normalized.length() <= maxLen ? normalized : normalized.substring(0, maxLen) + "…";
    }

    private String truncate(String text, int maxLen) {
        if (text == null) {
            return "";
        }
        return text.length() <= maxLen ? text : text.substring(0, maxLen);
    }

    private List<UserMemory> listMemoriesRaw(Long userId) {
        return userMemoryMapper.selectList(
                new LambdaQueryWrapper<UserMemory>()
                        .eq(UserMemory::getUserId, userId)
                        .orderByDesc(UserMemory::getUpdatedAt)
                        .orderByDesc(UserMemory::getId)
        );
    }

    private UserMemory requireOwned(Long userId, Long memoryId) {
        UserMemory row = userMemoryMapper.selectById(memoryId);
        if (row == null || !userId.equals(row.getUserId())) {
            throw new BizException(ErrorCode.FORBIDDEN, "未找到对应的记忆条目或无权访问");
        }
        return row;
    }

    private String normalizeCategory(String raw) {
        if (raw == null || raw.isBlank()) {
            return "FACT";
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        return ALLOWED_CATEGORIES.contains(upper) ? upper : "FACT";
    }

    private String cleanContent(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim().replaceAll("\\s+", " ");
        return trimmed.length() > 500 ? trimmed.substring(0, 500) : trimmed;
    }

    public record HistoryRecallItem(
            Long sessionId,
            String sessionTitle,
            String dateLabel,
            String snippet
    ) {
    }

    private record ScoredSnippet(
            Long sessionId,
            String sessionTitle,
            String dateLabel,
            String snippet,
            double score,
            long anchorId
    ) {
    }
}
