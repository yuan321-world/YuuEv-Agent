package com.yuuev.vo;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ImageModelOptionVO {
    private String id;
    private Long providerId;
    private String providerName;
    private String freeProviderCode;

    @JsonProperty("isFree")
    private boolean free;
}
