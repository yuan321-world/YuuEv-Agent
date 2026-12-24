package com.yuuev.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("map_saved_place")
public class MapSavedPlace {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    private String cityCode;

    private String poiId;

    private String placeType;

    private String name;

    private BigDecimal lng;

    private BigDecimal lat;

    private String address;

    private BigDecimal rating;

    private String avgCost;

    private String openHours;

    private String aiSummaryJson;

    private LocalDateTime createdAt;
}
