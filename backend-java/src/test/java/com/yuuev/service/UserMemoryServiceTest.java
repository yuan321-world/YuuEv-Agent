package com.yuuev.service;

import com.yuuev.client.PythonEngineClient;
import com.yuuev.common.BizException;
import com.yuuev.common.ErrorCode;
import com.yuuev.config.AppProperties;
import com.yuuev.dto.CreateMemoryRequest;
import com.yuuev.dto.UpdateMemoryRequest;
import com.yuuev.entity.ChatMessage;
import com.yuuev.entity.ChatSession;
import com.yuuev.entity.UserMemory;
import com.yuuev.mapper.ChatMessageMapper;
import com.yuuev.mapper.ChatSessionMapper;
import com.yuuev.mapper.UserMemoryMapper;
import com.yuuev.vo.UserMemoryVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class UserMemoryServiceTest {

    private UserMemoryMapper userMemoryMapper;
    private ChatSessionMapper chatSessionMapper;
    private ChatMessageMapper chatMessageMapper;
    private ExtensionService extensionService;
    private FreeDefaultProviderService freeDefaultProviderService;
    private PythonEngineClient pythonEngineClient;
    private UserMemoryService userMemoryService;

    @BeforeEach
    void setUp() {
        userMemoryMapper = mock(UserMemoryMapper.class);
        chatSessionMapper = mock(ChatSessionMapper.class);
        chatMessageMapper = mock(ChatMessageMapper.class);
        extensionService = mock(ExtensionService.class);
        when(extensionService.isPluginEnabled(any(), any())).thenReturn(true);

        AppProperties props = new AppProperties();
        props.getFreeProviders().getZhipu().setApiKey("zhipu-test-key");
        props.getFreeProviders().getZhipu().setModels("glm-4.5-flash,glm-4-flash");
        freeDefaultProviderService = new FreeDefaultProviderService(props);

        pythonEngineClient = mock(PythonEngineClient.class);
        userMemoryService = new UserMemoryService(
                userMemoryMapper,
                chatSessionMapper,
                chatMessageMapper,
                extensionService,
                freeDefaultProviderService,
                pythonEngineClient
        );
    }

    @Test
    void crudRespectsOwnershipAndCapAndCategoryNormalization() {
        when(userMemoryMapper.selectList(any())).thenReturn(List.of());
        when(userMemoryMapper.insert(any(UserMemory.class))).thenAnswer(inv -> {
            UserMemory m = inv.getArgument(0, UserMemory.class);
            m.setId(101L);
            return 1;
        });

        CreateMemoryRequest req = new CreateMemoryRequest();
        req.setCategory("project");
        req.setContent("正在做 Vue 3 + Spring Boot 毕设 YuuEv");

        UserMemoryVO created = userMemoryService.createMemory(10L, req);
        assertThat(created.getId()).isEqualTo(101L);
        assertThat(created.getCategory()).isEqualTo("PROJECT");
        assertThat(created.isEnabled()).isTrue();

        // Ownership guard rejects other users
        UserMemory owned = new UserMemory();
        owned.setId(101L);
        owned.setUserId(10L);
        owned.setCategory("PROJECT");
        owned.setContent("old");
        owned.setEnabled(1);
        when(userMemoryMapper.selectById(101L)).thenReturn(owned);

        UpdateMemoryRequest upd = new UpdateMemoryRequest();
        upd.setEnabled(false);
        assertThatThrownBy(() -> userMemoryService.updateMemory(99L, 101L, upd))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);

        // Enforce 60-item cap
        List<UserMemory> sixty = new ArrayList<>();
        for (int i = 0; i < UserMemoryService.MAX_MEMORIES_PER_USER; i++) {
            UserMemory m = new UserMemory();
            m.setId((long) i + 1);
            m.setUserId(10L);
            m.setContent("memory item " + i);
            sixty.add(m);
        }
        when(userMemoryMapper.selectList(any())).thenReturn(sixty);
        CreateMemoryRequest overflow = new CreateMemoryRequest();
        overflow.setCategory("FACT");
        overflow.setContent("第 61 条记忆");
        assertThatThrownBy(() -> userMemoryService.createMemory(10L, overflow))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.BAD_REQUEST);
    }

    @Test
    void searchHistorySkipsTrivialGreetingsAndRecallsRelevantArchivedSessions() {
        // Trivial greeting should skip DB completely
        List<UserMemoryService.HistoryRecallItem> trivial =
                userMemoryService.searchHistorySnippets(10L, 5L, "你好！");
        assertThat(trivial).isEmpty();
        verifyNoInteractions(chatSessionMapper, chatMessageMapper);

        // Archived session about Redis & Spring Boot should be recalled
        ChatSession archivedSession = new ChatSession();
        archivedSession.setId(20L);
        archivedSession.setUserId(10L);
        archivedSession.setTitle("Redis 缓存与高德 POI 方案");
        archivedSession.setIsArchived(1);
        archivedSession.setUpdatedAt(LocalDateTime.of(2026, 5, 10, 12, 0));

        ChatSession unrelatedSession = new ChatSession();
        unrelatedSession.setId(21L);
        unrelatedSession.setUserId(10L);
        unrelatedSession.setTitle("晚饭吃什么");
        unrelatedSession.setIsArchived(0);
        unrelatedSession.setUpdatedAt(LocalDateTime.of(2026, 5, 11, 18, 0));

        when(chatSessionMapper.selectList(any())).thenReturn(List.of(unrelatedSession, archivedSession));

        ChatMessage m1 = new ChatMessage();
        m1.setId(1L);
        m1.setSessionId(20L);
        m1.setUserId(10L);
        m1.setRole("user");
        m1.setContent("高德 POI 数据在 Redis 里缓存多久合适？");
        m1.setCreatedAt(LocalDateTime.of(2026, 5, 10, 11, 50));

        ChatMessage m2 = new ChatMessage();
        m2.setId(2L);
        m2.setSessionId(20L);
        m2.setUserId(10L);
        m2.setRole("assistant");
        m2.setContent("建议 POI 与路径矩阵缓存 24 小时，天气缓存 30 分钟。");
        m2.setCreatedAt(LocalDateTime.of(2026, 5, 10, 11, 51));

        ChatMessage m3 = new ChatMessage();
        m3.setId(3L);
        m3.setSessionId(21L);
        m3.setUserId(10L);
        m3.setRole("user");
        m3.setContent("推荐一家好吃的拉面");
        m3.setCreatedAt(LocalDateTime.of(2026, 5, 11, 18, 0));

        when(chatMessageMapper.selectList(any())).thenReturn(List.of(m3, m2, m1));

        List<UserMemoryService.HistoryRecallItem> recalled =
                userMemoryService.searchHistorySnippets(10L, 99L, "之前聊过的高德 Redis 缓存时间是多少？");

        assertThat(recalled).isNotEmpty();
        assertThat(recalled.get(0).sessionId()).isEqualTo(20L);
        assertThat(recalled.get(0).snippet()).contains("Redis").contains("24 小时");
    }

    @Test
    void extractAndPersistSyncAppliesAddAndUpdateOperations() {
        UserMemory existing = new UserMemory();
        existing.setId(5L);
        existing.setUserId(10L);
        existing.setCategory("PROJECT");
        existing.setContent("正在做项目原型");
        existing.setEnabled(1);
        when(userMemoryMapper.selectList(any())).thenReturn(List.of(existing));

        when(pythonEngineClient.extractMemories(any())).thenReturn(
                new PythonEngineClient.PythonMemoryExtractResponse(List.of(
                        new PythonEngineClient.PythonMemoryOp("update", "PROJECT", "正在开发 YuuEv 毕业设计系统", 5L),
                        new PythonEngineClient.PythonMemoryOp("add", "PREFERENCE", "偏好简洁直观的中文回答与清晰代码示例", null)
                ))
        );

        userMemoryService.extractAndPersistSync(
                10L,
                88L,
                "我正在做 YuuEv 毕设，平时更喜欢直接给清晰的中文代码方案",
                "好的，明白了",
                "https://fallback.example/v1",
                "sk-fallback",
                "deepseek-chat"
        );

        verify(userMemoryMapper).updateById(existing);
        assertThat(existing.getContent()).isEqualTo("正在开发 YuuEv 毕业设计系统");
        assertThat(existing.getSourceSessionId()).isEqualTo(88L);

        ArgumentCaptor<UserMemory> insertCaptor = ArgumentCaptor.forClass(UserMemory.class);
        verify(userMemoryMapper).insert(insertCaptor.capture());
        assertThat(insertCaptor.getValue().getCategory()).isEqualTo("PREFERENCE");
        assertThat(insertCaptor.getValue().getUserId()).isEqualTo(10L);
        assertThat(insertCaptor.getValue().getSourceSessionId()).isEqualTo(88L);
    }

    @Test
    void extractSkippedWhenAutoSavePluginDisabled() {
        when(extensionService.isPluginEnabled(eq(10L), eq("memory_auto_save"))).thenReturn(false);

        userMemoryService.extractAndPersistSync(
                10L, 1L, "我是一名大四软件工程学生", "你好", "https://x", "sk-x", "m"
        );

        verifyNoInteractions(pythonEngineClient, userMemoryMapper);
    }
}
