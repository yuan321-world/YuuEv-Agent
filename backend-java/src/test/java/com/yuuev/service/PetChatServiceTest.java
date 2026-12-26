package com.yuuev.service;

import com.yuuev.client.PythonEngineClient;
import com.yuuev.common.BizException;
import com.yuuev.common.ErrorCode;
import com.yuuev.config.AppProperties;
import com.yuuev.dto.PetChatRequest;
import com.yuuev.entity.SysUser;
import com.yuuev.mapper.SysUserMapper;
import com.yuuev.vo.PetChatVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class PetChatServiceTest {

    private SysUserMapper sysUserMapper;
    private UserApiProviderService apiProviderService;
    private FreeDefaultProviderService freeDefaultProviderService;
    private PythonEngineClient pythonEngineClient;
    private StringRedisTemplate redisTemplate;
    private ValueOperations<String, String> valueOps;
    private PetChatService petChatService;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        sysUserMapper = mock(SysUserMapper.class);
        apiProviderService = mock(UserApiProviderService.class);
        pythonEngineClient = mock(PythonEngineClient.class);
        redisTemplate = mock(StringRedisTemplate.class);
        valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);

        AppProperties props = new AppProperties();
        props.getFreeProviders().getZhipu().setApiKey("zhipu-test-key");
        props.getFreeProviders().getZhipu().setModels("glm-4.5-flash,glm-4-flash");
        freeDefaultProviderService = new FreeDefaultProviderService(props);

        petChatService = new PetChatService(
                sysUserMapper,
                apiProviderService,
                freeDefaultProviderService,
                pythonEngineClient,
                redisTemplate
        );
    }

    @SuppressWarnings("unchecked")
    @Test
    void loggedInChatPrefersFastFreeProviderAndInjectsUserProfile() {
        SysUser user = new SysUser();
        user.setId(9L);
        user.setUsername("yuu_dev");
        user.setNickname("阿岸");
        user.setPreferenceText("喜欢简洁直接的中文回复");
        when(sysUserMapper.selectById(9L)).thenReturn(user);
        when(pythonEngineClient.petChat(any())).thenReturn(
                new PythonEngineClient.PythonPetChatResponse("阿岸辛苦啦，今天效率超高！", "happy")
        );

        PetChatRequest.HistoryItem h1 = new PetChatRequest.HistoryItem();
        h1.setRole("user");
        h1.setContent("你好呀");
        PetChatRequest.HistoryItem invalidRole = new PetChatRequest.HistoryItem();
        invalidRole.setRole("system");
        invalidRole.setContent("ignore me");

        PetChatRequest req = new PetChatRequest();
        req.setMessage("夸夸我今天写了好多代码");
        req.setHistory(List.of(h1, invalidRole));
        req.setPersona("roast");

        PetChatVO vo = petChatService.chat(9L, "127.0.0.1", req);

        assertThat(vo.getReply()).contains("阿岸");
        assertThat(vo.getMood()).isEqualTo("happy");
        assertThat(vo.getModelId()).isEqualTo(FreeDefaultProviderService.FAST_ZHIPU_MAP_MODEL);

        ArgumentCaptor<Map<String, Object>> captor = ArgumentCaptor.forClass(Map.class);
        verify(pythonEngineClient).petChat(captor.capture());
        Map<String, Object> sent = captor.getValue();
        assertThat(sent.get("user_nickname")).isEqualTo("阿岸");
        assertThat(sent.get("preference_text")).isEqualTo("喜欢简洁直接的中文回复");
        assertThat(sent.get("persona")).isEqualTo("roast");
        assertThat((List<?>) sent.get("history")).hasSize(1);
        verifyNoInteractions(apiProviderService);
    }

    @Test
    void guestExceedingDailyLimitIsRejectedWithTooManyRequests() {
        when(valueOps.increment(anyString())).thenReturn((long) PetChatService.GUEST_DAILY_LIMIT + 1);
        PetChatRequest req = new PetChatRequest();
        req.setMessage("hello");

        assertThatThrownBy(() -> petChatService.chat(null, "10.0.0.8", req))
                .isInstanceOf(BizException.class)
                .satisfies(ex -> assertThat(((BizException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.TOO_MANY_REQUESTS));
        verifyNoInteractions(pythonEngineClient);
    }

    @Test
    void fallsBackToUserActiveProviderAndSanitizesUnknownMood() {
        FreeDefaultProviderService emptyFree = new FreeDefaultProviderService(new AppProperties());
        PetChatService serviceWithoutFree = new PetChatService(
                sysUserMapper,
                apiProviderService,
                emptyFree,
                pythonEngineClient,
                redisTemplate
        );
        when(apiProviderService.resolveActiveProviderForUser(3L)).thenReturn(
                new UserApiProviderService.DecryptedProviderConfig(
                        11L, "DeepSeek", "https://api.deepseek.com/v1", "sk-user", "deepseek-chat", null
                )
        );
        when(pythonEngineClient.petChat(any())).thenReturn(
                new PythonEngineClient.PythonPetChatResponse("收到啦！", "super_excited_unknown")
        );

        PetChatRequest req = new PetChatRequest();
        req.setMessage("hi");
        req.setPersona("unknown_mode");
        PetChatVO vo = serviceWithoutFree.chat(3L, "127.0.0.1", req);

        assertThat(vo.getModelId()).isEqualTo("deepseek-chat");
        assertThat(vo.getMood()).isEqualTo("idle");
        ArgumentCaptor<Map<String, Object>> captor = ArgumentCaptor.forClass(Map.class);
        verify(pythonEngineClient).petChat(captor.capture());
        assertThat(captor.getValue().get("persona")).isEqualTo("maid");
    }
}
