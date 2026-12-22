package com.yuuev.vo;

import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
public class CaptchaInitVO {
    private final String captchaId;
    private final int targetPercent;
    private final double tolerancePercent;
}
