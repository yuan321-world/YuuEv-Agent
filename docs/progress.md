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
| **第三阶段：编码交付** | V2 交互式地图探索与硬约束行程规划（AC-04 ~ AC-06）；V3 ~ V4 | 待开始 | **V1 里程碑全部收官**，下一阶段进入 V2 地图探索（高德缓存 + Map Agent + 硬约束校验） |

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
