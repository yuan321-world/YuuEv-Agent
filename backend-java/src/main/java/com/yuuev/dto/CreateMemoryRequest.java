package com.yuuev.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class CreateMemoryRequest {

    @Size(max = 32, message = "分类长度不能超过 32 个字符")
    private String category;

    @NotBlank(message = "记忆内容不能为空")
    @Size(max = 500, message = "单条记忆内容不能超过 500 个字符")
    private String content;
}
