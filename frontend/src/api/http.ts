import type { ApiResult } from '@/types/api'

const ACCESS_TOKEN_KEY = 'yuuev-access-token'
const CODE_UNAUTHORIZED = 40100

let refreshInFlight: Promise<string | null> | null = null

export class ApiError extends Error {
  readonly code: number
  readonly status: number

  constructor(code: number, message: string, status: number) {
    super(message)
    this.name = 'ApiError'
    this.code = code
    this.status = status
  }
}

export function getAccessToken(): string | null {
  return sessionStorage.getItem(ACCESS_TOKEN_KEY)
}

export function setAccessToken(token: string | null): void {
  if (token) {
    sessionStorage.setItem(ACCESS_TOKEN_KEY, token)
  } else {
    sessionStorage.removeItem(ACCESS_TOKEN_KEY)
  }
}

async function silentRefreshToken(): Promise<string | null> {
  if (!refreshInFlight) {
    refreshInFlight = (async () => {
      try {
        const resp = await fetch('/api/auth/refresh', {
          method: 'POST',
          credentials: 'include',
        })
        if (!resp.ok) {
          setAccessToken(null)
          return null
        }
        const payload = (await resp.json()) as ApiResult<{ accessToken?: string }>
        if (payload.code === 0 && payload.data?.accessToken) {
          setAccessToken(payload.data.accessToken)
          return payload.data.accessToken
        }
        setAccessToken(null)
        return null
      } catch {
        setAccessToken(null)
        return null
      } finally {
        refreshInFlight = null
      }
    })()
  }
  return refreshInFlight
}

export interface RequestOptions extends Omit<RequestInit, 'body'> {
  body?: unknown
  skipAuthRefresh?: boolean
}

export async function apiRequest<T>(url: string, options: RequestOptions = {}): Promise<T> {
  const { body, skipAuthRefresh = false, headers: customHeaders, ...rest } = options
  const headers = new Headers(customHeaders)
  const token = getAccessToken()
  if (token && !headers.has('Authorization')) {
    headers.set('Authorization', `Bearer ${token}`)
  }

  let requestBody: BodyInit | undefined
  if (body instanceof FormData) {
    requestBody = body
  } else if (body !== undefined) {
    if (!headers.has('Content-Type')) {
      headers.set('Content-Type', 'application/json')
    }
    requestBody = JSON.stringify(body)
  }

  const resp = await fetch(url, {
    ...rest,
    headers,
    body: requestBody,
    credentials: 'include',
  })

  const contentType = resp.headers.get('content-type') || ''
  if (!contentType.includes('application/json')) {
    if (!resp.ok) {
      throw new ApiError(resp.status, `HTTP ${resp.status}`, resp.status)
    }
    return undefined as T
  }

  const result = (await resp.json()) as ApiResult<T>
  const needsRefresh =
    !skipAuthRefresh &&
    !url.startsWith('/api/auth/refresh') &&
    (resp.status === 401 || result.code === CODE_UNAUTHORIZED)

  if (needsRefresh) {
    const newToken = await silentRefreshToken()
    if (newToken) {
      return apiRequest<T>(url, { ...options, skipAuthRefresh: true })
    }
  }

  if (result.code !== 0) {
    throw new ApiError(result.code, result.message || '请求失败', resp.status)
  }

  return result.data
}

export async function refreshAuthSession(): Promise<string | null> {
  return silentRefreshToken()
}
