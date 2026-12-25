import { apiRequest } from '@/api/http'
import type { GeneratedImageVO } from '@/api/images'
import type { ReasoningEffort, SseSourceItem } from '@/types/api'

export interface ChatSessionVO {
  id: number
  title: string
  modelId: string | null
  reasoningEffort: ReasoningEffort
  pinned: boolean
  createdAt: string
  updatedAt: string
}

export interface ChatAttachmentVO {
  fileId: string
  name: string
  mimeType: string
  sizeBytes: number
  isImage: boolean
  image?: boolean
  previewUrl?: string
}

export interface ChatMessageVO {
  id: number
  sessionId: number
  role: 'user' | 'assistant'
  content: string
  reasoningContent: string | null
  attachments: ChatAttachmentVO[]
  sources?: SseSourceItem[]
  images?: GeneratedImageVO[]
  promptTokens: number
  completionTokens: number
  createdAt: string
}

export function fetchChatSessions(q?: string): Promise<ChatSessionVO[]> {
  const suffix = q && q.trim() ? `?q=${encodeURIComponent(q.trim())}` : ''
  return apiRequest<ChatSessionVO[]>(`/api/chat/sessions${suffix}`)
}

export function createChatSession(payload?: {
  title?: string
  modelId?: string
  reasoningEffort?: ReasoningEffort
}): Promise<ChatSessionVO> {
  return apiRequest<ChatSessionVO>('/api/chat/sessions', {
    method: 'POST',
    body: payload ?? {},
  })
}

export function updateChatSession(
  id: number,
  payload: {
    title?: string
    pinned?: boolean
    modelId?: string
    reasoningEffort?: ReasoningEffort
  }
): Promise<ChatSessionVO> {
  return apiRequest<ChatSessionVO>(`/api/chat/sessions/${id}`, {
    method: 'PATCH',
    body: payload,
  })
}

export function deleteChatSession(id: number): Promise<void> {
  return apiRequest<void>(`/api/chat/sessions/${id}`, {
    method: 'DELETE',
  })
}

export function fetchSessionMessages(sessionId: number): Promise<ChatMessageVO[]> {
  return apiRequest<ChatMessageVO[]>(`/api/chat/sessions/${sessionId}/messages`)
}

export function uploadChatAttachment(file: File): Promise<ChatAttachmentVO> {
  const formData = new FormData()
  formData.append('file', file)
  return apiRequest<ChatAttachmentVO>('/api/chat/upload', {
    method: 'POST',
    body: formData,
  })
}
