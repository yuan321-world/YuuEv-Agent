package com.yuuev.service;

import com.yuuev.client.PythonEngineClient;
import com.yuuev.config.AppProperties;
import com.yuuev.entity.ChatMessage;
import com.yuuev.entity.ChatSession;
import com.yuuev.mapper.ChatMessageMapper;
import com.yuuev.mapper.ChatSessionMapper;
import com.yuuev.vo.ContextCompressVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ContextCompressionServiceTest {

    private ChatSessionMapper sessionMapper;
    private ChatMessageMapper messageMapper;
    private ChatSessionService chatSessionService;
    private UserApiProviderService apiProviderService;
    private FreeDefaultProviderService freeDefaultProviderService;
    private PythonEngineClient pythonEngineClient;
    private ContextCompressionService compressionService;

    @BeforeEach
    void setUp() {
        sessionMapper = mock(ChatSessionMapper.class);
        messageMapper = mock(ChatMessageMapper.class);
        chatSessionService = mock(ChatSessionService.class);
        apiProviderService = mock(UserApiProviderService.class);
        pythonEngineClient = mock(PythonEngineClient.class);

        AppProperties props = new AppProperties();
        props.getFreeProviders().getZhipu().setApiKey("zhipu-test-key");
        props.getFreeProviders().getZhipu().setModels("glm-4.5-flash,glm-4-flash");
        freeDefaultProviderService = new FreeDefaultProviderService(props);

        compressionService = new ContextCompressionService(
                sessionMapper,
                messageMapper,
                chatSessionService,
                apiProviderService,
                freeDefaultProviderService,
                pythonEngineClient
        );
    }

    @Test
    void thresholdTriggersOnSixteenMessagesOrTwelveThousandChars() {
        assertThat(compressionService.needsCompression(buildMessages(15, 20))).isFalse();
        assertThat(compressionService.needsCompression(buildMessages(16, 20))).isTrue();

        // 7 huge messages should NOT trigger (min 8 messages for char threshold)
        assertThat(compressionService.needsCompression(buildMessages(7, 2500))).isFalse();
        // 8 messages totaling >= 12000 chars MUST trigger
        assertThat(compressionService.needsCompression(buildMessages(8, 1600))).isTrue();
    }

    @SuppressWarnings("unchecked")
    @Test
    void autoCompressionSummarizesOlderMessagesAndKeepsLatestSix() {
        ChatSession session = new ChatSession();
        session.setId(42L);
        session.setUserId(7L);
        session.setContextSummary("旧摘要：已确定采用 Vue 3 前端。");
        session.setSummaryUntilMsgId(100L);

        List<ChatMessage> uncompressed = buildMessagesWithStartId(101L, 16, 40);
        when(messageMapper.selectList(any())).thenReturn(uncompressed);
        when(pythonEngineClient.compressContext(any())).thenReturn(
                new PythonEngineClient.PythonContextCompressResponse(
                        "### 对话核心目标\n完成 YuuEv 三层记忆库与上下文压缩。\n### 关键约束\n严格按 user_id 隔离。",
                        false
                )
        );

        ContextCompressVO result = compressionService.compressIfNeeded(
                7L, session, null, null, null, false, "重点保留三层记忆库约束"
        );

        assertThat(result.isCompressed()).isTrue();
        assertThat(result.getCompressedCount()).isEqualTo(10);
        assertThat(result.getKeptRecentCount()).isEqualTo(6);
        // Compressed ids 101..110, kept 111..116
        assertThat(result.getSummaryUntilMsgId()).isEqualTo(110L);
        assertThat(session.getSummaryUntilMsgId()).isEqualTo(110L);
        assertThat(session.getContextSummary()).contains("三层记忆库");

        ArgumentCaptor<Map<String, Object>> payloadCaptor = ArgumentCaptor.forClass(Map.class);
        verify(pythonEngineClient).compressContext(payloadCaptor.capture());
        assertThat(payloadCaptor.getValue().get("existing_summary")).isEqualTo("旧摘要：已确定采用 Vue 3 前端。");
        assertThat(payloadCaptor.getValue().get("focus_instruction")).isEqualTo("重点保留三层记忆库约束");
        List<?> sentMessages = (List<?>) payloadCaptor.getValue().get("messages");
        assertThat(sentMessages).hasSize(10);
        verify(sessionMapper).updateById(session);
    }

    @Test
    void manualForceCompressionSkipsWhenTooFewMessages() {
        ChatSession session = new ChatSession();
        session.setId(42L);
        session.setUserId(7L);
        session.setSummaryUntilMsgId(0L);
        when(messageMapper.selectList(any())).thenReturn(buildMessagesWithStartId(1L, 3, 50));

        ContextCompressVO result = compressionService.compressIfNeeded(
                7L, session, null, null, null, true
        );

        assertThat(result.isCompressed()).isFalse();
        assertThat(result.getMessage()).contains("至少需要 4 条");
        verifyNoInteractions(pythonEngineClient, sessionMapper);
    }

    private List<ChatMessage> buildMessages(int count, int charLenEach) {
        return buildMessagesWithStartId(1L, count, charLenEach);
    }

    private List<ChatMessage> buildMessagesWithStartId(long startId, int count, int charLenEach) {
        List<ChatMessage> list = new ArrayList<>();
        String body = "a".repeat(charLenEach);
        for (int i = 0; i < count; i++) {
            ChatMessage m = new ChatMessage();
            m.setId(startId + i);
            m.setSessionId(42L);
            m.setUserId(7L);
            m.setRole(i % 2 == 0 ? "user" : "assistant");
            m.setContent(body);
            list.add(m);
        }
        return list;
    }
}
