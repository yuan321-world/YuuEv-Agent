package com.yuuev.dto;

import com.yuuev.vo.DiscoveredModelVO;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

@Data
public class SaveApiProviderRequest {

    private Long id;

    @NotBlank(message = "服务商名称不能为空")
    @Size(max = 64, message = "服务商名称最长 64 个字符")
    private String providerName;

    @NotBlank(message = "Base URL 不能为空")
    @Size(max = 255, message = "Base URL 最长 255 个字符")
    private String baseUrl;

    @Size(max = 512, message = "API Key 最长 512 个字符")
    private String apiKey;

    private List<DiscoveredModelVO> cachedModels;

    @Size(max = 128, message = "默认对话模型 ID 最长 128 个字符")
    private String defaultChatModel;

    @Size(max = 128, message = "默认生图模型 ID 最长 128 个字符")
    private String defaultImageModel;

    private boolean active = true;
}
