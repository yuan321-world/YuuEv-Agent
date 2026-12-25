package com.yuuev.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yuuev.client.PythonEngineClient;
import com.yuuev.common.BizException;
import com.yuuev.common.ErrorCode;
import com.yuuev.config.AppProperties;
import com.yuuev.dto.ChatStreamRequest;
import com.yuuev.dto.GenerateImageRequest;
import com.yuuev.entity.ChatSession;
import com.yuuev.mapper.ChatMessageMapper;
import com.yuuev.mapper.ChatSessionMapper;
import com.yuuev.mapper.SysUserMapper;
import com.yuuev.vo.GeneratedImageVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import reactor.core.publisher.Flux;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ChatStreamServiceTest {

    private ChatSessionMapper sessionMapper;
    private ChatMessageMapper messageMapper;
    private SysUserMapper sysUserMapper;
    private UserApiProviderService apiProviderService;
    private FreeDefaultProviderService freeDefaultProviderService;
    private ImageService imageService;
    private ExtensionService extensionService;
    private UserMemoryService userMemoryService;
    private ContextCompressionService contextCompressionService;
    private PythonEngineClient pythonEngineClient;
    private StringRedisTemplate redisTemplate;
    private ValueOperations<String, String> valueOps;
    private ChatSessionService chatSessionService;
    private ChatStreamService chatStreamService;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        sessionMapper = mock(ChatSessionMapper.class);
        messageMapper = mock(ChatMessageMapper.class);
        sysUserMapper = mock(SysUserMapper.class);
        apiProviderService = mock(UserApiProviderService.class);
        imageService = mock(ImageService.class);
        extensionService = mock(ExtensionService.class);
        when(extensionService.isPluginEnabled(any(), anyString())).thenReturn(true);
        when(extensionService.resolveActiveChatExtensions(any(), any())).thenReturn(
                new ExtensionService.ActiveChatExtensions(
                        java.util.List.of("amap_poi", "amap_route", "web_search", "image_gen", "vision_read", "memory_recall", "memory_auto_save"),
                        java.util.List.of(),
                        java.util.List.of()
                )
        );
        userMemoryService = mock(UserMemoryService.class);
        when(userMemoryService.listEnabledMemories(any())).thenReturn(java.util.List.of());
        when(userMemoryService.searchHistorySnippets(any(), any(), anyString())).thenReturn(java.util.List.of());
        contextCompressionService = mock(ContextCompressionService.class);
        when(contextCompressionService.listUncompressedMessages(any(), any())).thenReturn(java.util.List.of());
        when(contextCompressionService.needsCompression(any())).thenReturn(false);
        pythonEngineClient = mock(PythonEngineClient.class);
        redisTemplate = mock(StringRedisTemplate.class);
        valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);

        AppProperties props = new AppProperties();
        props.getGuest().setDailyLimit(5);
        props.getFreeProviders().getZhipu().setApiKey("zhipu-primary-test-key");
        props.getFreeProviders().getZhipu().setModels("glm-4.5-flash,glm-4-flash");
        props.getFreeProviders().getSiliconflow().setApiKey("");
        props.getFreeProviders().getSiliconflow().setModels("");

        ObjectMapper objectMapper = new ObjectMapper();
        freeDefaultProviderService = new FreeDefaultProviderService(props);
        chatSessionService = new ChatSessionService(sessionMapper, messageMapper, imageService, extensionService, redisTemplate, props, objectMapper);
        chatStreamService = new ChatStreamService(
                chatSessionService,
                sessionMapper,
                messageMapper,
                sysUserMapper,
                apiProviderService,
                freeDefaultProviderService,
                imageService,
                extensionService,
                userMemoryService,
                contextCompressionService,
                pythonEngineClient,
                redisTemplate,
                props,
                objectMapper
        );
    }

    @Test
    void guestQuotaRejectsSixthTurnWith42901() {
        when(valueOps.increment(anyString())).thenReturn(6L);

        assertThatThrownBy(() -> chatStreamService.consumeGuestQuota("127.0.0.1"))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.TOO_MANY_REQUESTS);
    }

    @SuppressWarnings("unchecked")
    @Test
    void guestStreamForcesPrimaryDefaultModelAndNeverWritesToMySql() {
        when(valueOps.increment(anyString())).thenReturn(1L);
        when(pythonEngineClient.streamChat(any())).thenReturn(Flux.just(
                ServerSentEvent.<String>builder().event("token").data("{\"delta\":\"Hi\"}").build(),
                ServerSentEvent.<String>builder().event("done").data("{\"usage\":{\"promptTokens\":5,\"completionTokens\":2},\"stopped\":false}").build()
        ));

        // Even if an unauthenticated client attempts to switch to zhipu or inject a custom key, backend locks primary default
        ChatStreamRequest req = new ChatStreamRequest();
        req.setContent("你好");
        req.setFreeProviderCode("zhipu");
        req.setModelId("glm-4-flash");
        ChatStreamRequest.GuestProviderInput customAttempt = new ChatStreamRequest.GuestProviderInput();
        customAttempt.setBaseUrl("https://evil.example/v1");
        customAttempt.setApiKey("sk-unauthorized-guest-attempt");
        req.setGuestProvider(customAttempt);

        SseEmitter emitter = chatStreamService.startStream(null, "127.0.0.1", req);
        assertThat(emitter).isNotNull();

        ArgumentCaptor<Map<String, Object>> payloadCaptor = ArgumentCaptor.forClass(Map.class);
        verify(pythonEngineClient).streamChat(payloadCaptor.capture());
        assertThat(payloadCaptor.getValue().get("model_id")).isEqualTo("glm-4.5-flash");
        Map<String, Object> cfg = (Map<String, Object>) payloadCaptor.getValue().get("provider_cfg");
        assertThat(cfg.get("base_url")).isEqualTo("https://open.bigmodel.cn/api/paas/v4");
        assertThat(cfg.get("api_key")).isEqualTo("zhipu-primary-test-key");

        verifyNoInteractions(sessionMapper, messageMapper);
        verifyNoInteractions(userMemoryService, contextCompressionService);
    }

    @SuppressWarnings("unchecked")
    @Test
    void temporaryChatNeverReadsOrWritesMemoryOrCompression() {
        when(pythonEngineClient.streamChat(any())).thenReturn(Flux.just(
                ServerSentEvent.<String>builder().event("token").data("{\"delta\":\"Secret reply\"}").build(),
                ServerSentEvent.<String>builder().event("done").data("{\"usage\":{\"promptTokens\":5,\"completionTokens\":3},\"stopped\":false}").build()
        ));

        ChatStreamRequest req = new ChatStreamRequest();
        req.setContent("这是无痕临时对话，记得不要存进记忆库");
        req.setTemporary(true);

        SseEmitter emitter = chatStreamService.startStream(7L, "127.0.0.1", req);
        assertThat(emitter).isNotNull();

        ArgumentCaptor<Map<String, Object>> payloadCaptor = ArgumentCaptor.forClass(Map.class);
        verify(pythonEngineClient).streamChat(payloadCaptor.capture());
        assertThat(payloadCaptor.getValue()).doesNotContainKey("long_term_memories");
        assertThat(payloadCaptor.getValue()).doesNotContainKey("history_recalls");
        assertThat(payloadCaptor.getValue()).doesNotContainKey("context_summary");
        verifyNoInteractions(userMemoryService, contextCompressionService);
    }

    @Test
    void sessionOwnershipRejectsOtherUser() {
        ChatSession session = new ChatSession();
        session.setId(88L);
        session.setUserId(1L);
        when(sessionMapper.selectById(88L)).thenReturn(session);

        assertThatThrownBy(() -> chatSessionService.requireOwnedSession(2L, 88L))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);
    }

    @Test
    void disabledWebSearchPluginRejectsWebSearchRequest() {
        when(extensionService.isPluginEnabled(7L, "web_search")).thenReturn(false);

        ChatStreamRequest req = new ChatStreamRequest();
        req.setContent("今日热点新闻");
        req.setEnableWebSearch(true);

        assertThatThrownBy(() -> chatStreamService.startStream(7L, "127.0.0.1", req))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.BAD_REQUEST);
    }

    @Test
    void browserUseRequiresAuthAndEnabledPlugin() {
        ChatStreamRequest guestReq = new ChatStreamRequest();
        guestReq.setContent("用浏览器搜一下 Vue 3 文档");
        guestReq.setEnableBrowserUse(true);

        assertThatThrownBy(() -> chatStreamService.startStream(null, "127.0.0.1", guestReq))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.UNAUTHORIZED);

        when(extensionService.isPluginEnabled(7L, "browser_use")).thenReturn(false);
        assertThatThrownBy(() -> chatStreamService.startStream(7L, "127.0.0.1", guestReq))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.BAD_REQUEST);
    }

    @Test
    void chatImageGenerationForwardsFreeProviderCodeToImageService() {
        when(imageService.generateAndSave(eq(7L), any(GenerateImageRequest.class))).thenReturn(
                GeneratedImageVO.builder()
                        .id(99L)
                        .modelId(FreeDefaultProviderService.FREE_ZHIPU_IMAGE_MODEL)
                        .aspectRatio("16:9")
                        .url("/api/images/99/file?sig=ok")
                        .prompt("画一只橘猫")
                        .build()
        );

        ChatStreamRequest req = new ChatStreamRequest();
        req.setContent("画一只橘猫");
        req.setEnableImageGen(true);
        req.setTemporary(true);
        req.setImageAspectRatio("16:9");
        req.setFreeProviderCode("zhipu");

        SseEmitter emitter = chatStreamService.startStream(7L, "127.0.0.1", req);
        assertThat(emitter).isNotNull();

        ArgumentCaptor<GenerateImageRequest> imgReqCaptor = ArgumentCaptor.forClass(GenerateImageRequest.class);
        verify(imageService, timeout(2000)).generateAndSave(eq(7L), imgReqCaptor.capture());
        assertThat(imgReqCaptor.getValue().getFreeProviderCode()).isEqualTo("zhipu");
        assertThat(imgReqCaptor.getValue().getAspectRatio()).isEqualTo("16:9");
    }
}
