package com.yuuev.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("generated_image")
public class GeneratedImage {

    @TableId(type = IdType.AUTO)
    private Long id;

    @TableField("user_id")
    private Long userId;

    @TableField("session_id")
    private Long sessionId;

    private String prompt;

    @TableField("model_id")
    private String modelId;

    @TableField("aspect_ratio")
    private String aspectRatio;

    @TableField("file_path")
    private String filePath;

    @TableField("created_at")
    private LocalDateTime createdAt;
}
