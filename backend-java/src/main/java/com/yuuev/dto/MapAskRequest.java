package com.yuuev.dto;

import com.yuuev.vo.MapPlaceVO;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;
import java.util.Map;

@Data
public class MapAskRequest {
    private String cityCode;
    private MapPlaceVO place;

    @NotBlank(message = "追问内容不能为空")
    @Size(max = 2000, message = "单次追问最长 2000 个字符")
    private String question;

    private List<HistoryItem> history;
    private Map<String, Object> aiSummary;
    private String modelId;
    private String freeProviderCode;

    @Data
    public static class HistoryItem {
        private String role;
        private String content;
    }
}
