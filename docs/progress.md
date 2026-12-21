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
| **第三阶段：编码交付** | V1 ~ V4 渐进式实现、离线消融实验与复试复盘手册 | 未开始 | `frontend/`、`backend-java/`、`ai-engine-python/`、`eval/` |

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
