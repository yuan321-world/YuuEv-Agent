package com.yuuev.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class GenerateImageRequest {

    @NotBlank(message = "生图提示词不能为空")
    @Size(max = 2000, message = "提示词最长 2000 个字符")
    private String prompt;

    private Long providerId;

    @Size(max = 128)
    private String modelId;

    @Size(max = 32)
    private String freeProviderCode;

    @Size(max = 16)
    private String aspectRatio = "1:1";

    private Long sessionId;
}
