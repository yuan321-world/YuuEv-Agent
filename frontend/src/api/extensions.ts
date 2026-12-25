import { apiRequest } from '@/api/http'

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
