package com.yuuev.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("user_api_provider")
public class UserApiProvider {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private String providerName;
    private String baseUrl;
    private String apiKeyEncrypted;
    private String cachedModelsJson;
    private String defaultChatModel;
    private String defaultImageModel;
    private Integer isActive;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
