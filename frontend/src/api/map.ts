import { apiRequest } from '@/api/http'
import type { SseSourceItem } from '@/types/api'

export interface MapCityVO {
  code: string
  name: string
  adcode: string
  centerLng: number
  centerLat: number
}

export interface MapWeatherVO {
  city: string
  adcode: string
  weather: string
  temperature: string
  windDirection: string
  windPower: string
  humidity: string
  reportTime: string
  cacheHit: boolean
}

export interface MapPlaceVO {
  poiId: string
  cityCode: string
  placeType: 'SPOT' | 'FOOD'
  name: string
  category: string
  lng: number
  lat: number
  address: string
  district: string
  rating: number | null
  avgCost: string
  openHours: string
  tel: string
  photos: string[]
  distanceMeters: number | null
  saved: boolean
}

export interface MapPlacesResponseVO {
  city: MapCityVO
  weather: MapWeatherVO
  places: MapPlaceVO[]
  total: number
  cacheHit: boolean
}

export interface MapNearbyPair {
  poiId: string
  name: string
  placeType: 'SPOT' | 'FOOD'
  category: string
  distanceMeters: number | null
  rating: number | null
  avgCost: string
  lng: number
  lat: number
  address: string
  district: string
  openHours: string
}

export interface MapPlaceCard {
  recommendReasons: string[]
  mustItems: string[]
  pitfalls: string[]
  tips: string[]
  nearbyPairs: MapNearbyPair[]
  sources: SseSourceItem[]
  rawMarkdown: string
  modelId?: string
  cacheHit?: boolean
}

export interface MapSavedPlaceVO {
  id: number
  cityCode: string
  poiId: string
  placeType: 'SPOT' | 'FOOD'
  name: string
  lng: number
  lat: number
  address: string | null
  rating: number | null
  avgCost: string | null
  openHours: string | null
  aiSummary: MapPlaceCard | null
  createdAt: string
}

export interface SavePlaceRequest {
  cityCode: string
  poiId: string
  placeType: 'SPOT' | 'FOOD'
  name: string
  lng: number
  lat: number
  address?: string
  rating?: number | null
  avgCost?: string
  openHours?: string
  aiSummary?: MapPlaceCard | null
}

export interface ItineraryStopVO {
  order: number
  poiId: string
  name: string
  placeType: 'SPOT' | 'FOOD'
  lng: number
  lat: number
  address: string
  openHours: string
  avgCost: string
  timeRange: string
  arrivalTime: string
  departureTime: string
  stayMinutes: number
  transitMinutes: number
  transitMode: string
  transitDistanceMeters: number
  estimatedCostRmb: number
  note: string
}

export interface ItineraryLegGeometryVO {
  fromPoiId: string
  toPoiId: string
  mode: 'walking' | 'driving' | string
  distanceMeters: number
  durationMinutes: number
  polyline: [number, number][]
}

export interface ConstraintReportVO {
  passed: boolean
  closedDayConflicts: number
  openHoursConflicts: number
  budgetExceeded: boolean
  transitExceeded: boolean
  detourDetected: boolean
  estimatedTotalCostRmb: number
  maxBudgetRmb: number | null
  totalTransitMinutes: number
  totalDistanceMeters: number
  optimalTransitMinutes: number
  replanRetries: number
  excludedPoiNames: string[]
  violations: string[]
  warnings: string[]
}

export interface MapItineraryVO {
  itineraryId: number
  cityCode: string
  cityName: string
  title: string
  travelDate: string
  weekdayLabel: string
  startTime: string
  orderedPoiIds: string[]
  schedule: ItineraryStopVO[]
  routeLegs: ItineraryLegGeometryVO[]
  constraintReport: ConstraintReportVO | null
  rationale: string
  createdAt: string
}

export interface PlanItineraryRequest {
  cityCode: string
  travelDate: string
  poiIds: string[]
  startTime?: string
  maxBudgetRmb?: number | null
  maxTotalTransitMinutes?: number
  modelId?: string
  freeProviderCode?: string
}

export interface ExportItineraryResponse {
  filename: string
  markdown: string
}

export type MapFilterType = 'all' | 'spot' | 'food'

export function fetchMapCities(q?: string): Promise<MapCityVO[]> {
  const suffix = q && q.trim() ? `?q=${encodeURIComponent(q.trim())}` : ''
  return apiRequest<MapCityVO[]>(`/api/map/cities${suffix}`, { skipAuthRefresh: true })
}

export function fetchMapPlaces(params: {
  city: string
  type: MapFilterType
  q?: string
}): Promise<MapPlacesResponseVO> {
  const qs = new URLSearchParams({
    city: params.city,
    type: params.type,
  })
  if (params.q && params.q.trim()) {
    qs.set('q', params.q.trim())
  }
  return apiRequest<MapPlacesResponseVO>(`/api/map/places?${qs.toString()}`, {
    skipAuthRefresh: true,
  })
}

export function fetchMapPlaceDetail(poiId: string, city: string): Promise<MapPlaceVO> {
  return apiRequest<MapPlaceVO>(
    `/api/map/places/${encodeURIComponent(poiId)}?city=${encodeURIComponent(city)}`,
    { skipAuthRefresh: true }
  )
}

export function fetchSavedPlaces(city?: string): Promise<MapSavedPlaceVO[]> {
  const suffix = city && city.trim() ? `?city=${encodeURIComponent(city.trim())}` : ''
  return apiRequest<MapSavedPlaceVO[]>(`/api/map/saved-places${suffix}`)
}

export function saveMapPlace(payload: SavePlaceRequest): Promise<MapSavedPlaceVO> {
  return apiRequest<MapSavedPlaceVO>('/api/map/saved-places', {
    method: 'POST',
    body: payload,
  })
}

export function removeSavedPlace(poiId: string): Promise<void> {
  return apiRequest<void>(`/api/map/saved-places/${encodeURIComponent(poiId)}`, {
    method: 'DELETE',
  })
}

export function planMapItinerary(payload: PlanItineraryRequest): Promise<MapItineraryVO> {
  return apiRequest<MapItineraryVO>('/api/map/itineraries/plan', {
    method: 'POST',
    body: payload,
  })
}

export function fetchMapItineraries(): Promise<MapItineraryVO[]> {
  return apiRequest<MapItineraryVO[]>('/api/map/itineraries')
}

export function deleteMapItinerary(id: number): Promise<void> {
  return apiRequest<void>(`/api/map/itineraries/${id}`, {
    method: 'DELETE',
  })
}

export function exportMapItineraryMarkdown(id: number): Promise<ExportItineraryResponse> {
  return apiRequest<ExportItineraryResponse>(`/api/map/itineraries/${id}/export`)
}
