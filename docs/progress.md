# YuuEv — 项目规划与研发进度追踪（Progress）

> 遵循“先商量确认、后动手执行”与“不凭空假设尚未确定的设计”原则，实时同步项目进度。

---

## 当前阶段总览

| 阶段 | 任务 | 状态 | 交付物 |
| :--- | :--- | :---: | :--- |
| **第一阶段：项目规划** | ①~⑤ 需求验收（AC-01 ~ AC-10）、技术栈、架构、离线实验与 V1~V4 路线 | 已定稿 | `docs/architecture.md` |
| **第二阶段：详细设计** | ⑥ UI/UX 极简交互原型（方案 1 最终精简版 + 完整认证 + 日月主题） | 已定稿 | `yuuev_ui_prototype.html` |
| **第二阶段：详细设计** | ⑦ 数据库详细设计（MySQL 9 张表 + Redis 7 键值规范 + 建表 SQL） | 已完成 | `docs/database.md`、`sql/init_schema.sql` |
| **第二阶段：详细设计** | ⑧ API 接口契约设计（对外 REST/SSE + 认证 + 高德代理 + 内部契约） | 已完成 | `docs/api.md` |
| **第二阶段：开发规范** | 生成根目录 `AGENTS.md`、`README.md`、`docker-compose.yml`、`.env.example`、`.gitignore` | 已完成 | `AGENTS.md`、`README.md`、`docker-compose.yml`、`.env.example`、`.gitignore` |
| **第三阶段：编码交付** | V1-0 环境准备、Docker 数据层与三端基础骨架（含健康探针与内部鉴权） | 已完成 | `.env`（本地）、`backend-java/`、`ai-engine-python/`、`frontend/` |
| **第三阶段：编码交付** | V1-1 完整认证闭环（滑块人机/邮箱码/双 Token 7 天续期/找回密码/GitHub OAuth2） | 已完成 | Java 认证与资料 API（`mvn test` 18/18）、Vue 滑块与认证弹窗（AC-01） |
| **第三阶段：编码交付** | V1-2 API 模型自动发现与四档推理引擎（AC-03） | 已完成 | Python `/v1/models` 能力打标与四档推理适配（`pytest` 14/14）、Java 加密配置与发现接口（`mvn test` 22/22）、Vue API 设置弹窗与模型/推理控件 |
| **第三阶段：编码交付** | V1-3 极简流式对话、会话管理与双免费模型兜底（AC-02） | 已完成 | Python SSE/CoT/Stop 引擎（`pytest` 18/18）、Java 会话/附件/游客限额/智谱+硅基流动兜底（`mvn package` 27/27）、Vue 流式对话与侧边栏会话管理 |
| **第三阶段：编码交付** | V2-1 高德地图底座、Java Redis 缓存与城市标点探索（AC-05 / AC-09） | 已完成 | Java `AmapService`（POI/天气/周边/路径 + Redis 30m/24h 缓存，`mvn package` 30/30）、Vue 高德 JS API 2.0 明暗自适应探索页 |
| **第三阶段：编码交付** | V2-2 全国城市检索、Map Agent 主动并行口碑收集、地点收藏与面板追问（AC-05） | 已完成 | Python Map Agent 引擎（`pytest` 22/22）、Java `MapAgentService`/`MapSavedPlaceService` 与极速路由+缓存（`mvn package` 36/36）、Vue 结构化探店卡片与多轮追问（`vue-tsc` + `vite build` 零报错） |
| **第三阶段：编码交付** | V2-3 多点收藏串联、Java 确定性硬约束校验引擎、反思重排与地图折线导出（AC-06） | 已完成 | Python 路线规划反思核（`pytest` 27/27）、Java `ItineraryConstraintValidator` + `MapItineraryService` 与持久化/导出 API（`mvn package` 40/40）、Vue 多选串联、高德道路折线与 MD 导出（`vue-tsc` + `vite build` 零报错） |
| **第三阶段：编码交付** | V3-1 图片画室与对话内生图双向联动（AC-07） | 已完成 | Python `/internal/v1/images/generate`（智谱免费 `cogview-3-flash` + OpenAI/硅基/魔搭等全量自定义 API，`pytest` 32/32）、Java `ImageService`/`ImageController`（20MB WebClient 缓冲 + 多服务商 `providerId` 精准路由 + HMAC 签名文件流 + 对话同步，`mvn package` 43/43）、Vue `ImagesView`（常驻「配置生图 API」入口与分组下拉）+ `ApiSettingsModal`（自定义手填生图模型 ID）+ `ChatView` 生图模式（`vue-tsc` + `vite build` 零报错） |
| **第三阶段：编码交付** | V3-2 联网搜索、个人偏好记忆与插件 / MCP / `SKILL.md` 扩展中心（AC-04 / AC-08） | 已完成 | Java `ExtensionService`/`ExtensionController`（7 项内置热启停 + 自定义 MCP/SKILL CRUD + `sources_json` 落库，`mvn package` 49/49）、Python 通用联网检索/动态工具路由/MCP JSON-RPC 运行时（`pytest` 39/39）、Vue `ExtensionsView` + `PreferenceMemoryModal` + `ChatView` 联网开关/`@Skill` 召唤/来源角标（`vue-tsc` + `vite build` 零报错） |

---

## 关键决策记录

* **2026-12-15**：确立项目名 **YuuEv** 与 Java（Spring Boot 3）+ Python（FastAPI 插件化 Agent）+ Vue 3 协同技术栈；确立全局“先商量、后动手”协作规则。
* **2026-12-16**：对标 Gemini / ChatGPT / Codex 网页端补齐现代对话体验，并采用「输入栏 `+` 收纳 + 自动拉取 API `/v1/models` + 四档推理强度滑块（`Off/Low/High/Max`）」设计。
* **2026-12-21**：
  * 确立 **ChatGPT 极简克制视觉风格**，新增右上角日月明暗主题切换并移除重复的右上角「接入 API」按钮。
  * 收敛定型为 **方案 1**：前端聚焦 **4 大清爽入口**（`对话`、`地图探索`、`图片画室`、`插件与 Skill`），毕设对比实验以纯 Python 离线脚本（`eval/`）运行产出论文图表。
  * 确立完整认证闭环：滑块人机验证 + 真实 SMTP 邮箱验证码注册/找回密码 + JWT 双 Token 7 天记住登录态 + GitHub OAuth2。
  * 完成并落盘 `docs/database.md`（9 张核心表 + Redis 7 规范）、`sql/init_schema.sql` 及 `docs/api.md`（对外 REST/SSE 与内部契约）。
  * 完成并落盘根目录 `AGENTS.md`、`README.md`、`docker-compose.yml`、`.env.example`、`.gitignore`，按持续上传 GitHub 场景加固密钥防泄露与提交规范；第一、二阶段全部设计文档定稿收官。
  * **V1-0 基础骨架收官**：
    * 规避本机已有原生 MySQL (`3306`) / Redis (`6379`) 占用，本地 `.env` 使用隔离端口 `MYSQL_PORT=3307` 与 `REDIS_PORT=6380` 启动 Docker `yuuev-mysql` + `yuuev-redis`，自动初始化 `yuuev` 库全部 9 张表；
    * 搭建 `ai-engine-python/`（FastAPI + Pydantic v2 + `X-Internal-Token` 403 强制校验，`pytest` 3/3 通过）；
    * 搭建 `backend-java/`（Spring Boot 3.4.4 + MyBatis-Plus 3.5.10.1 + Spring Security + AES-256-GCM + `InternalTokenFilter` + `/api/health` 聚合探针，`mvn test` 8/8 通过）；
    * 搭建 `frontend/`（Vue 3 + TS + Tailwind `darkMode: 'class'` + Pinia + Router + 4 入口极简壳 + 日月主题 + 统一 HTTP/SSE 客户端与 DOMPurify 渲染工具，`vue-tsc` 与 `vite build` 零报错）；
    * 实机联调 `Java (8080) ↔ MySQL (3307) / Redis (6380) / Python (8001)` 探针全绿，未授权/无内部 Token 请求按规范返回 `401` / `403`。
  * **V1-1 完整认证闭环收官（AC-01）**：
    * Java 端完成 `sys_user` / `user_oauth_binding` / `user_plugin_skill` 实体与 Mapper、JWT 双 Token 过滤器、自研滑块挑战（Redis 120s/60s 一次性令牌）、SMTP 邮箱验证码（60s 冷却 + 300s 有效 + 开发日志兜底）、注册自动初始化 7 项内置插件/Skill、7 天 `HttpOnly` Refresh Cookie 白名单无感续期、退出吊销、找回重置密码全量吊销、GitHub OAuth2 授权回调及 `/api/user/profile`；
    * 前端完成 `SliderCaptcha.vue`、`AuthModal.vue`（登录/注册/3 步找回/实时密码强度条/GitHub）、启动自动静默续期与明暗主题同步；
    * 验证通过：Java `mvn test` 18/18、Vue `vue-tsc` + `vite build` 零报错，且真实 MySQL + Redis 10 步端到端认证实测全通过。
* **2026-12-22**：
  * **V1-2 OpenAI 兼容 API 模型发现与四档推理引擎收官（AC-03）**：
    * Python 端完成 `POST /internal/v1/models/discover`（异步 `/models` 与 `/v1/models` 自动探测、过滤非对话工具模型、自动打标 `推理/视觉/生图/对话`）与 `adapt_reasoning_params` 四档推理映射（`none/low/high/xhigh`，兼容 OpenAI / DashScope / SiliconFlow / DeepSeek / OpenRouter 并在非推理模型自动降级跳过透传），`pytest` **14/14** 全通过；
    * Java 端完成 `UserApiProvider` 实体与 Mapper、`UserApiProviderService`、`UserApiProviderController`（`/api/user/api-providers*`），支持 `AES-256-GCM` 加密落库、掩码返回、`user_id` 隔离、`providerId` 服务端解密刷新及游客免登录拉取零落库，`mvn package` **22/22** 测试全通过；
    * 前端完成 `src/api/provider.ts`、`src/stores/provider.ts`、`ApiSettingsModal.vue`（服务商快捷预设、加密保存与多源切换、游客 `sessionStorage` 临时体验提示）及 `ChatView.vue` 模型选择弹窗与四档推理强度控件（非推理模型自动置灰禁用），`vue-tsc` 与 `vite build` 零报错；
    * 实机联调 7 步端到端测试全通过（健康探针全绿、游客拉取 DB 零写入、密文无明文泄露、服务端解密刷新、多服务商切换与清理）。
  * **V1-3 极简流式对话、会话管理与智谱+硅基流动双免费源兜底收官（AC-02，V1 全部完成）**：
    * 新增智谱 BigModel 永久免费 Flash 全家桶（`FREE_ZHIPU_*`，首选默认 `glm-4.5-flash` 混合推理模型，备选 `glm-z1-flash`、`glm-4.1v-thinking-flash`、`glm-4-flash`，同时兼容可选硅基流动配置），通过 `GET /api/user/api-providers/defaults` 公开返回元信息且 Key 仅留存后端；未登录游客前后端双重锁定仅使用首选默认模型，登录后解锁切换更多内置模型与自定义 API；
    * Python 端完成 `POST /internal/v1/chat/stream`（异步 SSE 流、`reasoning_content` 与 `<think>` 双路思考链分离、智谱 `bigmodel` 推理参数适配、异常降级重试）与 `POST /internal/v1/chat/stop/{request_id}`，`pytest` **18/18** 全通过；
    * Java 端完成 `chat_session` / `chat_message` 全量 CRUD、附件上传（Redis 2h 缓存）、游客 IP 每日 5 轮 Redis 限额（超限返回 JSON `42901`）、无痕临时对话零落库、SSE 转发与 Token 累计入库，`mvn package` **27/27** 全通过；
    * 前端完成去卡片化流式对话视图（DOMPurify + Markdown + KaTeX + Highlight.js、代码块顶栏与一键复制代码、CoT 折叠、右侧消息复制与内联编辑重发、流式输出中途打断直发、智能贴底滚动与回底按钮、`+` 菜单与 `Ctrl+V` 截图粘贴/拖拽上传、缩略图全屏灯箱预览、非视觉模型一键切换提示、DeepSeek Harness 风格四档推理滑块浮层、分组模型选择器、Web Speech 语音输入）及侧边栏历史会话（新建、搜索、置顶、内联重命名、删除），`vue-tsc` 与 `vite build` 零报错；
    * Python 客户端加固「国内直连 + 海外代理」自动回退机制并同步匹配四档 `max_tokens`/`thinking_budget`；实机联调与智谱 Flash 全家桶（含 `glm-4.1v-thinking-flash` 视觉识图）全部跑通，V1 阶段（AC-01 ~ AC-03）完整收官。
  * **V2-1 高德地图底座与 Redis 缓存层收官**：
    * Java 端完成 `AmapService.java` 与 `MapController.java`（10 座热门城市目录、`GET /api/map/cities`、`GET /api/map/places`、`GET /api/map/places/{poiId}`，封装高德 POI 检索/详情/周边/天气/步行与驾车路径规划，接入 Redis 天气 30m / POI 24h 缓存），`mvn package` **30/30** 全通过；
    * 前端 `vite.config.ts` 配置 `envDir: '..'` 自动读取根目录 `.env` 的 `VITE_AMAP_JS_KEY` / `VITE_AMAP_SECURITY_CODE`，完成 `amapLoader.ts` 与 `MapExploreView.vue`（真实高德 JS API 2.0 浅/深色彩色标准图 + 卫星图/路网图层切换、精致城市选择器、景点/餐厅筛选、关键词搜索、实时天气栏及标点与右侧列表双向联动），`vue-tsc` 与 `vite build` 零报错；
    * 实机联调验证南京实时数据（17 个热门景点/餐厅 + 实时天气）首次查询 `2073 ms`，命中 Redis 缓存后降至 `56 ms`（提速约 37 倍）。
  * **V2-2 全国城市检索、Map Agent 主动并行收集、地点收藏与面板追问收官（AC-05）**：
    * **全国任意城市搜索与 QPS 容错**：升级 `AmapService.searchCities(q)` 与 `resolveCity` 接入高德 `/v3/config/district`，增加按 `adcode` 独立 7 天 Redis 索引缓存与高德 `10021` QPS 限频退避重试，支持实时搜索切换全国任意地级市/区县（实测厦门 `350200`、大理 `532900`、景德镇 `360200`、青岛 `370200` 均正确拉取当地 POI 与实时天气）；
    * **Python Map Agent 执行核**：新增 `app/schemas/map.py`、`app/services/web_search.py`（多源公开口碑摘要兜底检索）、`app/services/map_agent.py` 与 `app/routers/map.py`（`POST /internal/v1/map/explore/stream` 与 `/ask/stream`，强制 `X-Internal-Token` 403 校验），并行融合高德详情 + 天气 + 周边 POI + 多源口碑，流式输出 `status / sources / token / place_card / done`，`pytest` **21/21** 全通过；
    * **Java 编排与收藏持久化**：新增 `MapSavedPlace` 实体与 Mapper、`MapSavedPlaceService`（`map_saved_place` 增删查与 `user_id` 隔离）、`MapAgentService`（遵循未登录默认模型锁定与登录用户偏好记忆注入）、`PythonEngineClient` 地图流式转发与 `MapController` 完整 V2-2 接口，`mvn package` **33/33** 全通过；
    * **Vue 3 地图探索面板**：新增 `MapPlaceDetailPanel.vue` 并升级 `MapExploreView.vue` / `api/map.ts` / `api/sse.ts`，支持全国防抖城市搜索、点击地图标点自动触发流式口碑避坑收集、四维结构化卡片（推荐理由/必看必点/避坑提醒/实用贴士）、来源标注、可点击顺路搭配飞图联动、「发现 / 已收藏」双标签收藏管理与面板底部多轮追问，`vue-tsc` 与 `vite build` 零报错；
    * **实机联调与极速响应优化**：验证厦门南普陀寺流式收集、青岛冷启动城市切换及未登录 401 拦截全链路通过；并完成 4 项性能提速（地图默认免费源自动路由至智谱 `glm-4-flash-250414`、探索卡片 Redis 6h/2h 隔离缓存、Java 侧天气+周边并行拉取 + Python 口碑 2s 超时与 6h 内存缓存、前端「重新分析」强制刷新与模型/缓存标签），实测冷启动探索首字从 `24.5s` 降至 **`1.29s`**（总计 `5.84s`），二次点击命中缓存 **`34ms` 秒开**，面板追问首字 **`0.68s`**、总计 **`1.76s`**（`pytest` 23/23、`mvn package` 36/36）。
* **2026-12-23**：
  * 修复 Map Agent 列表解析正则误吞行首时间/数字（如 `18:00`）问题并升级卡片缓存版本（`yuuev:map:card:v2:`）；
  * 修复高德四大直辖市（上海/北京/重庆/天津）`adcode` 归一化与城市邻近兜底过滤，彻底解决切到上海等直辖市被拉成全国视图的问题；
  * **对话页右侧沙盒实时运行预览（Artifacts / Canvas 体验）**：新增 `codePreview.ts` 与 `CodePreviewDrawer.vue`，在 `ChatView.vue` 实现 HTML / CSS / JS / SVG 代码块一键「运行预览」、可拖拽调宽分屏侧边栏、严格无 `allow-same-origin` 安全隔离 `iframe`、实时源码编辑防抖刷新、全屏/重启/下载、沙盒报错捕获一键「让 AI 修复」及多轮迭代自动热更新（`vue-tsc` 与 `vite build` 零报错）。
  * **V2-3 多点硬约束行程串联、地图折线与 Markdown 导出收官（AC-06，V2 全部完成；取消 V4 聚焦产品本身）**：
    * **Python 规划与反思重排核**：新增 `app/services/route_planner.py` 与 `POST /internal/v1/map/plan-route`（强校验 `X-Internal-Token` 403），依据高德两两通勤矩阵、营业时段、闭馆标记、预算与上一轮 `feedback_violations` 反思重排，并内置精确 TSP 最短路径兜底，`pytest` **27/27** 全通过；
    * **Java 确定性硬约束校验引擎与持久化**：新增 `ItineraryConstraintValidator`（覆盖闭馆日冲突与跨周边界如 `周五至周二`、营业时段窗口、预算上限、单日通勤上限及 TSP 绕路检测）、`MapItineraryService`（高德路径矩阵 + 最多 2 轮反思重排 + 精确有向道路折线 + `map_itinerary` 持久化 + Markdown 行程单导出）及 `MapController` 完整接口（`/api/map/itineraries/plan`、列表、删除、导出），`mvn package` **40/40** 全通过；
    * **Vue 3 多选串联与地图折线可视化**：新增 `MapItineraryPanel.vue` 并升级 `MapExploreView.vue` / `api/map.ts`，支持在「已收藏」勾选 2~8 个地点配置出行日期/出发时间/预算并一键串联，地图直接绘制高德真实步行虚线/驾车实线折线与带序号 `1→2→3` 站点标点，右侧展示硬约束校验徽章、分时段通勤时间表、历史已保存行程切换与一键导出 `.md` 行程单，`vue-tsc` 与 `vite build` 零报错；
    * **实机联调**：验证未登录 `/api/map/itineraries*` 全部 `401` 拦截、Python 无内部 Token 返回 `403`、实连 `glm-4-flash-250414` 在周一场景自动剔除闭馆博物馆并按最短顺路顺序串联输出合法 JSON。
* **2026-12-24**：
  * 完成 V2 阶段与对话代码预览防密钥泄露全检并推送 GitHub `origin/main`（commit `0f86319`）。
  * **V3-1 图片画室与对话内生图双向联动收官（AC-07）**：
    * **Python 文生图执行核**：新增 `app/schemas/image.py`、`app/services/image_generator.py` 与 `POST /internal/v1/images/generate`（强制 `X-Internal-Token` 403 校验），兼容智谱免费 `cogview-3-flash`（`1:1` 1024x1024 / `16:9` 1344x768 / `3:4` 864x1152）与标准 OpenAI/FLUX `/images/generations` 协议，自动下载上游临时 URL 转 Base64 回传，`pytest` **31/31** 全通过；
    * **Java 画廊持久化与对话同步**：新增 `GeneratedImage` 实体/Mapper、`ImageService` 与 `ImageController`（`/api/images/models`、`generate`、列表、HMAC 2h 签名保护文件流、删除），落盘本地 `storage/images/{userId}/` 并严格 `user_id` 隔离；打通 `ChatStreamService` 的 `enableImageGen` 分支与 `ChatSessionService` 历史消息 `image_ids_json` 还原，对话内生图经 SSE `event: image` 展示并自动同步汇入画廊，`mvn package` **42/42** 全通过；
    * **Vue 3 图片画室与对话生图入口**：完成 `ImagesView.vue`（模型选择、画幅切换、生成骨架动效、历史画廊网格含「来自对话」标识、灯箱大图、复制提示词、原图下载与删除）并在 `ChatView.vue` `+` 菜单接入「生成图片」开关与画幅快捷切换，`vue-tsc` 与 `vite build` 零报错；
    * **实机联调**：验证未登录访问 `/api/images*` 均返回 `401`、篡改图片签名返回 `403`、Python 无内部 Token 返回 `403`，实测智谱免费 `cogview-3-flash` 生成 `1344x768` PNG（160 KB）耗时 `8.8s` 一次跑通；修复 Java `WebClientConfig` 默认 256 KB 缓冲拦截大图问题（调大至 `20 MB`）与错误提示，收敛内置免费模型仅保留 `cogview-3-flash`，并全面打通「用户自带生图 API Key」多服务商共存路由（支持手填任意生图模型 ID、不覆盖当前激活对话源、画室常驻「配置生图 API」入口并分组展示，`pytest` 32/32、`mvn package` 43/43）。
* **2026-12-25**：
  * **V3-2 联网搜索、个人偏好记忆与插件 / MCP / `SKILL.md` 扩展中心收官（AC-04 / AC-08，YuuEv 全部产品阶段圆满完成）**：
    * **Java 扩展中心与对话来源持久化**：新增 `ExtensionService`、`ExtensionController`（`GET /api/extensions` 游客只读 7 项内置目录 + 登录态热启停/增删改 + `POST /api/extensions/mcp/probe`），在 `ChatStreamService` 接入内置插件热启停校验（停用 `web_search`/`image_gen`/`vision_read` 即时生效）、动态下发已启用的 `active_skills` 全文与 `mcp_servers`、全量捕获并落库 `chat_message.sources_json` 并在历史会话自动还原，`mvn package` **49/49** 全通过；
    * **Python 动态工具路由、通用联网检索与 MCP 运行时**：新增 `app/services/extension_runtime.py`、`app/routers/extensions.py`（强制 `X-Internal-Token` 403 校验），扩展 `web_search.py` 实现免 Key 正规多源实时联网检索（移除被反爬投毒的 Bing HTML 抓取，改为 GitHub Trending/Search API + Google News 官方中文 RSS + 维基百科官方 API + Hacker News API + 防投毒相关性过滤，并兼容可选免费额度的 Tavily / 博查 API Key），在 `chat_streamer.py` 中实现动态工具路由（日常闲聊零工具 Schema 注入）、联网 `sources` SSE 事件流与编号引用、`SKILL.md` 上下文注入及自定义 MCP Streamable HTTP / JSON-RPC 2.0 探测与按需调用，`pytest` **39/39** 全通过；
    * **Vue 3 扩展中心、个人偏好记忆与对话联动**：完成 `ExtensionsView.vue`（内置工具热启停开关 / 自定义 MCP 接入与实时工具探测 / `SKILL.md` 编辑与实时预览及一键去对话召唤）、`PreferenceMemoryModal.vue`（侧边栏与账户菜单入口，修改昵称与长期偏好即时注入对话及地图探索），并在 `ChatView.vue` `+` 菜单接入「联网实时搜索」开关、「召唤 `@Skill` 技能」（支持输入框键入 `@` 快捷联想）及回复下方可点击参考来源角标，`vue-tsc` 与 `vite build` 零报错；同步修复了对话切回自动贴底滚动与代码块「复制」文案。
  * **体验优化：左下角极简化与个人「用量统计」弹窗**：
    * 清理 `WorkspaceShell.vue` 左下角账号按钮下方繁琐的 `tok` 计数小字，保持头像 + 昵称单行极简视觉；在左下角账户弹出菜单中新增「用量统计」入口；
    * 新增 Java 鉴权接口 `GET /api/user/usage?days=1|7|30|0`（`UserUsageController` / `UserUsageService` / `UsageStatsVO`），零改表汇总输入/输出 Token、活跃会话与回复轮次、画室与对话生图数、地图收藏/行程沉淀、今日 24 小时 / 近 7 天 / 近 30 天 / 全部趋势及对话/生图模型分布；
    * 新增 Vue 极简黑白灰双主题 `UsageStatsModal.vue`（时间筛选胶囊、4 项指标卡片与输入输出占比条、可交互堆叠柱状趋势图、对话与生图模型分布排行）。
  * **扩展中心升级：技能包（`.md`/`.zip`）与 MCP JSON 导入导出 + 精选模板库**：
    * 新增 Java `ExtensionPackageService` 与 `ExtensionController` 导入导出接口（`POST /api/extensions/import/skill`、`POST /api/extensions/import/mcp`、`GET /api/extensions/{id}/export?format=md|zip`、`GET /api/extensions/export/mcp`），支持 YAML frontmatter 解析、`.zip` 附带 `references/*.md` 合并与无损回导、`mcpServers` JSON 批量导入及本地 `stdio` 条目安全跳过提示；
    * 升级 Python `extension_runtime.py`：单技能注入预算提升至 12,000 字符以完整保留技能包参考资料，新增有状态 Streamable HTTP MCP `Mcp-Session-Id` 握手回退机制，`pytest` **41/41** 全通过；
    * 新增前端 `ExtensionImportModal.vue`（拖拽上传 `.md`/`.zip` + `.json` 加载/粘贴 + 覆盖选项 + 逐条导入/跳过报告）与 `extensionTemplates.ts`（内置实测免 Key 可连通的 Context7 / DeepWiki 公开 MCP 模板与 4 项精选 Skill 模板，支持一键安装与 `.md`/`.zip`/`.json` 导出）。
  * **体验优化：对话空态极简升级与「Y 粒子波动球」**：
    * 新增纯 Canvas 60fps 组件 `YuuEvOrb.vue`（银白冷灰/炭灰水墨双主题极简风），内置同心呼吸涟漪、双层有机波动圆环、圆形粒子星场与居中几何大写 `Y`，支持鼠标靠近粒子微扰动、点击水波纹及输入框聚焦/打字/语音倾听联动呼吸；
    * 重构 `ChatView.vue` 空态构图：移除副标题与服务健康状态条，仅保留「`Y` 粒子波动球 + 今天想探索哪里，或聊聊什么？ + 输入框」整体垂直居中呈现，发消息后平滑切换至底部输入与消息流。
  * **体验优化：删除对话二次确认与归档聊天闭环**：
    * 同步升级 `sql/init_schema.sql`、`docs/database.md` 与本机 MySQL 8.0 实库，为 `chat_session` 新增 `is_archived` 列及联合索引（零数据丢失）；
    * 扩展 Java `ChatController` / `ChatSessionService` / `ChatStreamService`：`GET /api/chat/sessions?archived=false|true` 区分主列表与归档列表，`PATCH /api/chat/sessions/{id}` 支持归档（自动清除置顶）与恢复，继续在已归档会话发消息自动恢复回主列表；
    * 升级 `WorkspaceShell.vue` 会话行悬停改为极简 `···` 浮动菜单（置顶/重命名/归档/删除），左下角账户菜单新增「已归档对话」入口，并新增 `ArchivedChatsModal.vue`（搜索/查看/恢复/删除）与 `DeleteSessionModal.vue`（防误删二次确认 + 一键改为归档）。
  * **核心能力升级：三层跨会话记忆库 + 单会话上下文自动滚动压缩**：
    * **数据层与文档同步**：升级 `sql/init_schema.sql`、`docs/database.md`、`docs/api.md` 与本机 MySQL 8.0 实库（10 张表），新增 `user_memory` 长期结构化记忆表（`PROFILE/PREFERENCE/PROJECT/FACT`，单用户 60 条上限、`user_id` 严格隔离）并在 `chat_session` 新增 `context_summary` 与 `summary_until_msg_id` 滚动摘要水位列；
    * **Python 记忆与摘要核**：新增 `app/schemas/memory.py`、`app/services/memory_engine.py`、`app/routers/memory.py`（`POST /internal/v1/memory/extract` 与 `/compress-context`，强制 `X-Internal-Token` 403 校验），支持结构化记忆增量提炼（`add/update` 去重）与保留决策/代码/约束的滚动上下文压缩（含超时降级兜底），并升级 `chat_streamer.py` 三层记忆分层注入，`pytest` **45/45** 全通过；
    * **Java 记忆中台与跨会话本库检索**：新增 `UserMemoryService`、`ContextCompressionService`、`UserMemoryController`（`/api/user/memories*`）与 `POST /api/chat/sessions/{id}/compress`，在 `BuiltinExtensionService` 新增内置插件开关 `memory_recall` 与 `memory_auto_save`（默认启用），实现 Java 端按 `user_id` 强隔离的跨会话历史库检索（覆盖活跃与已归档会话、跳过寒暄、输出带 `sessionId` 的可跳转来源）、单会话阈值触发（≥16 条或 ≥12,000 字且 ≥8 条）滚动压缩（保留最近 6 条原文）、编辑重发跨水位自动重置摘要，以及游客与无痕临时对话零读写隔离，`mvn package` **65/65** 全通过；
    * **Vue 3「个人记忆库」与上下文压缩交互**：将 `PreferenceMemoryModal.vue` 升级为双标签「个人记忆库」（顶部直连跨会话历史检索 & 自动提炼开关 + 长期记忆增删改查/分类筛选/启停/跳转来源会话/清空确认 + 原长期偏好指令），在 `WorkspaceShell.vue` 顶栏新增「已压缩上下文 / 压缩上下文」摘要查看与手动触发浮层，在 `ChatView.vue` 来源栏支持点击「记忆库 · 会话名」胶囊直接跳转回原历史会话，新增输入框 `/` 快捷指令菜单（`/compact [保留重点]`、`/memory`、`/new`）以及消息流内可折叠「以上较早对话已压缩为上下文摘要」分界线（自动压缩与手动 `/compact` 实时浮现），`vue-tsc` 与 `vite build` 零报错。
  * **核心能力升级：无头浏览器自主操控代理（Browser Use）与右侧实时截图直播**：
    * **Python 无头浏览器执行核**：安装 `playwright==1.66.1` 并直接复用本机系统 Chrome（回退 Edge，免下载 150MB 浏览器内核），新增 `app/services/browser_agent.py` 实现必应中文默认搜索、最多 12 步 ReAct 多步操作（`search/open_url/click/type/scroll/back/finish`）、视口 DOM 交互元素自动编号 `[1]..[60]`（纯文本模型即可精准操控）、全链路 SSRF 内网地址与重定向拦截、验证码/登录墙/支付页安全暂停护栏及 JPEG 轻量截图实时流式 `browser_frame` 推送，`pytest` **49/49** 全通过；
    * **Java 内置插件与控制流**：在 `BuiltinExtensionService` 新增内置插件 `browser_use` 与内置技能 `browser_operator`（内置目录共 11 项：8 插件 + 3 技能），在 `ChatStreamService` 强制校验登录态与插件启停并透传 `browser_frame` 实时帧（仅实时直播不膨胀数据库，最终文本回复与真实访问来源正常落库），`mvn package` **66/66** 全通过；
    * **Vue 3 右侧实时浏览器直播抽屉**：新增可拖拽调宽/全屏的 `BrowserLiveDrawer.vue`（模拟地址栏、状态脉冲点、步数计数器、点击位置呼吸光圈高亮标注、步骤时间轴回看、操作理由轨迹与一键「停止」中止），并在 `ChatView.vue` `+` 菜单、`/` 指令（`/browser`）及 `@browser_operator` 技能召唤中打通一键激活，`vue-tsc` 与 `vite build` 零报错。
  * **原创桌面宠物「Yuu 酱」全局接入、折叠菜单重构与头顶直聊闭环**：
    * **资产与动作编排**：原创 12 姿态全彩二次元 Q 版银白星夜女仆（8 主姿态 + `idle-blink` 眨眼帧 + 4 组拟人过渡原画 `yawn`/`stretch`/`eureka`/`curtsy`），精细化 Canvas 呆毛与裙摆微风飘动（无躯干畸变）、多段拟人过渡连招（入睡前揉眼打哈欠 / 起床伸懒腰行礼）及拖拽快甩满屏撞墙弹性物理；
    * **轻量化宠物直聊后端**：新增 Python `POST /internal/v1/pet/chat`（强制 `X-Internal-Token` 403 校验，结构化输出 `{reply, mood}` 与情绪词兜底，`pytest` **52/52** 全通过）与 Java `POST /api/pet/chat`（游客 IP 每日 30 次 Redis 限流、零写库、优先高速免费 `glm-4-flash-250414` 并回退用户激活源、登录态注入昵称与偏好，`mvn package` **70/70** 全通过）；
    * **前端极简折叠菜单、Y 字变身器收起与全局联动**：借鉴 `dsh-pet` 精简交互，将右键菜单收敛为 6 行（`和 Yuu 酱聊天 (T)` / `动作 ▸` 折叠子菜单 / 智能 `去睡觉·叫醒起来 (Z)` / `碎碎念一句` / `设置 ▸` 折叠子菜单 / `收起为 Y 变身器`），新增纯矢量星夜银白风神光棒变身器 `YuuSparklence.vue`（收起时平滑合翼待机并跨刷新记忆状态，悬停微张蓄能，点击展开 Y 字双翼 + 十字星芒 + 同心光波召唤 Yuu 酱提裙登场，无声纯视觉），新增头顶悬浮直聊面板（`localStorage` 保留最近 20 条、按返回 `mood` 自动演绎情绪动作、睡眠/收起/直聊期间互不打扰），正式挂载至 `WorkspaceShell.vue` 全局默认显示在右下角并与主对话 `chatStore` AI 状态实时联动，同时在左下角账户弹出菜单提供「桌面宠物 · Yuu 酱」总开关，`vue-tsc` 与 `vite build` 零报错。
* **2026-12-26**：
  * **交互与冬日氛围精修**：
    * 修复桌面宠物拖拽跟手卡顿与抛掷贴地突兀问题（剥离外层容器对 `left`/`top` 的 CSS 过渡、飞抛态跳过切片飘动、调优抛掷阈值与角速度阻尼）；
    * 首页空态升级为星夜天幕 + 点阵网格 + 水平地平线 + 金属渐变 `Y` 与双轨微星 + 磨砂顶高光输入栏，并根治高分屏（125%/150% DPR）下 Canvas 矩阵重置导致的偏移问题；
    * 新增全局星夜落雪交互层 `GlobalSnowfall.vue`（纯雪花撞击积雪无雾化、输入栏/卡片/左侧导航/底部全宽分档限高、精准物理接触鼠标扫雪飞散、Yuu 酱发箍弧线落雪彩蛋与左下角雪花总开关），新增 `ComposerFrostOverlay.vue` 实现对话框四角羽状冰花与白霜颗粒渐进结霜、打字哈气融霜、鼠标局部擦霜复冻及 Yuu 酱四性格结霜彩蛋，并将模型/思考强度/`+` 浮层 `Teleport` 至 `z-[60]` 彻底避免积雪遮挡。
  * **桌面宠物「Yuu 酱」换装衣橱、双层头饰与四套性格语气**：
    * **服装与资产**：在原有 13 帧（12 姿态 + 自然眨眼）「银白星夜女仆」基础上，全量补齐「冬日星雪斗篷」（`/pet/yuu-winter/`，完整 13 帧）与「星夜学院制服」（`/pet/yuu-academy/`，原生双马尾完整 13 帧），三套服装共 **39 帧**纯手绘立绘全部经绿幕抠图去溢色与脚底/双眼像素基线对齐，完整支持全套 12 动作与拟人连招；
    * **双层 Canvas 混搭头饰**：新增 `yuuHeadwearRenderer.ts` 支持 7 款头饰/发型（默认原配 / 丝带高双马尾 / 蕾丝星夜猫耳 / 星夜冰晶皇冠 / 暖冬星夜贝雷帽 / 软萌垂耳兔耳 / 细框圆眼镜），按前/后图层随 60fps 呼吸与晃动贴合渲染、入睡自动隐藏；
    * **四套性格语气前后端贯通**：扩展 `POST /api/pet/chat` 与 `POST /internal/v1/pet/chat` 支持 `persona ∈ {maid, tsundere, cute, roast}`（温柔女仆 / 傲娇小督军 / 元气软萌系 / 毒舌吐槽役），同步贯通桌面所有本地台词与 AI 实时闲聊，并在右键菜单新增「换装衣橱 (`W`)」三标签悬浮衣橱面板，跨刷新持久化（`pytest` **53/53**、`mvn package` **70/70**、`vue-tsc` + `vite build` 零报错）。
  * **本地免费离线语音输入重构（`SenseVoiceSmall int8` + 实时声波录音栏）**：
    * **Python 离线识别核**：引入 `sherpa-onnx` 与阿里开源 `SenseVoiceSmall int8` 量化模型（权重置于 gitignore 的 `storage/models/asr/sense-voice-int8/`），新增 `POST /internal/v1/audio/transcribe`（强制 `X-Internal-Token` 403 校验，异步 `ffmpeg` 内存管道转码 WebM/Ogg/MP4/WAV 至 16kHz 单声道，自带中英文自动标点，`pytest` **58/58** 全通过）；
    * **Java 音频转写网关**：新增 `AudioTranscribeService`、`AudioTranscribeVO` 与 `POST /api/chat/transcribe`（10MB 限制、音频格式校验、游客 IP 每日 800 分片 Redis 限流、零写库，`mvn package` **74/74** 全通过）；
    * **Vue 3 极简边说边转声波录音交互**：移除易受外网/代理中断的 `Web Speech API`，新增 `VoiceRecorderBar.vue` 并集成至 `ChatView.vue`，采用 Web Audio 16kHz PCM 实时采集（0.35s 前置缓冲防吞首字、~0.7s 滚动实时上屏、停顿 1.15s 自动断句锁定、持续开麦直至再次点击麦克风/停麦/发消息）+ `AnalyserNode` 60fps 滚动声波条、全场景中文错误提示与首页 `Y` 粒子波动球联动（`vue-tsc` + `vite build` 零报错）。
