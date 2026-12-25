export interface McpTemplateItem {
  code: string
  name: string
  description: string
  endpointUrl: string
  badge: string
  prefillOnly?: boolean
}

export interface SkillTemplateItem {
  code: string
  name: string
  description: string
  tag: string
  markdown: string
}

export const CURATED_MCP_TEMPLATES: McpTemplateItem[] = [
  {
    code: 'context7',
    name: 'Context7 文档检索',
    description: '实时拉取 Vue、Spring Boot、FastAPI、Tailwind 等主流开源库最新官方文档，减少过时 API 幻觉。',
    endpointUrl: 'https://mcp.context7.com/mcp',
    badge: '公开免 Key',
  },
  {
    code: 'deepwiki',
    name: 'DeepWiki 仓库解读',
    description: '读取任意 GitHub 公开仓库的目录结构、架构文档与源码问答，适合快速上手陌生开源项目。',
    endpointUrl: 'https://mcp.deepwiki.com/mcp',
    badge: '公开免 Key',
  },
  {
    code: 'local_fastmcp',
    name: '本地 HTTP MCP 网关',
    description: '接入本机运行的 Python FastMCP 或 stdio-to-HTTP 桥接服务，适合自定义本地工具链。',
    endpointUrl: 'http://127.0.0.1:8002/mcp',
    badge: '自定义填参',
    prefillOnly: true,
  },
]

export const CURATED_SKILL_TEMPLATES: SkillTemplateItem[] = [
  {
    code: 'code_reviewer',
    name: '代码审查专家',
    description: '按安全、边界条件、性能与可维护性四维清单审查代码，并给出最小可复制补丁。',
    tag: '工程开发',
    markdown: `# Skill: 代码审查专家
- 审查维度：依次检查 1）安全漏洞（注入/XSS/越权/硬编码密钥）2）空值与并发边界 3）N+1 查询与内存瓶颈 4）命名与职责拆分。
- 分级标注：每条问题标注 \`[严重]\` / \`[建议]\` / \`[细节]\`，直指具体文件或代码行，拒绝泛泛而谈。
- 最小补丁：对每个严重问题给出可直接替换的最小修改片段，不擅自重写无关代码。`,
  },
  {
    code: 'paper_polisher',
    name: '论文润色与答辩审稿',
    description: '模拟审稿人与答辩专家视角，检查论证闭环、润色学术表达并预判高频追问。',
    tag: '学术写作',
    markdown: `# Skill: 论文润色与答辩审稿
- 润色原则：保持原意与技术指标准确，消除口语化与冗余连接词，优先使用客观严谨的学术表达。
- 结构核查：指出摘要、引言、方法与实验结论之间的逻辑断层或缺少数据支撑的论断。
- 答辩演练：若用户要求模拟答辩，给出 3~5 个切中要害的评委追问，并为每题附一版简洁高分应答要点。`,
  },
  {
    code: 'minimal_ui_designer',
    name: '极简 UI/UX 架构师',
    description: '遵循高留白、单色克制层级与双主题对比度规范，输出清爽的前端界面改造方案。',
    tag: '界面设计',
    markdown: `# Skill: 极简 UI/UX 架构师
- 视觉规范：坚持去装饰、高留白、黑白灰主阶与单色细线条 SVG 图标，禁用花哨渐变与无关 Emoji。
- 信息层级：单屏只突出 1 个核心主操作，次要选项收进轻量弹出层，确保明暗双主题文字对比度充足。
- 交付方式：若涉及代码修改，直接给出规范的 Vue 3 + Tailwind CSS 片段，兼容移动端与桌面端布局。`,
  },
  {
    code: 'sql_perf_tuner',
    name: 'SQL 与后端性能调优',
    description: '结合索引最左前缀、回表开销、锁粒度与 Redis 缓存一致性，定位慢查询与并发瓶颈。',
    tag: '数据库',
    markdown: `# Skill: SQL 与后端性能调优
- 诊断路径：优先分析 \`WHERE\` / \`JOIN\` / \`ORDER BY\` 列的索引覆盖与最左前缀命中情况，指出隐式类型转换或函数导致的索引失效。
- 方案落地：给出具体的 \`ALTER TABLE ADD INDEX\` 或改写后 SQL，并量化说明对写放大与存储的权衡。
- 缓存与事务：涉及高并发读写时，明确说明事务边界、缓存 TTL 与双写一致性策略。`,
  },
]
