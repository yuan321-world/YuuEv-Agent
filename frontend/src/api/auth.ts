import { apiRequest } from '@/api/http'
import type { ThemeMode } from '@/types/api'

export interface CaptchaInitVO {
  captchaId: string
  targetPercent: number
  tolerancePercent: number
}

export interface CaptchaVerifyVO {
  captchaToken: string
  expiresInSeconds: number
}

export interface EmailCodeVO {
  cooldownSeconds: number
  expiresInSeconds: number
  devLogOnly: boolean
}

export interface UserProfileVO {
  id: number
  username: string
  email: string | null
  nickname: string
  avatarUrl: string | null
  themeMode: ThemeMode
  preferenceText: string | null
  totalTokens: number
}

export interface AuthTokenVO {
  accessToken: string
  expiresInSeconds: number
  user: UserProfileVO
}

export interface GithubOAuthUrlVO {
  authorizeUrl: string
  state: string
}

export type UsageRangeDays = 1 | 7 | 30 | 0

export interface UsageOverviewVO {
  totalTokens: number
  promptTokens: number
  completionTokens: number
  archivedTokens: number
  sessionCount: number
  assistantReplyCount: number
  userMessageCount: number
  imageCount: number
  chatImageCount: number
  studioImageCount: number
  savedPlaceCount: number
  itineraryCount: number
}

export interface UsageTrendPointVO {
  label: string
  fullDate: string
  promptTokens: number
  completionTokens: number
  totalTokens: number
  replyCount: number
  imageCount: number
}

export interface UsageChatModelVO {
  modelId: string
  promptTokens: number
  completionTokens: number
  totalTokens: number
  replyCount: number
  sharePercent: number
}

export interface UsageImageModelVO {
  modelId: string
  imageCount: number
  sharePercent: number
}

export interface UsageStatsVO {
  days: UsageRangeDays
  trendGranularity: 'HOUR' | 'DAY'
  lifetimeTotalTokens: number
  overview: UsageOverviewVO
  trend: UsageTrendPointVO[]
  chatModels: UsageChatModelVO[]
  imageModels: UsageImageModelVO[]
}

export function initCaptcha(): Promise<CaptchaInitVO> {
  return apiRequest<CaptchaInitVO>('/api/auth/captcha/init', {
    method: 'GET',
    skipAuthRefresh: true,
  })
}

export function verifyCaptcha(payload: {
  captchaId: string
  offsetPercent: number
  durationMs: number
}): Promise<CaptchaVerifyVO> {
  return apiRequest<CaptchaVerifyVO>('/api/auth/captcha/verify', {
    method: 'POST',
    body: payload,
    skipAuthRefresh: true,
  })
}

export function sendEmailCode(payload: {
  email: string
  purpose: 'register' | 'reset'
  captchaToken: string
}): Promise<EmailCodeVO> {
  return apiRequest<EmailCodeVO>('/api/auth/email-code', {
    method: 'POST',
    body: payload,
    skipAuthRefresh: true,
  })
}

export function registerAccount(payload: {
  username: string
  email: string
  emailCode: string
  password: string
  nickname?: string
  rememberMe: boolean
}): Promise<AuthTokenVO> {
  return apiRequest<AuthTokenVO>('/api/auth/register', {
    method: 'POST',
    body: payload,
    skipAuthRefresh: true,
  })
}

export function loginAccount(payload: {
  account: string
  password: string
  rememberMe: boolean
  captchaToken: string
}): Promise<AuthTokenVO> {
  return apiRequest<AuthTokenVO>('/api/auth/login', {
    method: 'POST',
    body: payload,
    skipAuthRefresh: true,
  })
}

export function refreshAuthToken(): Promise<AuthTokenVO> {
  return apiRequest<AuthTokenVO>('/api/auth/refresh', {
    method: 'POST',
    skipAuthRefresh: true,
  })
}

export function logoutAccount(): Promise<void> {
  return apiRequest<void>('/api/auth/logout', {
    method: 'POST',
    skipAuthRefresh: true,
  })
}

export function resetPassword(payload: {
  email: string
  emailCode: string
  newPassword: string
}): Promise<void> {
  return apiRequest<void>('/api/auth/reset-password', {
    method: 'POST',
    body: payload,
    skipAuthRefresh: true,
  })
}

export function getGithubOAuthUrl(): Promise<GithubOAuthUrlVO> {
  return apiRequest<GithubOAuthUrlVO>('/api/auth/oauth/github/url', {
    method: 'GET',
    skipAuthRefresh: true,
  })
}

export function fetchUserProfile(): Promise<UserProfileVO> {
  return apiRequest<UserProfileVO>('/api/user/profile', {
    method: 'GET',
  })
}

export function updateUserProfile(payload: {
  nickname?: string
  themeMode?: ThemeMode
  preferenceText?: string
}): Promise<UserProfileVO> {
  return apiRequest<UserProfileVO>('/api/user/profile', {
    method: 'PUT',
    body: payload,
  })
}

export function fetchUserUsage(days: UsageRangeDays = 7): Promise<UsageStatsVO> {
  return apiRequest<UsageStatsVO>(`/api/user/usage?days=${days}`, {
    method: 'GET',
  })
}
