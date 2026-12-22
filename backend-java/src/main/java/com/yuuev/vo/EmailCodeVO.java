package com.yuuev.vo;

import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
public class EmailCodeVO {
    private final int cooldownSeconds;
    private final int expiresInSeconds;
    private final boolean devLogOnly;
}
