package com.yuuev.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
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
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
public class ImageService {

    private static final Set<String> ALLOWED_RATIOS = Set.of("1:1", "16:9", "3:4");
    private static final long SIGNED_URL_TTL_SECONDS = 7200L;

    private final GeneratedImageMapper imageMapper;
    private final UserApiProviderService apiProviderService;
    private final FreeDefaultProviderService freeDefaultProviderService;
    private final ExtensionService extensionService;
    private final PythonEngineClient pythonEngineClient;
    private final AppProperties properties;

    public ImageService(
            GeneratedImageMapper imageMapper,
            UserApiProviderService apiProviderService,
            FreeDefaultProviderService freeDefaultProviderService,
            ExtensionService extensionService,
            PythonEngineClient pythonEngineClient,
            AppProperties properties
    ) {
        this.imageMapper = imageMapper;
        this.apiProviderService = apiProviderService;
        this.freeDefaultProviderService = freeDefaultProviderService;
        this.extensionService = extensionService;
        this.pythonEngineClient = pythonEngineClient;
        this.properties = properties;
    }

    public List<ImageModelOptionVO> listAvailableImageModels(Long userId) {
        List<ImageModelOptionVO> options = new ArrayList<>();

        if (userId != null) {
            List<ApiProviderVO> providers = apiProviderService.listForUser(userId);
            for (ApiProviderVO provider : providers) {
                Set<String> addedForProvider = new HashSet<>();
                String customDefault = provider.getDefaultImageModel();
                if (customDefault != null && !customDefault.isBlank()) {
                    String trimmed = customDefault.trim();
                    addedForProvider.add(trimmed.toLowerCase(Locale.ROOT));
                    options.add(ImageModelOptionVO.builder()
                            .id(trimmed)
                            .providerId(provider.getId())
                            .providerName(provider.getProviderName())
                            .freeProviderCode(null)
                            .free(false)
                            .build());
                }
                if (provider.getCachedModels() != null) {
                    for (DiscoveredModelVO m : provider.getCachedModels()) {
                        if (m.isSupportsImage() && m.getId() != null && !m.getId().isBlank()) {
                            String trimmed = m.getId().trim();
                            if (addedForProvider.add(trimmed.toLowerCase(Locale.ROOT))) {
                                options.add(ImageModelOptionVO.builder()
                                        .id(trimmed)
                                        .providerId(provider.getId())
                                        .providerName(provider.getProviderName())
                                        .freeProviderCode(null)
                                        .free(false)
                                        .build());
                            }
                        }
                    }
                }
            }
        }

        freeDefaultProviderService.resolveFreeImageProvider().ifPresent(free -> options.add(
                ImageModelOptionVO.builder()
                        .id(free.modelId())
                        .providerId(null)
                        .providerName(free.providerName())
                        .freeProviderCode(free.providerCode())
                        .free(true)
                        .build()
        ));

        return options;
    }

    @Transactional
    public GeneratedImageVO generateAndSave(Long userId, GenerateImageRequest req) {
        if (userId == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "请先登录后使用 AI 文生图功能");
        }
        if (!extensionService.isPluginEnabled(userId, "image_gen")) {
            throw new BizException(ErrorCode.BAD_REQUEST, "你已在「插件与 Skill」中心停用「AI 文生图」插件，请先重新启用");
        }
        String prompt = req.getPrompt() != null ? req.getPrompt().trim() : "";
        if (prompt.isEmpty()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "请输入生图提示词");
        }
        String aspectRatio = normalizeAspectRatio(req.getAspectRatio());
        ResolvedImageEndpoint endpoint = resolveImageEndpoint(
                userId,
                req.getProviderId(),
                req.getFreeProviderCode(),
                req.getModelId()
        );

        Map<String, Object> pyPayload = new LinkedHashMap<>();
        pyPayload.put("provider_cfg", Map.of(
                "base_url", endpoint.baseUrl(),
                "api_key", endpoint.apiKey()
        ));
        pyPayload.put("model_id", endpoint.modelId());
        pyPayload.put("prompt", prompt);
        pyPayload.put("aspect_ratio", aspectRatio);

        PythonEngineClient.PythonImageGenerateResponse generated = pythonEngineClient.generateImage(pyPayload);
        byte[] rawBytes = decodeBase64(generated.imageBase64());
        String ext = extensionFromMime(generated.mimeType());

        String relativePath = writeImageToLocalStorage(userId, rawBytes, ext);

        GeneratedImage entity = new GeneratedImage();
        entity.setUserId(userId);
        entity.setSessionId(req.getSessionId());
        entity.setPrompt(prompt);
        entity.setModelId(endpoint.modelId());
        entity.setAspectRatio(aspectRatio);
        entity.setFilePath(relativePath);
        entity.setCreatedAt(LocalDateTime.now());
        imageMapper.insert(entity);

        return toVO(entity);
    }

    public List<GeneratedImageVO> listImages(Long userId, int limit) {
        int safeLimit = Math.max(1, Math.min(100, limit));
        List<GeneratedImage> rows = imageMapper.selectList(
                new LambdaQueryWrapper<GeneratedImage>()
                        .eq(GeneratedImage::getUserId, userId)
                        .orderByDesc(GeneratedImage::getCreatedAt)
                        .orderByDesc(GeneratedImage::getId)
                        .last("LIMIT " + safeLimit)
        );
        return rows.stream().map(this::toVO).toList();
    }

    public List<GeneratedImageVO> findByIdsForUser(Long userId, List<Long> imageIds) {
        if (userId == null || imageIds == null || imageIds.isEmpty()) {
            return List.of();
        }
        List<GeneratedImage> rows = imageMapper.selectList(
                new LambdaQueryWrapper<GeneratedImage>()
                        .eq(GeneratedImage::getUserId, userId)
                        .in(GeneratedImage::getId, imageIds)
        );
        Map<Long, GeneratedImageVO> byId = new HashMap<>();
        for (GeneratedImage row : rows) {
            byId.put(row.getId(), toVO(row));
        }
        List<GeneratedImageVO> ordered = new ArrayList<>();
        for (Long id : imageIds) {
            GeneratedImageVO vo = byId.get(id);
            if (vo != null) {
                ordered.add(vo);
            }
        }
        return ordered;
    }

    public LoadedImageFile loadAuthorizedImageFile(
            Long authenticatedUserId,
            Long imageId,
            Long uidParam,
            Long expParam,
            String sigParam
    ) {
        Long authorizedUid = null;
        if (authenticatedUserId != null) {
            authorizedUid = authenticatedUserId;
        } else if (uidParam != null && expParam != null && sigParam != null && !sigParam.isBlank()) {
            if (Instant.now().getEpochSecond() > expParam) {
                throw new BizException(ErrorCode.FORBIDDEN, "图片访问凭证已过期");
            }
            if (!verifySignature(imageId, uidParam, expParam, sigParam)) {
                throw new BizException(ErrorCode.FORBIDDEN, "图片访问签名无效");
            }
            authorizedUid = uidParam;
        } else {
            throw new BizException(ErrorCode.UNAUTHORIZED, "未登录或缺少图片访问凭据");
        }

        GeneratedImage row = imageMapper.selectById(imageId);
        if (row == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "图片不存在");
        }
        if (!authorizedUid.equals(row.getUserId())) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权访问该图片");
        }

        Path filePath = resolveSafeFilePath(row.getFilePath());
        if (!Files.exists(filePath)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "本地图片文件不存在");
        }

        try {
            byte[] bytes = Files.readAllBytes(filePath);
            String mimeType = detectMimeFromPath(filePath);
            return new LoadedImageFile(bytes, mimeType, filePath.getFileName().toString());
        } catch (IOException ex) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "读取图片文件失败");
        }
    }

    @Transactional
    public void deleteImage(Long userId, Long imageId) {
        GeneratedImage row = imageMapper.selectById(imageId);
        if (row == null) {
            return;
        }
        if (!userId.equals(row.getUserId())) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权删除该图片");
        }
        imageMapper.deleteById(imageId);
        try {
            Path filePath = resolveSafeFilePath(row.getFilePath());
            Files.deleteIfExists(filePath);
        } catch (Exception ex) {
            log.debug("Failed to delete local image file for id {}: {}", imageId, ex.getMessage());
        }
    }

    public GeneratedImageVO toVO(GeneratedImage row) {
        return GeneratedImageVO.builder()
                .id(row.getId())
                .sessionId(row.getSessionId())
                .prompt(row.getPrompt())
                .modelId(row.getModelId())
                .aspectRatio(row.getAspectRatio())
                .url(buildSignedImageUrl(row.getId(), row.getUserId()))
                .createdAt(row.getCreatedAt())
                .build();
    }

    public String buildSignedImageUrl(Long imageId, Long userId) {
        long exp = Instant.now().getEpochSecond() + SIGNED_URL_TTL_SECONDS;
        String sig = signImageAccess(imageId, userId, exp);
        return "/api/images/" + imageId + "/file?uid=" + userId + "&exp=" + exp + "&sig=" + sig;
    }

    boolean verifySignature(Long imageId, Long userId, long exp, String providedSig) {
        String expected = signImageAccess(imageId, userId, exp);
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                providedSig.trim().getBytes(StandardCharsets.UTF_8)
        );
    }

    private String signImageAccess(Long imageId, Long userId, long exp) {
        String secret = properties.getJwt().getSecret();
        if (secret == null || secret.isBlank()) {
            secret = "yuuev-image-fallback-signing-key-32bytes";
        }
        String payload = "img:" + imageId + ":" + userId + ":" + exp;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] raw = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(raw, 0, 16);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to sign image URL", ex);
        }
    }

    private ResolvedImageEndpoint resolveImageEndpoint(
            Long userId,
            Long providerId,
            String freeProviderCode,
            String requestedModelId
    ) {
        if (providerId != null) {
            UserApiProviderService.DecryptedProviderConfig chosen =
                    apiProviderService.resolveProviderByIdForUser(userId, providerId);
            String target = (requestedModelId != null && !requestedModelId.isBlank())
                    ? requestedModelId.trim()
                    : chosen.defaultImageModel();
            if (target == null || target.isBlank()) {
                throw new BizException(ErrorCode.BAD_REQUEST, "请先为该服务商填写或选择生图模型 ID");
            }
            return new ResolvedImageEndpoint(chosen.baseUrl(), chosen.apiKey(), target);
        }

        boolean explicitFree = freeProviderCode != null && !freeProviderCode.isBlank();
        boolean isBuiltInFreeModel = freeDefaultProviderService.isBuiltInFreeImageModel(requestedModelId);

        if (explicitFree || isBuiltInFreeModel) {
            return freeDefaultProviderService.resolveFreeImageProvider()
                    .map(f -> new ResolvedImageEndpoint(f.baseUrl(), f.apiKey(), f.modelId()))
                    .orElseThrow(() -> new BizException(ErrorCode.BAD_REQUEST, "当前未配置内置免费生图服务（智谱 cogview-3-flash）"));
        }

        UserApiProviderService.DecryptedProviderConfig active =
                apiProviderService.resolveActiveProviderForUser(userId);
        if (active != null) {
            String target = (requestedModelId != null && !requestedModelId.isBlank())
                    ? requestedModelId.trim()
                    : active.defaultImageModel();
            if (target != null && !target.isBlank()) {
                return new ResolvedImageEndpoint(active.baseUrl(), active.apiKey(), target);
            }
        }

        // Also check any non-active saved provider that explicitly configured a default image model
        List<ApiProviderVO> allProviders = apiProviderService.listForUser(userId);
        for (ApiProviderVO provider : allProviders) {
            if (provider.getDefaultImageModel() != null && !provider.getDefaultImageModel().isBlank()) {
                UserApiProviderService.DecryptedProviderConfig resolved =
                        apiProviderService.resolveProviderByIdForUser(userId, provider.getId());
                return new ResolvedImageEndpoint(resolved.baseUrl(), resolved.apiKey(), resolved.defaultImageModel());
            }
        }

        return freeDefaultProviderService.resolveFreeImageProvider()
                .map(f -> new ResolvedImageEndpoint(f.baseUrl(), f.apiKey(), f.modelId()))
                .orElseThrow(() -> new BizException(ErrorCode.BAD_REQUEST, "未检测到可用生图模型，请在 API 设置中接入支持文生图的服务商"));
    }

    private String writeImageToLocalStorage(Long userId, byte[] bytes, String ext) {
        String filename = UUID.randomUUID().toString().replace("-", "") + "." + ext;
        Path baseRoot = Paths.get(properties.getStorage().getLocalDir()).toAbsolutePath().normalize();
        Path targetDir = baseRoot.resolve("images").resolve(String.valueOf(userId)).normalize();
        Path targetFile = targetDir.resolve(filename).normalize();
        if (!targetFile.startsWith(baseRoot)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "非法文件路径");
        }
        try {
            Files.createDirectories(targetDir);
            Files.write(targetFile, bytes);
            return "images/" + userId + "/" + filename;
        } catch (IOException ex) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "保存生成图片到本地目录失败");
        }
    }

    private Path resolveSafeFilePath(String relativePath) {
        Path baseRoot = Paths.get(properties.getStorage().getLocalDir()).toAbsolutePath().normalize();
        Path resolved = baseRoot.resolve(relativePath).normalize();
        if (!resolved.startsWith(baseRoot)) {
            throw new BizException(ErrorCode.FORBIDDEN, "非法图片路径");
        }
        return resolved;
    }

    private byte[] decodeBase64(String b64) {
        try {
            return Base64.getDecoder().decode(b64.trim());
        } catch (IllegalArgumentException ex) {
            throw new BizException(ErrorCode.UPSTREAM_ERROR, "上游返回的图片 Base64 解码失败");
        }
    }

    private String normalizeAspectRatio(String ratio) {
        if (ratio == null || ratio.isBlank()) {
            return "1:1";
        }
        String trimmed = ratio.trim();
        return ALLOWED_RATIOS.contains(trimmed) ? trimmed : "1:1";
    }

    private String extensionFromMime(String mime) {
        if (mime == null) return "png";
        String lower = mime.toLowerCase(Locale.ROOT);
        if (lower.contains("jpeg") || lower.contains("jpg")) return "jpg";
        if (lower.contains("webp")) return "webp";
        if (lower.contains("gif")) return "gif";
        return "png";
    }

    private String detectMimeFromPath(Path path) {
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        if (name.endsWith(".jpg") || name.endsWith(".jpeg")) return "image/jpeg";
        if (name.endsWith(".webp")) return "image/webp";
        if (name.endsWith(".gif")) return "image/gif";
        return "image/png";
    }

    private record ResolvedImageEndpoint(String baseUrl, String apiKey, String modelId) {
    }

    public record LoadedImageFile(byte[] bytes, String mimeType, String filename) {
    }
}
