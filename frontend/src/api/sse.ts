import { getAccessToken, refreshAuthSession } from '@/api/http'
import type {
  SseBrowserFramePayload,
  SseDeltaPayload,
  SseDonePayload,
  SseImagePayload,
  SseSourceItem,
  SseStatusPayload,
} from '@/types/api'

export interface SseHandlers {
  onStatus?: (payload: SseStatusPayload) => void
  onCot?: (payload: SseDeltaPayload) => void
  onToken?: (payload: SseDeltaPayload) => void
  onSources?: (payload: SseSourceItem[]) => void
  onImage?: (payload: SseImagePayload) => void
  onBrowserFrame?: (payload: SseBrowserFramePayload) => void
  onPlaceCard?: (payload: Record<string, unknown>) => void
  onDone?: (payload: SseDonePayload) => void
  onError?: (error: Error) => void
}

export interface SseStreamHandle {
  stop: () => Promise<void>
  finished: Promise<void>
}

export function startSseStream(
  url: string,
  payload: Record<string, unknown>,
  handlers: SseHandlers
): SseStreamHandle {
  const controller = new AbortController()
  let activeRequestId: string | null =
    typeof payload.requestId === 'string' ? payload.requestId : null

  const execute = async (allowRetry: boolean): Promise<void> => {
    const headers = new Headers({
      'Content-Type': 'application/json',
      Accept: 'text/event-stream',
    })
    const token = getAccessToken()
    if (token) {
      headers.set('Authorization', `Bearer ${token}`)
    }

    const resp = await fetch(url, {
      method: 'POST',
      headers,
      body: JSON.stringify(payload),
      credentials: 'include',
      signal: controller.signal,
    })

    if (resp.status === 401 && allowRetry) {
      const refreshed = await refreshAuthSession()
      if (refreshed) {
        return execute(false)
      }
    }

    if (!resp.ok || !resp.body) {
      let message = `流式连接失败 (HTTP ${resp.status})`
      try {
        const errJson = (await resp.json()) as { message?: string }
        if (errJson?.message) {
          message = errJson.message
        }
      } catch {
        // Keep HTTP fallback message
      }
      throw new Error(message)
    }

    const reader = resp.body.getReader()
    const decoder = new TextDecoder('utf-8')
    let buffer = ''

    while (true) {
      const { value, done } = await reader.read()
      if (done) break
      buffer += decoder.decode(value, { stream: true })
      const blocks = buffer.split(/\r?\n\r?\n/)
      buffer = blocks.pop() ?? ''

      for (const block of blocks) {
        dispatchSseBlock(block, handlers, (reqId) => {
          activeRequestId = reqId
        })
      }
    }
  }

  const finished = execute(true).catch((err: unknown) => {
    if (err instanceof DOMException && err.name === 'AbortError') {
      return
    }
    const error = err instanceof Error ? err : new Error(String(err))
    handlers.onError?.(error)
  })

  const stop = async (): Promise<void> => {
    controller.abort()
    if (activeRequestId) {
      const headers = new Headers()
      const token = getAccessToken()
      if (token) {
        headers.set('Authorization', `Bearer ${token}`)
      }
      await fetch(`/api/chat/stop/${encodeURIComponent(activeRequestId)}`, {
        method: 'POST',
        headers,
        credentials: 'include',
      }).catch(() => undefined)
    }
  }

  return { stop, finished }
}

function dispatchSseBlock(
  block: string,
  handlers: SseHandlers,
  captureRequestId: (requestId: string) => void
): void {
  let eventName = 'message'
  const dataLines: string[] = []

  for (const rawLine of block.split(/\r?\n/)) {
    if (rawLine.startsWith('event:')) {
      eventName = rawLine.slice(6).trim()
    } else if (rawLine.startsWith('data:')) {
      dataLines.push(rawLine.slice(5).trimStart())
    }
  }

  if (dataLines.length === 0) return
  const rawData = dataLines.join('\n')

  try {
    const parsed: unknown = JSON.parse(rawData)
    switch (eventName) {
      case 'status': {
        const statusPayload = parsed as SseStatusPayload
        if (statusPayload.requestId) {
          captureRequestId(statusPayload.requestId)
        }
        handlers.onStatus?.(statusPayload)
        break
      }
      case 'cot':
        handlers.onCot?.(parsed as SseDeltaPayload)
        break
      case 'token':
        handlers.onToken?.(parsed as SseDeltaPayload)
        break
      case 'sources':
        handlers.onSources?.(parsed as SseSourceItem[])
        break
      case 'image':
        handlers.onImage?.(parsed as SseImagePayload)
        break
      case 'browser_frame':
        handlers.onBrowserFrame?.(parsed as SseBrowserFramePayload)
        break
      case 'place_card':
        handlers.onPlaceCard?.(parsed as Record<string, unknown>)
        break
      case 'done':
        handlers.onDone?.(parsed as SseDonePayload)
        break
      case 'error': {
        const errPayload = parsed as { message?: string }
        handlers.onError?.(new Error(errPayload.message || '模型生成失败'))
        break
      }
      default:
        break
    }
  } catch {
    // Ignore malformed partial frames
  }
}
