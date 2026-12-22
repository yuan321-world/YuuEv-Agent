package com.yuuev.vo;

import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
public class AuthTokenVO {
    private final String accessToken;
    private final long expiresInSeconds;
    private final UserProfileVO user;
}
