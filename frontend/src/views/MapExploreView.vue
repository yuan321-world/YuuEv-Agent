<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import {
  deleteMapItinerary,
  fetchMapCities,
  fetchMapItineraries,
  fetchMapPlaces,
  fetchSavedPlaces,
  planMapItinerary,
  removeSavedPlace,
  saveMapPlace,
  type ItineraryStopVO,
  type MapCityVO,
  type MapFilterType,
  type MapItineraryVO,
  type MapNearbyPair,
  type MapPlaceCard,
  type MapPlaceVO,
  type MapSavedPlaceVO,
  type MapWeatherVO,
} from '@/api/map'
import MapItineraryPanel from '@/components/map/MapItineraryPanel.vue'
import MapPlaceDetailPanel from '@/components/map/MapPlaceDetailPanel.vue'
import { useAuthStore } from '@/stores/auth'
import { useExtensionStore } from '@/stores/extensions'
import { useProviderStore } from '@/stores/provider'
import { useThemeStore } from '@/stores/theme'
import {
  hasAmapJsKey,
  loadAmapSdk,
  type AMapGlobal,
  type AMapMapInstance,
  type AMapMarkerInstance,
  type AMapPolylineInstance,
  type AMapTileLayerInstance,
} from '@/utils/amapLoader'

const router = useRouter()
const authStore = useAuthStore()
const extensionStore = useExtensionStore()
const providerStore = useProviderStore()
const themeStore = useThemeStore()

const amapPoiEnabled = computed(
  () => !authStore.isAuthenticated || extensionStore.isPluginEnabled('amap_poi')
)
const amapRouteEnabled = computed(
  () => !authStore.isAuthenticated || extensionStore.isPluginEnabled('amap_route')
)

const mapContainerRef = ref<HTMLElement | null>(null)
const popularCities = ref<MapCityVO[]>([])
const searchedCities = ref<MapCityVO[]>([])
const searchingCities = ref(false)
const currentCity = ref<MapCityVO>({
  code: 'nanjing',
  name: '南京',
  adcode: '320100',
  centerLng: 118.796877,
  centerLat: 32.060255,
})

const cityPickerOpen = ref(false)
const cityFilterQuery = ref('')
const activeType = ref<MapFilterType>('all')
const searchInput = ref('')
const activeQuery = ref('')
const mapLayerMode = ref<'standard' | 'satellite'>('standard')
const panelTab = ref<'discover' | 'saved' | 'itineraries'>('discover')

const weather = ref<MapWeatherVO | null>(null)
const places = ref<MapPlaceVO[]>([])
const savedPlaces = ref<MapSavedPlaceVO[]>([])
const itineraries = ref<MapItineraryVO[]>([])
const selectedPlace = ref<MapPlaceVO | null>(null)
const activeItinerary = ref<MapItineraryVO | null>(null)
const cacheHit = ref(false)
const loadingPlaces = ref(false)
const placesError = ref<string | null>(null)
const savingBusy = ref(false)

const checkedPoiIds = ref<string[]>([])
const getDefaultTravelDate = (): string => {
  const d = new Date()
  d.setDate(d.getDate() + 1)
  const y = d.getFullYear()
  const m = String(d.getMonth() + 1).padStart(2, '0')
  const day = String(d.getDate()).padStart(2, '0')
  return `${y}-${m}-${day}`
}
const planDate = ref<string>(getDefaultTravelDate())
const planStartTime = ref<string>('09:30')
const planBudgetInput = ref<string>('')
const planningRoute = ref(false)
const planError = ref<string | null>(null)
const deletingItineraryId = ref<number | null>(null)

const mapReady = ref(false)
const mapError = ref<string | null>(null)

const exploreCardCache = ref<Record<string, MapPlaceCard>>({})

let amapGlobal: AMapGlobal | null = null
let mapInstance: AMapMapInstance | null = null
let satelliteLayers: AMapTileLayerInstance[] = []
let routePolylines: AMapPolylineInstance[] = []
let routeStopMarkers: AMapMarkerInstance[] = []
let citySearchTimer: number | null = null
const markerMap = new Map<string, { marker: AMapMarkerInstance; place: MapPlaceVO }>()

const filterTabs: { value: MapFilterType; label: string }[] = [
  { value: 'all', label: '全部' },
  { value: 'spot', label: '热门景点' },
  { value: 'food', label: '好吃餐厅' },
]

const citySubtitles: Record<string, string> = {
  nanjing: '江苏 · 六朝古都',
  shanghai: '沪 · 摩登江景',
  chengdu: '四川 · 烟火美食',
  beijing: '京 · 皇城胡同',
  hangzhou: '浙江 · 西湖诗画',
  xian: '陕西 · 盛唐长安',
  chongqing: '渝 · 8D 山城',
  suzhou: '江苏 · 园林水乡',
  guangzhou: '广东 · 岭南早茶',
  shenzhen: '广东 · 滨海都市',
}

const displayedCities = computed<MapCityVO[]>(() => {
  return cityFilterQuery.value.trim() ? searchedCities.value : popularCities.value
})

const savedPoiSet = computed<Set<string>>(() => {
  return new Set(savedPlaces.value.map((s) => s.poiId))
})

const isPlaceSaved = (poiId: string): boolean => {
  return savedPoiSet.value.has(poiId)
}

function escapeMarkerText(value: string): string {
  return value
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
}

function buildMarkerHtml(place: MapPlaceVO, active: boolean, dark: boolean): string {
  const shortName = place.name.length > 10 ? `${place.name.slice(0, 10)}…` : place.name
  const safeName = escapeMarkerText(shortName)
  const isFood = place.placeType === 'FOOD'

  const bg = active
    ? dark
      ? '#ffffff'
      : '#171717'
    : dark
      ? '#262626'
      : '#ffffff'
  const fg = active
    ? dark
      ? '#171717'
      : '#ffffff'
    : dark
      ? '#f5f5f5'
      : '#171717'
  const border = active
    ? dark
      ? '#ffffff'
      : '#171717'
    : dark
      ? '#404040'
      : '#d4d4d4'
  const dotColor = isFood ? '#d97706' : '#0f766e'

  return `
    <div style="
      display:inline-flex;align-items:center;gap:6px;
      padding:4px 10px;border-radius:9999px;
      background:${bg};color:${fg};border:1px solid ${border};
      box-shadow:0 4px 14px rgba(0,0,0,${active ? '0.24' : '0.12'});
      font-size:12px;font-weight:${active ? '600' : '500'};line-height:1.2;
      white-space:nowrap;cursor:pointer;transform:translate(-50%,-100%);
      font-family:-apple-system,BlinkMacSystemFont,'PingFang SC',sans-serif;
    ">
      <span style="width:7px;height:7px;border-radius:9999px;background:${dotColor};flex-shrink:0;"></span>
      <span>${safeName}</span>
    </div>
  `
}

const syncMarkerStyles = (): void => {
  const dark = themeStore.resolvedTheme === 'dark'
  const selectedId = selectedPlace.value?.poiId ?? null
  markerMap.forEach(({ marker, place }, poiId) => {
    const isActive = poiId === selectedId
    marker.setContent(buildMarkerHtml(place, isActive, dark))
    marker.setzIndex(isActive ? 200 : 100)
  })
}

const renderMarkers = (fitView = true): void => {
  if (!mapInstance || !amapGlobal) return

  if (markerMap.size > 0) {
    mapInstance.remove(Array.from(markerMap.values()).map((item) => item.marker))
    markerMap.clear()
  }

  const dark = themeStore.resolvedTheme === 'dark'
  const created: AMapMarkerInstance[] = []

  for (const place of places.value) {
    const isActive = selectedPlace.value?.poiId === place.poiId
    const marker = new amapGlobal.Marker({
      position: [place.lng, place.lat],
      content: buildMarkerHtml(place, isActive, dark),
      offset: new amapGlobal.Pixel(0, 0),
      zIndex: isActive ? 200 : 100,
    })
    marker.on('click', () => {
      selectPlace(place)
    })
    markerMap.set(place.poiId, { marker, place })
    created.push(marker)
  }

  if (created.length > 0) {
    mapInstance.add(created)
    if (fitView) {
      const localMarkers = created.filter((_, idx) => {
        const p = places.value[idx]
        if (!p) return false
        return (
          Math.abs(p.lng - currentCity.value.centerLng) <= 2.0 &&
          Math.abs(p.lat - currentCity.value.centerLat) <= 2.0
        )
      })
      if (localMarkers.length > 0) {
        mapInstance.setFitView(localMarkers, false, [92, 56, 56, 56], 15)
      } else {
        mapInstance.setZoomAndCenter(12, [currentCity.value.centerLng, currentCity.value.centerLat])
      }
    }
  } else {
    mapInstance.setZoomAndCenter(12, [currentCity.value.centerLng, currentCity.value.centerLat])
  }
}

const buildRouteStopMarkerHtml = (stop: ItineraryStopVO, dark: boolean): string => {
  const shortName = stop.name.length > 10 ? `${stop.name.slice(0, 10)}…` : stop.name
  const safeName = escapeMarkerText(shortName)
  const badgeBg = dark ? '#ffffff' : '#171717'
  const badgeFg = dark ? '#171717' : '#ffffff'
  const pillBg = dark ? '#1f2937' : '#ffffff'
  const pillFg = dark ? '#f5f5f5' : '#171717'
  const border = dark ? '#2dd4bf' : '#0f766e'

  return `
    <div style="
      display:inline-flex;align-items:center;gap:6px;
      padding:3px 10px 3px 4px;border-radius:9999px;
      background:${pillBg};color:${pillFg};border:1.5px solid ${border};
      box-shadow:0 6px 18px rgba(0,0,0,0.22);
      font-size:12px;font-weight:600;line-height:1.2;
      white-space:nowrap;cursor:pointer;transform:translate(-50%,-100%);
      font-family:-apple-system,BlinkMacSystemFont,'PingFang SC',sans-serif;
    ">
      <span style="
        display:inline-flex;align-items:center;justify-content:center;
        width:20px;height:20px;border-radius:9999px;
        background:${badgeBg};color:${badgeFg};font-size:11px;font-weight:700;
      ">${stop.order}</span>
      <span>${safeName}</span>
    </div>
  `
}

const clearRouteOverlays = (): void => {
  if (!mapInstance) {
    routePolylines = []
    routeStopMarkers = []
    return
  }
  if (routePolylines.length > 0) {
    mapInstance.remove(routePolylines)
    routePolylines = []
  }
  if (routeStopMarkers.length > 0) {
    mapInstance.remove(routeStopMarkers)
    routeStopMarkers = []
  }
}

const renderItineraryOnMap = (itinerary: MapItineraryVO, fitView = true): void => {
  if (!mapInstance || !amapGlobal) return
  clearRouteOverlays()

  const dark = themeStore.resolvedTheme === 'dark'
  const createdPolylines: AMapPolylineInstance[] = []
  const createdMarkers: AMapMarkerInstance[] = []

  for (const leg of itinerary.routeLegs ?? []) {
    if (!leg.polyline || leg.polyline.length < 2) continue
    const isWalking = leg.mode === 'walking'
    const line = new amapGlobal.Polyline({
      path: leg.polyline,
      strokeColor: isWalking ? (dark ? '#2dd4bf' : '#0f766e') : (dark ? '#38bdf8' : '#171717'),
      strokeWeight: isWalking ? 5 : 6,
      strokeOpacity: 0.92,
      strokeStyle: isWalking ? 'dashed' : 'solid',
      lineJoin: 'round',
      lineCap: 'round',
      showDir: true,
      zIndex: 180,
    })
    createdPolylines.push(line)
  }

  for (const stop of itinerary.schedule ?? []) {
    const marker = new amapGlobal.Marker({
      position: [stop.lng, stop.lat],
      content: buildRouteStopMarkerHtml(stop, dark),
      offset: new amapGlobal.Pixel(0, 0),
      zIndex: 300 + stop.order,
    })
    marker.on('click', () => {
      focusItineraryStop(stop)
    })
    createdMarkers.push(marker)
  }

  if (createdPolylines.length > 0) {
    mapInstance.add(createdPolylines)
    routePolylines = createdPolylines
  }
  if (createdMarkers.length > 0) {
    mapInstance.add(createdMarkers)
    routeStopMarkers = createdMarkers
  }
  if (fitView && (createdPolylines.length > 0 || createdMarkers.length > 0)) {
    mapInstance.setFitView([...createdPolylines, ...createdMarkers], false, [92, 56, 56, 56], 15)
  }
}

const focusItineraryStop = (stop: ItineraryStopVO): void => {
  if (!mapInstance) return
  mapInstance.setZoomAndCenter(15, [stop.lng, stop.lat])
}

const openItineraryView = (item: MapItineraryVO): void => {
  selectedPlace.value = null
  activeItinerary.value = item
  renderItineraryOnMap(item, true)
}

const closeActiveItinerary = (): void => {
  activeItinerary.value = null
  clearRouteOverlays()
  renderMarkers(true)
}

const selectPlace = (place: MapPlaceVO): void => {
  if (activeItinerary.value) {
    activeItinerary.value = null
    clearRouteOverlays()
  }
  selectedPlace.value = place
  if (!places.value.some((p) => p.poiId === place.poiId)) {
    places.value = [place, ...places.value]
    renderMarkers(false)
  } else {
    syncMarkerStyles()
  }
  if (mapInstance) {
    mapInstance.setZoomAndCenter(15, [place.lng, place.lat])
  }
}

const selectSavedPlace = (item: MapSavedPlaceVO): void => {
  if (item.aiSummary) {
    exploreCardCache.value[item.poiId] = item.aiSummary
  }
  const asPlace: MapPlaceVO = {
    poiId: item.poiId,
    cityCode: item.cityCode,
    placeType: item.placeType,
    name: item.name,
    category: item.placeType === 'FOOD' ? '餐厅美食' : '热门景点',
    lng: item.lng,
    lat: item.lat,
    address: item.address ?? '',
    district: '',
    rating: item.rating,
    avgCost: item.avgCost ?? '',
    openHours: item.openHours ?? '',
    tel: '',
    photos: [],
    distanceMeters: null,
    saved: true,
  }
  selectPlace(asPlace)
}

const handleJumpNearby = (pair: MapNearbyPair): void => {
  const existing = places.value.find((p) => p.poiId === pair.poiId)
  if (existing) {
    selectPlace(existing)
    return
  }
  const nextPlace: MapPlaceVO = {
    poiId: pair.poiId,
    cityCode: currentCity.value.code,
    placeType: pair.placeType,
    name: pair.name,
    category: pair.category || (pair.placeType === 'FOOD' ? '餐厅美食' : '热门景点'),
    lng: pair.lng,
    lat: pair.lat,
    address: pair.address || '',
    district: pair.district || '',
    rating: pair.rating,
    avgCost: pair.avgCost || '',
    openHours: pair.openHours || '',
    tel: '',
    photos: [],
    distanceMeters: pair.distanceMeters,
    saved: isPlaceSaved(pair.poiId),
  }
  selectPlace(nextPlace)
}

const handleCardReady = (poiId: string, card: MapPlaceCard): void => {
  exploreCardCache.value[poiId] = card
}

const clearSelectedPlace = (): void => {
  selectedPlace.value = null
  syncMarkerStyles()
}

const loadSavedPlacesList = async (): Promise<void> => {
  if (!authStore.isAuthenticated) {
    savedPlaces.value = []
    checkedPoiIds.value = []
    return
  }
  try {
    savedPlaces.value = await fetchSavedPlaces()
    const validIds = new Set(savedPlaces.value.map((s) => s.poiId))
    checkedPoiIds.value = checkedPoiIds.value.filter((id) => validIds.has(id))
  } catch {
    // Keep existing list on transient error
  }
}

const loadItinerariesList = async (): Promise<void> => {
  if (!authStore.isAuthenticated) {
    itineraries.value = []
    return
  }
  try {
    itineraries.value = await fetchMapItineraries()
  } catch {
    // Keep existing list on transient error
  }
}

const toggleSavedPlaceCheck = (poiId: string): void => {
  planError.value = null
  if (checkedPoiIds.value.includes(poiId)) {
    checkedPoiIds.value = checkedPoiIds.value.filter((id) => id !== poiId)
  } else {
    if (checkedPoiIds.value.length >= 8) {
      planError.value = '单次串联最多勾选 8 个地点'
      return
    }
    checkedPoiIds.value = [...checkedPoiIds.value, poiId]
  }
}

const selectAllCurrentCitySaved = (): void => {
  planError.value = null
  const inCity = savedPlaces.value
    .filter((s) => s.cityCode === currentCity.value.code || s.cityCode === currentCity.value.adcode)
    .slice(0, 8)
    .map((s) => s.poiId)
  if (inCity.length >= 2) {
    checkedPoiIds.value = inCity
  } else {
    checkedPoiIds.value = savedPlaces.value.slice(0, 8).map((s) => s.poiId)
  }
}

const handlePlanRoute = async (): Promise<void> => {
  if (!authStore.isAuthenticated) {
    authStore.openModal('login')
    return
  }
  if (checkedPoiIds.value.length < 2 || planningRoute.value) return

  const checkedItems = savedPlaces.value.filter((s) => checkedPoiIds.value.includes(s.poiId))
  const targetCityCode = checkedItems[0]?.cityCode || currentCity.value.code
  const parsedBudget = planBudgetInput.value.trim() ? Number(planBudgetInput.value.trim()) : null
  if (parsedBudget !== null && (Number.isNaN(parsedBudget) || parsedBudget < 0)) {
    planError.value = '请输入有效的非负预算金额'
    return
  }

  planningRoute.value = true
  planError.value = null
  try {
    const planned = await planMapItinerary({
      cityCode: targetCityCode,
      travelDate: planDate.value || getDefaultTravelDate(),
      poiIds: checkedPoiIds.value,
      startTime: planStartTime.value || '09:30',
      maxBudgetRmb: parsedBudget,
      modelId: providerStore.selectedModelId || undefined,
      freeProviderCode: providerStore.selectedFreeProviderCode || undefined,
    })
    itineraries.value = [planned, ...itineraries.value.filter((i) => i.itineraryId !== planned.itineraryId)]
    openItineraryView(planned)
  } catch (err: unknown) {
    planError.value = err instanceof Error ? err.message : '串联行程规划失败，请稍后重试'
  } finally {
    planningRoute.value = false
  }
}

const handleDeleteItinerary = async (id: number): Promise<void> => {
  if (deletingItineraryId.value === id) return
  deletingItineraryId.value = id
  try {
    await deleteMapItinerary(id)
    itineraries.value = itineraries.value.filter((item) => item.itineraryId !== id)
    if (activeItinerary.value?.itineraryId === id) {
      if (itineraries.value[0]) {
        openItineraryView(itineraries.value[0])
      } else {
        closeActiveItinerary()
        panelTab.value = 'itineraries'
      }
    }
  } finally {
    deletingItineraryId.value = null
  }
}

const handleToggleSave = async (card: MapPlaceCard | null): Promise<void> => {
  const place = selectedPlace.value
  if (!place) return
  if (!authStore.isAuthenticated) {
    authStore.openModal('login')
    return
  }

  savingBusy.value = true
  try {
    if (isPlaceSaved(place.poiId)) {
      await removeSavedPlace(place.poiId)
      savedPlaces.value = savedPlaces.value.filter((s) => s.poiId !== place.poiId)
    } else {
      const saved = await saveMapPlace({
        cityCode: place.cityCode || currentCity.value.code,
        poiId: place.poiId,
        placeType: place.placeType,
        name: place.name,
        lng: place.lng,
        lat: place.lat,
        address: place.address,
        rating: place.rating,
        avgCost: place.avgCost,
        openHours: place.openHours,
        aiSummary: card ?? exploreCardCache.value[place.poiId] ?? null,
      })
      savedPlaces.value = [saved, ...savedPlaces.value.filter((s) => s.poiId !== saved.poiId)]
    }
  } finally {
    savingBusy.value = false
  }
}

const handleRemoveSavedFromList = async (poiId: string): Promise<void> => {
  await removeSavedPlace(poiId)
  savedPlaces.value = savedPlaces.value.filter((s) => s.poiId !== poiId)
  checkedPoiIds.value = checkedPoiIds.value.filter((id) => id !== poiId)
}

const loadPlaces = async (): Promise<void> => {
  loadingPlaces.value = true
  placesError.value = null
  try {
    const data = await fetchMapPlaces({
      city: currentCity.value.code,
      type: activeType.value,
      q: activeQuery.value,
    })
    currentCity.value = data.city
    weather.value = data.weather
    places.value = data.places
    cacheHit.value = data.cacheHit

    if (
      selectedPlace.value &&
      !data.places.some((p) => p.poiId === selectedPlace.value?.poiId)
    ) {
      selectedPlace.value = null
    }
    renderMarkers(true)
  } catch (err: unknown) {
    placesError.value = err instanceof Error ? err.message : '加载地图标点失败'
  } finally {
    loadingPlaces.value = false
  }
}

const handleCityQueryInput = (): void => {
  const q = cityFilterQuery.value.trim()
  if (citySearchTimer !== null) {
    window.clearTimeout(citySearchTimer)
  }
  if (!q) {
    searchedCities.value = []
    searchingCities.value = false
    return
  }
  searchingCities.value = true
  citySearchTimer = window.setTimeout(async () => {
    try {
      searchedCities.value = await fetchMapCities(q)
    } catch {
      searchedCities.value = []
    } finally {
      searchingCities.value = false
    }
  }, 260)
}

const selectCity = (city: MapCityVO): void => {
  cityPickerOpen.value = false
  cityFilterQuery.value = ''
  searchedCities.value = []
  if (currentCity.value.adcode === city.adcode && currentCity.value.code === city.code) return
  if (activeItinerary.value) {
    activeItinerary.value = null
    clearRouteOverlays()
  }
  currentCity.value = city
  selectedPlace.value = null
  panelTab.value = 'discover'
  if (mapInstance) {
    mapInstance.setZoomAndCenter(12, [city.centerLng, city.centerLat])
  }
  void loadPlaces()
}

const submitFirstSearchedCity = async (): Promise<void> => {
  const q = cityFilterQuery.value.trim()
  if (!q) return
  try {
    const list = await fetchMapCities(q)
    searchedCities.value = list
    if (list[0]) {
      selectCity(list[0])
    }
  } catch {
    // ignore
  }
}

const getStandardMapStyle = (mode: 'light' | 'dark'): string => {
  return mode === 'dark' ? 'amap://styles/darkblue' : 'amap://styles/normal'
}

const setMapLayerMode = (mode: 'standard' | 'satellite'): void => {
  if (mapLayerMode.value === mode) return
  mapLayerMode.value = mode
  if (!mapInstance || !amapGlobal) return

  if (mode === 'satellite') {
    if (satelliteLayers.length === 0 && amapGlobal.TileLayer) {
      satelliteLayers = [
        new amapGlobal.TileLayer.Satellite(),
        new amapGlobal.TileLayer.RoadNet(),
      ]
    }
    if (satelliteLayers.length > 0) {
      mapInstance.add(satelliteLayers)
    }
  } else if (satelliteLayers.length > 0) {
    mapInstance.remove(satelliteLayers)
  }
}

const handleZoomIn = (): void => {
  mapInstance?.zoomIn()
}

const handleZoomOut = (): void => {
  mapInstance?.zoomOut()
}

const handleResetView = (): void => {
  if (!mapInstance) return
  if (activeItinerary.value && (routePolylines.length > 0 || routeStopMarkers.length > 0)) {
    mapInstance.setFitView([...routePolylines, ...routeStopMarkers], false, [92, 56, 56, 56], 15)
    return
  }
  const localMarkers = Array.from(markerMap.values())
    .filter(
      ({ place }) =>
        Math.abs(place.lng - currentCity.value.centerLng) <= 2.0 &&
        Math.abs(place.lat - currentCity.value.centerLat) <= 2.0
    )
    .map((item) => item.marker)
  if (localMarkers.length > 0) {
    mapInstance.setFitView(localMarkers, false, [92, 56, 56, 56], 15)
  } else {
    mapInstance.setZoomAndCenter(12, [currentCity.value.centerLng, currentCity.value.centerLat])
  }
}

const closePopoversOnOutsideClick = (event: MouseEvent): void => {
  const target = event.target as HTMLElement | null
  if (!target?.closest('[data-city-picker]')) {
    cityPickerOpen.value = false
  }
}

const handleEscapeKey = (event: KeyboardEvent): void => {
  if (event.key === 'Escape') {
    cityPickerOpen.value = false
  }
}

const handleTypeChange = (nextType: MapFilterType): void => {
  if (activeType.value === nextType) return
  activeType.value = nextType
  selectedPlace.value = null
  panelTab.value = 'discover'
  void loadPlaces()
}

const handleSearchSubmit = (): void => {
  activeQuery.value = searchInput.value.trim()
  selectedPlace.value = null
  panelTab.value = 'discover'
  void loadPlaces()
}

const clearSearch = (): void => {
  searchInput.value = ''
  if (activeQuery.value) {
    activeQuery.value = ''
    selectedPlace.value = null
    void loadPlaces()
  }
}

const initMapCanvas = async (): Promise<void> => {
  if (!mapContainerRef.value) return
  if (!hasAmapJsKey()) {
    mapError.value = '未检测到前端高德 JS API Key（VITE_AMAP_JS_KEY），请确认根目录 .env 已填写并重启前端服务。'
    return
  }

  try {
    const AMap = await loadAmapSdk()
    amapGlobal = AMap
    const center: [number, number] = [currentCity.value.centerLng, currentCity.value.centerLat]
    const style = getStandardMapStyle(themeStore.resolvedTheme)

    mapInstance = new AMap.Map(mapContainerRef.value, {
      zoom: 12,
      center,
      mapStyle: style,
      resizeEnable: true,
    })
    mapReady.value = true
    mapError.value = null
    renderMarkers(true)
  } catch (err: unknown) {
    mapError.value = err instanceof Error ? err.message : '高德地图初始化失败'
  }
}

watch(
  () => themeStore.resolvedTheme,
  (mode) => {
    if (!mapInstance) return
    mapInstance.setMapStyle(getStandardMapStyle(mode))
    syncMarkerStyles()
    if (activeItinerary.value) {
      renderItineraryOnMap(activeItinerary.value, false)
    }
  }
)

watch(
  () => authStore.isAuthenticated,
  (loggedIn) => {
    if (loggedIn) {
      void loadSavedPlacesList()
      void loadItinerariesList()
    } else {
      savedPlaces.value = []
      checkedPoiIds.value = []
      itineraries.value = []
      if (activeItinerary.value) {
        closeActiveItinerary()
      }
    }
  }
)

onMounted(async () => {
  window.addEventListener('click', closePopoversOnOutsideClick)
  window.addEventListener('keydown', handleEscapeKey)
  try {
    popularCities.value = await fetchMapCities()
    if (popularCities.value[0]) {
      currentCity.value = popularCities.value[0]
    }
  } catch {
    popularCities.value = [currentCity.value]
  }
  await Promise.all([initMapCanvas(), loadPlaces(), loadSavedPlacesList(), loadItinerariesList()])
})

onUnmounted(() => {
  window.removeEventListener('click', closePopoversOnOutsideClick)
  window.removeEventListener('keydown', handleEscapeKey)
  if (citySearchTimer !== null) {
    window.clearTimeout(citySearchTimer)
  }
  clearRouteOverlays()
  if (mapInstance) {
    mapInstance.destroy()
    mapInstance = null
  }
  satelliteLayers = []
  markerMap.clear()
})
</script>

<template>
  <div class="flex h-full w-full flex-col overflow-hidden border-t border-neutral-200/80 dark:border-neutral-800 lg:flex-row">
    <!-- Left / Main Interactive Map Canvas -->
    <div class="relative min-h-[340px] flex-1 bg-neutral-100 dark:bg-neutral-900">
      <div ref="mapContainerRef" class="h-full w-full" />

      <!-- Floating Top Control Bar -->
      <div class="pointer-events-none absolute inset-x-4 top-3 z-20 flex flex-wrap items-center justify-between gap-2">
        <div class="pointer-events-auto flex flex-wrap items-center gap-2">
          <!-- Nationwide City Picker Popover -->
          <div class="relative" data-city-picker>
            <button
              type="button"
              :class="[
                'inline-flex h-9 items-center gap-1.5 rounded-full border px-3.5 text-xs font-medium shadow-sm backdrop-blur-sm transition-colors',
                cityPickerOpen
                  ? 'border-neutral-900 bg-neutral-900 text-white dark:border-neutral-200 dark:bg-white dark:text-neutral-900'
                  : 'border-neutral-200/90 bg-white/95 text-neutral-800 hover:bg-neutral-50 dark:border-neutral-700 dark:bg-surface-elevatedDark/95 dark:text-neutral-100 dark:hover:bg-neutral-700',
              ]"
              @click="cityPickerOpen = !cityPickerOpen"
            >
              <svg class="h-3.5 w-3.5 shrink-0" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                <path d="M21 10c0 7-9 13-9 13s-9-6-9-13a9 9 0 0 1 18 0z" />
                <circle cx="12" cy="10" r="3" />
              </svg>
              <span>{{ currentCity.name }}</span>
              <svg
                :class="['h-3 w-3 opacity-70 transition-transform duration-150', cityPickerOpen ? 'rotate-180' : '']"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                stroke-width="2"
                stroke-linecap="round"
                stroke-linejoin="round"
              >
                <polyline points="6 9 12 15 18 9" />
              </svg>
            </button>

            <Transition
              enter-active-class="transition duration-150 ease-out"
              enter-from-class="-translate-y-1 opacity-0 scale-[0.98]"
              enter-to-class="translate-y-0 opacity-100 scale-100"
              leave-active-class="transition duration-100 ease-in"
              leave-from-class="translate-y-0 opacity-100 scale-100"
              leave-to-class="-translate-y-1 opacity-0 scale-[0.98]"
            >
              <div
                v-if="cityPickerOpen"
                class="absolute left-0 top-full z-30 mt-2 w-[328px] overflow-hidden rounded-2xl border border-neutral-200/90 bg-white/98 p-3 shadow-xl backdrop-blur-md dark:border-neutral-700 dark:bg-surface-elevatedDark/98"
              >
                <div class="flex items-center justify-between gap-2 pb-2">
                  <span class="text-xs font-medium text-neutral-900 dark:text-neutral-100">
                    全国城市探索
                  </span>
                  <span class="text-[11px] text-neutral-400 dark:text-neutral-500">
                    当前：{{ currentCity.name }}
                  </span>
                </div>

                <form class="mb-2.5" @submit.prevent="submitFirstSearchedCity">
                  <input
                    v-model="cityFilterQuery"
                    type="text"
                    placeholder="搜全国任意城市（如 厦门、大理、青岛、长沙）..."
                    class="w-full rounded-xl border border-neutral-200 bg-surface-subtle/70 px-3 py-1.5 text-xs text-neutral-800 placeholder-neutral-400 focus:border-neutral-400 focus:bg-white focus:outline-none dark:border-neutral-700 dark:bg-surface-dark dark:text-neutral-100"
                    @input="handleCityQueryInput"
                  />
                </form>

                <p class="mb-2 text-[10px] font-medium uppercase tracking-wider text-neutral-400 dark:text-neutral-500">
                  {{
                    cityFilterQuery.trim()
                      ? searchingCities
                        ? '正在检索全国城市...'
                        : `全国匹配结果（${displayedCities.length}）`
                      : '热门探索城市（输入可搜全国 300+ 城市）'
                  }}
                </p>

                <div v-if="!searchingCities && displayedCities.length === 0" class="py-4 text-center text-xs text-neutral-400">
                  未匹配到城市，请尝试输入完整中文市/县名
                </div>

                <div v-else class="grid max-h-64 grid-cols-2 gap-1.5 overflow-y-auto pr-0.5">
                  <button
                    v-for="c in displayedCities"
                    :key="`${c.adcode}_${c.code}`"
                    type="button"
                    :class="[
                      'flex flex-col items-start rounded-xl border px-3 py-2 text-left transition-all',
                      currentCity.adcode === c.adcode
                        ? 'border-neutral-900 bg-neutral-900 text-white dark:border-neutral-100 dark:bg-neutral-100 dark:text-neutral-900'
                        : 'border-neutral-200/80 bg-white text-neutral-800 hover:border-neutral-400 hover:bg-neutral-50 dark:border-neutral-700/80 dark:bg-surface-dark/70 dark:text-neutral-100 dark:hover:border-neutral-500',
                    ]"
                    @click="selectCity(c)"
                  >
                    <span class="truncate text-xs font-medium">{{ c.name }}</span>
                    <span
                      :class="[
                        'mt-0.5 truncate text-[10px]',
                        currentCity.adcode === c.adcode
                          ? 'text-neutral-300 dark:text-neutral-600'
                          : 'text-neutral-400 dark:text-neutral-500',
                      ]"
                    >
                      {{ citySubtitles[c.code] || `行政码 ${c.adcode}` }}
                    </span>
                  </button>
                </div>
              </div>
            </Transition>
          </div>

          <!-- Category Filter Tabs -->
          <div class="inline-flex h-9 items-center rounded-full border border-neutral-200/90 bg-white/95 p-1 text-xs shadow-sm backdrop-blur-sm dark:border-neutral-700 dark:bg-surface-elevatedDark/95">
            <button
              v-for="tab in filterTabs"
              :key="tab.value"
              type="button"
              :class="[
                'rounded-full px-3 py-1 transition-colors',
                activeType === tab.value
                  ? 'bg-neutral-900 font-medium text-white dark:bg-neutral-100 dark:text-neutral-900'
                  : 'text-neutral-600 hover:text-neutral-950 dark:text-neutral-300 dark:hover:text-white',
              ]"
              @click="handleTypeChange(tab.value)"
            >
              {{ tab.label }}
            </button>
          </div>

          <!-- Keyword Search Box -->
          <form
            class="relative flex h-9 items-center"
            @submit.prevent="handleSearchSubmit"
          >
            <input
              v-model="searchInput"
              type="text"
              placeholder="搜景点、菜系或街区..."
              class="h-full w-48 rounded-full border border-neutral-200/90 bg-white/95 pl-3.5 pr-14 text-xs text-neutral-800 placeholder-neutral-400 shadow-sm backdrop-blur-sm focus:border-neutral-500 focus:outline-none sm:w-56 dark:border-neutral-700 dark:bg-surface-elevatedDark/95 dark:text-neutral-100"
            />
            <button
              v-if="searchInput"
              type="button"
              class="absolute right-8 text-xs text-neutral-400 hover:text-neutral-700 dark:hover:text-neutral-200"
              title="清空搜索"
              @click="clearSearch"
            >
              ×
            </button>
            <button
              type="submit"
              class="absolute right-1.5 inline-flex h-6 w-6 items-center justify-center rounded-full text-neutral-500 hover:bg-neutral-100 hover:text-neutral-900 dark:text-neutral-400 dark:hover:bg-neutral-700 dark:hover:text-white"
              title="搜索"
            >
              <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                <circle cx="11" cy="11" r="7" />
                <line x1="21" y1="21" x2="16.65" y2="16.65" />
              </svg>
            </button>
          </form>
        </div>

        <!-- Real-Time Weather Badge -->
        <div
          v-if="weather"
          class="pointer-events-auto inline-flex h-9 items-center gap-2 rounded-full border border-neutral-200/90 bg-white/95 px-3.5 text-xs text-neutral-700 shadow-sm backdrop-blur-sm dark:border-neutral-700 dark:bg-surface-elevatedDark/95 dark:text-neutral-200"
          :title="weather.reportTime ? `实况发布：${weather.reportTime}` : '实时天气'"
        >
          <span class="font-medium">{{ weather.city }}</span>
          <span class="text-neutral-300 dark:text-neutral-600">·</span>
          <span>{{ weather.weather }}</span>
          <span class="font-medium tabular-nums">{{ weather.temperature }}°C</span>
          <span
            v-if="weather.windDirection"
            class="hidden text-[11px] text-neutral-400 sm:inline"
          >
            {{ weather.windDirection }}风{{ weather.windPower }}级
          </span>
        </div>
      </div>

      <!-- Map Error Overlay -->
      <div
        v-if="mapError"
        class="absolute inset-0 z-10 flex items-center justify-center bg-neutral-100/90 p-6 text-center dark:bg-neutral-900/90"
      >
        <div class="max-w-md rounded-2xl border border-neutral-200 bg-white p-5 text-xs leading-relaxed text-neutral-600 shadow-sm dark:border-neutral-700 dark:bg-surface-elevatedDark dark:text-neutral-300">
          <p class="font-medium text-neutral-900 dark:text-neutral-100">底图暂未加载</p>
          <p class="mt-1.5">{{ mapError }}</p>
        </div>
      </div>

      <!-- Subtle Legend Bottom-Left -->
      <div class="pointer-events-none absolute bottom-3 left-4 z-10 inline-flex items-center gap-3 rounded-full border border-neutral-200/80 bg-white/90 px-3 py-1 text-[11px] text-neutral-600 shadow-sm backdrop-blur-sm dark:border-neutral-700 dark:bg-surface-elevatedDark/90 dark:text-neutral-300">
        <span class="inline-flex items-center gap-1.5">
          <span class="h-2 w-2 rounded-full bg-teal-700" />
          景点
        </span>
        <span class="inline-flex items-center gap-1.5">
          <span class="h-2 w-2 rounded-full bg-amber-600" />
          餐厅
        </span>
      </div>

      <!-- Bottom-Right Controls: Standard/Satellite Switch + Zoom & Recenter -->
      <div class="absolute bottom-3 right-4 z-20 flex items-center gap-2">
        <div class="inline-flex h-8 items-center rounded-full border border-neutral-200/90 bg-white/95 p-0.5 text-[11px] shadow-sm backdrop-blur-sm dark:border-neutral-700 dark:bg-surface-elevatedDark/95">
          <button
            type="button"
            :class="[
              'inline-flex items-center gap-1 rounded-full px-2.5 py-1 transition-colors',
              mapLayerMode === 'standard'
                ? 'bg-neutral-900 font-medium text-white dark:bg-neutral-100 dark:text-neutral-900'
                : 'text-neutral-600 hover:text-neutral-950 dark:text-neutral-300 dark:hover:text-white',
            ]"
            @click="setMapLayerMode('standard')"
          >
            <svg class="h-3 w-3" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <polygon points="3 6 9 3 15 6 21 3 21 18 15 21 9 18 3 21" />
            </svg>
            <span>标准</span>
          </button>
          <button
            type="button"
            :class="[
              'inline-flex items-center gap-1 rounded-full px-2.5 py-1 transition-colors',
              mapLayerMode === 'satellite'
                ? 'bg-neutral-900 font-medium text-white dark:bg-neutral-100 dark:text-neutral-900'
                : 'text-neutral-600 hover:text-neutral-950 dark:text-neutral-300 dark:hover:text-white',
            ]"
            @click="setMapLayerMode('satellite')"
          >
            <svg class="h-3 w-3" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <circle cx="12" cy="12" r="10" />
              <line x1="2" y1="12" x2="22" y2="12" />
              <path d="M12 2a15.3 15.3 0 0 1 4 10 15.3 15.3 0 0 1-4 10 15.3 15.3 0 0 1-4-10 15.3 15.3 0 0 1 4-10z" />
            </svg>
            <span>卫星</span>
          </button>
        </div>

        <div class="inline-flex h-8 items-center divide-x divide-neutral-200/80 overflow-hidden rounded-full border border-neutral-200/90 bg-white/95 shadow-sm backdrop-blur-sm dark:divide-neutral-700 dark:border-neutral-700 dark:bg-surface-elevatedDark/95">
          <button
            type="button"
            class="inline-flex h-full w-8 items-center justify-center text-neutral-600 hover:bg-neutral-100 hover:text-neutral-950 dark:text-neutral-300 dark:hover:bg-neutral-700 dark:hover:text-white"
            title="放大地图"
            @click="handleZoomIn"
          >
            <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round">
              <line x1="12" y1="5" x2="12" y2="19" />
              <line x1="5" y1="12" x2="19" y2="12" />
            </svg>
          </button>
          <button
            type="button"
            class="inline-flex h-full w-8 items-center justify-center text-neutral-600 hover:bg-neutral-100 hover:text-neutral-950 dark:text-neutral-300 dark:hover:bg-neutral-700 dark:hover:text-white"
            title="缩小地图"
            @click="handleZoomOut"
          >
            <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round">
              <line x1="5" y1="12" x2="19" y2="12" />
            </svg>
          </button>
          <button
            type="button"
            class="inline-flex h-full w-8 items-center justify-center text-neutral-600 hover:bg-neutral-100 hover:text-neutral-950 dark:text-neutral-300 dark:hover:bg-neutral-700 dark:hover:text-white"
            title="全景居中标点"
            @click="handleResetView"
          >
            <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <circle cx="12" cy="12" r="3" />
              <path d="M12 2v3M12 19v3M2 12h3M19 12h3" />
            </svg>
          </button>
        </div>
      </div>
    </div>

    <!-- Right Discovery / Saved / Itinerary / AI Detail Drawer -->
    <aside class="flex h-[48%] w-full shrink-0 flex-col border-t border-neutral-200/80 bg-white dark:border-neutral-800 dark:bg-surface-dark lg:h-full lg:w-[410px] lg:border-l lg:border-t-0">
      <!-- Active Planned Itinerary Panel -->
      <MapItineraryPanel
        v-if="activeItinerary"
        :itinerary="activeItinerary"
        :history-list="itineraries"
        :deleting-id="deletingItineraryId"
        @close-route="closeActiveItinerary"
        @focus-stop="focusItineraryStop"
        @select-history="openItineraryView"
        @delete-itinerary="handleDeleteItinerary"
      />

      <!-- Detail + Active Map Agent Panel -->
      <MapPlaceDetailPanel
        v-else-if="selectedPlace"
        :place="selectedPlace"
        :city-code="currentCity.code"
        :saved="isPlaceSaved(selectedPlace.poiId)"
        :saving-busy="savingBusy"
        :initial-card="exploreCardCache[selectedPlace.poiId] ?? null"
        @back="clearSelectedPlace"
        @toggle-save="handleToggleSave"
        @jump-nearby="handleJumpNearby"
        @card-ready="handleCardReady"
      />

      <!-- List Mode (Discover / Saved / Itineraries Tabs) -->
      <template v-else>
        <div class="flex items-center justify-between border-b border-neutral-200/80 px-3.5 py-2.5 dark:border-neutral-800">
          <div class="inline-flex items-center rounded-full border border-neutral-200/90 p-0.5 text-xs dark:border-neutral-700">
            <button
              type="button"
              :class="[
                'rounded-full px-2.5 py-1 transition-colors',
                panelTab === 'discover'
                  ? 'bg-neutral-900 font-medium text-white dark:bg-neutral-100 dark:text-neutral-900'
                  : 'text-neutral-500 hover:text-neutral-900 dark:text-neutral-400 dark:hover:text-white',
              ]"
              @click="panelTab = 'discover'"
            >
              发现 ({{ places.length }})
            </button>
            <button
              type="button"
              :class="[
                'rounded-full px-2.5 py-1 transition-colors',
                panelTab === 'saved'
                  ? 'bg-neutral-900 font-medium text-white dark:bg-neutral-100 dark:text-neutral-900'
                  : 'text-neutral-500 hover:text-neutral-900 dark:text-neutral-400 dark:hover:text-white',
              ]"
              @click="panelTab = 'saved'"
            >
              已收藏 ({{ savedPlaces.length }})
            </button>
            <button
              type="button"
              :class="[
                'rounded-full px-2.5 py-1 transition-colors',
                panelTab === 'itineraries'
                  ? 'bg-neutral-900 font-medium text-white dark:bg-neutral-100 dark:text-neutral-900'
                  : 'text-neutral-500 hover:text-neutral-900 dark:text-neutral-400 dark:hover:text-white',
              ]"
              @click="panelTab = 'itineraries'"
            >
              行程 ({{ itineraries.length }})
            </button>
          </div>

          <span
            v-if="panelTab === 'discover' && cacheHit && !loadingPlaces"
            class="rounded-full border border-neutral-200 px-2 py-0.5 text-[10px] text-neutral-500 dark:border-neutral-700 dark:text-neutral-400"
            title="本次 POI 列表命中 Redis 24h 缓存"
          >
            Redis
          </span>
        </div>

        <!-- Discover List Tab -->
        <div v-if="panelTab === 'discover'" class="flex-1 overflow-y-auto p-3">
          <div
            v-if="!amapPoiEnabled || placesError"
            class="space-y-2 rounded-xl border border-amber-200 bg-amber-50/90 p-3 text-xs text-amber-900 dark:border-amber-900/60 dark:bg-amber-950/40 dark:text-amber-200"
          >
            <p>{{ !amapPoiEnabled ? '你已在「插件与 Skill」中心停用「高德 POI 与实时天气」插件，重新启用后即可加载地图标点与探索分析。' : placesError }}</p>
            <button
              v-if="!amapPoiEnabled"
              type="button"
              class="rounded-full bg-neutral-900 px-3 py-1 text-[11px] font-medium text-white hover:opacity-90 dark:bg-white dark:text-neutral-900"
              @click="router.push('/extensions')"
            >
              前往开启插件
            </button>
          </div>

          <div
            v-else-if="loadingPlaces && places.length === 0"
            class="py-10 text-center text-xs text-neutral-400"
          >
            正在拉取高德地图实时数据...
          </div>

          <div
            v-else-if="places.length === 0"
            class="py-10 text-center text-xs text-neutral-400"
          >
            未找到匹配的地点，试试更换关键词或切换分类。
          </div>

          <div v-else class="space-y-2">
            <button
              v-for="place in places"
              :key="place.poiId"
              type="button"
              class="flex w-full items-start gap-3 rounded-2xl border border-neutral-200/80 bg-white p-3 text-left transition-colors hover:border-neutral-400 hover:bg-surface-subtle/50 dark:border-neutral-800 dark:bg-surface-dark dark:hover:border-neutral-600 dark:hover:bg-surface-elevatedDark/50"
              @click="selectPlace(place)"
            >
              <img
                v-if="place.photos && place.photos.length > 0"
                :src="place.photos[0]"
                :alt="place.name"
                class="h-16 w-16 shrink-0 rounded-xl object-cover"
                loading="lazy"
              />
              <div
                v-else
                class="flex h-16 w-16 shrink-0 items-center justify-center rounded-xl bg-neutral-100 text-[11px] font-medium text-neutral-500 dark:bg-neutral-800 dark:text-neutral-400"
              >
                {{ place.placeType === 'FOOD' ? '美食' : '景点' }}
              </div>

              <div class="min-w-0 flex-1">
                <div class="flex items-center justify-between gap-2">
                  <span class="truncate text-sm font-medium text-neutral-900 dark:text-neutral-100">
                    {{ place.name }}
                  </span>
                  <div class="flex shrink-0 items-center gap-1">
                    <span
                      v-if="isPlaceSaved(place.poiId)"
                      class="rounded-full bg-neutral-900 px-1.5 py-0.5 text-[10px] text-white dark:bg-neutral-100 dark:text-neutral-900"
                    >
                      已收藏
                    </span>
                    <span
                      :class="[
                        'rounded-full px-1.5 py-0.5 text-[10px]',
                        place.placeType === 'FOOD'
                          ? 'bg-amber-100/80 text-amber-800 dark:bg-amber-950/60 dark:text-amber-300'
                          : 'bg-teal-100/80 text-teal-800 dark:bg-teal-950/60 dark:text-teal-300',
                      ]"
                    >
                      {{ place.placeType === 'FOOD' ? '餐厅' : '景点' }}
                    </span>
                  </div>
                </div>

                <div class="mt-1 flex items-center gap-2 text-[11px] text-neutral-500 dark:text-neutral-400">
                  <span class="truncate">{{ place.category }}</span>
                  <span v-if="place.rating !== null" class="shrink-0 font-medium text-neutral-700 dark:text-neutral-200">
                    {{ place.rating.toFixed(1) }} 分
                  </span>
                  <span v-if="place.avgCost" class="shrink-0">{{ place.avgCost }}</span>
                </div>

                <p class="mt-1 truncate text-[11px] text-neutral-400 dark:text-neutral-500">
                  {{ place.district ? `${place.district} · ` : '' }}{{ place.address || '点击触发 AI 口碑避坑分析' }}
                </p>
              </div>
            </button>
          </div>
        </div>

        <!-- Saved Places Tab (Multi-select + Hard-Constraint AI Route Planner) -->
        <div v-else-if="panelTab === 'saved'" class="flex min-h-0 flex-1 flex-col">
          <div class="flex-1 overflow-y-auto p-3">
            <div
              v-if="!authStore.isAuthenticated"
              class="rounded-2xl border border-dashed border-neutral-300 p-5 text-center text-xs text-neutral-500 dark:border-neutral-700 dark:text-neutral-400"
            >
              <p>登录后可收藏景点与餐厅，并一键 AI 串联不绕路、避闭馆的真实路线。</p>
              <button
                type="button"
                class="mt-3 rounded-full bg-neutral-900 px-4 py-1.5 text-xs font-medium text-white dark:bg-white dark:text-neutral-900"
                @click="authStore.openModal('login')"
              >
                立即登录
              </button>
            </div>

            <div
              v-else-if="savedPlaces.length === 0"
              class="py-10 text-center text-xs text-neutral-400"
            >
              还没有收藏地点，点击任意标点并点右上角「+ 加入行程」即可收藏。
            </div>

            <div v-else class="space-y-2">
              <div class="flex items-center justify-between px-1 text-[11px] text-neutral-500 dark:text-neutral-400">
                <span>勾选 2~8 个地点即可 AI 串联路线</span>
                <div class="flex items-center gap-2">
                  <button
                    type="button"
                    class="hover:text-neutral-900 dark:hover:text-white"
                    @click="selectAllCurrentCitySaved"
                  >
                    快选
                  </button>
                  <button
                    v-if="checkedPoiIds.length > 0"
                    type="button"
                    class="hover:text-neutral-900 dark:hover:text-white"
                    @click="checkedPoiIds = []"
                  >
                    清空
                  </button>
                </div>
              </div>

              <div
                v-for="item in savedPlaces"
                :key="item.poiId"
                :class="[
                  'flex items-center gap-2.5 rounded-2xl border p-3 transition-colors',
                  checkedPoiIds.includes(item.poiId)
                    ? 'border-neutral-900 bg-neutral-50/90 dark:border-neutral-300 dark:bg-surface-elevatedDark/70'
                    : 'border-neutral-200/80 bg-white hover:border-neutral-400 dark:border-neutral-800 dark:bg-surface-dark dark:hover:border-neutral-600',
                ]"
              >
                <input
                  type="checkbox"
                  :checked="checkedPoiIds.includes(item.poiId)"
                  class="h-4 w-4 shrink-0 cursor-pointer accent-neutral-900 dark:accent-white"
                  @change="toggleSavedPlaceCheck(item.poiId)"
                />

                <button
                  type="button"
                  class="min-w-0 flex-1 text-left"
                  @click="selectSavedPlace(item)"
                >
                  <div class="flex items-center gap-1.5">
                    <span class="truncate text-sm font-medium text-neutral-900 dark:text-neutral-100">
                      {{ item.name }}
                    </span>
                    <span
                      :class="[
                        'shrink-0 rounded-full px-1.5 py-0.5 text-[10px]',
                        item.placeType === 'FOOD'
                          ? 'bg-amber-100/80 text-amber-800 dark:bg-amber-950/60 dark:text-amber-300'
                          : 'bg-teal-100/80 text-teal-800 dark:bg-teal-950/60 dark:text-teal-300',
                      ]"
                    >
                      {{ item.placeType === 'FOOD' ? '餐厅' : '景点' }}
                    </span>
                  </div>
                  <p class="mt-1 truncate text-[11px] text-neutral-400 dark:text-neutral-500">
                    {{ item.address || item.cityCode }}
                    <span v-if="item.rating !== null"> · {{ item.rating.toFixed(1) }} 分</span>
                  </p>
                </button>

                <button
                  type="button"
                  class="shrink-0 rounded-lg px-2 py-1 text-[11px] text-neutral-400 hover:bg-red-50 hover:text-red-600 dark:hover:bg-red-950/40 dark:hover:text-red-400"
                  title="移除收藏"
                  @click="handleRemoveSavedFromList(item.poiId)"
                >
                  移除
                </button>
              </div>
            </div>
          </div>

          <!-- Sticky Route Planning Bar -->
          <div
            v-if="authStore.isAuthenticated && savedPlaces.length > 0"
            class="shrink-0 space-y-2 border-t border-neutral-200/80 bg-surface-subtle/50 p-3 dark:border-neutral-800 dark:bg-surface-elevatedDark/40"
          >
            <div class="grid grid-cols-3 gap-1.5 text-[11px]">
              <label class="flex flex-col gap-1 text-neutral-500 dark:text-neutral-400">
                <span>出行日期</span>
                <input
                  v-model="planDate"
                  type="date"
                  class="rounded-lg border border-neutral-200 bg-white px-2 py-1 text-xs text-neutral-800 focus:border-neutral-500 focus:outline-none dark:border-neutral-700 dark:bg-surface-dark dark:text-neutral-100"
                />
              </label>
              <label class="flex flex-col gap-1 text-neutral-500 dark:text-neutral-400">
                <span>出发时间</span>
                <input
                  v-model="planStartTime"
                  type="time"
                  class="rounded-lg border border-neutral-200 bg-white px-2 py-1 text-xs text-neutral-800 focus:border-neutral-500 focus:outline-none dark:border-neutral-700 dark:bg-surface-dark dark:text-neutral-100"
                />
              </label>
              <label class="flex flex-col gap-1 text-neutral-500 dark:text-neutral-400">
                <span>预算上限(¥)</span>
                <input
                  v-model="planBudgetInput"
                  type="number"
                  min="0"
                  placeholder="不限"
                  class="rounded-lg border border-neutral-200 bg-white px-2 py-1 text-xs text-neutral-800 placeholder-neutral-400 focus:border-neutral-500 focus:outline-none dark:border-neutral-700 dark:bg-surface-dark dark:text-neutral-100"
                />
              </label>
            </div>

            <p
              v-if="planError"
              class="rounded-lg border border-red-200 bg-red-50 px-2.5 py-1.5 text-[11px] text-red-700 dark:border-red-900/60 dark:bg-red-950/40 dark:text-red-300"
            >
              {{ planError }}
            </p>

            <button
              type="button"
              :disabled="!amapRouteEnabled || checkedPoiIds.length < 2 || planningRoute"
              class="flex w-full items-center justify-center gap-2 rounded-full bg-neutral-900 px-4 py-2 text-xs font-medium text-white transition-opacity hover:opacity-90 disabled:cursor-not-allowed disabled:opacity-40 dark:bg-white dark:text-neutral-900"
              @click="handlePlanRoute"
            >
              <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                <circle cx="6" cy="19" r="3" />
                <path d="M9 19h8.5a3.5 3.5 0 0 0 0-7h-11a3.5 3.5 0 0 1 0-7H15" />
                <circle cx="18" cy="5" r="3" />
              </svg>
              <span>
                {{
                  !amapRouteEnabled
                    ? '路径规划插件已停用（请先前往扩展中心开启）'
                    : planningRoute
                      ? '正在计算高德路径与硬约束校验...'
                      : checkedPoiIds.length < 2
                        ? `请再勾选 ${2 - checkedPoiIds.length} 个地点以串联路线`
                        : `AI 串联路线（已选 ${checkedPoiIds.length} 处）`
                }}
              </span>
            </button>
          </div>
        </div>

        <!-- Saved Itineraries History Tab -->
        <div v-else class="flex-1 overflow-y-auto p-3">
          <div
            v-if="!authStore.isAuthenticated"
            class="rounded-2xl border border-dashed border-neutral-300 p-5 text-center text-xs text-neutral-500 dark:border-neutral-700 dark:text-neutral-400"
          >
            <p>登录后可持久化保存每次串联好的路线，并随时导出 Markdown 行程单。</p>
            <button
              type="button"
              class="mt-3 rounded-full bg-neutral-900 px-4 py-1.5 text-xs font-medium text-white dark:bg-white dark:text-neutral-900"
              @click="authStore.openModal('login')"
            >
              立即登录
            </button>
          </div>

          <div
            v-else-if="itineraries.length === 0"
            class="py-10 text-center text-xs text-neutral-400"
          >
            暂无已保存行程，前往「已收藏」勾选 2 个以上地点即可生成串联路线。
          </div>

          <div v-else class="space-y-2">
            <div
              v-for="item in itineraries"
              :key="item.itineraryId"
              class="flex items-start justify-between gap-2 rounded-2xl border border-neutral-200/80 bg-white p-3 transition-colors hover:border-neutral-400 dark:border-neutral-800 dark:bg-surface-dark dark:hover:border-neutral-600"
            >
              <button
                type="button"
                class="min-w-0 flex-1 text-left"
                @click="openItineraryView(item)"
              >
                <div class="flex items-center gap-1.5">
                  <span class="truncate text-sm font-medium text-neutral-900 dark:text-neutral-100">
                    {{ item.title }}
                  </span>
                  <span
                    v-if="item.constraintReport?.passed"
                    class="shrink-0 rounded-full bg-teal-100/80 px-1.5 py-0.5 text-[10px] text-teal-800 dark:bg-teal-950/60 dark:text-teal-300"
                  >
                    约束通过
                  </span>
                </div>
                <p class="mt-1 text-[11px] text-neutral-500 dark:text-neutral-400">
                  {{ item.cityName || item.cityCode }} · {{ item.travelDate || '未定日期' }} · {{ item.schedule.length }} 站
                  <template v-if="item.constraintReport">
                    · 通勤 {{ item.constraintReport.totalTransitMinutes }} 分钟
                  </template>
                </p>
              </button>

              <button
                type="button"
                :disabled="deletingItineraryId === item.itineraryId"
                class="shrink-0 rounded-lg px-2 py-1 text-[11px] text-neutral-400 hover:bg-red-50 hover:text-red-600 dark:hover:bg-red-950/40 dark:hover:text-red-400"
                @click="handleDeleteItinerary(item.itineraryId)"
              >
                删除
              </button>
            </div>
          </div>
        </div>
      </template>
    </aside>
  </div>
</template>
