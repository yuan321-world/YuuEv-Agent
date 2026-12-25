import { apiRequest } from '@/api/http'

export type MemoryCategory = 'PROFILE' | 'PREFERENCE' | 'PROJECT' | 'FACT'

export interface UserMemoryVO {
  id: number
  category: MemoryCategory
  content: string
  sourceSessionId: number | null
  enabled: boolean
  createdAt: string
  updatedAt: string
}

export function fetchUserMemories(): Promise<UserMemoryVO[]> {
  return apiRequest<UserMemoryVO[]>('/api/user/memories')
}

export function createUserMemory(payload: {
  category: MemoryCategory
  content: string
}): Promise<UserMemoryVO> {
  return apiRequest<UserMemoryVO>('/api/user/memories', {
    method: 'POST',
    body: payload,
  })
}

export function updateUserMemory(
  id: number,
  payload: {
    category?: MemoryCategory
    content?: string
    enabled?: boolean
  }
): Promise<UserMemoryVO> {
  return apiRequest<UserMemoryVO>(`/api/user/memories/${id}`, {
    method: 'PATCH',
    body: payload,
  })
}

export function deleteUserMemory(id: number): Promise<void> {
  return apiRequest<void>(`/api/user/memories/${id}`, {
    method: 'DELETE',
  })
}

export function clearAllUserMemories(): Promise<void> {
  return apiRequest<void>('/api/user/memories', {
    method: 'DELETE',
  })
}
