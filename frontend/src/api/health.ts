import { apiRequest } from '@/api/http'
import type { HealthVO } from '@/types/api'

export function fetchSystemHealth(): Promise<HealthVO> {
  return apiRequest<HealthVO>('/api/health', {
    method: 'GET',
    skipAuthRefresh: true,
  })
}
