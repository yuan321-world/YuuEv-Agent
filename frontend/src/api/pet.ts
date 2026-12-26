import { apiRequest } from '@/api/http'

export type PetMood =
  | 'idle'
  | 'happy'
  | 'shy'
  | 'thinking'
  | 'eureka'
  | 'curtsy'
  | 'yawn'
  | 'error'

export type PetPersona = 'maid' | 'tsundere' | 'cute' | 'roast'

export interface PetChatMessage {
  id: string
  role: 'user' | 'assistant'
  content: string
  mood?: PetMood
  createdAt: number
}

export interface PetChatRequestPayload {
  message: string
  history: Array<{ role: 'user' | 'assistant'; content: string }>
  persona?: PetPersona
}

export interface PetChatVO {
  reply: string
  mood: PetMood
  modelId: string
}

export async function sendPetChat(payload: PetChatRequestPayload): Promise<PetChatVO> {
  return apiRequest<PetChatVO>('/api/pet/chat', {
    method: 'POST',
    body: payload,
  })
}
