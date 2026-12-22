package com.yuuev.vo;

import com.yuuev.entity.SysUser;
import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
public class UserProfileVO {
    private final Long id;
    private final String username;
    private final String email;
    private final String nickname;
    private final String avatarUrl;
    private final String themeMode;
    private final String preferenceText;
    private final Long totalTokens;

    public static UserProfileVO from(SysUser user) {
        return UserProfileVO.builder()
                .id(user.getId())
                .username(user.getUsername())
                .email(user.getEmail())
                .nickname(user.getNickname())
                .avatarUrl(user.getAvatarUrl())
                .themeMode(user.getThemeMode() != null ? user.getThemeMode() : "system")
                .preferenceText(user.getPreferenceText())
                .totalTokens(user.getTotalTokens() != null ? user.getTotalTokens() : 0L)
                .build();
    }
}
