package com.yuuev.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

@Data
public class ChatStreamRequest {

    @Size(max = 128, message = "requestId 最长 128 个字符")
    private String requestId;

    private Long sessionId;

    private Long truncateFromMessageId;

    @NotBlank(message = "消息内容不能为空")
    @Size(max = 32000, message = "单条消息最长 32000 个字符")
    private String content;

    @Size(max = 128, message = "模型 ID 最长 128 个字符")
    private String modelId;

    @Size(max = 16, message = "推理强度参数无效")
    private String reasoningEffort = "high";

    private boolean temporary = false;

    @Size(max = 32, message = "免费服务商标识无效")
    private String freeProviderCode;

    private GuestProviderInput guestProvider;

    private List<HistoryMessageInput> history;

    private List<String> attachmentIds;

    private boolean enableWebSearch = false;

    private boolean enableImageGen = false;

    private boolean enableBrowserUse = false;

    private Integer browserMaxSteps = 12;

    @Size(max = 16)
    private String imageAspectRatio = "1:1";

    private Long imageProviderId;

    @Size(max = 128)
    private String imageModelId;

    @Size(max = 32)
    private String imageFreeProviderCode;

    private List<String> skillCodes;

    @Data
    public static class GuestProviderInput {
        private String baseUrl;
        private String apiKey;
    }

    @Data
    public static class HistoryMessageInput {
        private String role;
        private String content;
    }
}
