package com.yuuev.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class CaptchaVerifyRequest {

    @NotBlank(message = "滑块挑战 ID 不能为空")
    private String captchaId;

    @NotNull(message = "滑块偏移比例不能为空")
    private Double offsetPercent;

    @NotNull(message = "拖动耗时不能为空")
    private Long durationMs;
}
