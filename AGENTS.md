# AGENTS.md — YuuEv 项目开发与协作总规范

> 本文档是 **YuuEv**（《基于插件化多智能体与多源信息融合的交互式地图探索与对话系统》）的唯一工程行为准则，后续所有代码与文档变更必须严格遵循。详细架构、库表与接口契约见 `docs/` 目录。

---

## 1. 技术栈约束（严格锁定，禁止随意引入冲突组件）

| 模块 | 锁定技术栈与版本 | 默认本地端口 |
| :--- | :--- | :---: |
| **前端 (`frontend/`)** | Vue 3 + TypeScript + Vite + Tailwind CSS (`darkMode: 'class'`) + Pinia + Vue Router + 高德地图 JS API 2.0 + Marked / KaTeX / Highlight.js / DOMPurify | `5173` |
| **Java 控制中台 (`backend-java/`)** | JDK 17 + Spring Boot 3.x + Spring Security (JWT 双 Token) + MyBatis-Plus + Spring Mail (SMTP) + WebClient | `8080` |
| **Python 执行核 (`ai-engine-python/`)** | Python 3.11+ + FastAPI + Uvicorn + Pydantic v2 + httpx + OpenAI Python SDK + LangGraph | `8001` |
| **数据与缓存** | MySQL 8.0 (`yuuev` 库，9 张核心表) + Redis 7（Docker Compose 本地启） | `3306` / `6379` |
| **毕设离线评测 (`eval/`)** | Python 3.11+ + pandas / matplotlib（纯离线脚本，严禁侵入用户端前端 UI） | — |

---

## 2. 目录结构约定

```text
project1/
├── AGENTS.md                 # 本开发规范（根目录唯一工程准则）
├── README.md                 # 项目简介与本地启动指南
├── docker-compose.yml        # MySQL 8.0 + Redis 7 本地依赖编排
├── .env.example              # 环境变量模板（可提交 GitHub；真实 .env 严禁入库）
├── .gitignore                # Git 忽略与防密钥泄露规则
├── docs/
│   ├── architecture.md       # 需求验收 (AC-01~AC-10)、架构与 V1~V4 路线
│   ├── database.md           # MySQL 9 表详细设计 + Redis 7 键值规范
│   ├── api.md                # 对外 REST/SSE + Java-Python 内部契约
│   └── progress.md           # 里程碑进度与决策变更记录
├── sql/
│   └── init_schema.sql       # MySQL 8.0 完整建表脚本（Docker 自动挂载）
├── frontend/                 # Vue 3 + TS 极简前端（4 入口：对话/地图探索/图片/插件与Skill）
├── backend-java/             # Spring Boot 3 控制网关、认证、高德缓存、硬约束校验、MySQL 单写入口
├── ai-engine-python/         # FastAPI 插件化 Agent 执行核（模型发现/推理适配/Map Agent/生图/MCP）
├── eval/                     # 毕设 3 组离线对比实验数据集、评测脚本与图表导出
└── storage/                  # 本地运行期生成图片与临时附件目录（已 gitignore）
```

---

## 3. 核心编码规范

### 3.1 前端 (`frontend/`)
* 全量使用 `<script setup lang="ts">`，禁止在业务代码中滥用 `any`。
* 坚持 **ChatGPT 极简克制美学**：单色细线条 SVG 图标、高留白、去卡片化对话流、禁止在界面堆砌装饰性 Emoji；所有页面必须完整兼容 `light` / `dark` 双主题（Tailwind `dark:` 类）。
* 统一封装请求与 SSE 客户端：自动携带 `Authorization: Bearer`；收到 `40100` 时自动调用 `/api/auth/refresh` 静默续期一次并重试；流式对话必须绑定 `AbortController` 并同步调用 `/api/chat/stop/{requestId}`。
* Markdown 与公式渲染结果必须经 **DOMPurify** 清洗后输出，防范 XSS。

### 3.2 Java 控制中台 (`backend-java/`)
* 严格分层：`controller`（仅参数校验与响应包装）→ `service`（业务逻辑、事务与校验）→ `mapper`（MyBatis-Plus 数据访问），配套 `entity` / `dto` / `vo` / `security` / `client` / `config`。
* 统一使用构造器注入（禁止字段 `@Autowired`），全局异常由 `@RestControllerAdvice` 统一映射为 `Result<T>` 错误码（见 `docs/api.md`）。
* **单写原则**：Java 是 MySQL 8.0 的唯一读写入口，所有业务表事务与数据归属权校验（`user_id` 隔离）必须在 Java 端完成。
* 外部高德 API 调用必须经过 Java 封装层并先查 Redis 缓存（POI 24h、天气 30m、路径矩阵 24h）。

### 3.3 Python 执行核 (`ai-engine-python/`)
* 全链路使用 `async/await` 异步 IO（`httpx.AsyncClient`、`StreamingResponse`），严禁在 FastAPI 协程中调用阻塞式同步网络库。
* 所有入参、出参与 LLM 结构化输出均使用 **Pydantic v2** 强类型定义；禁止直连 MySQL，所需真实数据与硬约束校验结果由 Java 传入或通过内部契约回调。
* **推理强度四档映射**：统一接收 `reasoning_effort ∈ {none, low, high, xhigh}`，并在模型适配层兼容主流 OpenAI 端点参数；模型不支持推理时自动降级并跳过参数透传。
* **动态工具路由原则**：按请求意图与用户启用的插件列表按需装配工具定义，禁止向日常闲聊请求全量注入工具 Schema。

---

## 4. 接口与数据规范

* 对外接口路径、方法、错误码与 SSE 事件帧（`status` / `cot` / `token` / `sources` / `image` / `done`）严格以 `docs/api.md` 为准；严禁擅自更改返回包装结构 `Result<T>`。
* 数据表字段、索引与 Redis Key 前缀/TTL 严格以 `docs/database.md` 与 `sql/init_schema.sql` 为准；新增或修改表字段必须先同步更新这两份文件。
* 游客模式（未登录）仅允许有限轮数基础对话、浏览地图与临时 API 试跑，**严禁将游客对话或临时 API Key 落库 MySQL**。

---

## 5. 安全与 GitHub 同步合规要求

1. **严禁密钥泄露到 GitHub**：
   * `.env`、`application-local.yml`、`*.key`、`*.pem` 及本地运行数据目录已在 `.gitignore` 中排除；**严禁在代码、配置文件、测试或文档中硬编码任何真实 API Key、数据库密码、SMTP 授权码、GitHub OAuth Secret 或高德 Key**。
   * 每次 `git push` 前必须检查 `git status` 与 `git diff`，确认无敏感凭据进入暂存区。
2. **数据与传输安全**：
   * `user_api_provider.api_key_encrypted` 入库必须使用 `AES-256-GCM` 加密，接口返回仅展示脱敏掩码，禁止在任何日志中打印明文 Key。
   * 用户密码必须使用 `BCrypt` 加盐哈希；发邮箱验证码与登录前强制校验 Redis 60 秒一次性滑块 `captchaToken`。
   * JWT Access Token 短期有效（默认 2 小时），Refresh Token 仅通过 `HttpOnly; SameSite=Lax` Cookie 传输并受 Redis 白名单管控，退出或重置密码立即吊销。
   * Java ↔ Python 内部接口（`/internal/v1/*`、`/internal/java/*`）强制校验请求头 `X-Internal-Token`，校验失败一律返回 `403`。

---

## 6. AI 协作与 Git 工作流

* **先商量、后动手**：需求变更、方案选型或跨模块改造前先对齐确认，再执行写文件与编码。
* **渐进式交付**：严格按 `docs/architecture.md` 定义的 `V1 → V2 → V3 → V4` 阶段推进，不提前引入阶段外的冗余功能。
* **文档强同步**：凡涉及架构调整、表结构变更、接口增改或阶段完成，必须在同一提交周期内同步更新 `docs/architecture.md`、`docs/database.md`、`docs/api.md`、`sql/init_schema.sql` 与 `docs/progress.md`。
* **Git 提交规范**：采用 Conventional Commits，提交信息清晰简洁：
  * `feat(auth): 实现滑块人机验证与邮箱验证码注册`
  * `fix(map): 修复闭馆日硬约束校验跨周判断边界`
  * `docs(api): 同步地图探索 SSE 事件字段说明`
  * `test(eval): 补充路线规划硬约束消融对比脚本`
  * `chore(docker): 更新本地 MySQL 初始化挂载配置`
* 禁止对 `main` 分支执行 `git push --force`；大型模块开发建议使用独立特性分支合并。

---

## 7. 测试与验收标准

每个阶段交付必须通过以下自动化验证，并满足 `docs/architecture.md` 中对应 `AC-01 ~ AC-10` 条目：

* **Java 后端**：`mvn test` 全部通过；核心覆盖滑块与认证鉴权、API Key 加解密、Redis 高德缓存命中与 **行程硬约束校验引擎**（闭馆日冲突、超预算、通勤超时边界用例）。
* **Python 引擎**：`pytest` 全部通过；核心覆盖 `/v1/models` 能力打标、四档推理参数适配、动态工具路由选型及 Map Agent 结构化输出解析。
* **Vue 前端**：`npm run type-check`（`vue-tsc --noEmit`）与 `npm run build` 零报错；人工验证明暗主题与核心交互流无控制台报错。
* **离线评测（V4）**：`eval/` 下 3 组对比实验可独立复现并输出标准化 CSV/JSON 与论文高清图表。
