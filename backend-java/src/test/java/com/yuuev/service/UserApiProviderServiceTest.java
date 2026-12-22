package com.yuuev.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yuuev.client.PythonEngineClient;
import com.yuuev.common.BizException;
import com.yuuev.common.ErrorCode;
import com.yuuev.config.AppProperties;
import com.yuuev.dto.DiscoverModelsRequest;
import com.yuuev.dto.SaveApiProviderRequest;
import com.yuuev.entity.UserApiProvider;
import com.yuuev.mapper.UserApiProviderMapper;
import com.yuuev.security.AesGcmCryptoService;
import com.yuuev.vo.ApiProviderVO;
import com.yuuev.vo.DiscoverModelsVO;
import com.yuuev.vo.DiscoveredModelVO;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class UserApiProviderServiceTest {

    private UserApiProviderMapper providerMapper;
    private AesGcmCryptoService cryptoService;
    private PythonEngineClient pythonEngineClient;
    private UserApiProviderService service;

    @BeforeAll
    static void initMybatisPlusTableInfo() {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""),
                UserApiProvider.class
        );
    }

    @BeforeEach
    void setUp() {
        providerMapper = mock(UserApiProviderMapper.class);
        byte[] keyBytes = new byte[32];
        new SecureRandom().nextBytes(keyBytes);
        AppProperties props = new AppProperties();
        props.getCrypto().setAesGcmKeyBase64(Base64.getEncoder().encodeToString(keyBytes));
        cryptoService = new AesGcmCryptoService(props);
        pythonEngineClient = mock(PythonEngineClient.class);

        service = new UserApiProviderService(
                providerMapper,
                cryptoService,
                pythonEngineClient,
                new ObjectMapper()
        );
    }

    @Test
    void saveNewProviderEncryptsApiKeyAndReturnsMask() {
        String rawKey = "sk-deepseek-9876543210wxyz";
        when(providerMapper.selectCount(any())).thenReturn(0L);
        ArgumentCaptor<UserApiProvider> captor = ArgumentCaptor.forClass(UserApiProvider.class);
        when(providerMapper.insert(captor.capture())).thenAnswer(inv -> {
            captor.getValue().setId(42L);
            return 1;
        });
        when(providerMapper.selectById(42L)).thenAnswer(inv -> captor.getValue());

        SaveApiProviderRequest req = new SaveApiProviderRequest();
        req.setProviderName("DeepSeek");
        req.setBaseUrl("https://api.deepseek.com/v1/");
        req.setApiKey(rawKey);
        req.setDefaultChatModel("deepseek-reasoner");

        ApiProviderVO result = service.saveProvider(7L, req);

        UserApiProvider stored = captor.getValue();
        assertThat(stored.getBaseUrl()).isEqualTo("https://api.deepseek.com/v1");
        assertThat(stored.getApiKeyEncrypted()).doesNotContain(rawKey);
        assertThat(cryptoService.decrypt(stored.getApiKeyEncrypted())).isEqualTo(rawKey);
        assertThat(stored.getIsActive()).isEqualTo(1);
        assertThat(result.getApiKeyMasked()).isEqualTo("sk-d****wxyz");
        assertThat(result.isActive()).isTrue();
    }

    @Test
    void crossUserActivationThrowsForbidden() {
        UserApiProvider otherOwnersRow = new UserApiProvider();
        otherOwnersRow.setId(9L);
        otherOwnersRow.setUserId(100L);
        when(providerMapper.selectById(9L)).thenReturn(otherOwnersRow);

        assertThatThrownBy(() -> service.activateProvider(200L, 9L))
                .isInstanceOf(BizException.class)
                .extracting(ex -> ((BizException) ex).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);

        verify(providerMapper, never()).updateById(any(UserApiProvider.class));
    }

    @Test
    void guestDiscoverModelsNeverWritesToDatabase() {
        DiscoverModelsVO mockResp = DiscoverModelsVO.builder()
                .providerHint("deepseek")
                .models(List.of(DiscoveredModelVO.builder()
                        .id("deepseek-reasoner")
                        .caps(List.of("推理", "对话"))
                        .supportsReasoning(true)
                        .build()))
                .suggestedChatModel("deepseek-reasoner")
                .build();
        when(pythonEngineClient.discoverModels("https://api.deepseek.com/v1", "sk-guest-temp-1234"))
                .thenReturn(mockResp);

        DiscoverModelsRequest req = new DiscoverModelsRequest();
        req.setBaseUrl("https://api.deepseek.com/v1/");
        req.setApiKey("sk-guest-temp-1234");

        DiscoverModelsVO vo = service.discoverModels(null, req);

        assertThat(vo.getModels()).hasSize(1);
        assertThat(vo.getSuggestedChatModel()).isEqualTo("deepseek-reasoner");
        verifyNoInteractions(providerMapper);
    }

    @Test
    void savedProviderDiscoverDecryptsAndCachesModels() {
        String rawKey = "sk-saved-key-abcdef123456";
        UserApiProvider saved = new UserApiProvider();
        saved.setId(5L);
        saved.setUserId(7L);
        saved.setBaseUrl("https://api.openai.com/v1");
        saved.setApiKeyEncrypted(cryptoService.encrypt(rawKey));
        when(providerMapper.selectById(5L)).thenReturn(saved);

        DiscoverModelsVO mockResp = DiscoverModelsVO.builder()
                .providerHint("openai")
                .models(List.of(DiscoveredModelVO.builder()
                        .id("gpt-4o")
                        .caps(List.of("视觉", "对话"))
                        .supportsVision(true)
                        .build()))
                .suggestedChatModel("gpt-4o")
                .build();
        when(pythonEngineClient.discoverModels("https://api.openai.com/v1", rawKey))
                .thenReturn(mockResp);

        DiscoverModelsRequest req = new DiscoverModelsRequest();
        req.setProviderId(5L);

        DiscoverModelsVO vo = service.discoverModels(7L, req);

        assertThat(vo.getSuggestedChatModel()).isEqualTo("gpt-4o");
        assertThat(saved.getDefaultChatModel()).isEqualTo("gpt-4o");
        assertThat(saved.getCachedModelsJson()).contains("gpt-4o");
        verify(providerMapper).updateById(saved);
    }
}
