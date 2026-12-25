# YuuEv — 数据库详细设计文档（MySQL 8.0 + Redis 7）

> 对应可执行建表脚本：[init_schema.sql](../sql/init_schema.sql)  
> 设计原则：全部业务表统一由 **Java 控制中台** 读写（单写入口），Python 执行核保持业务无状态；高频短周期数据（验证码、滑块、Refresh Token 白名单、高德缓存）全部下沉至 **Redis 7**，保证 MySQL 精简至 **9 张核心表**。

---

## 1. 实体关系图（ER Diagram）

```mermaid
erDiagram
    SYS_USER ||--o{ USER_OAUTH_BINDING : binds
    SYS_USER ||--o{ USER_API_PROVIDER : configures
    SYS_USER ||--o{ CHAT_SESSION : owns
    SYS_USER ||--o{ GENERATED_IMAGE : creates
    SYS_USER ||--o{ MAP_SAVED_PLACE : saves
    SYS_USER ||--o{ MAP_ITINERARY : plans
    SYS_USER ||--o{ USER_PLUGIN_SKILL : manages

    CHAT_SESSION ||--o{ CHAT_MESSAGE : contains
    CHAT_SESSION ||--o{ GENERATED_IMAGE : links
```

---

## 2. MySQL 8.0 核心表详细设计（9 张表）

统一约定：数据库 `yuuev`，字符集 `utf8mb4` / `utf8mb4_unicode_ci`，引擎 `InnoDB`，主键统一 `BIGINT AUTO_INCREMENT`，采用逻辑外键由 Java 事务维护一致性。

### 2.1 `sys_user` — 用户与偏好设置表
| 字段名 | 类型 | 必填 | 默认值 | 说明 |
| :--- | :--- | :---: | :--- | :--- |
| `id` | `BIGINT` | Y | 自增 | 用户主键 ID |
| `username` | `VARCHAR(64)` | Y | - | 登录用户名（唯一） |
| `email` | `VARCHAR(128)` | N | `NULL` | 绑定邮箱（唯一；纯 GitHub 注册初期可为空） |
| `password_hash` | `VARCHAR(128)` | N | `NULL` | BCrypt 加密密码（纯 OAuth 用户可为空） |
| `nickname` | `VARCHAR(64)` | Y | - | 显示昵称 |
| `avatar_url` | `VARCHAR(512)` | N | `NULL` | 头像地址 |
| `theme_mode` | `VARCHAR(16)` | Y | `'system'` | 明暗主题：`system` / `light` / `dark` |
| `preference_text` | `TEXT` | N | `NULL` | 个人偏好记忆文本（自动注入对话与地图推荐） |
| `total_tokens` | `BIGINT` | Y | `0` | 历史累计消耗 Token 数 |
| `status` | `TINYINT` | Y | `1` | 状态：`1` 正常 / `0` 禁用 |
| `created_at` / `updated_at` | `DATETIME` | Y | 当前时间 | 创建与更新时间 |

* **索引**：`UNIQUE uk_user_username (username)`，`UNIQUE uk_user_email (email)`

---

### 2.2 `user_oauth_binding` — 第三方 OAuth 登录绑定表
| 字段名 | 类型 | 必填 | 默认值 | 说明 |
| :--- | :--- | :---: | :--- | :--- |
| `id` | `BIGINT` | Y | 自增 | 主键 ID |
| `user_id` | `BIGINT` | Y | - | 关联 `sys_user.id` |
| `provider` | `VARCHAR(32)` | Y | - | 第三方平台：`GITHUB` |
| `provider_user_id` | `VARCHAR(128)` | Y | - | 平台侧唯一用户 ID |
| `provider_username` | `VARCHAR(128)` | N | `NULL` | 平台用户名（展示用） |
| `created_at` | `DATETIME` | Y | 当前时间 | 绑定时间 |

* **索引**：`UNIQUE uk_oauth_provider_uid (provider, provider_user_id)`，`INDEX idx_oauth_user (user_id)`

---

### 2.3 `user_api_provider` — 个人 OpenAI 兼容 API 与模型缓存表
| 字段名 | 类型 | 必填 | 默认值 | 说明 |
| :--- | :--- | :---: | :--- | :--- |
| `id` | `BIGINT` | Y | 自增 | 主键 ID |
| `user_id` | `BIGINT` | Y | - | 所属用户 ID |
| `provider_name` | `VARCHAR(64)` | Y | - | 服务商显示名（如 DeepSeek / SiliconFlow） |
| `base_url` | `VARCHAR(255)` | Y | - | OpenAI 兼容端点根 URL |
| `api_key_encrypted` | `VARCHAR(512)` | Y | - | **AES-256-GCM 加密后的 API Key**（严禁明文落库） |
| `cached_models_json` | `JSON` | N | `NULL` | 拉取的 `/v1/models` 模型清单及能力标签缓存 |
| `default_chat_model` | `VARCHAR(128)` | N | `NULL` | 默认对话/推理模型 ID |
| `default_image_model` | `VARCHAR(128)` | N | `NULL` | 默认文生图模型 ID |
| `is_active` | `TINYINT` | Y | `0` | 是否当前启用：`1` 启用 / `0` 备用 |
| `created_at` / `updated_at` | `DATETIME` | Y | 当前时间 | 创建与更新时间 |

* **索引**：`INDEX idx_api_user_active (user_id, is_active)`

---

### 2.4 `chat_session` — 对话会话表
| 字段名 | 类型 | 必填 | 默认值 | 说明 |
| :--- | :--- | :---: | :--- | :--- |
| `id` | `BIGINT` | Y | 自增 | 会话 ID |
| `user_id` | `BIGINT` | Y | - | 所属用户 ID（临时无痕对话不入库） |
| `title` | `VARCHAR(128)` | Y | `'新对话'` | 会话标题 |
| `model_id` | `VARCHAR(128)` | N | `NULL` | 该会话选用的模型 ID |
| `reasoning_effort` | `VARCHAR(16)` | Y | `'high'` | 推理强度：`none` / `low` / `high` / `xhigh` |
| `is_pinned` | `TINYINT` | Y | `0` | 是否置顶：`1` 是 / `0` 否 |
| `is_archived` | `TINYINT` | Y | `0` | 是否归档：`1` 是 / `0` 否（归档后移出侧边栏主列表，保留完整记录与 Token 统计） |
| `context_summary` | `TEXT` | N | `NULL` | 长对话滚动压缩摘要（保留目标、已定方案、关键代码/约束与未完事项） |
| `summary_until_msg_id` | `BIGINT` | Y | `0` | 摘要已覆盖到的最大 `chat_message.id`（发给模型时拼「摘要 + 更大 ID 原文」） |
| `created_at` / `updated_at` | `DATETIME` | Y | 当前时间 | 创建与最近活跃时间 |

* **索引**：`INDEX idx_session_user_sort (user_id, is_archived, is_pinned, updated_at)`

---

### 2.5 `chat_message` — 对话消息表
| 字段名 | 类型 | 必填 | 默认值 | 说明 |
| :--- | :--- | :---: | :--- | :--- |
| `id` | `BIGINT` | Y | 自增 | 消息 ID |
| `session_id` | `BIGINT` | Y | - | 所属会话 ID |
| `user_id` | `BIGINT` | Y | - | 所属用户 ID（冗余便于隔离校验） |
| `role` | `VARCHAR(16)` | Y | - | `user` / `assistant` |
| `content` | `MEDIUMTEXT` | Y | - | 消息正文（Markdown） |
| `reasoning_content` | `MEDIUMTEXT` | N | `NULL` | 深度思考链内容（CoT 折叠区） |
| `attachments_json` | `JSON` | N | `NULL` | 附件元信息列表（图片/文档名与路径） |
| `sources_json` | `JSON` | N | `NULL` | 联网搜索 / 高德 POI 来源标签列表 |
| `image_ids_json` | `JSON` | N | `NULL` | 本条消息关联的 `generated_image.id` 列表 |
| `prompt_tokens` | `INT` | Y | `0` | 输入 Token |
| `completion_tokens` | `INT` | Y | `0` | 输出 Token |
| `created_at` | `DATETIME` | Y | 当前时间 | 发送时间 |

* **索引**：`INDEX idx_msg_session_time (session_id, created_at)`

---

### 2.6 `generated_image` — 图片画室记录表
| 字段名 | 类型 | 必填 | 默认值 | 说明 |
| :--- | :--- | :---: | :--- | :--- |
| `id` | `BIGINT` | Y | 自增 | 图片 ID |
| `user_id` | `BIGINT` | Y | - | 所属用户 ID |
| `session_id` | `BIGINT` | N | `NULL` | 来源会话 ID（从「图片」画室直接生成时为 `NULL`） |
| `prompt` | `TEXT` | Y | - | 生图提示词 |
| `model_id` | `VARCHAR(128)` | Y | - | 所用生图模型 ID |
| `aspect_ratio` | `VARCHAR(16)` | Y | `'1:1'` | 画幅比例：`1:1` / `16:9` / `3:4` |
| `file_path` | `VARCHAR(512)` | Y | - | 本地持久化图片路径 |
| `created_at` | `DATETIME` | Y | 当前时间 | 生成时间 |

* **索引**：`INDEX idx_img_user_time (user_id, created_at)`

---

### 2.7 `map_saved_place` — 地图探索收藏地点表
| 字段名 | 类型 | 必填 | 默认值 | 说明 |
| :--- | :--- | :---: | :--- | :--- |
| `id` | `BIGINT` | Y | 自增 | 主键 ID |
| `user_id` | `BIGINT` | Y | - | 所属用户 ID |
| `city_code` | `VARCHAR(32)` | Y | - | 城市编码（如 `nanjing` / 高德 adcode） |
| `poi_id` | `VARCHAR(64)` | Y | - | 高德 POI 唯一 ID |
| `place_type` | `VARCHAR(16)` | Y | - | `SPOT`（景点）/ `FOOD`（餐厅） |
| `name` | `VARCHAR(128)` | Y | - | 地点名称 |
| `lng` / `lat` | `DECIMAL(10,6)` | Y | - | 高德 GCJ-02 经度 / 纬度 |
| `address` | `VARCHAR(255)` | N | `NULL` | 详细地址 |
| `rating` | `DECIMAL(3,1)` | N | `NULL` | 评分 |
| `avg_cost` | `VARCHAR(64)` | N | `NULL` | 门票或人均消费 |
| `open_hours` | `VARCHAR(128)` | N | `NULL` | 营业时间及闭馆说明 |
| `ai_summary_json` | `JSON` | N | `NULL` | AI 收集的结构化推荐（推荐理由/必点必看/避坑/顺路） |
| `created_at` | `DATETIME` | Y | 当前时间 | 收藏时间 |

* **索引**：`UNIQUE uk_map_user_poi (user_id, poi_id)`，`INDEX idx_map_user_city (user_id, city_code)`

---

### 2.8 `map_itinerary` — 地图多点串联行程表
| 字段名 | 类型 | 必填 | 默认值 | 说明 |
| :--- | :--- | :---: | :--- | :--- |
| `id` | `BIGINT` | Y | 自增 | 行程 ID |
| `user_id` | `BIGINT` | Y | - | 所属用户 ID |
| `city_code` | `VARCHAR(32)` | Y | - | 城市编码 |
| `title` | `VARCHAR(128)` | Y | - | 行程标题 |
| `place_ids_json` | `JSON` | Y | - | 排序后的 `poi_id` 与地点名称数组 |
| `route_geometry_json` | `JSON` | N | `NULL` | 高德路径规划返回的折线坐标点集 |
| `schedule_json` | `JSON` | Y | - | 分时段排期、停留建议与每段通勤耗时 |
| `constraint_report_json` | `JSON` | N | `NULL` | Java 硬约束校验报告（闭馆检查/总通勤/重试次数） |
| `created_at` | `DATETIME` | Y | 当前时间 | 生成时间 |

* **索引**：`INDEX idx_itinerary_user_time (user_id, created_at)`

---

### 2.9 `user_plugin_skill` — 用户插件、MCP 与 Skill 技能表
| 字段名 | 类型 | 必填 | 默认值 | 说明 |
| :--- | :--- | :---: | :--- | :--- |
| `id` | `BIGINT` | Y | 自增 | 主键 ID |
| `user_id` | `BIGINT` | Y | - | 所属用户 ID |
| `item_type` | `VARCHAR(16)` | Y | - | `PLUGIN` / `MCP` / `SKILL` |
| `code` | `VARCHAR(64)` | Y | - | 唯一标识符（如 `amap_poi`、`route_planner`） |
| `name` | `VARCHAR(128)` | Y | - | 展示名称 |
| `description` | `VARCHAR(255)` | N | `NULL` | 一句话简介 |
| `enabled` | `TINYINT` | Y | `1` | 是否启用：`1` 启用 / `0` 停用 |
| `is_builtin` | `TINYINT` | Y | `0` | 是否系统内置项：`1` 内置 / `0` 自定义 |
| `config_json` | `JSON` | N | `NULL` | MCP Endpoint URL / 认证头 / 插件参数 |
| `skill_markdown` | `TEXT` | N | `NULL` | `SKILL.md` 正文（仅 `item_type = 'SKILL'` 时使用） |
| `created_at` / `updated_at` | `DATETIME` | Y | 当前时间 | 创建与更新时间 |

* **索引**：`UNIQUE uk_ext_user_code (user_id, item_type, code)`

---

### 2.10 `user_memory` — 用户长期结构化记忆库表
| 字段名 | 类型 | 必填 | 默认值 | 说明 |
| :--- | :--- | :---: | :--- | :--- |
| `id` | `BIGINT` | Y | 自增 | 记忆 ID |
| `user_id` | `BIGINT` | Y | - | 所属用户 ID（严格隔离，游客与无痕对话不落库） |
| `category` | `VARCHAR(32)` | Y | `'FACT'` | 分类：`PROFILE` 个人背景 / `PREFERENCE` 偏好习惯 / `PROJECT` 项目信息 / `FACT` 其他事实 |
| `content` | `VARCHAR(500)` | Y | - | 精炼单条长期事实文本 |
| `source_session_id` | `BIGINT` | N | `NULL` | 自动提炼来源会话 ID（手动新增为 `NULL`） |
| `enabled` | `TINYINT` | Y | `1` | 是否生效：`1` 启用 / `0` 停用 |
| `created_at` / `updated_at` | `DATETIME` | Y | 当前时间 | 创建与更新时间 |

* **索引**：`INDEX idx_memory_user_enabled (user_id, enabled, updated_at)`

---

## 3. Redis 7 键值与缓存规范

| Key 模式 | 数据类型 | TTL | 用途与安全策略 |
| :--- | :---: | :---: | :--- |
| `yuuev:captcha:challenge:{captchaId}` | String (JSON) | `120s` | 存滑块校验目标偏移量与生成时间戳，校验一次即删 |
| `yuuev:captcha:pass:{captchaToken}` | String | `60s` | 滑块通过后签发的一次性凭证；发邮箱码/登录消费时立即 `DEL` |
| `yuuev:email:code:{purpose}:{email}` | String | `300s` | 6 位邮箱验证码（`purpose`：`register` / `reset`），验证成功后即删 |
| `yuuev:email:cool:{email}` | String | `60s` | 同一邮箱 60 秒发送冷却防刷锁 |
| `yuuev:auth:refresh:{userId}:{jti}` | String | `7d` | 记住登录状态 7 天 Refresh Token 白名单；退出登录或重置密码时主动吊销 |
| `yuuev:guest:quota:{clientIp}` | String (Int) | `24h` | 游客免登录免费对话轮数计数（默认上限 5 轮/日） |
| `yuuev:amap:weather:{cityCode}` | String (JSON) | `30m` | 高德实时天气缓存 |
| `yuuev:amap:poi:{hash}` | String (JSON) | `24h` | 高德 POI 详情、列表、周边及路径规划结果缓存，降低第三方配额消耗 |
| `yuuev:amap:city:{adcode}` | String (JSON) | `7d` | 全国行政区划 `adcode` 单城索引缓存，切城零冗余高德查询 |
| `yuuev:map:card:{poiId}` / `yuuev:map:card:u:{userId}:{prefHash}:{poiId}` | String (JSON) | `6h` / `2h` | Map Agent 地点探索结构化卡片缓存（无偏好 6h 共享 / 带个人偏好 2h 按用户隔离；`forceRefresh=true` 跳过） |
