import { apiRequest } from '@/api/http'

export interface DiscoveredModelVO {
  id: string
  caps: string[]
  supportsReasoning: boolean
  supportsVision: boolean
  supportsImage: boolean
}

export interface DiscoverModelsVO {
  providerHint: string
  models: DiscoveredModelVO[]
  suggestedChatModel: string | null
  suggestedImageModel: string | null
}

export interface ApiProviderVO {
  id: number
  providerName: string
  baseUrl: string
  apiKeyMasked: string
  cachedModels: DiscoveredModelVO[]
  defaultChatModel: string | null
  defaultImageModel: string | null
  active: boolean
  updatedAt: string | null
}

export interface SaveApiProviderRequest {
  id?: number
  providerName: string
  baseUrl: string
  apiKey?: string
  cachedModels?: DiscoveredModelVO[]
  defaultChatModel?: string | null
  defaultImageModel?: string | null
  active?: boolean
}

export interface DiscoverModelsRequest {
  providerId?: number
  baseUrl?: string
  apiKey?: string
  persistCache?: boolean
}

export interface DefaultFreeProviderVO {
  providerCode: string
  providerName: string
  models: DiscoveredModelVO[]
}

export function fetchDefaultFreeProviders(): Promise<DefaultFreeProviderVO[]> {
  return apiRequest<DefaultFreeProviderVO[]>('/api/user/api-providers/defaults', {
    skipAuthRefresh: true,
  })
}

export function fetchApiProviders(): Promise<ApiProviderVO[]> {
  return apiRequest<ApiProviderVO[]>('/api/user/api-providers')
}

export function saveApiProvider(payload: SaveApiProviderRequest): Promise<ApiProviderVO> {
  return apiRequest<ApiProviderVO>('/api/user/api-providers', {
    method: 'POST',
    body: payload,
  })
}

export function activateApiProvider(id: number): Promise<ApiProviderVO> {
  return apiRequest<ApiProviderVO>(`/api/user/api-providers/${id}/activate`, {
    method: 'PUT',
  })
}

export function deleteApiProvider(id: number): Promise<void> {
  return apiRequest<void>(`/api/user/api-providers/${id}`, {
    method: 'DELETE',
  })
}

export function discoverProviderModels(payload: DiscoverModelsRequest): Promise<DiscoverModelsVO> {
  return apiRequest<DiscoverModelsVO>('/api/user/api-providers/discover-models', {
    method: 'POST',
    body: payload,
  })
}
