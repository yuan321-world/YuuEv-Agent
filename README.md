# YuuEv

> **交互式地图探索与插件化个人 Agent Web 系统**  
> 本科毕业设计参考题目：《基于插件化多智能体与多源信息融合的交互式地图探索与对话系统设计与实现》

YuuEv 是一款采用 **ChatGPT 极简克制美学**、支持明暗主题切换的个人智能体 Web 应用。后端采用 **Java（Spring Boot 3）控制中台 + Python（FastAPI + LangGraph）插件化执行核** 协同架构，笔记本纯调用外部 API 即可流畅运行，无需本地 GPU。

---

## 核心功能一览

前端聚焦 **4 个清爽核心入口**，并配套独立离线毕设评测脚本：

1. **极简对话（Chat）**：支持游客免登录直聊、完整认证闭环（自研滑块人机验证 + 免费 SMTP 邮箱验证码注册/找回密码 + JWT 双 Token 7 天记住登录态 + GitHub OAuth2）、接入任意 OpenAI 兼容 API 自动拉取 `/v1/models` 识别能力、四档推理强度滑块（`Off / Low / High / Max`）与思考链（CoT）折叠、附件提问、联网搜索、浏览器语音输入与 Stop 秒停。
2. **地图探索（Map Agent · 核心特色）**：集成高德地图 JS API 2.0 展示城市热门景点与地道餐厅；点击任意标点后 Agent 主动并行收集高德实时 POI 营业/人均、实时天气与多源口碑，输出推荐理由、必看/必点、真实避坑提醒与步行顺路搭配；勾选多点后经 **Java 确定性硬约束校验引擎** 与 Python 反思重排循环生成不绕路、不踩闭馆坑的串联行程并绘制折线与导出 Markdown。
3. **图片画室（Image Studio）**：选择已识别文生图模型与画幅比例（`1:1 / 16:9 / 3:4`）生图，并与对话内生图双向同步至个人历史画廊。
4. **插件与 Skill 中心（Plugins / MCP & `SKILL.md`）**：借鉴插件微内核思想，按需热启停内置工具、接入自定义 MCP 端点、管理 `SKILL.md` 技能规范（对话内 `@Skill` 召唤）与个人偏好记忆。
5. **毕设离线对比实验（`eval/`）**：纯 Python 离线脚本运行 3 组量化对比实验（地点推荐事实准确率、多点路线硬约束与通勤优化、动态工具路由省 Token），一键导出论文 CSV 与图表。

---

## 技术架构

| 层级 | 核心技术 | 职责边界 |
| :--- | :--- | :--- |
| **前端工作台** | Vue 3 + TypeScript + Vite + Tailwind CSS + 高德 JS API 2.0 | 极简 4 入口界面、明暗主题、地图标点折线交互、SSE 渲染 |
| **Java 控制中台** | JDK 17 + Spring Boot 3 + Spring Security + MyBatis-Plus | 认证与滑块验证、MySQL 单写入口、高德 Redis 缓存、路线硬约束校验、SSE 代理 |
| **Python 执行核** | Python 3.11 + FastAPI + Pydantic v2 + LangGraph | `/v1/models` 发现与推理适配、动态工具路由、Map Agent 反思规划、文生图与 MCP |
| **本地基础设施** | MySQL 8.0 + Redis 7（Docker Compose） | 9 张核心业务表持久化 + 验证码/白名单/高德结果缓存 |

---

## 项目文档索引

* 工程开发总规范：[AGENTS.md](./AGENTS.md)
* 需求验收与架构规划：[docs/architecture.md](./docs/architecture.md)
* 数据库与 Redis 详细设计：[docs/database.md](./docs/database.md)（建表 SQL：[sql/init_schema.sql](./sql/init_schema.sql)）
* REST / SSE 与内部接口契约：[docs/api.md](./docs/api.md)
* 阶段进度与决策追踪：[docs/progress.md](./docs/progress.md)

---

## 本地快速启动

### 1. 环境准备

* **Docker Desktop**（用于启动 MySQL 8.0 + Redis 7）
* **JDK 17** & **Maven 3.9+**
* **Python 3.11+**
* **Node.js 20+**

### 2. 配置环境变量

复制环境变量模板并按需填写你自己的免费 API / SMTP / 高德 / GitHub OAuth 参数：

```powershell
Copy-Item .env.example .env
```

> **GitHub 安全提醒**：`.env` 已被 `.gitignore` 严格忽略，切勿将真实密钥、邮箱授权码或数据库密码提交到远程仓库。

### 3. 启动本地 MySQL 8.0 与 Redis 7

```powershell
docker compose up -d
```

首次启动会自动执行 `sql/init_schema.sql`，初始化 `yuuev` 数据库及全部 9 张核心表。

### 4. 启动三端应用（V1 编码搭建完成后可用）

* **Java 控制中台（端口 `8080`）**：
  ```powershell
  cd backend-java
  mvn spring-boot:run
  ```
* **Python Agent 执行核（端口 `8001`）**：
  ```powershell
  cd ai-engine-python
  python -m venv .venv
  .\.venv\Scripts\Activate.ps1
  pip install -r requirements.txt
  uvicorn app.main:app --host 127.0.0.1 --port 8001 --reload
  ```
* **Vue 3 前端（端口 `5173`）**：
  ```powershell
  cd frontend
  npm install
  npm run dev
  ```

访问 `http://localhost:5173` 即可进入 YuuEv 工作台。

---

## 研发路线

* **V1**：认证闭环（滑块 + SMTP 邮箱码 + 双 Token + GitHub OAuth）+ 极简对话 + API 模型自动识别与四档推理滑块
* **V2**：交互式地图探索 Agent + 高德缓存 + Java 硬约束校验与多点串联路线规划
* **V3**：图片画室与画廊联动 + 插件/MCP 热插拔 + `SKILL.md` 扩展与偏好记忆
* **V4**：`eval/` 3 组毕设离线对比实验图表 + 项目核心技术复试复盘手册
