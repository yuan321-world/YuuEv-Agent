<script setup lang="ts">
import { onMounted, onUnmounted, ref, watch } from 'vue'
import {
  importMcpJsonApi,
  importSkillPackageApi,
  type ExtensionImportResultVO,
} from '@/api/extensions'

export type ImportModalTab = 'SKILL' | 'MCP'

const props = defineProps<{
  open: boolean
  initialTab: ImportModalTab
}>()

const emit = defineEmits<{
  (e: 'close'): void
  (e: 'imported', result: ExtensionImportResultVO, tab: ImportModalTab): void
}>()

const activeTab = ref<ImportModalTab>('SKILL')
const overwrite = ref(false)
const submitting = ref(false)
const errorMsg = ref<string | null>(null)
const result = ref<ExtensionImportResultVO | null>(null)

// Skill upload state
const selectedSkillFile = ref<File | null>(null)
const dragOver = ref(false)
const skillFileInputRef = ref<HTMLInputElement | null>(null)

// MCP JSON state
const mcpJsonText = ref('')
const mcpFileInputRef = ref<HTMLInputElement | null>(null)

const SAMPLE_MCP_JSON = JSON.stringify(
  {
    mcpServers: {
      context7: {
        url: 'https://mcp.context7.com/mcp',
        description: '实时检索主流开源库官方文档',
      },
      deepwiki: {
        url: 'https://mcp.deepwiki.com/mcp',
        description: '读取任意 GitHub 公开仓库架构与文档',
      },
    },
  },
  null,
  2
)

const resetFeedback = (): void => {
  errorMsg.value = null
  result.value = null
}

const formatBytes = (size: number): string => {
  if (size < 1024) return `${size} B`
  if (size < 1024 * 1024) return `${(size / 1024).toFixed(1)} KB`
  return `${(size / (1024 * 1024)).toFixed(2)} MB`
}

const pickSkillFile = (file: File | null): void => {
  resetFeedback()
  if (!file) {
    selectedSkillFile.value = null
    return
  }
  const lower = file.name.toLowerCase()
  if (
    !lower.endsWith('.md') &&
    !lower.endsWith('.markdown') &&
    !lower.endsWith('.txt') &&
    !lower.endsWith('.zip')
  ) {
    errorMsg.value = '仅支持 .md、.markdown、.txt 或 .zip 格式的技能包文件'
    return
  }
  if (file.size > 5 * 1024 * 1024) {
    errorMsg.value = '技能包文件不能超过 5 MB'
    return
  }
  selectedSkillFile.value = file
}

const handleSkillInputChange = (event: Event): void => {
  const input = event.target as HTMLInputElement
  pickSkillFile(input.files?.[0] ?? null)
  input.value = ''
}

const handleSkillDrop = (event: DragEvent): void => {
  dragOver.value = false
  const file = event.dataTransfer?.files?.[0] ?? null
  pickSkillFile(file)
}

const handleMcpFileChange = async (event: Event): Promise<void> => {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return
  resetFeedback()
  try {
    mcpJsonText.value = await file.text()
  } catch {
    errorMsg.value = '读取 JSON 文件失败'
  }
}

const handleImportSkill = async (): Promise<void> => {
  if (!selectedSkillFile.value || submitting.value) return
  submitting.value = true
  resetFeedback()
  try {
    const res = await importSkillPackageApi(selectedSkillFile.value, overwrite.value)
    result.value = res
    selectedSkillFile.value = null
    emit('imported', res, 'SKILL')
  } catch (err: unknown) {
    errorMsg.value = err instanceof Error ? err.message : '导入技能包失败'
  } finally {
    submitting.value = false
  }
}

const handleImportMcp = async (): Promise<void> => {
  const raw = mcpJsonText.value.trim()
  if (!raw || submitting.value) {
    errorMsg.value = '请先粘贴或选择 MCP JSON 配置文件'
    return
  }
  submitting.value = true
  resetFeedback()
  try {
    const res = await importMcpJsonApi(raw, overwrite.value)
    result.value = res
    emit('imported', res, 'MCP')
  } catch (err: unknown) {
    errorMsg.value = err instanceof Error ? err.message : '导入 MCP 配置失败'
  } finally {
    submitting.value = false
  }
}

const handleKeydown = (event: KeyboardEvent): void => {
  if (event.key === 'Escape' && props.open) {
    emit('close')
  }
}

watch(
  () => props.open,
  (isOpen) => {
    if (!isOpen) return
    activeTab.value = props.initialTab
    overwrite.value = false
    selectedSkillFile.value = null
    resetFeedback()
  }
)

watch(activeTab, () => {
  resetFeedback()
})

onMounted(() => {
  window.addEventListener('keydown', handleKeydown)
})

onUnmounted(() => {
  window.removeEventListener('keydown', handleKeydown)
})
</script>

<template>
  <Teleport to="body">
    <div
      v-if="open"
      class="fixed inset-0 z-50 flex items-center justify-center bg-black/45 p-4 backdrop-blur-[2px]"
      @click.self="emit('close')"
    >
      <div class="flex max-h-[88vh] w-full max-w-xl flex-col overflow-hidden rounded-2xl border border-neutral-200 bg-white shadow-xl dark:border-neutral-700 dark:bg-surface-elevatedDark">
        <!-- Header -->
        <div class="flex items-center justify-between border-b border-neutral-200/80 px-5 py-4 dark:border-neutral-700/80">
          <div>
            <h2 class="text-base font-medium text-neutral-900 dark:text-neutral-100">
              导入技能包或 MCP 配置
            </h2>
            <p class="mt-0.5 text-xs text-neutral-500 dark:text-neutral-400">
              支持本地 .md / .zip 技能包解析（含 references 参考文档）与标准 mcpServers JSON 批量导入
            </p>
          </div>
          <button
            type="button"
            class="inline-flex h-8 w-8 items-center justify-center rounded-lg text-neutral-500 hover:bg-neutral-100 hover:text-neutral-900 dark:text-neutral-400 dark:hover:bg-neutral-700 dark:hover:text-neutral-100"
            title="关闭"
            @click="emit('close')"
          >
            <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
              <line x1="18" y1="6" x2="6" y2="18" />
              <line x1="6" y1="6" x2="18" y2="18" />
            </svg>
          </button>
        </div>

        <!-- Body -->
        <div class="flex-1 space-y-4 overflow-y-auto px-5 py-4">
          <!-- Mode Switch -->
          <div class="inline-flex rounded-full border border-neutral-200 bg-surface-subtle p-0.5 text-xs dark:border-neutral-700 dark:bg-surface-dark">
            <button
              type="button"
              :class="[
                'rounded-full px-3.5 py-1 transition-colors',
                activeTab === 'SKILL'
                  ? 'bg-neutral-900 font-medium text-white dark:bg-white dark:text-neutral-900'
                  : 'text-neutral-600 hover:text-neutral-900 dark:text-neutral-400 dark:hover:text-neutral-100',
              ]"
              @click="activeTab = 'SKILL'"
            >
              导入 SKILL (.md / .zip)
            </button>
            <button
              type="button"
              :class="[
                'rounded-full px-3.5 py-1 transition-colors',
                activeTab === 'MCP'
                  ? 'bg-neutral-900 font-medium text-white dark:bg-white dark:text-neutral-900'
                  : 'text-neutral-600 hover:text-neutral-900 dark:text-neutral-400 dark:hover:text-neutral-100',
              ]"
              @click="activeTab = 'MCP'"
            >
              导入 MCP (.json)
            </button>
          </div>

          <!-- TAB: SKILL (.md / .zip) -->
          <template v-if="activeTab === 'SKILL'">
            <input
              ref="skillFileInputRef"
              type="file"
              accept=".md,.markdown,.txt,.zip"
              class="hidden"
              @change="handleSkillInputChange"
            />

            <div
              :class="[
                'flex cursor-pointer flex-col items-center justify-center rounded-2xl border border-dashed px-5 py-8 text-center transition-colors',
                dragOver
                  ? 'border-neutral-900 bg-neutral-100/80 dark:border-white dark:bg-neutral-800/70'
                  : 'border-neutral-300 bg-surface-subtle/50 hover:border-neutral-500 dark:border-neutral-700 dark:bg-surface-dark/50 dark:hover:border-neutral-500',
              ]"
              @click="skillFileInputRef?.click()"
              @dragover.prevent="dragOver = true"
              @dragleave.prevent="dragOver = false"
              @drop.prevent="handleSkillDrop"
            >
              <svg class="h-7 w-7 text-neutral-400" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round">
                <path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4" />
                <polyline points="17 8 12 3 7 8" />
                <line x1="12" y1="3" x2="12" y2="15" />
              </svg>
              <p class="mt-2.5 text-xs font-medium text-neutral-800 dark:text-neutral-200">
                点击选择或拖拽上传 SKILL.md / .zip 技能包
              </p>
              <p class="mt-1 text-[11px] text-neutral-400 dark:text-neutral-500">
                自动解析 YAML 元数据（name / code / description）并合并压缩包内 references/*.md（最大 5 MB）
              </p>
            </div>

            <div
              v-if="selectedSkillFile"
              class="flex items-center justify-between gap-2 rounded-xl border border-neutral-200 bg-white px-3.5 py-2.5 text-xs dark:border-neutral-700 dark:bg-surface-dark"
            >
              <div class="min-w-0">
                <p class="truncate font-mono text-neutral-900 dark:text-neutral-100">
                  {{ selectedSkillFile.name }}
                </p>
                <p class="text-[11px] text-neutral-400">
                  {{ formatBytes(selectedSkillFile.size) }}
                </p>
              </div>
              <button
                type="button"
                class="shrink-0 rounded-lg px-2 py-1 text-[11px] text-neutral-500 hover:bg-neutral-100 hover:text-neutral-900 dark:hover:bg-neutral-800 dark:hover:text-white"
                @click="selectedSkillFile = null"
              >
                移除
              </button>
            </div>
          </template>

          <!-- TAB: MCP (.json) -->
          <template v-else>
            <input
              ref="mcpFileInputRef"
              type="file"
              accept=".json,application/json"
              class="hidden"
              @change="handleMcpFileChange"
            />

            <div>
              <div class="mb-1.5 flex items-center justify-between gap-2">
                <label class="text-xs text-neutral-600 dark:text-neutral-300">
                  粘贴标准 mcpServers JSON 或加载本地 .json 文件
                </label>
                <div class="flex items-center gap-2">
                  <button
                    type="button"
                    class="text-[11px] text-neutral-500 hover:text-neutral-900 dark:text-neutral-400 dark:hover:text-white"
                    @click="mcpJsonText = SAMPLE_MCP_JSON"
                  >
                    填入示例
                  </button>
                  <button
                    type="button"
                    class="rounded-full border border-neutral-200 px-2.5 py-0.5 text-[11px] text-neutral-600 hover:bg-neutral-100 dark:border-neutral-700 dark:text-neutral-300 dark:hover:bg-neutral-800"
                    @click="mcpFileInputRef?.click()"
                  >
                    选择 .json 文件
                  </button>
                </div>
              </div>

              <textarea
                v-model="mcpJsonText"
                rows="8"
                placeholder='{"mcpServers": {"context7": {"url": "https://mcp.context7.com/mcp"}}}'
                class="w-full resize-y rounded-xl border border-neutral-200 bg-white px-3 py-2.5 font-mono text-xs leading-5 text-neutral-900 placeholder-neutral-400 focus:border-neutral-500 focus:outline-none dark:border-neutral-700 dark:bg-surface-dark dark:text-neutral-100"
              />
              <p class="mt-1 text-[11px] text-neutral-400 dark:text-neutral-500">
                兼容 Claude / Cursor / VS Code 的 mcpServers 与 servers JSON；本地 stdio 命令（npx / uvx）会被自动识别并安全跳过提示。
              </p>
            </div>
          </template>

          <!-- Overwrite Toggle -->
          <label class="flex cursor-pointer items-center gap-2 text-xs text-neutral-600 dark:text-neutral-300">
            <input
              v-model="overwrite"
              type="checkbox"
              class="h-3.5 w-3.5 rounded border-neutral-300 text-neutral-900 focus:ring-0 dark:border-neutral-600 dark:bg-surface-dark"
            />
            <span>遇到相同标识码（code）时覆盖更新已有扩展</span>
          </label>

          <!-- Error -->
          <p
            v-if="errorMsg"
            class="rounded-xl border border-red-200 bg-red-50 px-3.5 py-2.5 text-xs text-red-700 dark:border-red-900/60 dark:bg-red-950/40 dark:text-red-300"
          >
            {{ errorMsg }}
          </p>

          <!-- Structured Import Result -->
          <div
            v-if="result"
            class="space-y-2 rounded-xl border border-neutral-200 bg-surface-subtle/70 p-3.5 text-xs dark:border-neutral-700 dark:bg-surface-dark/70"
          >
            <p class="font-medium text-neutral-900 dark:text-neutral-100">
              导入完成：成功 {{ result.imported.length }} 项<template v-if="result.skipped.length > 0">，跳过 {{ result.skipped.length }} 项</template>
            </p>

            <ul v-if="result.imported.length > 0" class="space-y-1 text-neutral-700 dark:text-neutral-300">
              <li v-for="item in result.imported" :key="item.id" class="flex items-center gap-1.5">
                <span class="h-1.5 w-1.5 shrink-0 rounded-full bg-neutral-900 dark:bg-neutral-100" />
                <span>{{ item.name }}</span>
                <span class="font-mono text-[10px] text-neutral-400">({{ item.code }})</span>
              </li>
            </ul>

            <ul v-if="result.notes.length > 0" class="space-y-0.5 text-[11px] text-neutral-500 dark:text-neutral-400">
              <li v-for="(note, idx) in result.notes" :key="idx">{{ note }}</li>
            </ul>

            <div
              v-if="result.skipped.length > 0"
              class="space-y-1 border-t border-neutral-200/80 pt-2 dark:border-neutral-700/80"
            >
              <p class="text-[11px] font-medium text-neutral-600 dark:text-neutral-300">已跳过条目：</p>
              <div
                v-for="(skip, idx) in result.skipped"
                :key="idx"
                class="text-[11px] text-neutral-500 dark:text-neutral-400"
              >
                <span class="font-mono text-neutral-700 dark:text-neutral-200">{{ skip.name || skip.code }}</span>：{{ skip.reason }}
              </div>
            </div>
          </div>
        </div>

        <!-- Footer -->
        <div class="flex items-center justify-end gap-2 border-t border-neutral-200/80 px-5 py-3.5 dark:border-neutral-700/80">
          <button
            v-if="activeTab === 'SKILL'"
            type="button"
            :disabled="!selectedSkillFile || submitting"
            class="rounded-full bg-neutral-900 px-4 py-1.5 text-xs font-medium text-white transition-opacity hover:opacity-90 disabled:opacity-40 dark:bg-white dark:text-neutral-900"
            @click="handleImportSkill"
          >
            {{ submitting ? '正在解析导入...' : '开始导入技能包' }}
          </button>
          <button
            v-else
            type="button"
            :disabled="!mcpJsonText.trim() || submitting"
            class="rounded-full bg-neutral-900 px-4 py-1.5 text-xs font-medium text-white transition-opacity hover:opacity-90 disabled:opacity-40 dark:bg-white dark:text-neutral-900"
            @click="handleImportMcp"
          >
            {{ submitting ? '正在导入...' : '解析并导入 MCP' }}
          </button>
        </div>
      </div>
    </div>
  </Teleport>
</template>
