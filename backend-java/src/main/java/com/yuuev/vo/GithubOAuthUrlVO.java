package com.yuuev.vo;

import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
public class GithubOAuthUrlVO {
    private final String authorizeUrl;
    private final String state;
}
