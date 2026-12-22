package com.yuuev.vo;

import lombok.Builder;
import lombok.Getter;

import java.time.LocalDateTime;
import java.util.List;

@Getter
@Builder
public class ApiProviderVO {
    private final Long id;
    private final String providerName;
    private final String baseUrl;
    private final String apiKeyMasked;
    private final List<DiscoveredModelVO> cachedModels;
    private final String defaultChatModel;
    private final String defaultImageModel;
    private final boolean active;
    private final LocalDateTime updatedAt;
}
