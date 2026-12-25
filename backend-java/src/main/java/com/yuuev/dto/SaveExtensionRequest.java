package com.yuuev.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.Map;

@Data
public class SaveExtensionRequest {

    @Size(max = 16)
    private String itemType;

    @Size(max = 64)
    private String code;

    @NotBlank(message = "扩展名称不能为空")
    @Size(max = 128, message = "名称最长 128 个字符")
    private String name;

    @Size(max = 255, message = "描述最长 255 个字符")
    private String description;

    private Boolean enabled = true;

    private Map<String, Object> config;

    @Size(max = 16000, message = "SKILL.md 内容最长 16000 个字符")
    private String skillMarkdown;
}
