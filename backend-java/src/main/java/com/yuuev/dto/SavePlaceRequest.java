package com.yuuev.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.Map;

@Data
public class SavePlaceRequest {

    @NotBlank(message = "城市编码不能为空")
    @Size(max = 32)
    private String cityCode;

    @NotBlank(message = "POI ID 不能为空")
    @Size(max = 64)
    private String poiId;

    @NotBlank(message = "地点类型不能为空")
    @Size(max = 16)
    private String placeType;

    @NotBlank(message = "地点名称不能为空")
    @Size(max = 128)
    private String name;

    @NotNull(message = "经度不能为空")
    private Double lng;

    @NotNull(message = "纬度不能为空")
    private Double lat;

    @Size(max = 255)
    private String address;

    private Double rating;

    @Size(max = 64)
    private String avgCost;

    @Size(max = 128)
    private String openHours;

    private Map<String, Object> aiSummary;
}
