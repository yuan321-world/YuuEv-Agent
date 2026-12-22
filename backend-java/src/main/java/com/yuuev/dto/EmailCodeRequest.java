package com.yuuev.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.Data;

@Data
public class EmailCodeRequest {

    @NotBlank(message = "邮箱不能为空")
    @Email(message = "邮箱格式不正确")
    private String email;

    @NotBlank(message = "验证码用途不能为空")
    @Pattern(regexp = "^(register|reset)$", message = "验证码用途仅支持 register 或 reset")
    private String purpose;

    @NotBlank(message = "请先完成滑块人机验证")
    private String captchaToken;
}
