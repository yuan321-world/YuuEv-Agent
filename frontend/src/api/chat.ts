import { apiRequest } from '@/api/http'
import type { GeneratedImageVO } from '@/api/images'
import type { ReasoningEffort, SseSourceItem } from '@/types/api'

export interface ChatSessionVO {
  id: number
  title: string
  modelId: string | null
  reasoningEffort: ReasoningEffort
  pinned: boolean
  archived: boolean
  contextSummary: string | null
  summaryUntilMsgId: number
  createdAt: string
  updatedAt: string
}

export interface ContextCompressVO {
  sessionId: number
  compressed: boolean
  contextSummary: string | null
  summaryUntilMsgId: number
  compressedCount: number
  keptRecentCount: number
  message: string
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

export function fetchChatSessions(q?: string, archived = false): Promise<ChatSessionVO[]> {
  const params = new URLSearchParams()
  if (q && q.trim()) {
    params.set('q', q.trim())
  }
  if (archived) {
    params.set('archived', 'true')
  }
  const qs = params.toString()
  return apiRequest<ChatSessionVO[]>(`/api/chat/sessions${qs ? `?${qs}` : ''}`)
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
    archived?: boolean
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

export function compressChatSession(
  sessionId: number,
  focus?: string
): Promise<ContextCompressVO> {
  const trimmed = focus?.trim()
  return apiRequest<ContextCompressVO>(`/api/chat/sessions/${sessionId}/compress`, {
    method: 'POST',
    body: trimmed ? { focus: trimmed } : {},
  })
}

export interface AudioTranscribeVO {
  text: string
  language: string
  durationMs: number
  elapsedMs: number
  engine: string
}

export function uploadChatAttachment(file: File): Promise<ChatAttachmentVO> {
  const formData = new FormData()
  formData.append('file', file)
  return apiRequest<ChatAttachmentVO>('/api/chat/upload', {
    method: 'POST',
    body: formData,
  })
}

export function transcribeChatAudio(
  audioBlob: Blob,
  filename = 'voice.webm',
  language = 'auto'
): Promise<AudioTranscribeVO> {
  const formData = new FormData()
  formData.append('file', audioBlob, filename)
  formData.append('language', language)
  return apiRequest<AudioTranscribeVO>('/api/chat/transcribe', {
    method: 'POST',
    body: formData,
  })
}
