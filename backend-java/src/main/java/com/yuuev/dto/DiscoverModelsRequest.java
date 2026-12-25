package com.yuuev.dto;

import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class DiscoverModelsRequest {

    private Long providerId;

    @Size(max = 255, message = "Base URL 最长 255 个字符")
    private String baseUrl;

    @Size(max = 512, message = "API Key 最长 512 个字符")
    private String apiKey;

    private Boolean persistCache;
}
