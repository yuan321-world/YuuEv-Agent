package com.yuuev.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yuuev.client.PythonEngineClient;
import com.yuuev.common.BizException;
import com.yuuev.common.ErrorCode;
import com.yuuev.dto.DiscoverModelsRequest;
import com.yuuev.dto.SaveApiProviderRequest;
import com.yuuev.entity.UserApiProvider;
import com.yuuev.mapper.UserApiProviderMapper;
import com.yuuev.security.AesGcmCryptoService;
import com.yuuev.vo.ApiProviderVO;
import com.yuuev.vo.DiscoverModelsVO;
import com.yuuev.vo.DiscoveredModelVO;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class UserApiProviderService {

    private static final TypeReference<List<DiscoveredModelVO>> MODEL_LIST_TYPE = new TypeReference<>() {};

    private final UserApiProviderMapper providerMapper;
    private final AesGcmCryptoService cryptoService;
    private final PythonEngineClient pythonEngineClient;
    private final ObjectMapper objectMapper;

    public UserApiProviderService(
            UserApiProviderMapper providerMapper,
            AesGcmCryptoService cryptoService,
            PythonEngineClient pythonEngineClient,
            ObjectMapper objectMapper
    ) {
        this.providerMapper = providerMapper;
        this.cryptoService = cryptoService;
        this.pythonEngineClient = pythonEngineClient;
        this.objectMapper = objectMapper;
    }

    public List<ApiProviderVO> listForUser(Long userId) {
        List<UserApiProvider> rows = providerMapper.selectList(
                new LambdaQueryWrapper<UserApiProvider>()
                        .eq(UserApiProvider::getUserId, userId)
                        .orderByDesc(UserApiProvider::getIsActive)
                        .orderByDesc(UserApiProvider::getUpdatedAt)
        );
        return rows.stream().map(this::toMaskedVO).toList();
    }

    @Transactional
    public ApiProviderVO saveProvider(Long userId, SaveApiProviderRequest req) {
        String normalizedBaseUrl = normalizeBaseUrl(req.getBaseUrl());
        UserApiProvider entity;

        if (req.getId() != null) {
            entity = requireOwnedProvider(userId, req.getId());
            entity.setProviderName(req.getProviderName().trim());
            entity.setBaseUrl(normalizedBaseUrl);
            if (req.getApiKey() != null && !req.getApiKey().isBlank()) {
                entity.setApiKeyEncrypted(cryptoService.encrypt(req.getApiKey().trim()));
            }
            if (req.getCachedModels() != null) {
                entity.setCachedModelsJson(writeModelsJson(req.getCachedModels()));
            }
            if (req.getDefaultChatModel() != null) {
                entity.setDefaultChatModel(blankToNull(req.getDefaultChatModel()));
            }
            if (req.getDefaultImageModel() != null) {
                entity.setDefaultImageModel(blankToNull(req.getDefaultImageModel()));
            }
            if (req.isActive()) {
                deactivateAllForUser(userId);
                entity.setIsActive(1);
            }
            providerMapper.updateById(entity);
        } else {
            if (req.getApiKey() == null || req.getApiKey().isBlank()) {
                throw new BizException(ErrorCode.BAD_REQUEST, "新增 API 配置时必须提供 API Key");
            }
            boolean hasAny = providerMapper.selectCount(
                    new LambdaQueryWrapper<UserApiProvider>().eq(UserApiProvider::getUserId, userId)
            ) > 0;
            boolean shouldActivate = req.isActive() || !hasAny;
            if (shouldActivate) {
                deactivateAllForUser(userId);
            }

            entity = new UserApiProvider();
            entity.setUserId(userId);
            entity.setProviderName(req.getProviderName().trim());
            entity.setBaseUrl(normalizedBaseUrl);
            entity.setApiKeyEncrypted(cryptoService.encrypt(req.getApiKey().trim()));
            entity.setCachedModelsJson(writeModelsJson(req.getCachedModels()));
            entity.setDefaultChatModel(blankToNull(req.getDefaultChatModel()));
            entity.setDefaultImageModel(blankToNull(req.getDefaultImageModel()));
            entity.setIsActive(shouldActivate ? 1 : 0);
            providerMapper.insert(entity);
        }

        return toMaskedVO(providerMapper.selectById(entity.getId()));
    }

    @Transactional
    public ApiProviderVO activateProvider(Long userId, Long providerId) {
        UserApiProvider target = requireOwnedProvider(userId, providerId);
        deactivateAllForUser(userId);
        target.setIsActive(1);
        providerMapper.updateById(target);
        return toMaskedVO(target);
    }

    @Transactional
    public void deleteProvider(Long userId, Long providerId) {
        UserApiProvider target = requireOwnedProvider(userId, providerId);
        boolean wasActive = Integer.valueOf(1).equals(target.getIsActive());
        providerMapper.deleteById(target.getId());

        if (wasActive) {
            UserApiProvider fallback = providerMapper.selectOne(
                    new LambdaQueryWrapper<UserApiProvider>()
                            .eq(UserApiProvider::getUserId, userId)
                            .orderByDesc(UserApiProvider::getUpdatedAt)
                            .last("LIMIT 1")
            );
            if (fallback != null) {
                fallback.setIsActive(1);
                providerMapper.updateById(fallback);
            }
        }
    }

    @Transactional
    public DiscoverModelsVO discoverModels(Long currentUserId, DiscoverModelsRequest req) {
        String targetBaseUrl;
        String plaintextApiKey;
        UserApiProvider savedTarget = null;

        if (req.getProviderId() != null) {
            if (currentUserId == null) {
                throw new BizException(ErrorCode.UNAUTHORIZED, "查询已保存 API 配置需要先登录");
            }
            savedTarget = requireOwnedProvider(currentUserId, req.getProviderId());
            targetBaseUrl = (req.getBaseUrl() != null && !req.getBaseUrl().isBlank())
                    ? normalizeBaseUrl(req.getBaseUrl())
                    : savedTarget.getBaseUrl();
            plaintextApiKey = (req.getApiKey() != null && !req.getApiKey().isBlank())
                    ? req.getApiKey().trim()
                    : cryptoService.decrypt(savedTarget.getApiKeyEncrypted());
        } else {
            if (req.getBaseUrl() == null || req.getBaseUrl().isBlank()
                    || req.getApiKey() == null || req.getApiKey().isBlank()) {
                throw new BizException(ErrorCode.BAD_REQUEST, "请填写 Base URL 和 API Key");
            }
            targetBaseUrl = normalizeBaseUrl(req.getBaseUrl());
            plaintextApiKey = req.getApiKey().trim();
        }

        DiscoverModelsVO discovered = pythonEngineClient.discoverModels(targetBaseUrl, plaintextApiKey);

        // Persist refreshed model cache only for logged-in saved providers when caller requests auto-persist
        if (savedTarget != null && !Boolean.FALSE.equals(req.getPersistCache())) {
            savedTarget.setCachedModelsJson(writeModelsJson(discovered.getModels()));
            if (savedTarget.getDefaultChatModel() == null && discovered.getSuggestedChatModel() != null) {
                savedTarget.setDefaultChatModel(discovered.getSuggestedChatModel());
            }
            if (savedTarget.getDefaultImageModel() == null && discovered.getSuggestedImageModel() != null) {
                savedTarget.setDefaultImageModel(discovered.getSuggestedImageModel());
            }
            providerMapper.updateById(savedTarget);
        }

        return discovered;
    }

    public DecryptedProviderConfig resolveActiveProviderForUser(Long userId) {
        UserApiProvider active = providerMapper.selectOne(
                new LambdaQueryWrapper<UserApiProvider>()
                        .eq(UserApiProvider::getUserId, userId)
                        .eq(UserApiProvider::getIsActive, 1)
                        .last("LIMIT 1")
        );
        if (active == null) {
            return null;
        }
        return toDecryptedConfig(active);
    }

    public DecryptedProviderConfig resolveProviderByIdForUser(Long userId, Long providerId) {
        UserApiProvider provider = requireOwnedProvider(userId, providerId);
        return toDecryptedConfig(provider);
    }

    private DecryptedProviderConfig toDecryptedConfig(UserApiProvider entity) {
        return new DecryptedProviderConfig(
                entity.getId(),
                entity.getProviderName(),
                entity.getBaseUrl(),
                cryptoService.decrypt(entity.getApiKeyEncrypted()),
                entity.getDefaultChatModel(),
                entity.getDefaultImageModel()
        );
    }

    private void deactivateAllForUser(Long userId) {
        providerMapper.update(
                null,
                new LambdaUpdateWrapper<UserApiProvider>()
                        .eq(UserApiProvider::getUserId, userId)
                        .set(UserApiProvider::getIsActive, 0)
        );
    }

    private UserApiProvider requireOwnedProvider(Long userId, Long providerId) {
        UserApiProvider provider = providerMapper.selectById(providerId);
        if (provider == null || !userId.equals(provider.getUserId())) {
            throw new BizException(ErrorCode.FORBIDDEN, "未找到对应的 API 服务商配置或无权访问");
        }
        return provider;
    }

    private ApiProviderVO toMaskedVO(UserApiProvider entity) {
        String masked = "";
        if (entity.getApiKeyEncrypted() != null && !entity.getApiKeyEncrypted().isBlank()) {
            masked = cryptoService.maskApiKey(cryptoService.decrypt(entity.getApiKeyEncrypted()));
        }
        return ApiProviderVO.builder()
                .id(entity.getId())
                .providerName(entity.getProviderName())
                .baseUrl(entity.getBaseUrl())
                .apiKeyMasked(masked)
                .cachedModels(readModelsJson(entity.getCachedModelsJson()))
                .defaultChatModel(entity.getDefaultChatModel())
                .defaultImageModel(entity.getDefaultImageModel())
                .active(Integer.valueOf(1).equals(entity.getIsActive()))
                .updatedAt(entity.getUpdatedAt())
                .build();
    }

    private String normalizeBaseUrl(String rawUrl) {
        String trimmed = rawUrl.trim().replaceAll("/+$", "");
        if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) {
            throw new BizException(ErrorCode.BAD_REQUEST, "Base URL 必须以 http:// 或 https:// 开头");
        }
        return trimmed;
    }

    private String blankToNull(String value) {
        return (value == null || value.isBlank()) ? null : value.trim();
    }

    private String writeModelsJson(List<DiscoveredModelVO> models) {
        if (models == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(models);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize cached models", ex);
        }
    }

    private List<DiscoveredModelVO> readModelsJson(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, MODEL_LIST_TYPE);
        } catch (JsonProcessingException ex) {
            return List.of();
        }
    }

    public record DecryptedProviderConfig(
            Long providerId,
            String providerName,
            String baseUrl,
            String apiKey,
            String defaultChatModel,
            String defaultImageModel
    ) {
    }
}
