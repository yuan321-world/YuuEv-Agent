package com.yuuev.vo;

import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
public class CaptchaVerifyVO {
    private final String captchaToken;
    private final int expiresInSeconds;
}
