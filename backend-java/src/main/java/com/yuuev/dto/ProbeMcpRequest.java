package com.yuuev.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.Map;

@Data
public class ProbeMcpRequest {

    @NotBlank(message = "MCP 端点地址不能为空")
    @Size(max = 512)
    private String endpointUrl;

    private Map<String, String> headers;
}
