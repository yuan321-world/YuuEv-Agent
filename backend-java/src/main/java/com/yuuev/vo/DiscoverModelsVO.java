package com.yuuev.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DiscoverModelsVO {
    private String providerHint;
    private List<DiscoveredModelVO> models;
    private String suggestedChatModel;
    private String suggestedImageModel;
}
