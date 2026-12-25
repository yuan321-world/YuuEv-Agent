import { ApiError, apiRequest, getAccessToken, refreshAuthSession } from '@/api/http'

export type ExtensionItemType = 'PLUGIN' | 'MCP' | 'SKILL'

export interface ExtensionVO {
  id: number
  itemType: ExtensionItemType
  code: string
  name: string
  description: string
  enabled: boolean
  builtin: boolean
  config: Record<string, unknown>
  skillMarkdown: string | null
  createdAt: string | null
  updatedAt: string | null
}

export interface SaveExtensionRequest {
  itemType?: ExtensionItemType
  code?: string
  name: string
  description?: string
  enabled?: boolean
  config?: Record<string, unknown>
  skillMarkdown?: string
}

export interface McpToolItem {
  name: string
  description: string
}

export interface McpProbeVO {
  reachable: boolean
  serverName: string | null
  tools: McpToolItem[]
  error: string | null
}

export interface ExtensionSkippedItem {
  code: string
  name: string
  reason: string
}

export interface ExtensionImportResultVO {
  imported: ExtensionVO[]
  skipped: ExtensionSkippedItem[]
  notes: string[]
}

export function fetchExtensions(): Promise<ExtensionVO[]> {
  return apiRequest<ExtensionVO[]>('/api/extensions', {
    method: 'GET',
  })
}

export function toggleExtensionApi(id: number, enabled?: boolean): Promise<ExtensionVO> {
  return apiRequest<ExtensionVO>(`/api/extensions/${id}/toggle`, {
    method: 'PATCH',
    body: enabled !== undefined ? { enabled } : {},
  })
}

export function createExtensionApi(payload: SaveExtensionRequest): Promise<ExtensionVO> {
  return apiRequest<ExtensionVO>('/api/extensions', {
    method: 'POST',
    body: payload,
  })
}

export function updateExtensionApi(id: number, payload: SaveExtensionRequest): Promise<ExtensionVO> {
  return apiRequest<ExtensionVO>(`/api/extensions/${id}`, {
    method: 'PUT',
    body: payload,
  })
}

export function deleteExtensionApi(id: number): Promise<void> {
  return apiRequest<void>(`/api/extensions/${id}`, {
    method: 'DELETE',
  })
}

export function probeMcpApi(
  endpointUrl: string,
  headers?: Record<string, string>
): Promise<McpProbeVO> {
  return apiRequest<McpProbeVO>('/api/extensions/mcp/probe', {
    method: 'POST',
    body: {
      endpointUrl,
      headers: headers && Object.keys(headers).length > 0 ? headers : undefined,
    },
  })
}

export function importSkillPackageApi(
  file: File,
  overwrite = false
): Promise<ExtensionImportResultVO> {
  const form = new FormData()
  form.append('file', file)
  form.append('overwrite', String(overwrite))
  return apiRequest<ExtensionImportResultVO>('/api/extensions/import/skill', {
    method: 'POST',
    body: form,
  })
}

export function importMcpJsonApi(
  json: string,
  overwrite = false
): Promise<ExtensionImportResultVO> {
  return apiRequest<ExtensionImportResultVO>('/api/extensions/import/mcp', {
    method: 'POST',
    body: { json, overwrite },
  })
}

function parseFilenameFromDisposition(header: string | null, fallback: string): string {
  if (!header) return fallback
  const utf8Match = header.match(/filename\*=UTF-8''([^;]+)/i)
  if (utf8Match?.[1]) {
    try {
      return decodeURIComponent(utf8Match[1].trim())
    } catch {
      return fallback
    }
  }
  const plainMatch = header.match(/filename="?([^";]+)"?/i)
  return plainMatch?.[1]?.trim() || fallback
}

async function downloadAuthedFile(
  url: string,
  fallbackFilename: string,
  allowRetry = true
): Promise<{ blob: Blob; filename: string }> {
  const headers = new Headers()
  const token = getAccessToken()
  if (token) {
    headers.set('Authorization', `Bearer ${token}`)
  }

  const resp = await fetch(url, {
    method: 'GET',
    headers,
    credentials: 'include',
  })

  if (resp.status === 401 && allowRetry) {
    const renewed = await refreshAuthSession()
    if (renewed) {
      return downloadAuthedFile(url, fallbackFilename, false)
    }
  }

  if (!resp.ok) {
    const ct = resp.headers.get('content-type') || ''
    if (ct.includes('application/json')) {
      const errJson = (await resp.json()) as { code?: number; message?: string }
      throw new ApiError(errJson.code ?? resp.status, errJson.message || '导出失败', resp.status)
    }
    throw new ApiError(resp.status, `导出失败（HTTP ${resp.status}）`, resp.status)
  }

  const blob = await resp.blob()
  const filename = parseFilenameFromDisposition(
    resp.headers.get('content-disposition'),
    fallbackFilename
  )
  return { blob, filename }
}

export function triggerBlobDownload(blob: Blob, filename: string): void {
  const objectUrl = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = objectUrl
  link.download = filename
  document.body.appendChild(link)
  link.click()
  document.body.removeChild(link)
  window.setTimeout(() => URL.revokeObjectURL(objectUrl), 1000)
}

export async function exportSkillFileApi(
  id: number,
  code: string,
  format: 'md' | 'zip'
): Promise<string> {
  const fallback = format === 'zip' ? `${code}-skill.zip` : `${code}.md`
  const { blob, filename } = await downloadAuthedFile(
    `/api/extensions/${id}/export?format=${format}`,
    fallback
  )
  triggerBlobDownload(blob, filename)
  return filename
}

export async function exportMcpJsonFileApi(): Promise<string> {
  const { blob, filename } = await downloadAuthedFile(
    '/api/extensions/export/mcp',
    'yuuev-mcp-servers.json'
  )
  triggerBlobDownload(blob, filename)
  return filename
}
