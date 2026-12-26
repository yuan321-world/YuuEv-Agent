<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import {
  exportMcpJsonFileApi,
  exportSkillFileApi,
  probeMcpApi,
  type ExtensionImportResultVO,
  type ExtensionVO,
  type McpProbeVO,
} from '@/api/extensions'
import ExtensionImportModal, {
  type ImportModalTab,
} from '@/components/extensions/ExtensionImportModal.vue'
import { useAuthStore } from '@/stores/auth'
import { useChatStore } from '@/stores/chat'
import { useExtensionStore } from '@/stores/extensions'
import {
  CURATED_MCP_TEMPLATES,
  CURATED_SKILL_TEMPLATES,
  type McpTemplateItem,
  type SkillTemplateItem,
} from '@/utils/extensionTemplates'
import { renderSafeMarkdown } from '@/utils/markdown'

type TabKey = 'PLUGIN' | 'MCP' | 'SKILL'

const router = useRouter()
const authStore = useAuthStore()
const chatStore = useChatStore()
const extensionStore = useExtensionStore()

const activeTab = ref<TabKey>('PLUGIN')
const busyId = ref<number | null>(null)
const bannerError = ref<string | null>(null)
const bannerNotice = ref<string | null>(null)

// MCP probe results keyed by extension id
const probeResults = ref<Record<number, McpProbeVO>>({})
const probingId = ref<number | null>(null)
const exportingKey = ref<string | null>(null)
const installingTemplateCode = ref<string | null>(null)

// Import modal state
const importModalOpen = ref(false)
const importInitialTab = ref<ImportModalTab>('SKILL')

// Modal state for creating/editing MCP or SKILL
const editorOpen = ref(false)
const editorMode = ref<'MCP' | 'SKILL'>('SKILL')
const editingItem = ref<ExtensionVO | null>(null)
const formName = ref('')
const formCode = ref('')
const formDescription = ref('')
const formEndpointUrl = ref('')
const formHeadersJson = ref('')
const formSkillMarkdown = ref('')
const formEnabled = ref(true)
const skillPreviewMode = ref(false)
const formSaving = ref(false)
const formError = ref<string | null>(null)
const formProbeResult = ref<McpProbeVO | null>(null)
const formProbing = ref(false)

const SKILL_TEMPLATE = `# Skill: 技能名称
- 目标场景：说明在什么问题下遵循本技能规范。
- 事实与约束：列出必须遵守的准确性、格式或边界条件。
- 输出结构：规定分点、表格或代码块的呈现方式。`

const activeCounts = computed(() => ({
  pluginsEnabled: extensionStore.plugins.filter((p) => p.enabled).length,
  pluginsTotal: extensionStore.plugins.length,
  mcpEnabled: extensionStore.mcpServers.filter((m) => m.enabled).length,
  mcpTotal: extensionStore.mcpServers.length,
  skillsEnabled: extensionStore.skills.filter((s) => s.enabled).length,
  skillsTotal: extensionStore.skills.length,
}))

const installedMcpCodes = computed(() => new Set(extensionStore.mcpServers.map((m) => m.code)))
const installedSkillCodes = computed(() => new Set(extensionStore.skills.map((s) => s.code)))

const getReferenceCount = (item: ExtensionVO): number => {
  const raw = item.config?.referenceCount
  return typeof raw === 'number' && raw > 0 ? raw : 0
}

const renderedSkillPreview = computed(() => renderSafeMarkdown(formSkillMarkdown.value))

const clearBanners = (): void => {
  bannerError.value = null
  bannerNotice.value = null
}

const requireAuth = (): boolean => {
  if (!authStore.isAuthenticated) {
    authStore.openModal('login')
    return false
  }
  return true
}

const handleToggle = async (item: ExtensionVO): Promise<void> => {
  if (!requireAuth() || busyId.value === item.id) return
  clearBanners()
  busyId.value = item.id
  try {
    const updated = await extensionStore.toggleItem(item.id, !item.enabled)
    if (!updated.enabled) {
      if (updated.itemType === 'PLUGIN' && updated.code === 'image_gen') {
        chatStore.enableImageGen = false
      } else if (updated.itemType === 'PLUGIN' && updated.code === 'web_search') {
        chatStore.enableWebSearch = false
      } else if (updated.itemType === 'SKILL') {
        chatStore.removeSkillCode(updated.code)
      }
    }
    bannerNotice.value = `${updated.name} 已${updated.enabled ? '启用' : '停用'}`
  } catch (err: unknown) {
    bannerError.value = err instanceof Error ? err.message : '更新状态失败'
  } finally {
    busyId.value = null
  }
}

const openCreateModal = (mode: 'MCP' | 'SKILL'): void => {
  if (!requireAuth()) return
  editorMode.value = mode
  editingItem.value = null
  formName.value = ''
  formCode.value = ''
  formDescription.value = ''
  formEndpointUrl.value = ''
  formHeadersJson.value = ''
  formSkillMarkdown.value = mode === 'SKILL' ? SKILL_TEMPLATE : ''
  formEnabled.value = true
  skillPreviewMode.value = false
  formError.value = null
  formProbeResult.value = null
  editorOpen.value = true
}

const openEditModal = (item: ExtensionVO): void => {
  if (!requireAuth()) return
  editorMode.value = item.itemType === 'MCP' ? 'MCP' : 'SKILL'
  editingItem.value = item
  formName.value = item.name
  formCode.value = item.code
  formDescription.value = item.description ?? ''
  formEndpointUrl.value =
    typeof item.config?.endpointUrl === 'string' ? item.config.endpointUrl : ''
  const rawHeaders = item.config?.headers
  formHeadersJson.value =
    rawHeaders && typeof rawHeaders === 'object' && Object.keys(rawHeaders).length > 0
      ? JSON.stringify(rawHeaders, null, 2)
      : ''
  formSkillMarkdown.value = item.skillMarkdown ?? ''
  formEnabled.value = item.enabled
  skillPreviewMode.value = false
  formError.value = null
  formProbeResult.value = null
  editorOpen.value = true
}

const parseOptionalHeaders = (): Record<string, string> | null => {
  const raw = formHeadersJson.value.trim()
  if (!raw) return {}
  try {
    const parsed: unknown = JSON.parse(raw)
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
      formError.value = '自定义请求头必须为 JSON 对象，例如 {"Authorization": "Bearer ..."}'
      return null
    }
    const out: Record<string, string> = {}
    for (const [k, v] of Object.entries(parsed as Record<string, unknown>)) {
      if (k.trim() && v !== undefined && v !== null) {
        out[k.trim()] = String(v)
      }
    }
    return out
  } catch {
    formError.value = '自定义请求头 JSON 格式有误'
    return null
  }
}

const handleProbeInForm = async (): Promise<void> => {
  formError.value = null
  formProbeResult.value = null
  const url = formEndpointUrl.value.trim()
  if (!url) {
    formError.value = '请先输入 MCP Endpoint URL'
    return
  }
  const headers = parseOptionalHeaders()
  if (headers === null) return

  formProbing.value = true
  try {
    formProbeResult.value = await probeMcpApi(url, headers)
  } catch (err: unknown) {
    formError.value = err instanceof Error ? err.message : '探测 MCP 端点失败'
  } finally {
    formProbing.value = false
  }
}

const handleProbeRow = async (item: ExtensionVO): Promise<void> => {
  if (!requireAuth()) return
  const url = typeof item.config?.endpointUrl === 'string' ? item.config.endpointUrl : ''
  if (!url) return
  probingId.value = item.id
  clearBanners()
  try {
    const headers: Record<string, string> = {}
    if (item.config?.headers && typeof item.config.headers === 'object') {
      for (const [k, v] of Object.entries(item.config.headers as Record<string, unknown>)) {
        if (v !== null && v !== undefined) headers[k] = String(v)
      }
    }
    const res = await probeMcpApi(url, headers)
    probeResults.value = { ...probeResults.value, [item.id]: res }
  } catch (err: unknown) {
    bannerError.value = err instanceof Error ? err.message : '探测 MCP 端点失败'
  } finally {
    probingId.value = null
  }
}

const handleSaveEditor = async (): Promise<void> => {
  formError.value = null
  const name = formName.value.trim()
  if (!name) {
    formError.value = '请填写名称'
    return
  }

  let config: Record<string, unknown> | undefined
  if (editorMode.value === 'MCP') {
    const endpointUrl = formEndpointUrl.value.trim()
    if (!endpointUrl.startsWith('http://') && !endpointUrl.startsWith('https://')) {
      formError.value = 'Endpoint URL 必须以 http:// 或 https:// 开头'
      return
    }
    const headers = parseOptionalHeaders()
    if (headers === null) return
    config = Object.keys(headers).length > 0 ? { endpointUrl, headers } : { endpointUrl }
  } else {
    if (!formSkillMarkdown.value.trim()) {
      formError.value = 'SKILL.md 内容不能为空'
      return
    }
  }

  formSaving.value = true
  try {
    await extensionStore.saveItem(
      {
        itemType: editorMode.value,
        code: formCode.value.trim() || undefined,
        name,
        description: formDescription.value.trim(),
        enabled: formEnabled.value,
        config,
        skillMarkdown: editorMode.value === 'SKILL' ? formSkillMarkdown.value.trim() : undefined,
      },
      editingItem.value?.id
    )
    editorOpen.value = false
    bannerNotice.value = editingItem.value ? `已更新 ${name}` : `已添加 ${name}`
  } catch (err: unknown) {
    formError.value = err instanceof Error ? err.message : '保存失败'
  } finally {
    formSaving.value = false
  }
}

const handleDelete = async (item: ExtensionVO): Promise<void> => {
  if (!requireAuth() || item.builtin || busyId.value === item.id) return
  clearBanners()
  busyId.value = item.id
  try {
    await extensionStore.removeItem(item.id)
    bannerNotice.value = `已删除 ${item.name}`
  } catch (err: unknown) {
    bannerError.value = err instanceof Error ? err.message : '删除失败'
  } finally {
    busyId.value = null
  }
}

const handleUseSkillInChat = async (skill: ExtensionVO): Promise<void> => {
  if (!skill.enabled) {
    if (!requireAuth()) return
    await extensionStore.toggleItem(skill.id, true)
  }
  chatStore.activateSkill(skill.code)
  await router.push('/chat')
}

const openImportModal = (tab?: ImportModalTab): void => {
  if (!requireAuth()) return
  clearBanners()
  importInitialTab.value = tab ?? (activeTab.value === 'MCP' ? 'MCP' : 'SKILL')
  importModalOpen.value = true
}

const handleImported = async (
  res: ExtensionImportResultVO,
  tab: ImportModalTab
): Promise<void> => {
  await extensionStore.loadExtensions()
  activeTab.value = tab
  if (res.imported.length > 0) {
    bannerNotice.value = `已导入 ${res.imported.length} 项${tab === 'MCP' ? ' MCP 扩展' : ' SKILL.md 技能'}${res.skipped.length > 0 ? `（跳过 ${res.skipped.length} 项）` : ''}`
  }
}

const handleExportSkill = async (skill: ExtensionVO, format: 'md' | 'zip'): Promise<void> => {
  if (!requireAuth()) return
  const key = `skill-${skill.id}-${format}`
  if (exportingKey.value === key) return
  clearBanners()
  exportingKey.value = key
  try {
    const filename = await exportSkillFileApi(skill.id, skill.code, format)
    bannerNotice.value = `已导出技能文件：${filename}`
  } catch (err: unknown) {
    bannerError.value = err instanceof Error ? err.message : '导出技能失败'
  } finally {
    exportingKey.value = null
  }
}

const handleExportAllMcp = async (): Promise<void> => {
  if (!requireAuth() || exportingKey.value === 'mcp-all') return
  clearBanners()
  exportingKey.value = 'mcp-all'
  try {
    const filename = await exportMcpJsonFileApi()
    bannerNotice.value = `已导出 MCP 配置文件：${filename}`
  } catch (err: unknown) {
    bannerError.value = err instanceof Error ? err.message : '导出 MCP 配置失败'
  } finally {
    exportingKey.value = null
  }
}

const handleInstallMcpTemplate = async (tpl: McpTemplateItem): Promise<void> => {
  if (!requireAuth()) return
  clearBanners()
  if (tpl.prefillOnly) {
    editorMode.value = 'MCP'
    editingItem.value = null
    formName.value = tpl.name
    formCode.value = tpl.code
    formDescription.value = tpl.description
    formEndpointUrl.value = tpl.endpointUrl
    formHeadersJson.value = ''
    formEnabled.value = true
    formError.value = null
    formProbeResult.value = null
    editorOpen.value = true
    return
  }
  if (installingTemplateCode.value) return
  installingTemplateCode.value = tpl.code
  try {
    await extensionStore.saveItem({
      itemType: 'MCP',
      code: tpl.code,
      name: tpl.name,
      description: tpl.description,
      enabled: true,
      config: { endpointUrl: tpl.endpointUrl },
    })
    bannerNotice.value = `已一键接入 ${tpl.name}，可点击「探测工具」立即验证连通性`
  } catch (err: unknown) {
    bannerError.value = err instanceof Error ? err.message : '接入模板失败'
  } finally {
    installingTemplateCode.value = null
  }
}

const handleInstallSkillTemplate = async (tpl: SkillTemplateItem): Promise<void> => {
  if (!requireAuth() || installingTemplateCode.value) return
  clearBanners()
  installingTemplateCode.value = tpl.code
  try {
    await extensionStore.saveItem({
      itemType: 'SKILL',
      code: tpl.code,
      name: tpl.name,
      description: tpl.description,
      enabled: true,
      skillMarkdown: tpl.markdown,
    })
    bannerNotice.value = `已安装技能 @${tpl.code}（${tpl.name}），可直接在对话中召唤使用`
  } catch (err: unknown) {
    bannerError.value = err instanceof Error ? err.message : '安装技能模板失败'
  } finally {
    installingTemplateCode.value = null
  }
}

watch(
  () => authStore.isAuthenticated,
  () => {
    void extensionStore.loadExtensions()
  }
)

onMounted(() => {
  void extensionStore.loadExtensions()
})
</script>

<template>
  <div class="mx-auto flex h-full w-full max-w-4xl flex-col px-4 py-6 sm:px-8">
    <!-- Header -->
    <div class="flex flex-wrap items-start justify-between gap-3">
      <div>
        <h1 class="text-lg font-medium text-neutral-900 dark:text-neutral-100">
          插件与 Skill 微内核中心
        </h1>
        <p class="mt-1 text-xs leading-relaxed text-neutral-500 dark:text-neutral-400">
          按需热启停内置工具插件、接入自定义 MCP 端点或编写 SKILL.md 技能规范；动态工具路由仅在相关请求时加载对应工具，避免冗余 Token 消耗。
        </p>
      </div>

      <div class="flex items-center gap-2">
        <button
          type="button"
          class="inline-flex items-center gap-1.5 rounded-full border border-neutral-200 px-3.5 py-1.5 text-xs font-medium text-neutral-700 transition-colors hover:bg-neutral-100 dark:border-neutral-700 dark:text-neutral-200 dark:hover:bg-neutral-800"
          @click="openImportModal()"
        >
          <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
            <path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4" />
            <polyline points="17 8 12 3 7 8" />
            <line x1="12" y1="3" x2="12" y2="15" />
          </svg>
          <span>导入包 / JSON</span>
        </button>

        <button
          type="button"
          class="rounded-full bg-neutral-900 px-3.5 py-1.5 text-xs font-medium text-white transition-opacity hover:opacity-90 dark:bg-white dark:text-neutral-900"
          @click="openCreateModal(activeTab === 'MCP' ? 'MCP' : 'SKILL')"
        >
          {{ activeTab === 'MCP' ? '+ 接入 MCP 端点' : '+ 新建 SKILL.md' }}
        </button>
      </div>
    </div>

    <!-- Guest Read-Only Notice -->
    <div
      v-if="!authStore.isAuthenticated"
      class="mt-4 flex flex-wrap items-center justify-between gap-2 rounded-2xl border border-neutral-200 bg-surface-subtle px-4 py-2.5 text-xs text-neutral-600 dark:border-neutral-800 dark:bg-surface-elevatedDark/60 dark:text-neutral-300"
    >
      <span>当前为游客预览模式，可查看全部内置工具与默认 Skill；登录后可热启停插件、接入自定义 MCP 并新建个人 SKILL.md。</span>
      <button
        type="button"
        class="shrink-0 rounded-full bg-neutral-900 px-3 py-1 text-[11px] font-medium text-white hover:opacity-90 dark:bg-white dark:text-neutral-900"
        @click="authStore.openModal('login')"
      >
        立即登录
      </button>
    </div>

    <!-- Tabs -->
    <div class="mt-5 flex flex-wrap items-center justify-between gap-3 border-b border-neutral-200/80 pb-3 dark:border-neutral-800">
      <div class="inline-flex items-center rounded-full border border-neutral-200 p-0.5 text-xs dark:border-neutral-700">
        <button
          type="button"
          :class="[
            'rounded-full px-3.5 py-1 transition-colors',
            activeTab === 'PLUGIN'
              ? 'bg-neutral-900 font-medium text-white dark:bg-white dark:text-neutral-900'
              : 'text-neutral-500 hover:text-neutral-900 dark:text-neutral-400 dark:hover:text-white',
          ]"
          @click="activeTab = 'PLUGIN'"
        >
          内置工具插件 ({{ activeCounts.pluginsEnabled }}/{{ activeCounts.pluginsTotal }})
        </button>
        <button
          type="button"
          :class="[
            'rounded-full px-3.5 py-1 transition-colors',
            activeTab === 'MCP'
              ? 'bg-neutral-900 font-medium text-white dark:bg-white dark:text-neutral-900'
              : 'text-neutral-500 hover:text-neutral-900 dark:text-neutral-400 dark:hover:text-white',
          ]"
          @click="activeTab = 'MCP'"
        >
          MCP 扩展 ({{ activeCounts.mcpTotal }})
        </button>
        <button
          type="button"
          :class="[
            'rounded-full px-3.5 py-1 transition-colors',
            activeTab === 'SKILL'
              ? 'bg-neutral-900 font-medium text-white dark:bg-white dark:text-neutral-900'
              : 'text-neutral-500 hover:text-neutral-900 dark:text-neutral-400 dark:hover:text-white',
          ]"
          @click="activeTab = 'SKILL'"
        >
          SKILL.md 技能 ({{ activeCounts.skillsEnabled }}/{{ activeCounts.skillsTotal }})
        </button>
      </div>

      <div class="flex items-center gap-3">
        <button
          v-if="activeTab === 'MCP' && authStore.isAuthenticated && extensionStore.mcpServers.length > 0"
          type="button"
          :disabled="exportingKey === 'mcp-all'"
          class="text-xs text-neutral-500 hover:text-neutral-900 disabled:opacity-40 dark:text-neutral-400 dark:hover:text-white"
          @click="handleExportAllMcp"
        >
          {{ exportingKey === 'mcp-all' ? '导出中...' : '导出 MCP JSON' }}
        </button>
        <button
          type="button"
          class="text-xs text-neutral-500 hover:text-neutral-900 dark:text-neutral-400 dark:hover:text-white"
          @click="extensionStore.loadExtensions()"
        >
          刷新
        </button>
      </div>
    </div>

    <!-- Feedback Banners -->
    <p
      v-if="bannerError || extensionStore.error"
      class="mt-3 rounded-xl border border-red-200 bg-red-50 px-3.5 py-2 text-xs text-red-700 dark:border-red-900/60 dark:bg-red-950/40 dark:text-red-300"
    >
      {{ bannerError || extensionStore.error }}
    </p>
    <p
      v-if="bannerNotice"
      class="mt-3 rounded-xl border border-neutral-200 bg-surface-subtle px-3.5 py-2 text-xs text-neutral-700 dark:border-neutral-700 dark:bg-surface-elevatedDark dark:text-neutral-200"
    >
      {{ bannerNotice }}
    </p>

    <!-- List Body -->
    <div class="mt-4 flex-1 pb-10">
      <div
        v-if="extensionStore.loading && extensionStore.items.length === 0"
        class="py-12 text-center text-xs text-neutral-400"
      >
        正在加载扩展配置...
      </div>

      <!-- TAB 1: Built-in Plugins -->
      <div
        v-else-if="activeTab === 'PLUGIN'"
        data-snow-ledge="card"
        class="divide-y divide-neutral-200/80 rounded-2xl border border-neutral-200/90 bg-white dark:divide-neutral-800 dark:border-neutral-800 dark:bg-surface-elevatedDark/40"
      >
        <div
          v-for="plugin in extensionStore.plugins"
          :key="plugin.id"
          class="flex items-center justify-between gap-4 px-4 py-3.5"
        >
          <div class="min-w-0 flex-1">
            <div class="flex flex-wrap items-center gap-2">
              <span class="text-sm font-medium text-neutral-900 dark:text-neutral-100">
                {{ plugin.name }}
              </span>
              <span class="rounded border border-neutral-200 px-1.5 py-0.5 font-mono text-[10px] text-neutral-500 dark:border-neutral-700 dark:text-neutral-400">
                {{ plugin.code }}
              </span>
              <span class="rounded-full bg-neutral-100 px-2 py-0.5 text-[10px] text-neutral-500 dark:bg-neutral-800 dark:text-neutral-400">
                内置工具
              </span>
            </div>
            <p class="mt-1 text-xs leading-relaxed text-neutral-500 dark:text-neutral-400">
              {{ plugin.description }}
            </p>
          </div>

          <button
            type="button"
            role="switch"
            :aria-checked="plugin.enabled"
            :disabled="busyId === plugin.id"
            :class="[
              'relative inline-flex h-6 w-11 shrink-0 cursor-pointer items-center rounded-full transition-colors disabled:opacity-50',
              plugin.enabled
                ? 'bg-neutral-900 dark:bg-white'
                : 'bg-neutral-200 dark:bg-neutral-700',
            ]"
            :title="plugin.enabled ? '点击停用' : '点击启用'"
            @click="handleToggle(plugin)"
          >
            <span
              :class="[
                'inline-block h-4 w-4 transform rounded-full transition-transform',
                plugin.enabled
                  ? 'translate-x-6 bg-white dark:bg-neutral-900'
                  : 'translate-x-1 bg-white dark:bg-neutral-300',
              ]"
            />
          </button>
        </div>
      </div>

      <!-- TAB 2: Custom MCP Endpoints -->
      <div v-else-if="activeTab === 'MCP'" class="space-y-5">
        <div
          v-if="extensionStore.mcpServers.length === 0"
          class="rounded-2xl border border-dashed border-neutral-300 px-6 py-10 text-center dark:border-neutral-700"
        >
          <p class="text-sm font-medium text-neutral-800 dark:text-neutral-200">
            尚未接入自定义 MCP 端点
          </p>
          <p class="mt-1.5 text-xs text-neutral-500 dark:text-neutral-400">
            支持标准 MCP Streamable HTTP / JSON-RPC 2.0 端点，可手动填写、批量导入 mcpServers JSON 或从下方模板一键接入。
          </p>
          <div class="mt-4 flex flex-wrap items-center justify-center gap-2">
            <button
              type="button"
              class="rounded-full bg-neutral-900 px-4 py-1.5 text-xs font-medium text-white hover:opacity-90 dark:bg-white dark:text-neutral-900"
              @click="openCreateModal('MCP')"
            >
              + 接入 MCP 端点
            </button>
            <button
              type="button"
              class="rounded-full border border-neutral-200 px-4 py-1.5 text-xs font-medium text-neutral-700 hover:bg-neutral-100 dark:border-neutral-700 dark:text-neutral-200 dark:hover:bg-neutral-800"
              @click="openImportModal('MCP')"
            >
              导入 mcpServers JSON
            </button>
          </div>
        </div>

        <div
          v-else
          class="divide-y divide-neutral-200/80 rounded-2xl border border-neutral-200/90 bg-white dark:divide-neutral-800 dark:border-neutral-800 dark:bg-surface-elevatedDark/40"
        >
          <div
            v-for="mcp in extensionStore.mcpServers"
            :key="mcp.id"
            class="space-y-2.5 px-4 py-3.5"
          >
            <div class="flex flex-wrap items-start justify-between gap-3">
              <div class="min-w-0 flex-1">
                <div class="flex flex-wrap items-center gap-2">
                  <span class="text-sm font-medium text-neutral-900 dark:text-neutral-100">
                    {{ mcp.name }}
                  </span>
                  <span class="rounded border border-neutral-200 px-1.5 py-0.5 font-mono text-[10px] text-neutral-500 dark:border-neutral-700 dark:text-neutral-400">
                    {{ mcp.code }}
                  </span>
                </div>
                <p class="mt-1 truncate font-mono text-[11px] text-neutral-500 dark:text-neutral-400">
                  {{ mcp.config?.endpointUrl || '未设置 Endpoint URL' }}
                </p>
                <p v-if="mcp.description" class="mt-0.5 text-xs text-neutral-500 dark:text-neutral-400">
                  {{ mcp.description }}
                </p>
              </div>

              <div class="flex items-center gap-2">
                <button
                  type="button"
                  :disabled="probingId === mcp.id"
                  class="rounded-lg border border-neutral-200 px-2.5 py-1 text-xs text-neutral-700 hover:bg-neutral-100 disabled:opacity-50 dark:border-neutral-700 dark:text-neutral-200 dark:hover:bg-neutral-800"
                  @click="handleProbeRow(mcp)"
                >
                  {{ probingId === mcp.id ? '探测中...' : '探测工具' }}
                </button>
                <button
                  type="button"
                  class="rounded-lg border border-neutral-200 px-2.5 py-1 text-xs text-neutral-700 hover:bg-neutral-100 dark:border-neutral-700 dark:text-neutral-200 dark:hover:bg-neutral-800"
                  @click="openEditModal(mcp)"
                >
                  编辑
                </button>
                <button
                  type="button"
                  :disabled="busyId === mcp.id"
                  class="rounded-lg border border-neutral-200 px-2.5 py-1 text-xs text-red-600 hover:bg-red-50 disabled:opacity-50 dark:border-neutral-700 dark:text-red-400 dark:hover:bg-red-950/40"
                  @click="handleDelete(mcp)"
                >
                  删除
                </button>
                <button
                  type="button"
                  role="switch"
                  :aria-checked="mcp.enabled"
                  :disabled="busyId === mcp.id"
                  :class="[
                    'relative inline-flex h-6 w-11 shrink-0 cursor-pointer items-center rounded-full transition-colors disabled:opacity-50',
                    mcp.enabled
                      ? 'bg-neutral-900 dark:bg-white'
                      : 'bg-neutral-200 dark:bg-neutral-700',
                  ]"
                  @click="handleToggle(mcp)"
                >
                  <span
                    :class="[
                      'inline-block h-4 w-4 transform rounded-full transition-transform',
                      mcp.enabled
                        ? 'translate-x-6 bg-white dark:bg-neutral-900'
                        : 'translate-x-1 bg-white dark:bg-neutral-300',
                    ]"
                  />
                </button>
              </div>
            </div>

            <!-- Live Probe Result -->
            <div
              v-if="probeResults[mcp.id]"
              class="rounded-xl border border-neutral-200/80 bg-surface-subtle/70 px-3 py-2 text-xs dark:border-neutral-700 dark:bg-surface-dark/60"
            >
              <template v-if="probeResults[mcp.id]?.reachable">
                <p class="font-medium text-neutral-800 dark:text-neutral-100">
                  已连通{{ probeResults[mcp.id]?.serverName ? `（${probeResults[mcp.id]?.serverName}）` : '' }} · 发现 {{ probeResults[mcp.id]?.tools.length ?? 0 }} 个工具
                </p>
                <div
                  v-if="(probeResults[mcp.id]?.tools.length ?? 0) > 0"
                  class="mt-1.5 flex flex-wrap gap-1.5"
                >
                  <span
                    v-for="t in probeResults[mcp.id]?.tools"
                    :key="t.name"
                    class="rounded-full border border-neutral-200 bg-white px-2 py-0.5 font-mono text-[10px] text-neutral-700 dark:border-neutral-700 dark:bg-surface-elevatedDark dark:text-neutral-300"
                    :title="t.description"
                  >
                    {{ t.name }}
                  </span>
                </div>
              </template>
              <p v-else class="text-red-600 dark:text-red-400">
                {{ probeResults[mcp.id]?.error || '无法连接该 MCP 端点' }}
              </p>
            </div>
          </div>
        </div>

        <!-- Curated MCP Templates -->
        <section class="space-y-2.5">
          <div class="flex items-center justify-between">
            <h2 class="text-xs font-medium text-neutral-600 dark:text-neutral-300">
              精选 MCP 模板（支持一键接入并实时探测工具）
            </h2>
          </div>
          <div class="grid gap-3 sm:grid-cols-3">
            <div
              v-for="tpl in CURATED_MCP_TEMPLATES"
              :key="tpl.code"
              class="flex flex-col justify-between rounded-2xl border border-neutral-200/80 bg-surface-subtle/50 p-3.5 dark:border-neutral-800 dark:bg-surface-elevatedDark/40"
            >
              <div>
                <div class="flex items-center justify-between gap-2">
                  <span class="truncate text-xs font-medium text-neutral-900 dark:text-neutral-100">
                    {{ tpl.name }}
                  </span>
                  <span class="shrink-0 rounded-full border border-neutral-200 px-2 py-0.5 text-[10px] text-neutral-500 dark:border-neutral-700 dark:text-neutral-400">
                    {{ tpl.badge }}
                  </span>
                </div>
                <p class="mt-1.5 text-[11px] leading-relaxed text-neutral-500 dark:text-neutral-400">
                  {{ tpl.description }}
                </p>
                <p class="mt-2 truncate font-mono text-[10px] text-neutral-400 dark:text-neutral-500">
                  {{ tpl.endpointUrl }}
                </p>
              </div>
              <div class="mt-3 flex justify-end">
                <span
                  v-if="!tpl.prefillOnly && installedMcpCodes.has(tpl.code)"
                  class="rounded-full bg-neutral-200/70 px-2.5 py-1 text-[11px] text-neutral-600 dark:bg-neutral-800 dark:text-neutral-400"
                >
                  已接入
                </span>
                <button
                  v-else
                  type="button"
                  :disabled="installingTemplateCode === tpl.code"
                  class="rounded-full border border-neutral-300 px-3 py-1 text-[11px] font-medium text-neutral-800 transition-colors hover:bg-neutral-900 hover:text-white disabled:opacity-50 dark:border-neutral-600 dark:text-neutral-200 dark:hover:bg-white dark:hover:text-neutral-900"
                  @click="handleInstallMcpTemplate(tpl)"
                >
                  {{
                    tpl.prefillOnly
                      ? '填入表单'
                      : installingTemplateCode === tpl.code
                        ? '接入中...'
                        : '一键接入'
                  }}
                </button>
              </div>
            </div>
          </div>
        </section>
      </div>

      <!-- TAB 3: SKILL.md Skills -->
      <div v-else class="space-y-5">
        <div class="divide-y divide-neutral-200/80 rounded-2xl border border-neutral-200/90 bg-white dark:divide-neutral-800 dark:border-neutral-800 dark:bg-surface-elevatedDark/40">
          <div
            v-for="skill in extensionStore.skills"
            :key="skill.id"
            class="flex flex-wrap items-start justify-between gap-4 px-4 py-3.5"
          >
            <div class="min-w-0 flex-1">
              <div class="flex flex-wrap items-center gap-2">
                <span class="text-sm font-medium text-neutral-900 dark:text-neutral-100">
                  {{ skill.name }}
                </span>
                <span class="rounded border border-neutral-200 px-1.5 py-0.5 font-mono text-[10px] text-neutral-600 dark:border-neutral-700 dark:text-neutral-300">
                  @{{ skill.code }}
                </span>
                <span
                  v-if="skill.builtin"
                  class="rounded-full bg-neutral-100 px-2 py-0.5 text-[10px] text-neutral-500 dark:bg-neutral-800 dark:text-neutral-400"
                >
                  内置 Skill
                </span>
                <span
                  v-if="getReferenceCount(skill) > 0"
                  class="rounded-full border border-neutral-200 px-2 py-0.5 text-[10px] text-neutral-500 dark:border-neutral-700 dark:text-neutral-400"
                >
                  含 {{ getReferenceCount(skill) }} 篇参考资料
                </span>
              </div>
              <p v-if="skill.description" class="mt-1 text-xs leading-relaxed text-neutral-500 dark:text-neutral-400">
                {{ skill.description }}
              </p>
              <pre
                v-if="skill.skillMarkdown"
                class="mt-2 line-clamp-3 overflow-hidden whitespace-pre-wrap rounded-xl bg-surface-subtle/80 px-3 py-2 font-mono text-[11px] leading-relaxed text-neutral-600 dark:bg-surface-dark/70 dark:text-neutral-400"
              >{{ skill.skillMarkdown }}</pre>
            </div>

            <div class="flex shrink-0 flex-wrap items-center gap-1.5">
              <button
                type="button"
                class="rounded-lg border border-neutral-200 px-2.5 py-1 text-xs text-neutral-700 hover:bg-neutral-100 dark:border-neutral-700 dark:text-neutral-200 dark:hover:bg-neutral-800"
                @click="handleUseSkillInChat(skill)"
              >
                去对话召唤
              </button>
              <button
                type="button"
                class="rounded-lg border border-neutral-200 px-2.5 py-1 text-xs text-neutral-700 hover:bg-neutral-100 dark:border-neutral-700 dark:text-neutral-200 dark:hover:bg-neutral-800"
                @click="openEditModal(skill)"
              >
                编辑
              </button>
              <button
                v-if="authStore.isAuthenticated"
                type="button"
                :disabled="exportingKey === `skill-${skill.id}-md`"
                class="rounded-lg border border-neutral-200 px-2 py-1 text-[11px] text-neutral-600 hover:bg-neutral-100 disabled:opacity-40 dark:border-neutral-700 dark:text-neutral-300 dark:hover:bg-neutral-800"
                title="导出为 .md 文件"
                @click="handleExportSkill(skill, 'md')"
              >
                .md
              </button>
              <button
                v-if="authStore.isAuthenticated"
                type="button"
                :disabled="exportingKey === `skill-${skill.id}-zip`"
                class="rounded-lg border border-neutral-200 px-2 py-1 text-[11px] text-neutral-600 hover:bg-neutral-100 disabled:opacity-40 dark:border-neutral-700 dark:text-neutral-300 dark:hover:bg-neutral-800"
                title="打包导出为 .zip 技能包（含附带参考资料）"
                @click="handleExportSkill(skill, 'zip')"
              >
                .zip
              </button>
              <button
                v-if="!skill.builtin"
                type="button"
                :disabled="busyId === skill.id"
                class="rounded-lg border border-neutral-200 px-2.5 py-1 text-xs text-red-600 hover:bg-red-50 disabled:opacity-50 dark:border-neutral-700 dark:text-red-400 dark:hover:bg-red-950/40"
                @click="handleDelete(skill)"
              >
                删除
              </button>
              <button
                type="button"
                role="switch"
                :aria-checked="skill.enabled"
                :disabled="busyId === skill.id"
                :class="[
                  'relative inline-flex h-6 w-11 shrink-0 cursor-pointer items-center rounded-full transition-colors disabled:opacity-50',
                  skill.enabled
                    ? 'bg-neutral-900 dark:bg-white'
                    : 'bg-neutral-200 dark:bg-neutral-700',
                ]"
                @click="handleToggle(skill)"
              >
                <span
                  :class="[
                    'inline-block h-4 w-4 transform rounded-full transition-transform',
                    skill.enabled
                      ? 'translate-x-6 bg-white dark:bg-neutral-900'
                      : 'translate-x-1 bg-white dark:bg-neutral-300',
                  ]"
                />
              </button>
            </div>
          </div>
        </div>

        <!-- Curated Skill Templates -->
        <section class="space-y-2.5">
          <div class="flex items-center justify-between">
            <h2 class="text-xs font-medium text-neutral-600 dark:text-neutral-300">
              精选 SKILL.md 技能模板（一键安装，或点击右上角导入本地 .md / .zip 技能包）
            </h2>
          </div>
          <div class="grid gap-3 sm:grid-cols-2">
            <div
              v-for="tpl in CURATED_SKILL_TEMPLATES"
              :key="tpl.code"
              class="flex items-start justify-between gap-3 rounded-2xl border border-neutral-200/80 bg-surface-subtle/50 p-3.5 dark:border-neutral-800 dark:bg-surface-elevatedDark/40"
            >
              <div class="min-w-0 flex-1">
                <div class="flex flex-wrap items-center gap-1.5">
                  <span class="text-xs font-medium text-neutral-900 dark:text-neutral-100">
                    {{ tpl.name }}
                  </span>
                  <span class="rounded border border-neutral-200 px-1.5 py-0.5 font-mono text-[10px] text-neutral-500 dark:border-neutral-700 dark:text-neutral-400">
                    @{{ tpl.code }}
                  </span>
                  <span class="rounded-full bg-neutral-200/60 px-2 py-0.5 text-[10px] text-neutral-500 dark:bg-neutral-800 dark:text-neutral-400">
                    {{ tpl.tag }}
                  </span>
                </div>
                <p class="mt-1 text-[11px] leading-relaxed text-neutral-500 dark:text-neutral-400">
                  {{ tpl.description }}
                </p>
              </div>

              <span
                v-if="installedSkillCodes.has(tpl.code)"
                class="shrink-0 rounded-full bg-neutral-200/70 px-2.5 py-1 text-[11px] text-neutral-600 dark:bg-neutral-800 dark:text-neutral-400"
              >
                已安装
              </span>
              <button
                v-else
                type="button"
                :disabled="installingTemplateCode === tpl.code"
                class="shrink-0 rounded-full border border-neutral-300 px-3 py-1 text-[11px] font-medium text-neutral-800 transition-colors hover:bg-neutral-900 hover:text-white disabled:opacity-50 dark:border-neutral-600 dark:text-neutral-200 dark:hover:bg-white dark:hover:text-neutral-900"
                @click="handleInstallSkillTemplate(tpl)"
              >
                {{ installingTemplateCode === tpl.code ? '安装中...' : '一键安装' }}
              </button>
            </div>
          </div>
        </section>
      </div>
    </div>

    <!-- Import Skill Package / MCP JSON Modal -->
    <ExtensionImportModal
      :open="importModalOpen"
      :initial-tab="importInitialTab"
      @close="importModalOpen = false"
      @imported="handleImported"
    />

    <!-- Create / Edit Modal for MCP & SKILL.md -->
    <Teleport to="body">
      <div
        v-if="editorOpen"
        class="fixed inset-0 z-50 flex items-center justify-center bg-black/45 p-4 backdrop-blur-[2px]"
        @click.self="editorOpen = false"
      >
        <div class="flex max-h-[88vh] w-full max-w-2xl flex-col overflow-hidden rounded-2xl border border-neutral-200 bg-white shadow-xl dark:border-neutral-700 dark:bg-surface-elevatedDark">
          <div class="flex items-center justify-between border-b border-neutral-200/80 px-5 py-4 dark:border-neutral-700/80">
            <div>
              <h2 class="text-base font-medium text-neutral-900 dark:text-neutral-100">
                {{
                  editingItem
                    ? editorMode === 'MCP'
                      ? '编辑 MCP 端点'
                      : '编辑 SKILL.md 技能'
                    : editorMode === 'MCP'
                      ? '接入自定义 MCP 端点'
                      : '新建 SKILL.md 技能规范'
                }}
              </h2>
              <p class="mt-0.5 text-xs text-neutral-500 dark:text-neutral-400">
                {{
                  editorMode === 'MCP'
                    ? '填写标准 MCP Streamable HTTP / JSON-RPC 2.0 端点 URL，可实时探测工具列表'
                    : '使用 Markdown 编写规范约束，保存后可在对话输入框通过 @标识码 动态注入上下文'
                }}
              </p>
            </div>
            <button
              type="button"
              class="inline-flex h-8 w-8 items-center justify-center rounded-lg text-neutral-500 hover:bg-neutral-100 hover:text-neutral-900 dark:text-neutral-400 dark:hover:bg-neutral-700 dark:hover:text-neutral-100"
              @click="editorOpen = false"
            >
              <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
                <line x1="18" y1="6" x2="6" y2="18" />
                <line x1="6" y1="6" x2="18" y2="18" />
              </svg>
            </button>
          </div>

          <div class="flex-1 space-y-3.5 overflow-y-auto px-5 py-4">
            <div class="grid gap-3 sm:grid-cols-2">
              <div>
                <label class="mb-1 block text-xs text-neutral-600 dark:text-neutral-300">显示名称</label>
                <input
                  v-model="formName"
                  :disabled="Boolean(editingItem?.builtin)"
                  type="text"
                  :placeholder="editorMode === 'MCP' ? '例如：GitHub / 内部检索 MCP' : '例如：论文审稿助手'"
                  class="w-full rounded-xl border border-neutral-200 bg-white px-3 py-2 text-sm text-neutral-900 placeholder-neutral-400 focus:border-neutral-500 focus:outline-none disabled:opacity-60 dark:border-neutral-700 dark:bg-surface-dark dark:text-neutral-100"
                />
              </div>

              <div>
                <label class="mb-1 block text-xs text-neutral-600 dark:text-neutral-300">
                  唯一标识码（{{ editorMode === 'SKILL' ? '对话中 @code 召唤' : '英文/数字/下划线' }}）
                </label>
                <input
                  v-model="formCode"
                  :disabled="Boolean(editingItem)"
                  type="text"
                  placeholder="留空自动生成，如 paper_reviewer"
                  class="w-full rounded-xl border border-neutral-200 bg-white px-3 py-2 font-mono text-xs text-neutral-900 placeholder-neutral-400 focus:border-neutral-500 focus:outline-none disabled:opacity-60 dark:border-neutral-700 dark:bg-surface-dark dark:text-neutral-100"
                />
              </div>
            </div>

            <div>
              <label class="mb-1 block text-xs text-neutral-600 dark:text-neutral-300">简介描述</label>
              <input
                v-model="formDescription"
                type="text"
                maxlength="255"
                placeholder="一句话描述该扩展的用途"
                class="w-full rounded-xl border border-neutral-200 bg-white px-3 py-2 text-sm text-neutral-900 placeholder-neutral-400 focus:border-neutral-500 focus:outline-none dark:border-neutral-700 dark:bg-surface-dark dark:text-neutral-100"
              />
            </div>

            <!-- MCP Specific Fields -->
            <template v-if="editorMode === 'MCP'">
              <div>
                <label class="mb-1 block text-xs text-neutral-600 dark:text-neutral-300">MCP Endpoint URL</label>
                <div class="flex gap-2">
                  <input
                    v-model="formEndpointUrl"
                    type="url"
                    placeholder="https://your-mcp-server.example.com/mcp"
                    class="flex-1 rounded-xl border border-neutral-200 bg-white px-3 py-2 font-mono text-xs text-neutral-900 placeholder-neutral-400 focus:border-neutral-500 focus:outline-none dark:border-neutral-700 dark:bg-surface-dark dark:text-neutral-100"
                  />
                  <button
                    type="button"
                    :disabled="formProbing"
                    class="shrink-0 rounded-xl border border-neutral-300 px-3 py-2 text-xs font-medium text-neutral-700 hover:bg-neutral-100 disabled:opacity-50 dark:border-neutral-600 dark:text-neutral-200 dark:hover:bg-neutral-700"
                    @click="handleProbeInForm"
                  >
                    {{ formProbing ? '探测中...' : '测试连通' }}
                  </button>
                </div>
              </div>

              <div
                v-if="formProbeResult"
                class="rounded-xl border border-neutral-200 bg-surface-subtle px-3 py-2 text-xs dark:border-neutral-700 dark:bg-surface-dark"
              >
                <p v-if="formProbeResult.reachable" class="text-neutral-800 dark:text-neutral-100">
                  连通成功{{ formProbeResult.serverName ? `（${formProbeResult.serverName}）` : '' }}，发现 {{ formProbeResult.tools.length }} 个工具：
                  <span class="font-mono text-[11px]">{{ formProbeResult.tools.map((t) => t.name).join(', ') || '无' }}</span>
                </p>
                <p v-else class="text-red-600 dark:text-red-400">
                  {{ formProbeResult.error || '端点无法连通' }}
                </p>
              </div>

              <div>
                <label class="mb-1 block text-xs text-neutral-600 dark:text-neutral-300">
                  可选请求头 JSON（如鉴权 Header，可留空）
                </label>
                <textarea
                  v-model="formHeadersJson"
                  rows="3"
                  placeholder='{"Authorization": "Bearer your-token"}'
                  class="w-full resize-none rounded-xl border border-neutral-200 bg-white px-3 py-2 font-mono text-xs text-neutral-900 placeholder-neutral-400 focus:border-neutral-500 focus:outline-none dark:border-neutral-700 dark:bg-surface-dark dark:text-neutral-100"
                />
              </div>
            </template>

            <!-- SKILL.md Editor -->
            <template v-else>
              <div>
                <div class="mb-1.5 flex items-center justify-between">
                  <label class="text-xs text-neutral-600 dark:text-neutral-300">SKILL.md 正文规范</label>
                  <div class="inline-flex rounded-full border border-neutral-200 p-0.5 text-[11px] dark:border-neutral-700">
                    <button
                      type="button"
                      :class="[
                        'rounded-full px-2.5 py-0.5',
                        !skillPreviewMode
                          ? 'bg-neutral-900 text-white dark:bg-white dark:text-neutral-900'
                          : 'text-neutral-500 dark:text-neutral-400',
                      ]"
                      @click="skillPreviewMode = false"
                    >
                      编辑
                    </button>
                    <button
                      type="button"
                      :class="[
                        'rounded-full px-2.5 py-0.5',
                        skillPreviewMode
                          ? 'bg-neutral-900 text-white dark:bg-white dark:text-neutral-900'
                          : 'text-neutral-500 dark:text-neutral-400',
                      ]"
                      @click="skillPreviewMode = true"
                    >
                      预览
                    </button>
                  </div>
                </div>

                <textarea
                  v-if="!skillPreviewMode"
                  v-model="formSkillMarkdown"
                  rows="9"
                  class="w-full resize-y rounded-xl border border-neutral-200 bg-white px-3 py-2.5 font-mono text-xs leading-6 text-neutral-900 placeholder-neutral-400 focus:border-neutral-500 focus:outline-none dark:border-neutral-700 dark:bg-surface-dark dark:text-neutral-100"
                />
                <div
                  v-else
                  class="markdown-body min-h-[200px] rounded-xl border border-neutral-200 bg-surface-subtle/50 px-4 py-3 text-xs dark:border-neutral-700 dark:bg-surface-dark/60"
                  v-html="renderedSkillPreview"
                />
              </div>
            </template>

            <p
              v-if="formError"
              class="rounded-xl border border-red-200 bg-red-50 px-3 py-2 text-xs text-red-700 dark:border-red-900/60 dark:bg-red-950/40 dark:text-red-300"
            >
              {{ formError }}
            </p>
          </div>

          <div class="flex items-center justify-end gap-2 border-t border-neutral-200/80 px-5 py-3.5 dark:border-neutral-700/80">
            <button
              type="button"
              class="rounded-full border border-neutral-200 px-4 py-1.5 text-xs font-medium text-neutral-700 hover:bg-neutral-100 dark:border-neutral-600 dark:text-neutral-200 dark:hover:bg-neutral-700"
              @click="editorOpen = false"
            >
              取消
            </button>
            <button
              type="button"
              :disabled="formSaving"
              class="rounded-full bg-neutral-900 px-4 py-1.5 text-xs font-medium text-white transition-opacity hover:opacity-90 disabled:opacity-50 dark:bg-white dark:text-neutral-900"
              @click="handleSaveEditor"
            >
              {{ formSaving ? '保存中...' : '保存' }}
            </button>
          </div>
        </div>
      </div>
    </Teleport>
  </div>
</template>
