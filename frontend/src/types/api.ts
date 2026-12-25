export interface ApiResult<T> {
  code: number
  message: string
  data: T
  timestamp: number
}

export interface ComponentHealth {
  status: 'UP' | 'DOWN' | string
  tables?: number
  ping?: string
  service?: string
  version?: string
  detail?: string
}

export interface HealthVO {
  status: 'UP' | 'DEGRADED' | string
  service: string
  mysql: ComponentHealth
  redis: ComponentHealth
  pythonEngine: ComponentHealth
}

export type ReasoningEffort = 'none' | 'low' | 'high' | 'xhigh'

export type ThemeMode = 'system' | 'light' | 'dark'

export interface SseStatusPayload {
  requestId: string
  stage: string
  text: string
  model?: string
  sessionId?: number
  sessionTitle?: string
  userMessageId?: number
}

export interface SseDeltaPayload {
  delta: string
}

export interface SseSourceItem {
  label: string
  url: string
}

export interface SseImagePayload {
  imageId: number
  url: string
  model: string
  ratio: string
  prompt?: string
}

export interface SseDonePayload {
  messageId?: number
  sessionId?: number
  sessionTitle?: string
  stopped?: boolean
  guestRemaining?: number
  usage?: {
    promptTokens: number
    completionTokens: number
  }
}
