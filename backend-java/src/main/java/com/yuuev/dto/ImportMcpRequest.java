package com.yuuev.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class ImportMcpRequest {

    @NotBlank(message = "请粘贴或上传 MCP JSON 配置内容")
    private String json;

    private boolean overwrite;
}
