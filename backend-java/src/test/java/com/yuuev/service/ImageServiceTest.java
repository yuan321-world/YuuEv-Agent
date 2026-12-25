package com.yuuev.service;

import com.yuuev.client.PythonEngineClient;
import com.yuuev.common.BizException;
import com.yuuev.common.ErrorCode;
import com.yuuev.config.AppProperties;
import com.yuuev.dto.GenerateImageRequest;
import com.yuuev.entity.GeneratedImage;
import com.yuuev.mapper.GeneratedImageMapper;
import com.yuuev.vo.ApiProviderVO;
import com.yuuev.vo.DiscoveredModelVO;
import com.yuuev.vo.GeneratedImageVO;
import com.yuuev.vo.ImageModelOptionVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ImageServiceTest {

    private static final byte[] PNG_BYTES = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3};

    @TempDir
    Path tempDir;

    private GeneratedImageMapper imageMapper;
    private UserApiProviderService apiProviderService;
    private FreeDefaultProviderService freeDefaultProviderService;
    private ExtensionService extensionService;
    private PythonEngineClient pythonEngineClient;
    private ImageService imageService;

    @BeforeEach
    void setUp() {
        imageMapper = mock(GeneratedImageMapper.class);
        apiProviderService = mock(UserApiProviderService.class);
        extensionService = mock(ExtensionService.class);
        when(extensionService.isPluginEnabled(any(), any())).thenReturn(true);
        pythonEngineClient = mock(PythonEngineClient.class);

        AppProperties props = new AppProperties();
        props.getJwt().setSecret("test-jwt-secret-key-must-be-at-least-32-bytes");
        props.getStorage().setLocalDir(tempDir.toString());
        props.getFreeProviders().getZhipu().setApiKey("zhipu-test-key-real");
        props.getFreeProviders().getZhipu().setModels("glm-4.5-flash,glm-4-flash");

        freeDefaultProviderService = new FreeDefaultProviderService(props);
        imageService = new ImageService(
                imageMapper,
                apiProviderService,
                freeDefaultProviderService,
                extensionService,
                pythonEngineClient,
                props
        );
    }

    @Test
    void listsOnlySingleFreeZhipuModelAndAllUserCustomImageProviders() {
        ApiProviderVO chatOnlyActive = ApiProviderVO.builder()
                .id(11L)
                .providerName("DeepSeek")
                .baseUrl("https://api.deepseek.com/v1")
                .active(true)
                .cachedModels(List.of(DiscoveredModelVO.builder().id("deepseek-chat").supportsImage(false).build()))
                .build();
        ApiProviderVO imageSecondary = ApiProviderVO.builder()
                .id(12L)
                .providerName("魔搭 ModelScope")
                .baseUrl("https://api-inference.modelscope.cn/v1")
                .active(false)
                .defaultImageModel("Qwen/Qwen-Image")
                .cachedModels(List.of(
                        DiscoveredModelVO.builder().id("black-forest-labs/FLUX.1-schnell").supportsImage(true).build()
                ))
                .build();

        when(apiProviderService.listForUser(1L)).thenReturn(List.of(chatOnlyActive, imageSecondary));
        List<ImageModelOptionVO> models = imageService.listAvailableImageModels(1L);

        assertThat(models).hasSize(3);
        assertThat(models.get(0).getId()).isEqualTo("Qwen/Qwen-Image");
        assertThat(models.get(0).getProviderId()).isEqualTo(12L);
        assertThat(models.get(0).isFree()).isFalse();
        assertThat(models.get(1).getId()).isEqualTo("black-forest-labs/FLUX.1-schnell");
        assertThat(models.get(1).getProviderId()).isEqualTo(12L);
        assertThat(models.get(2).getId()).isEqualTo("cogview-3-flash");
        assertThat(models.get(2).getFreeProviderCode()).isEqualTo("zhipu");
        assertThat(models.get(2).isFree()).isTrue();
    }

    @Test
    @SuppressWarnings("unchecked")
    void routesExplicitUserProviderIdWithDecryptedApiKey() {
        when(apiProviderService.resolveProviderByIdForUser(10L, 12L)).thenReturn(
                new UserApiProviderService.DecryptedProviderConfig(
                        12L,
                        "魔搭 ModelScope",
                        "https://api-inference.modelscope.cn/v1",
                        "ms-user-secret-key",
                        null,
                        "Qwen/Qwen-Image"
                )
        );
        when(pythonEngineClient.generateImage(any())).thenReturn(
                new PythonEngineClient.PythonImageGenerateResponse(
                        Base64.getEncoder().encodeToString(PNG_BYTES),
                        "image/png",
                        "",
                        "1280x720",
                        1500
                )
        );
        when(imageMapper.insert(any(GeneratedImage.class))).thenAnswer(inv -> {
            GeneratedImage row = inv.getArgument(0, GeneratedImage.class);
            row.setId(88L);
            return 1;
        });

        GenerateImageRequest req = new GenerateImageRequest();
        req.setPrompt("极简水墨雪山");
        req.setAspectRatio("16:9");
        req.setProviderId(12L);
        req.setModelId("Qwen/Qwen-Image");

        GeneratedImageVO vo = imageService.generateAndSave(10L, req);
        assertThat(vo.getId()).isEqualTo(88L);
        assertThat(vo.getModelId()).isEqualTo("Qwen/Qwen-Image");

        ArgumentCaptor<Map<String, Object>> captor = ArgumentCaptor.forClass(Map.class);
        verify(pythonEngineClient).generateImage(captor.capture());
        Map<String, Object> providerCfg = (Map<String, Object>) captor.getValue().get("provider_cfg");
        assertThat(providerCfg.get("base_url")).isEqualTo("https://api-inference.modelscope.cn/v1");
        assertThat(providerCfg.get("api_key")).isEqualTo("ms-user-secret-key");
    }

    @Test
    void generatesSavesFileAndVerifiesSignedUrlAndOwnershipIsolation() throws Exception {
        when(pythonEngineClient.generateImage(any())).thenReturn(
                new PythonEngineClient.PythonImageGenerateResponse(
                        Base64.getEncoder().encodeToString(PNG_BYTES),
                        "image/png",
                        "",
                        "1344x768",
                        1200
                )
        );
        GeneratedImage[] captured = new GeneratedImage[1];
        when(imageMapper.insert(any(GeneratedImage.class))).thenAnswer(inv -> {
            GeneratedImage row = inv.getArgument(0, GeneratedImage.class);
            row.setId(77L);
            captured[0] = row;
            return 1;
        });

        GenerateImageRequest req = new GenerateImageRequest();
        req.setPrompt("极简水墨风格南京明城墙");
        req.setAspectRatio("16:9");
        req.setFreeProviderCode("zhipu");

        GeneratedImageVO vo = imageService.generateAndSave(10L, req);
        assertThat(vo.getId()).isEqualTo(77L);
        assertThat(vo.getModelId()).isEqualTo("cogview-3-flash");
        assertThat(vo.getAspectRatio()).isEqualTo("16:9");
        assertThat(vo.getUrl()).startsWith("/api/images/77/file?uid=10&exp=");
        assertThat(Files.exists(tempDir.resolve(captured[0].getFilePath()))).isTrue();

        when(imageMapper.selectById(77L)).thenReturn(captured[0]);

        // Signed URL access succeeds
        String sig = vo.getUrl().substring(vo.getUrl().indexOf("&sig=") + 5);
        long exp = Long.parseLong(vo.getUrl().substring(vo.getUrl().indexOf("&exp=") + 5, vo.getUrl().indexOf("&sig=")));
        ImageService.LoadedImageFile loaded = imageService.loadAuthorizedImageFile(null, 77L, 10L, exp, sig);
        assertThat(loaded.bytes()).isEqualTo(PNG_BYTES);
        assertThat(loaded.mimeType()).isEqualTo("image/png");

        // Tampered signature rejected with 403
        assertThatThrownBy(() -> imageService.loadAuthorizedImageFile(null, 77L, 10L, exp, "badsignature"))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);

        // Unauthenticated unsigned access rejected with 401
        assertThatThrownBy(() -> imageService.loadAuthorizedImageFile(null, 77L, null, null, null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.UNAUTHORIZED);

        // Other user cannot delete
        assertThatThrownBy(() -> imageService.deleteImage(99L, 77L))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);

        // Owner delete removes DB row and local file
        imageService.deleteImage(10L, 77L);
        verify(imageMapper).deleteById(77L);
        assertThat(Files.exists(tempDir.resolve(captured[0].getFilePath()))).isFalse();
    }

    @Test
    void rejectsImageGenerationWhenImageGenPluginIsDisabled() {
        when(extensionService.isPluginEnabled(10L, "image_gen")).thenReturn(false);

        GenerateImageRequest req = new GenerateImageRequest();
        req.setPrompt("水墨画");
        req.setAspectRatio("1:1");

        assertThatThrownBy(() -> imageService.generateAndSave(10L, req))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.BAD_REQUEST);
    }
}
