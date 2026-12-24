export interface AMapLngLat {
  getLng(): number
  getLat(): number
}

export interface AMapMarkerInstance {
  setContent(content: string | HTMLElement): void
  setzIndex(zIndex: number): void
  getPosition(): AMapLngLat
  on(event: string, handler: () => void): void
}

export interface AMapPolylineInstance {
  setMap(map: AMapMapInstance | null): void
}

export interface AMapTileLayerInstance {
  setMap?(map: AMapMapInstance | null): void
}

export interface AMapMapInstance {
  setCenter(center: [number, number]): void
  setZoomAndCenter(zoom: number, center: [number, number], immediately?: boolean): void
  zoomIn(): void
  zoomOut(): void
  setMapStyle(style: string): void
  add(overlays: unknown | unknown[]): void
  remove(overlays: unknown | unknown[]): void
  setFitView(overlays?: unknown[], immediately?: boolean, avoid?: [number, number, number, number], maxZoom?: number): void
  destroy(): void
}

export interface AMapGlobal {
  Map: new (container: HTMLElement | string, options?: Record<string, unknown>) => AMapMapInstance
  Marker: new (options: Record<string, unknown>) => AMapMarkerInstance
  Polyline: new (options: Record<string, unknown>) => AMapPolylineInstance
  Pixel: new (x: number, y: number) => unknown
  TileLayer: {
    Satellite: new (options?: Record<string, unknown>) => AMapTileLayerInstance
    RoadNet: new (options?: Record<string, unknown>) => AMapTileLayerInstance
  }
}

declare global {
  interface Window {
    _AMapSecurityConfig?: {
      securityJsCode: string
    }
    AMap?: AMapGlobal
  }
}

let loaderPromise: Promise<AMapGlobal> | null = null

export function hasAmapJsKey(): boolean {
  const key = (import.meta.env.VITE_AMAP_JS_KEY || '').trim()
  return Boolean(key && !key.startsWith('your_'))
}

export function loadAmapSdk(): Promise<AMapGlobal> {
  if (window.AMap) {
    return Promise.resolve(window.AMap)
  }
  if (loaderPromise) {
    return loaderPromise
  }

  const key = (import.meta.env.VITE_AMAP_JS_KEY || '').trim()
  const securityJsCode = (import.meta.env.VITE_AMAP_SECURITY_CODE || '').trim()
  if (!key || key.startsWith('your_')) {
    return Promise.reject(new Error('未配置高德前端 JS API Key（VITE_AMAP_JS_KEY）'))
  }

  if (securityJsCode && !securityJsCode.startsWith('your_')) {
    window._AMapSecurityConfig = { securityJsCode }
  }

  loaderPromise = new Promise<AMapGlobal>((resolve, reject) => {
    const existing = document.getElementById('yuuev-amap-sdk')
    if (existing) {
      existing.remove()
    }
    const script = document.createElement('script')
    script.id = 'yuuev-amap-sdk'
    script.type = 'text/javascript'
    script.async = true
    script.src = `https://webapi.amap.com/maps?v=2.0&key=${encodeURIComponent(key)}`
    script.onload = () => {
      if (window.AMap) {
        resolve(window.AMap)
      } else {
        loaderPromise = null
        reject(new Error('高德地图 JS API 加载完成但全局 AMap 对象不可用'))
      }
    }
    script.onerror = () => {
      loaderPromise = null
      reject(new Error('无法加载高德地图 JS API，请检查网络连接或 VITE_AMAP_JS_KEY'))
    }
    document.head.appendChild(script)
  })

  return loaderPromise
}
