package com.yuuev.vo;

import lombok.Builder;
import lombok.Getter;

import java.util.List;

@Getter
@Builder
public class DefaultFreeProviderVO {
    private final String providerCode;
    private final String providerName;
    private final List<DiscoveredModelVO> models;
}
