-- ============================================================================
-- YuuEv: 交互式地图探索与插件化个人 Agent 系统 — MySQL 8.0 初始化建表脚本
-- 说明：共 9 张极简核心物理表（业务单写入口归 Java 控制中台）
-- ============================================================================

CREATE DATABASE IF NOT EXISTS `yuuev`
  DEFAULT CHARACTER SET utf8mb4
  DEFAULT COLLATE utf8mb4_unicode_ci;

USE `yuuev`;

-- ----------------------------------------------------------------------------
-- 1. 用户与偏好设置表
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `sys_user` (
  `id`              BIGINT       NOT NULL AUTO_INCREMENT COMMENT '用户ID',
  `username`        VARCHAR(64)  NOT NULL COMMENT '登录用户名',
  `email`           VARCHAR(128) NULL COMMENT '绑定邮箱(注册与找回密码)',
  `password_hash`   VARCHAR(128) NULL COMMENT 'BCrypt 加密密码',
  `nickname`        VARCHAR(64)  NOT NULL COMMENT '显示昵称',
  `avatar_url`      VARCHAR(512) NULL COMMENT '头像 URL',
  `theme_mode`      VARCHAR(16)  NOT NULL DEFAULT 'system' COMMENT '主题: system / light / dark',
  `preference_text` TEXT         NULL COMMENT '个人偏好记忆文本',
  `total_tokens`    BIGINT       NOT NULL DEFAULT 0 COMMENT '累计消耗 Token',
  `status`          TINYINT      NOT NULL DEFAULT 1 COMMENT '状态: 1正常 0禁用',
  `created_at`      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at`      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_user_username` (`username`),
  UNIQUE KEY `uk_user_email` (`email`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户与个人偏好表';

-- ----------------------------------------------------------------------------
-- 2. 第三方 OAuth 登录绑定表 (GitHub)
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `user_oauth_binding` (
  `id`                BIGINT       NOT NULL AUTO_INCREMENT,
  `user_id`           BIGINT       NOT NULL COMMENT '关联 sys_user.id',
  `provider`          VARCHAR(32)  NOT NULL COMMENT '第三方平台: GITHUB',
  `provider_user_id`  VARCHAR(128) NOT NULL COMMENT '第三方平台唯一用户ID',
  `provider_username` VARCHAR(128) NULL COMMENT '第三方平台用户名',
  `created_at`        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_oauth_provider_uid` (`provider`, `provider_user_id`),
  KEY `idx_oauth_user` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='第三方OAuth绑定表';

-- ----------------------------------------------------------------------------
-- 3. 个人 OpenAI 兼容 API 与识别模型缓存表
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `user_api_provider` (
  `id`                  BIGINT       NOT NULL AUTO_INCREMENT,
  `user_id`             BIGINT       NOT NULL COMMENT '所属用户ID',
  `provider_name`       VARCHAR(64)  NOT NULL COMMENT '服务商名称',
  `base_url`            VARCHAR(255) NOT NULL COMMENT 'OpenAI 兼容 Base URL',
  `api_key_encrypted`   VARCHAR(512) NOT NULL COMMENT 'AES-256-GCM 加密 API Key',
  `cached_models_json`  JSON         NULL COMMENT 'GET /v1/models 拉取的模型及能力标签缓存',
  `default_chat_model`  VARCHAR(128) NULL COMMENT '默认对话/推理模型ID',
  `default_image_model` VARCHAR(128) NULL COMMENT '默认文生图模型ID',
  `is_active`           TINYINT      NOT NULL DEFAULT 0 COMMENT '是否当前激活: 1是 0否',
  `created_at`          DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at`          DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_api_user_active` (`user_id`, `is_active`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户模型API热配置表';

-- ----------------------------------------------------------------------------
-- 4. 对话会话表
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `chat_session` (
  `id`               BIGINT       NOT NULL AUTO_INCREMENT,
  `user_id`          BIGINT       NOT NULL COMMENT '所属用户ID',
  `title`            VARCHAR(128) NOT NULL DEFAULT '新对话' COMMENT '会话标题',
  `model_id`         VARCHAR(128) NULL COMMENT '当前选用模型ID',
  `reasoning_effort` VARCHAR(16)  NOT NULL DEFAULT 'high' COMMENT '推理强度: none/low/high/xhigh',
  `is_pinned`        TINYINT      NOT NULL DEFAULT 0 COMMENT '是否置顶: 1是 0否',
  `is_archived`      TINYINT      NOT NULL DEFAULT 0 COMMENT '是否归档: 1是 0否',
  `context_summary`  TEXT         NULL COMMENT '长对话滚动压缩摘要',
  `summary_until_msg_id` BIGINT   NOT NULL DEFAULT 0 COMMENT '摘要已覆盖的最大 chat_message.id',
  `created_at`       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at`       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_session_user_sort` (`user_id`, `is_archived`, `is_pinned`, `updated_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='对话会话表';

-- ----------------------------------------------------------------------------
-- 5. 对话消息表
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `chat_message` (
  `id`                BIGINT      NOT NULL AUTO_INCREMENT,
  `session_id`        BIGINT      NOT NULL COMMENT '所属会话ID',
  `user_id`           BIGINT      NOT NULL COMMENT '所属用户ID',
  `role`              VARCHAR(16) NOT NULL COMMENT 'user / assistant',
  `content`           MEDIUMTEXT  NOT NULL COMMENT '消息正文(Markdown)',
  `reasoning_content` MEDIUMTEXT  NULL COMMENT '思考链 CoT 折叠内容',
  `attachments_json`  JSON        NULL COMMENT '附件列表 JSON',
  `sources_json`      JSON        NULL COMMENT '联网/POI 来源标注 JSON',
  `image_ids_json`    JSON        NULL COMMENT '关联生图ID数组 JSON',
  `prompt_tokens`     INT         NOT NULL DEFAULT 0 COMMENT '输入 Token',
  `completion_tokens` INT         NOT NULL DEFAULT 0 COMMENT '输出 Token',
  `created_at`        DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_msg_session_time` (`session_id`, `created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='对话消息表';

-- ----------------------------------------------------------------------------
-- 6. 图片画室记录表
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `generated_image` (
  `id`           BIGINT       NOT NULL AUTO_INCREMENT,
  `user_id`      BIGINT       NOT NULL COMMENT '所属用户ID',
  `session_id`   BIGINT       NULL COMMENT '来源对话ID(画室直生为NULL)',
  `prompt`       TEXT         NOT NULL COMMENT '生图提示词',
  `model_id`     VARCHAR(128) NOT NULL COMMENT '生图模型ID',
  `aspect_ratio` VARCHAR(16)  NOT NULL DEFAULT '1:1' COMMENT '画幅比例: 1:1 / 16:9 / 3:4',
  `file_path`    VARCHAR(512) NOT NULL COMMENT '本地存储路径',
  `created_at`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_img_user_time` (`user_id`, `created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI生图画廊表';

-- ----------------------------------------------------------------------------
-- 7. 地图探索收藏地点表
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `map_saved_place` (
  `id`              BIGINT        NOT NULL AUTO_INCREMENT,
  `user_id`         BIGINT        NOT NULL COMMENT '所属用户ID',
  `city_code`       VARCHAR(32)   NOT NULL COMMENT '城市编码',
  `poi_id`          VARCHAR(64)   NOT NULL COMMENT '高德POI唯一ID',
  `place_type`      VARCHAR(16)   NOT NULL COMMENT 'SPOT景点 / FOOD餐厅',
  `name`            VARCHAR(128)  NOT NULL COMMENT '地点名称',
  `lng`             DECIMAL(10,6) NOT NULL COMMENT '经度(GCJ-02)',
  `lat`             DECIMAL(10,6) NOT NULL COMMENT '纬度(GCJ-02)',
  `address`         VARCHAR(255)  NULL COMMENT '详细地址',
  `rating`          DECIMAL(3,1)  NULL COMMENT '评分',
  `avg_cost`        VARCHAR(64)   NULL COMMENT '人均消费或门票',
  `open_hours`      VARCHAR(128)  NULL COMMENT '营业时间与闭馆说明',
  `ai_summary_json` JSON          NULL COMMENT 'AI主动收集的推荐理由/必点必看/避坑/顺路 JSON',
  `created_at`      DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_map_user_poi` (`user_id`, `poi_id`),
  KEY `idx_map_user_city` (`user_id`, `city_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='地图收藏地点表';

-- ----------------------------------------------------------------------------
-- 8. 地图多点串联行程表
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `map_itinerary` (
  `id`                     BIGINT       NOT NULL AUTO_INCREMENT,
  `user_id`                BIGINT       NOT NULL COMMENT '所属用户ID',
  `city_code`              VARCHAR(32)  NOT NULL COMMENT '城市编码',
  `title`                  VARCHAR(128) NOT NULL COMMENT '行程标题',
  `place_ids_json`         JSON         NOT NULL COMMENT '串联顺序地点列表 JSON',
  `route_geometry_json`    JSON         NULL COMMENT '高德路径折线坐标 JSON',
  `schedule_json`          JSON         NOT NULL COMMENT '分时段行程与真实通勤耗时 JSON',
  `constraint_report_json` JSON         NULL COMMENT 'Java硬约束校验结果(闭馆/耗时/重试次数) JSON',
  `created_at`             DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_itinerary_user_time` (`user_id`, `created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='地图多点串联行程表';

-- ----------------------------------------------------------------------------
-- 9. 用户插件、MCP 与 Skill 技能表
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `user_plugin_skill` (
  `id`             BIGINT       NOT NULL AUTO_INCREMENT,
  `user_id`        BIGINT       NOT NULL COMMENT '所属用户ID',
  `item_type`      VARCHAR(16)  NOT NULL COMMENT 'PLUGIN / MCP / SKILL',
  `code`           VARCHAR(64)  NOT NULL COMMENT '唯一标识码',
  `name`           VARCHAR(128) NOT NULL COMMENT '显示名称',
  `description`    VARCHAR(255) NULL COMMENT '功能描述',
  `enabled`        TINYINT      NOT NULL DEFAULT 1 COMMENT '是否启用: 1启用 0停用',
  `is_builtin`     TINYINT      NOT NULL DEFAULT 0 COMMENT '是否内置: 1是 0自定义',
  `config_json`    JSON         NULL COMMENT 'MCP端点URL或插件参数 JSON',
  `skill_markdown` TEXT         NULL COMMENT 'SKILL.md 正文内容',
  `created_at`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ext_user_code` (`user_id`, `item_type`, `code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='插件MCP与Skill技能表';

-- ----------------------------------------------------------------------------
-- 10. 用户长期结构化记忆库表
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `user_memory` (
  `id`                BIGINT       NOT NULL AUTO_INCREMENT COMMENT '记忆ID',
  `user_id`           BIGINT       NOT NULL COMMENT '所属用户ID',
  `category`          VARCHAR(32)  NOT NULL DEFAULT 'FACT' COMMENT '分类: PROFILE/PREFERENCE/PROJECT/FACT',
  `content`           VARCHAR(500) NOT NULL COMMENT '精炼记忆内容',
  `source_session_id` BIGINT       NULL COMMENT '来源会话ID(手动添加为NULL)',
  `enabled`           TINYINT      NOT NULL DEFAULT 1 COMMENT '是否启用: 1启用 0停用',
  `created_at`        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at`        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_memory_user_enabled` (`user_id`, `enabled`, `updated_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户长期结构化记忆表';
