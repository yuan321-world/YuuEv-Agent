import { acceptHMRUpdate, defineStore } from 'pinia'
import { ref } from 'vue'
import type { PetPersona } from '@/api/pet'
import type { YuuHeadwearId, YuuOutfitId } from '@/utils/yuuPetCatalog'

const PET_ENABLED_STORAGE_KEY = 'yuuev-pet-enabled-v1'
const PET_WARDROBE_STORAGE_KEY = 'yuuev-pet-wardrobe-v1'

const VALID_OUTFITS = new Set<YuuOutfitId>(['silver_maid', 'winter_cloak', 'academy_sailor'])
const VALID_HEADWEARS = new Set<YuuHeadwearId>([
  'none',
  'twintails',
  'cat_ears',
  'ice_crown',
  'winter_beret',
  'bunny_ears',
  'round_glasses',
])
const VALID_PERSONAS = new Set<PetPersona>(['maid', 'tsundere', 'cute', 'roast'])

function loadInitialPetEnabled(): boolean {
  try {
    const raw = localStorage.getItem(PET_ENABLED_STORAGE_KEY)
    if (raw === 'false') return false
    return true
  } catch {
    return true
  }
}

interface SavedWardrobe {
  outfitId: YuuOutfitId
  headwearId: YuuHeadwearId
  personaId: PetPersona
}

function loadInitialWardrobe(): SavedWardrobe {
  const fallback: SavedWardrobe = {
    outfitId: 'silver_maid',
    headwearId: 'none',
    personaId: 'maid',
  }
  try {
    const raw = localStorage.getItem(PET_WARDROBE_STORAGE_KEY)
    if (!raw) return fallback
    const parsed = JSON.parse(raw) as Partial<SavedWardrobe>
    return {
      outfitId:
        parsed.outfitId && VALID_OUTFITS.has(parsed.outfitId)
          ? parsed.outfitId
          : fallback.outfitId,
      headwearId:
        parsed.headwearId && VALID_HEADWEARS.has(parsed.headwearId)
          ? parsed.headwearId
          : fallback.headwearId,
      personaId:
        parsed.personaId && VALID_PERSONAS.has(parsed.personaId)
          ? parsed.personaId
          : fallback.personaId,
    }
  } catch {
    return fallback
  }
}

export const usePetStore = defineStore('pet', () => {
  const initialWardrobe = loadInitialWardrobe()

  const enabled = ref<boolean>(loadInitialPetEnabled())
  const outfitId = ref<YuuOutfitId>(initialWardrobe.outfitId)
  const headwearId = ref<YuuHeadwearId>(initialWardrobe.headwearId)
  const personaId = ref<PetPersona>(initialWardrobe.personaId)

  const persistWardrobe = (): void => {
    try {
      localStorage.setItem(
        PET_WARDROBE_STORAGE_KEY,
        JSON.stringify({
          outfitId: outfitId.value,
          headwearId: headwearId.value,
          personaId: personaId.value,
        })
      )
    } catch {
      // Ignore storage quota errors
    }
  }

  const setEnabled = (next: boolean): void => {
    enabled.value = next
    try {
      localStorage.setItem(PET_ENABLED_STORAGE_KEY, next ? 'true' : 'false')
    } catch {
      // Ignore storage quota errors
    }
  }

  const toggleEnabled = (): void => {
    setEnabled(!enabled.value)
  }

  const setOutfit = (next: YuuOutfitId): void => {
    if (!VALID_OUTFITS.has(next)) return
    outfitId.value = next
    persistWardrobe()
  }

  const setHeadwear = (next: YuuHeadwearId): void => {
    if (!VALID_HEADWEARS.has(next)) return
    headwearId.value = next
    persistWardrobe()
  }

  const setPersona = (next: PetPersona): void => {
    if (!VALID_PERSONAS.has(next)) return
    personaId.value = next
    persistWardrobe()
  }

  return {
    enabled,
    outfitId,
    headwearId,
    personaId,
    setEnabled,
    toggleEnabled,
    setOutfit,
    setHeadwear,
    setPersona,
  }
})

if (import.meta.hot) {
  import.meta.hot.accept(acceptHMRUpdate(usePetStore, import.meta.hot))
}
