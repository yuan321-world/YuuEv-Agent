import { apiRequest } from '@/api/http'

export type ImageAspectRatio = '1:1' | '16:9' | '3:4'

export interface ImageModelOptionVO {
  id: string
  providerId: number | null
  providerName: string
  freeProviderCode: string | null
  isFree: boolean
}

export interface GeneratedImageVO {
  id: number
  sessionId: number | null
  prompt: string
  modelId: string
  aspectRatio: ImageAspectRatio | string
  url: string
  createdAt: string
}

export interface GenerateImageRequest {
  prompt: string
  providerId?: number | null
  modelId?: string
  freeProviderCode?: string | null
  aspectRatio: ImageAspectRatio
  sessionId?: number | null
}

export function fetchImageModels(): Promise<ImageModelOptionVO[]> {
  return apiRequest<ImageModelOptionVO[]>('/api/images/models')
}

export function generateStudioImage(payload: GenerateImageRequest): Promise<GeneratedImageVO> {
  return apiRequest<GeneratedImageVO>('/api/images/generate', {
    method: 'POST',
    body: payload,
  })
}

export function fetchGalleryImages(limit = 60): Promise<GeneratedImageVO[]> {
  return apiRequest<GeneratedImageVO[]>(`/api/images?limit=${limit}`)
}

export function deleteGalleryImage(id: number): Promise<void> {
  return apiRequest<void>(`/api/images/${id}`, {
    method: 'DELETE',
  })
}
