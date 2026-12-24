package com.yuuev.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("map_itinerary")
public class MapItinerary {

    @TableId(type = IdType.AUTO)
    private Long id;

    @TableField("user_id")
    private Long userId;

    @TableField("city_code")
    private String cityCode;

    private String title;

    @TableField("place_ids_json")
    private String placeIdsJson;

    @TableField("route_geometry_json")
    private String routeGeometryJson;

    @TableField("schedule_json")
    private String scheduleJson;

    @TableField("constraint_report_json")
    private String constraintReportJson;

    @TableField("created_at")
    private LocalDateTime createdAt;
}
