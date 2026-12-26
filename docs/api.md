# YuuEv — API 接口契约文档（对外 REST/SSE + Java-Python 内部契约）

## 1. 通用协议与规范

### 1.1 统一 JSON 响应包装（`Result<T>`）
```json
{
  "code": 0,
  "message": "ok",
  "data": {},
  "timestamp": 1766299200000
}
```

| `code` | HTTP 状态 | 说明 |
| :---: | :---: | :--- |
| `0` | 200 | 成功 |
| `40001` | 400 | 参数校验失败 / 滑块或邮箱验证码错误 |
| `40100` | 401 | 未登录或 Access Token 已过期（前端触发 `/api/auth/refresh` 静默续期） |
| `40300` | 403 | 无权限或内部 `X-Internal-Token` 校验失败 |
| `42901` | 429 | 游客体验轮数耗尽或邮箱发送冷却期内 |
| `50001` | 500 | Java 业务服务内部异常 |
| `50201` | 502 | Python AI 引擎或外部 LLM / 高德 API 调用超时/失败 |

### 1.2 认证与内部安全头
* **对外用户鉴权**：`Authorization: Bearer <accessToken>`；勾选“记住我（7 天）”时，后端通过 `Set-Cookie: yuuev_refresh=<refreshToken>; HttpOnly; SameSite=Lax; Path=/api/auth` 下发 Refresh Token。
* **对内服务鉴权**：Java 调用 Python `/internal/v1/*` 及 Python 回调 Java `/internal/java/*` 时，均强制校验请求头 `X-Internal-Token: <INTERNAL_SERVICE_TOKEN>`。

### 1.3 SSE 流式事件规范（`Content-Type: text/event-stream`）
所有流式接口（对话、地图探索主动收集、地点追问）统一使用以下标准事件帧：
```text
event: status
data: {"requestId":"req_101","stage":"collecting","text":"正在核对高德 POI 与多源口碑..."}

event: cot
data: {"delta":"1. 核对周六南京博物院开放状态..."}

event: token
data: {"delta":"推荐按东→中→南顺路游览："}

event: sources
data: [{"label":"高德 POI","url":""},{"label":"实时天气","url":""}]

event: image
data: {"imageId":18,"url":"/api/images/18/file","model":"FLUX.1-schnell","ratio":"16:9"}

event: place_card
data: {"poiId":"B025003QZU","recommendReasons":["千年古刹，高德评分4.8"],"mustItems":["大悲殿","素面馆"],"pitfalls":["节假日需提前预约"],"tips":["建议上午前往"],"nearbyPairs":[{"poiId":"...","name":"..."}],"sources":[{"label":"高德 POI","url":""}]}

event: done
data: {"messageId":302,"usage":{"promptTokens":410,"completionTokens":195}}
```

---

## 2. Java 对外业务接口清单（Vue 3 ↔ Spring Boot 3）

### 2.1 认证中心（`/api/auth`）
| Method & Path | 权限 | 说明 |
| :--- | :---: | :--- |
| `GET /api/auth/captcha/init` | 公开 | 生成滑块挑战 ID 与校验基准（存 Redis 120s） |
| `POST /api/auth/captcha/verify` | 公开 | 校验滑块偏移与拖动耗时，返回 60s 一次性 `captchaToken` |
| `POST /api/auth/email-code` | 公开 | 校验 `captchaToken` 后向指定邮箱发送 6 位验证码（60s 冷却） |
| `POST /api/auth/register` | 公开 | 校验邮箱验证码与密码强度，创建账号（同时初始化默认内置插件/Skill） |
| `POST /api/auth/login` | 公开 | 校验 `captchaToken` 与账号密码，签发 Access Token（若 `rememberMe=true` 写 7 天 Refresh Cookie） |
| `POST /api/auth/refresh` | Cookie | 读取 `HttpOnly` Refresh Token 校验 Redis 白名单并无感换发新 Access Token |
| `POST /api/auth/logout` | 登录 | 删除 Redis 中当前 Refresh Token 白名单并清除 Cookie |
| `POST /api/auth/reset-password` | 公开 | 校验邮箱验证码后重置密码，并吊销该用户全部旧 Refresh Token |
| `GET /api/auth/oauth/github/url` | 公开 | 返回 GitHub OAuth2 授权跳转 URL（附防 CSRF `state`） |
| `GET /api/auth/oauth/github/callback` | 公开 | 处理 GitHub 回调，自动关联或创建本地账号并完成登录 |

### 2.2 个人配置与 API 模型自动识别（`/api/user`）
| Method & Path | 权限 | 说明 |
| :--- | :---: | :--- |
| `GET /api/user/profile` ｜ `PUT /api/user/profile` | 登录 | 获取/更新昵称、明暗主题 `themeMode`、个人偏好记忆 `preferenceText` |
| `GET /api/user/memories` ｜ `POST /api/user/memories` ｜ `PATCH /api/user/memories/{id}` ｜ `DELETE /api/user/memories/{id}` ｜ `DELETE /api/user/memories` | 登录 | 管理个人长期结构化记忆条目（分类查看、手动新增、单条启停/编辑/删除、一键清空；严格 `user_id` 隔离，单用户上限 60 条） |
| `GET /api/user/usage?days=7` | 登录 | 获取当前用户用量统计（支持 `days=1/7/30/0` 对应今日/近7天/近30天/全部，返回输入输出 Token、活跃会话/回复轮次、生图张数、地图收藏与行程数、分时段/每日趋势及模型分布，严格 `user_id` 隔离） |
| `GET /api/user/api-providers` ｜ `POST /api/user/api-providers` | 登录 | 查询已保存 API 源（Key 脱敏展示）；新增或更新加密保存 |
| `PUT /api/user/api-providers/{id}/activate` ｜ `DELETE /{id}` | 登录 | 切换激活服务商 / 删除服务商 |
| `POST /api/user/api-providers/discover-models` | **公开/登录** | 传入 `baseUrl` + `apiKey`（或已保存 `providerId`），自动调用 `/v1/models` 并返回带 `[推理/视觉/生图]` 能力标签的模型列表（支持游客临时体验） |
| `GET /api/user/api-providers/defaults` | **公开** | 查询后端 `.env` 已启用的内置免费模型列表（智谱 BigModel / 硅基流动 SiliconFlow），仅返回模型元信息与能力标签，不下发任何 API Key |

### 2.3 极简对话（`/api/chat`）
| Method & Path | 权限 | 说明 |
| :--- | :---: | :--- |
| `GET /api/chat/sessions?q=&archived=false` ｜ `POST /api/chat/sessions` | 登录 | 搜索/拉取会话列表（默认 `archived=false` 仅返回主列表置顶优先，`archived=true` 返回归档列表）；新建会话 |
| `PATCH /api/chat/sessions/{id}` ｜ `DELETE /api/chat/sessions/{id}` | 登录 | 重命名、置顶/取消置顶、归档/取消归档（归档时自动清除置顶）、更新模型与推理强度 / 永久删除会话 |
| `POST /api/chat/sessions/{id}/compress` | 登录 | 手动触发或强制刷新指定长对话的滚动上下文压缩摘要（可选请求体 `{"focus": "..."}` 指定侧重保留重点），返回最新 `contextSummary` 与覆盖边界 `summaryUntilMsgId` |
| `GET /api/chat/sessions/{id}/messages` | 登录 | 查询指定会话的历史消息与思考链 |
| `POST /api/chat/upload` | 登录 | 上传单个文档或图片附件，返回临时文件 ID 供对话引用 |
| `POST /api/chat/transcribe` (`multipart/form-data`) | **游客/登录** | 离线语音转文字入口（接收浏览器实时采集的 16kHz WAV 或 WebM/Ogg/MP4 音频 ≤10MB，游客按 IP 限 800 次/日且零写库，经 Python 本地 `SenseVoiceSmall int8` 极速识别后返回 `{text, language, durationMs, elapsedMs, engine}`） |
| `POST /api/chat/stream` (`text/event-stream`) | **游客/登录** | 流式对话主入口（游客按 IP 限 5 轮/日且不入库；支持 `temporary=true` 无痕模式、`reasoningEffort`、`enableWebSearch`、`enableImageGen`（附可选 `imageProviderId`/`imageModelId`/`imageFreeProviderCode`）、`enableBrowserUse`、`browserMaxSteps`(默认 12)、`skillCodes[]`；额外推送 `browser_frame` 实时无头浏览器截屏与操作轨迹帧） |
| `POST /api/chat/stop/{requestId}` | **游客/登录** | 立即中止正在执行的 SSE 流与下游 Python Agent 请求 |

### 2.4 地图探索与行程规划 Agent（`/api/map`）
| Method & Path | 权限 | 说明 |
| :--- | :---: | :--- |
| `GET /api/map/cities?q=` | **公开** | 不传 `q` 时返回 10 座热门城市；传 `q` 时调用高德行政区划检索全国任意地级市/区县（Redis 24h 列表缓存 + 按 `adcode` 7 天索引缓存，并内置 QPS 限频退避重试） |
| `GET /api/map/places?city=nanjing&type=all&q=` | **游客/登录** | 拉取任意城市（支持热门编码 / 全国 `adcode` / 中文城市名）热门景点与好吃餐厅标点列表及实时天气（经 Java Redis 缓存高德 POI；登录态附带 `saved` 收藏标记） |
| `GET /api/map/places/{poiId}?city=nanjing` | **游客/登录** | 按 POI ID 查询单个地点的高德详情与当前用户收藏状态 |
| `POST /api/map/places/{poiId}/explore` (`text/event-stream`) | **游客/登录** | 点击标点触发 Map Agent 主动并行收集：高德详情 + 天气 + 周边 POI + 多源口碑，流式输出进度、正文与结构化 `place_card`（推荐理由/必看必点/避坑提醒/实用贴士/顺路搭配） |
| `POST /api/map/places/{poiId}/ask` (`text/event-stream`) | **游客/登录** | 在地图右侧针对当前景点/餐厅携带历史与已生成卡片上下文进行多轮流式追问 |
| `GET /api/map/saved-places?city=` ｜ `POST /api/map/saved-places` ｜ `DELETE /api/map/saved-places/{poiId}` | 登录 | 查询/收藏（幂等 upsert 含 `ai_summary_json`）/取消收藏地点（严格 `user_id` 隔离，收藏后可用于串游） |
| `POST /api/map/itineraries/plan` | 登录 | 提交已勾选的 2~8 个 `poiIds` 与出行日期/出发时间/预算上限，执行高德真实路径矩阵 + Java 确定性硬约束校验（闭馆日含跨周/营业时段/预算/通勤/绕路）与 Python 反思重排（最多 2 轮），持久化至 `map_itinerary` 并返回折线坐标与时间表 |
| `GET /api/map/itineraries` ｜ `DELETE /api/map/itineraries/{id}` ｜ `GET /api/map/itineraries/{id}/export` | 登录 | 查看/删除当前用户的历史串联行程；导出标准化 Markdown 行程单（`{filename, markdown}`） |

### 2.5 图片画室（`/api/images`）
| Method & Path | 权限 | 说明 |
| :--- | :---: | :--- |
| `GET /api/images/models` | 登录 | 返回当前用户可用的生图模型列表（汇总所有已加密保存服务商的自动识别生图模型与手动配置 `defaultImageModel` 并附带 `providerId`，以及智谱内置免费 `cogview-3-flash`） |
| `POST /api/images/generate` | 登录 | 指定 `prompt`、`providerId`（可选，精准路由至指定已保存个人服务商而不覆盖当前激活对话源）、`modelId`、`freeProviderCode`、`aspectRatio`(`1:1`/`16:9`/`3:4`) 调用文生图并落盘 `storage/images/{userId}/` 与 `generated_image` 表 |
| `GET /api/images` ｜ `GET /api/images/{id}/file` ｜ `DELETE /api/images/{id}` | 登录 / 签名URL | 拉取历史生图画廊（含对话中生成的图片）；原图文件流（支持 Bearer Token 或 2h 有效 HMAC 签名参数，越权/篡改返回 `403`）；删除记录与本地文件 |

### 2.6 插件与 Skill 中心（`/api/extensions`）
| Method & Path | 权限 | 说明 |
| :--- | :---: | :--- |
| `GET /api/extensions` | **公开/登录** | 浏览内置工具插件（8 项，含 `browser_use`/`memory_recall`/`memory_auto_save`）、自定义 MCP 端点与 `SKILL.md` 技能列表（游客返回只读 11 项内置目录零落库；登录态自动确保初始化内置配置并返回个人启用状态与自定义项） |
| `PATCH /api/extensions/{id}/toggle` | 登录 | 热启停某个插件、MCP 或 Skill（停用 `web_search` / `image_gen` / `vision_read` 即时生效） |
| `POST /api/extensions` ｜ `PUT /api/extensions/{id}` ｜ `DELETE /api/extensions/{id}` | 登录 | 接入自定义 MCP 端点或新建/编辑/删除自定义 `SKILL.md`（内置项禁止删除，严格 `user_id` 隔离） |
| `POST /api/extensions/mcp/probe` | 登录 | 经 Python 引擎向指定 MCP Streamable HTTP / JSON-RPC 2.0 端点发送 `initialize` + `tools/list` 探测连通性与可用工具列表 |
| `POST /api/extensions/import/skill` (`multipart/form-data`) | 登录 | 上传本地 `.md` / `.markdown` / `.txt` 或 `.zip` 技能包（自动解析 YAML frontmatter 并合并压缩包内 `references/*.md`，支持 `overwrite` 覆盖） |
| `POST /api/extensions/import/mcp` | 登录 | 粘贴或上传标准 `mcpServers` / `servers` / 数组格式 JSON 批量导入远程 HTTP/SSE MCP（自动识别并安全跳过本地 `stdio` 命令条目） |
| `GET /api/extensions/{id}/export?format=md\|zip` ｜ `GET /api/extensions/export/mcp` | 登录 | 将指定技能导出为带 YAML 元数据的 `.md` 或标准 `.zip` 技能包（还原 `references/*`）；导出全部已配置 MCP 为标准 `mcpServers` JSON |

### 2.7 桌面宠物直聊（`/api/pet`）
| Method & Path | 权限 | 说明 |
| :--- | :---: | :--- |
| `POST /api/pet/chat` | **游客/登录** | 右下角「Yuu 酱」头顶气泡轻量化对话入口（零写库，聊天记录仅存浏览器 `localStorage` 最近 20 条；支持可选性格语气 `persona` ∈ `maid\|tsundere\|cute\|roast`，默认 `maid`；游客按 IP 限 30 次/日，优先走高速免费 `glm-4-flash-250414` 并回退用户已激活模型；登录态自动注入昵称与偏好；返回 `{reply, mood, modelId}` 以驱动宠物实时情绪动作编排） |

---

## 3. Java ↔ Python 内部接口契约（FastAPI `/internal/v1/*`）

| Method & Path | 模式 | 核心入参 → 核心出参 |
| :--- | :---: | :--- |
| `POST /internal/v1/models/discover` | JSON | 入参：`base_url`, `api_key` → 出参：`models: [{id, caps, supports_reasoning, supports_vision, supports_image}]` |
| `POST /internal/v1/chat/stream` | **SSE** | 入参：`request_id`, `provider_cfg`, `model_id`, `reasoning_effort`, `messages[]`, `preference_text`, `context_summary`, `long_term_memories[]`, `history_recalls[]`, `enabled_plugins[]`, `active_skills[]`, `enable_web_search`, `enable_image_gen`, `enable_browser_use`, `browser_max_steps`, `attachments[]` → 出参：`status / cot / token / sources / image / browser_frame / done` 事件流 |
| `POST /internal/v1/chat/stop/{request_id}` | JSON | 立即触发指定 `request_id` 的异步中止信号，终止下游 LLM 流式连接 |
| `POST /internal/v1/map/explore/stream` | **SSE** | 入参：`provider_cfg`, `model_id`, `place`(Java 已查好的高德数据), `weather`, `nearby_pois[]`, `preference_text` → 出参：`status / sources / token / place_card / done` 事件流（含推荐理由/必点/避坑/贴士/顺路推荐/来源） |
| `POST /internal/v1/map/ask/stream` | **SSE** | 入参：`provider_cfg`, `model_id`, `place`, `weather`, `nearby_pois[]`, `ai_summary`, `question`, `history[]`, `preference_text` → 出参：`status / token / done` 流式地点追问回答 |
| `POST /internal/v1/map/plan-route` | JSON | 入参：`provider_cfg`, `model_id`, `city_code`, `travel_date`, `weekday_label`, `start_time`, `max_budget_rmb`, `places[]`(含营业时间与当日闭馆预判), `route_matrix[]`(高德真实两两通勤矩阵), `preference_text`, `feedback_violations[]` → 出参：`title`, `ordered_poi_ids`, `excluded_poi_ids`, `schedule[]`, `rationale`, `used_fallback`（供 Java 硬约束校验与最多 2 轮反思重排） |
| `POST /internal/v1/images/generate` | JSON | 入参：`provider_cfg`, `model_id`, `prompt`, `aspect_ratio` → 出参：`image_base64` 或临时下载 URL、耗时与修订提示词 |
| `POST /internal/v1/extensions/mcp/probe` | JSON | 入参：`endpoint_url`, `headers` → 出参：`reachable`, `server_name`, `tools[]`, `error`（强制 `X-Internal-Token` 403 校验） |
| `POST /internal/v1/memory/extract` | JSON | 入参：`provider_cfg`, `model_id`, `user_message`, `assistant_message`, `existing_memories[]` → 出参：`operations: [{action, category, content, target_id}]`（宁缺毋滥，后台异步提炼长期事实记忆，强制 `X-Internal-Token` 403） |
| `POST /internal/v1/memory/compress-context` | JSON | 入参：`provider_cfg`, `model_id`, `existing_summary`, `focus_instruction`(可选), `messages[]` → 出参：`summary`, `used_fallback`（将早期对话增量滚动压缩为 ≤ 600 字结构化摘要，保留目标/决策/代码与未完事项，强制 `X-Internal-Token` 403） |
| `POST /internal/v1/pet/chat` | JSON | 入参：`provider_cfg`, `model_id`, `message`, `history[]`(最多 12 条), `persona`(`maid\|tsundere\|cute\|roast`), `user_nickname`, `preference_text`, `current_time_label` → 出参：`reply`, `mood`(`idle\|happy\|shy\|thinking\|eureka\|curtsy\|yawn\|error`)，强制 `X-Internal-Token` 403 校验 |
| `POST /internal/v1/audio/transcribe` | `multipart/form-data` | 入参：`file`(≤10MB 音频), `language`(默认 `auto`) → 异步 `ffmpeg` 转码 16kHz 单声道并调用本地 `sherpa-onnx` `SenseVoiceSmall int8` 离线转写，出参：`{text, language, duration_ms, elapsed_ms, engine}`，强制 `X-Internal-Token` 403 校验 |

---

## 4. 核心链路时序图（地图点击标点 → 主动收集 → 多点硬约束串联）

```mermaid
sequenceDiagram
    actor User as 用户 (Vue 3 地图探索)
    participant Java as Java 网关 (Spring Boot 3)
    participant Redis as Redis 7 缓存
    participant Amap as 高德 Web API
    participant Py as Python Agent (FastAPI)

    User->>Java: POST /api/map/places/{poiId}/explore (点击景点/餐厅)
    Java->>Redis: 查询 POI 详情与城市实时天气缓存
    alt 缓存未命中
        Java->>Amap: 拉取 POI 营业/人均/坐标 + 实时天气 + 周边 POI
        Java->>Redis: 写入缓存 (天气30m / POI 24h)
    end
    Java->>Py: POST /internal/v1/map/explore/stream (传入真实 POI + 天气 + 偏好)
    Py-->>Java: SSE status (正在聚合多源口碑与避坑信息)
    Java-->>User: SSE 转发进度状态
    Py->>Py: 并行多源口碑检索 + LLM 提炼必点/避坑/顺路搭配
    Py-->>Java: SSE token + sources + done (结构化推荐卡片)
    Java-->>User: SSE 实时渲染结构化推荐卡片

    User->>Java: POST /api/map/itineraries/plan (勾选多点请求 AI 串联路线)
    Java->>Amap: 批量获取勾选地点两两真实驾车/步行/公交耗时矩阵 (带缓存)
    Java->>Py: POST /internal/v1/map/plan-route (传入真实耗时矩阵 + 营业时间)
    Py->>Java: 草案送入 Java 硬约束校验引擎 (检查闭馆日/总时长/绕路)
    Note over Py,Java: 若触发闭馆冲突或超限，自动反思重排 (最多 2 轮)
    Java->>Java: 持久化 map_itinerary 并返回折线坐标与时间表
    Java-->>User: 在地图绘制串联路线折线并展示可导出行程单
```

---

## 5. 核心接口 JSON 契约示例

### 示例 A：`POST /api/user/api-providers/discover-models`
```json
// Request
{
  "baseUrl": "https://api.deepseek.com/v1",
  "apiKey": "sk-xxxxxxxx"
}

// Response (Result<DiscoverModelsVO>)
{
  "code": 0,
  "message": "ok",
  "data": {
    "providerHint": "DeepSeek",
    "models": [
      { "id": "deepseek-v4.1-flash-1017", "caps": ["推理"], "supportsReasoning": true, "supportsVision": false, "supportsImage": false },
      { "id": "deepseek-chat", "caps": ["对话"], "supportsReasoning": false, "supportsVision": false, "supportsImage": false }
    ]
  },
  "timestamp": 1766299200000
}
```

### 示例 B：`POST /api/map/itineraries/plan`
```json
// Request
{
  "cityCode": "nanjing",
  "travelDate": "2026-12-26",
  "poiIds": ["B00190A3E1", "B00190B8F2", "B0FFG82K1P"],
  "startTime": "09:30",
  "maxBudgetRmb": 300
}

// Response (Result<MapItineraryVO>)
{
  "code": 0,
  "message": "ok",
  "data": {
    "itineraryId": 12,
    "title": "南京 1 日顺路串游路线",
    "orderedPoiIds": ["B00190A3E1", "B0FFG82K1P", "B00190B8F2"],
    "schedule": [
      { "timeRange": "09:30-12:30", "poiId": "B00190A3E1", "name": "南京博物院", "transitMinutes": 0, "note": "周六正常开放，建议提前预约" },
      { "timeRange": "13:00-14:00", "poiId": "B0FFG82K1P", "name": "李记清真馆", "transitMinutes": 22, "note": "避开12点高峰，必点牛肉锅贴" },
      { "timeRange": "17:00-20:00", "poiId": "B00190B8F2", "name": "老门东历史街区", "transitMinutes": 14, "note": "傍晚看明城墙与夜景" }
    ],
    "constraintReport": {
      "passed": true,
      "closedDayConflicts": 0,
      "totalTransitMinutes": 36,
      "replanRetries": 0
    }
  },
  "timestamp": 1766299200000
}
```
