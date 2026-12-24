package com.yuuev.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

@Data
public class PlanItineraryRequest {

    @NotBlank(message = "城市编码不能为空")
    @Size(max = 32)
    private String cityCode;

    @NotBlank(message = "出行日期不能为空")
    @Size(max = 16)
    private String travelDate;

    @NotEmpty(message = "请至少选择 2 个地点")
    @Size(min = 2, max = 8, message = "单次串联支持 2 至 8 个地点")
    private List<@NotBlank String> poiIds;

    @Size(max = 8)
    private String startTime = "09:30";

    @Min(value = 0, message = "预算不能为负数")
    @Max(value = 100000, message = "预算上限过大")
    private Integer maxBudgetRmb;

    @Min(value = 30, message = "通勤上限至少 30 分钟")
    @Max(value = 600, message = "通勤上限不能超过 600 分钟")
    private Integer maxTotalTransitMinutes = 180;

    private String modelId;

    private String freeProviderCode;
}
