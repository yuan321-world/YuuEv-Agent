package com.yuuev.dto;

import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class UpdateSessionRequest {

    @Size(max = 128, message = "会话标题最长 128 个字符")
    private String title;

    private Boolean pinned;

    private Boolean archived;

    @Size(max = 128, message = "模型 ID 最长 128 个字符")
    private String modelId;

    @Size(max = 16, message = "推理强度长度无效")
    private String reasoningEffort;
}
