package com.yuuev.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("user_plugin_skill")
public class UserPluginSkill {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private String itemType;
    private String code;
    private String name;
    private String description;
    private Integer enabled;
    private Integer isBuiltin;
    private String configJson;
    private String skillMarkdown;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
