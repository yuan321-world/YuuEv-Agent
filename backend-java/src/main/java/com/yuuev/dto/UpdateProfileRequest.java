package com.yuuev.dto;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class UpdateProfileRequest {

    @Size(min = 1, max = 64, message = "昵称长度需为 1~64 个字符")
    private String nickname;

    @Pattern(regexp = "^(system|light|dark)$", message = "主题仅支持 system、light 或 dark")
    private String themeMode;

    @Size(max = 4000, message = "个人偏好记忆最长 4000 字")
    private String preferenceText;
}
