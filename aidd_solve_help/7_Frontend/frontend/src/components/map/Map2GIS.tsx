/**
 * 2GIS MapGL component with custom circular markers and smooth panning.
 */
import { useEffect, useRef, useCallback, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { NADOO } from '../../theme/nadooTokens'
import { useAppLanguage } from '../../i18n/useAppLanguage'
import {
  MAP2GIS_NATIVE_CONTROLS,
  MAP2GIS_REMOTE_STYLE_ID,
  MAP2GIS_STYLE_BG,
  map2gisStyleForTheme,
} from './map2gisStyle'
import { webGlBlocked } from '../../lib/webglGuard'
import { mapGlRuntimeReady } from '../../lib/mapGlErrors'

const DG2_API_KEY = (
  (import.meta.env.VITE_2GIS_KEY as string | undefined) ||
  (import.meta.env.VITE_2GIS_MAPS_API_KEY as string | undefined) ||
  ''
).trim()

export type Map2GISMarker = {
  id: string
  latitude: number
  longitude: number
  kind?: 'rental' | 'task' | 'user' | 'cluster'
  /** Превью объявления (data URL или https) — вместо цветного кружка */
  iconUrl?: string
  /** Число в бейдже кластера */
  count?: number
  clusterTone?: 'rental' | 'task' | 'mixed'
}

type Map2GISProps = {
  center: [number, number]
  zoom?: number
  markers?: Map2GISMarker[]
  onMarkerClick?: (marker: Map2GISMarker) => void
  onMapClick?: (lat: number, lng: number) => void
  /** После жеста пользователя (пан/зум); center — [широта, долгота] как в остальном приложении */
  onViewportChange?: (center: [number, number], zoom: number) => void
  /** Геоточка [lat, lng] — экранные координаты обновляются при движении карты */
  trackPoint?: [number, number] | null
  onTrackPointScreen?: (screen: { x: number; y: number } | null) => void
  /** Синхрон со светлой/тёмной темой приложения */
  appearance?: 'light' | 'dark'
  width?: string | number
  height?: number | string
  style?: React.CSSProperties
}

// ── SVG-иконки кружков ──────────────────────────────────────────
function makeCircleIcon(fill: string, stroke = 'white', strokeW = 3, r = 11, size = 28): string {
  const c = size / 2
  const svg = `<svg xmlns="http://www.w3.org/2000/svg" width="${size}" height="${size}">
    <circle cx="${c}" cy="${c}" r="${r}" fill="${fill}" stroke="${stroke}" stroke-width="${strokeW}"/>
    <circle cx="${c}" cy="${c}" r="${Math.round(r * 0.42)}" fill="white" opacity="0.55"/>
  </svg>`
  return `data:image/svg+xml;charset=utf-8,${encodeURIComponent(svg)}`
}

function makeUserIcon(size = 28): string {
  const c = size / 2
  const fill = NADOO.forest
  const svg = `<svg xmlns="http://www.w3.org/2000/svg" width="${size}" height="${size}">
    <circle cx="${c}" cy="${c}" r="${size / 2 - 1}" fill="${fill}" stroke="white" stroke-width="3" opacity="0.25"/>
    <circle cx="${c}" cy="${c}" r="6" fill="${fill}" stroke="white" stroke-width="2.5"/>
  </svg>`
  return `data:image/svg+xml;charset=utf-8,${encodeURIComponent(svg)}`
}

const ICONS: Record<string, string> = {
  rental: makeCircleIcon(NADOO.mapRental), // аренда — бирюза флагмана
  task:   makeCircleIcon(NADOO.violet),    // задание — такая же точка, другой цвет
  user:   makeUserIcon(),                  // геолокация пользователя
}
const ICON_SIZE = 28
const PHOTO_ICON_SIZE = 44
const CLUSTER_SIZE = 44

function makeClusterIcon(count: number, fill: string, size = CLUSTER_SIZE): string {
  const c = size / 2
  const label = count > 99 ? '99+' : String(count)
  const fontSize = label.length > 2 ? 12 : 14
  const svg = `<svg xmlns="http://www.w3.org/2000/svg" width="${size}" height="${size}">
    <circle cx="${c}" cy="${c}" r="${c - 1}" fill="${fill}" stroke="white" stroke-width="3"/>
    <text x="${c}" y="${c + 1}" text-anchor="middle" dominant-baseline="middle"
      font-family="system-ui,sans-serif" font-size="${fontSize}" font-weight="700" fill="white">${label}</text>
  </svg>`
  return `data:image/svg+xml;charset=utf-8,${encodeURIComponent(svg)}`
}

function clusterFill(tone?: 'rental' | 'task' | 'mixed'): string {
  if (tone === 'task') return NADOO.violet
  if (tone === 'mixed') return '#6B5B95'
  return NADOO.mapRental
}
// ────────────────────────────────────────────────────────────────

export function Map2GIS({
  center,
  zoom = 13,
  markers = [],
  onMarkerClick,
  onMapClick,
  onViewportChange,
  trackPoint = null,
  onTrackPointScreen,
  appearance = 'dark',
  width = '100%',
  height = 400,
  style,
}: Map2GISProps) {
  const { t } = useTranslation()
  const { language } = useAppLanguage()
  const mapLang = language === 'be' ? 'ru' : language
  const containerRef = useRef<HTMLDivElement>(null)
  // eslint-disable-next-line @typescript-eslint/no-explicit-any
  const mapRef       = useRef<any>(null)
  // eslint-disable-next-line @typescript-eslint/no-explicit-any
  const mapglRef     = useRef<any>(null)
  // eslint-disable-next-line @typescript-eslint/no-explicit-any
  const mkRefs       = useRef<any[]>([])
  const readyRef     = useRef(false)
  const resizeObsRef = useRef<ResizeObserver | null>(null)
  const appearanceRef = useRef(appearance)
  appearanceRef.current = appearance

  const onMarkerClickRef = useRef(onMarkerClick)
  const onMapClickRef    = useRef(onMapClick)
  const onViewportChangeRef = useRef(onViewportChange)
  const onTrackPointScreenRef = useRef(onTrackPointScreen)
  const trackPointRef = useRef(trackPoint)
  const markersRef = useRef(markers)
  onMarkerClickRef.current = onMarkerClick
  onMapClickRef.current    = onMapClick
  onViewportChangeRef.current = onViewportChange
  onTrackPointScreenRef.current = onTrackPointScreen
  trackPointRef.current = trackPoint
  markersRef.current = markers

  const [loadError, setLoadError] = useState<string | null>(null)

  const emitTrackScreen = useCallback(() => {
    const map = mapRef.current
    const pt = trackPointRef.current
    const cb = onTrackPointScreenRef.current
    if (!cb) return
    if (!map || !readyRef.current || !pt) {
      cb(null)
      return
    }
    try {
      const [x, y] = map.project([pt[1], pt[0]]) as [number, number]
      if (!Number.isFinite(x) || !Number.isFinite(y)) {
        cb(null)
        return
      }
      cb({ x, y })
    } catch {
      cb(null)
    }
  }, [])

  // ── Пересоздать маркеры ────────────────────────────────────
  const rebuildMarkers = useCallback((markerList: Map2GISMarker[]) => {
    if (!mapRef.current || !mapglRef.current || !readyRef.current) return
    mkRefs.current.forEach((m) => m?.destroy?.())
    mkRefs.current = []

    markerList.forEach((marker) => {
      const kind = marker.kind ?? 'rental'
      const photo = marker.iconUrl?.trim()
      const isUser = kind === 'user'
      const isCluster = kind === 'cluster' || (typeof marker.count === 'number' && marker.count > 1)
      let icon: string
      let size: number
      if (isCluster) {
        icon = makeClusterIcon(marker.count ?? 1, clusterFill(marker.clusterTone))
        size = CLUSTER_SIZE
      } else if (photo) {
        icon = photo
        size = PHOTO_ICON_SIZE
      } else {
        icon = ICONS[kind] ?? ICONS.rental
        size = ICON_SIZE
      }
      // Геолокация — под пинами объявлений и без hit-area, иначе перекрывает клик.
      // eslint-disable-next-line @typescript-eslint/no-explicit-any
      const m = new (mapglRef.current as any).Marker(mapRef.current, {
        coordinates: [marker.longitude, marker.latitude],
        icon,
        iconWidth:  size,
        iconHeight: size,
        anchor: [0.5, 0.5],
        zIndex: isUser ? 0 : isCluster ? 20 : 10,
        interactive: !isUser,
      })
      if (!isUser) {
        m.on('click', () => onMarkerClickRef.current?.(marker))
      }
      mkRefs.current.push(m)
    })
  }, [])

  // ── Начальная загрузка карты (один раз) ────────────────────
  useEffect(() => {
    if (webGlBlocked() || !mapGlRuntimeReady()) {
      setLoadError(t('map.loadFail'))
      return
    }
    if (!containerRef.current) return
    let cancelled = false
    let initFinished = false
    let timeoutId = 0 as unknown as number
    const clearInitTimeout = () => {
      if (timeoutId) window.clearTimeout(timeoutId)
      timeoutId = 0 as unknown as number
    }

    const onUnhandledRejection = (ev: PromiseRejectionEvent) => {
      if (cancelled || initFinished) return
      const reason = ev.reason as Error | { message?: string } | undefined
      const msg = String(reason instanceof Error ? reason.message : (reason as { message?: string })?.message ?? reason ?? '')
      const emptyReason = !msg || msg === 'undefined' || msg === 'null'
      const stack = String(reason instanceof Error ? reason.stack ?? '' : '')
      const combined = `${msg}\n${stack}`
      const from2gis =
        combined.includes('mapgl.2gis.com') ||
        combined.includes('2gis.com/api') ||
        combined.includes('fetchStyleById') ||
        combined.includes('@2gis/mapgl') ||
        combined.toLowerCase().includes('mapgl') ||
        combined.toLowerCase().includes('2gis') ||
        /mapgl key is invalid/i.test(msg)
      const networkFail =
        msg.includes('Failed to fetch') ||
        msg.includes('Load failed') ||
        combined.includes('NetworkError') ||
        msg.includes('Network request failed') ||
        /key is invalid/i.test(msg) ||
        /api key/i.test(msg)
      // iPhone Safari часто рвёт загрузку стиля MapGL через Promise.reject() без текста.
      if (emptyReason || (from2gis && networkFail)) {
        ev.preventDefault()
        failInit(/key is invalid/i.test(msg) ? t('map.styleFail') : t('map.loadFail'))
      }
    }

    const failInit = (message: string) => {
      if (cancelled || initFinished) return
      initFinished = true
      window.removeEventListener('unhandledrejection', onUnhandledRejection)
      clearInitTimeout()
      try {
        mapRef.current?.destroy?.()
      } catch {
        /* ignore */
      }
      mapRef.current = null
      mapglRef.current = null
      readyRef.current = false
      setLoadError(message)
    }

    const finishInit = (map: any) => {
      if (cancelled || initFinished) return
      initFinished = true
      window.removeEventListener('unhandledrejection', onUnhandledRejection)
      clearInitTimeout()
      readyRef.current = true

      map.on('click', (ev: { lngLat: number[] }) => {
        const [lng, lat] = ev.lngLat
        onMapClickRef.current?.(lat, lng)
      })

      const emitViewport = () => {
        if (!mapRef.current) return
        const [lng, lat] = mapRef.current.getCenter() as [number, number]
        const z = mapRef.current.getZoom() as number
        onViewportChangeRef.current?.([lat, lng], z)
      }
      map.on('move', () => emitTrackScreen())
      map.on('moveend', () => {
        emitViewport()
        emitTrackScreen()
      })

      rebuildMarkers(markers)
      emitTrackScreen()

      const container = containerRef.current
      if (container) {
        resizeObsRef.current?.disconnect()
        resizeObsRef.current = new ResizeObserver(() => {
          map.invalidateSize()
        })
        resizeObsRef.current.observe(container)
        requestAnimationFrame(() => map.invalidateSize())
      }
    }

    window.addEventListener('unhandledrejection', onUnhandledRejection)

    import('@2gis/mapgl')
      .then(({ load }) => {
        if (cancelled) return
        return load().then((api) => {
          if (cancelled || !containerRef.current) {
            window.removeEventListener('unhandledrejection', onUnhandledRejection)
            return
          }
          mapglRef.current = api
          const [lat, lng] = center
          const themeStyle = map2gisStyleForTheme(appearanceRef.current !== 'light')
          // eslint-disable-next-line @typescript-eslint/no-explicit-any
          let map: any
          try {
            if (!DG2_API_KEY) {
              failInit(t('map.apiKeyMissing'))
              return
            }
            map = new (api as any).Map(containerRef.current, {
              center: [lng, lat],
              zoom,
              key: DG2_API_KEY,
              lang: mapLang,
              style: themeStyle.styleId,
              defaultBackgroundColor: themeStyle.background,
              ...MAP2GIS_NATIVE_CONTROLS,
            })
          } catch (e) {
            const em = e instanceof Error ? e.message : String(e)
            failInit(/key is invalid/i.test(em) ? t('map.styleFail') : em || t('map.createFail'))
            return
          }
          mapRef.current = map

          // MapGL иногда рисует свой баннер «key is invalid» в контейнере — подменяем на наш UI.
          const watchInvalidKeyBanner = window.setInterval(() => {
            if (cancelled || initFinished) {
              window.clearInterval(watchInvalidKeyBanner)
              return
            }
            const root = containerRef.current
            if (!root) return
            const text = (root.textContent || '').toLowerCase()
            if (text.includes('mapgl key is invalid') || text.includes('invalid. please contact')) {
              window.clearInterval(watchInvalidKeyBanner)
              failInit(t('map.styleFail'))
            }
          }, 400)
          window.setTimeout(() => window.clearInterval(watchInvalidKeyBanner), 12000)

          const scheduleFinish = () => {
            if (cancelled || initFinished) return
            finishInit(map)
          }

          if (typeof map.once === 'function') {
            map.once('styleload', scheduleFinish)
            map.once('styleloaderror', (ev: { style?: string }) => {
              if (cancelled || initFinished) return
              const ref = typeof ev?.style === 'string' ? ev.style : ''
              if (!ref || ref.includes(MAP2GIS_REMOTE_STYLE_ID) || ref.includes('c080bb6a')) {
                failInit(t('map.styleFail'))
              }
            })
          } else if (typeof map.on === 'function') {
            map.on('styleload', scheduleFinish)
          } else {
            scheduleFinish()
          }

          timeoutId = window.setTimeout(() => {
            if (!cancelled && !initFinished) {
              failInit(t('map.timeout'))
            }
          }, 25000) as unknown as number
        })
      })
      .catch((e) => {
        if (!cancelled) {
          initFinished = true
          window.removeEventListener('unhandledrejection', onUnhandledRejection)
          clearInitTimeout()
          setLoadError(e instanceof Error ? e.message : t('map.loadError'))
        }
      })

    return () => {
      cancelled = true
      initFinished = true
      window.removeEventListener('unhandledrejection', onUnhandledRejection)
      clearInitTimeout()
      readyRef.current = false
      resizeObsRef.current?.disconnect()
      resizeObsRef.current = null
      mkRefs.current.forEach((mk) => mk?.destroy?.())
      mkRefs.current = []
      mapRef.current?.destroy?.()
      mapRef.current = null
      mapglRef.current = null
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []) // only on mount

  // ── Плавное перемещение при смене центра/зума ──────────────
  useEffect(() => {
    if (!mapRef.current || !readyRef.current) return
    mapRef.current.setCenter([center[1], center[0]])
    mapRef.current.setZoom(zoom)
    emitTrackScreen()
  }, [center[0], center[1], zoom, emitTrackScreen])

  // ── Пересоздать маркеры при их изменении ──────────────────
  useEffect(() => {
    rebuildMarkers(markers)
  }, [markers, rebuildMarkers])

  // ── Слежение за геоточкой мини-карточки ────────────────────
  useEffect(() => {
    emitTrackScreen()
  }, [trackPoint?.[0], trackPoint?.[1], emitTrackScreen])

  // ── Светлая / тёмная карта по теме приложения ──────────────
  useEffect(() => {
    if (!mapRef.current || !readyRef.current) return
    const { styleId } = map2gisStyleForTheme(appearance !== 'light')
    const map = mapRef.current
    try {
      const p = map.setStyleById(styleId)
      if (p && typeof p.then === 'function') {
        p.then(() => {
          rebuildMarkers(markersRef.current)
          emitTrackScreen()
        }).catch(() => {})
      }
    } catch {
      /* ignore */
    }
  }, [appearance, rebuildMarkers, emitTrackScreen])

  // ── Render ─────────────────────────────────────────────────
  if (!DG2_API_KEY) {
    return (
      <div style={{ width, height, display: 'flex', alignItems: 'center', justifyContent: 'center', background: '#f0f0f0', borderRadius: 8, ...style }}>
        <span style={{ color: '#666', fontSize: 14 }}>{t('map.apiKeyMissing')}</span>
      </div>
    )
  }

  if (loadError) {
    return (
      <div
        style={{
          width,
          height,
          display: 'flex',
          alignItems: 'center',
          justifyContent: 'center',
          background: MAP2GIS_STYLE_BG,
          border: '1px solid rgba(255,255,255,0.08)',
          borderRadius: 8,
          padding: 16,
          textAlign: 'center',
          ...style,
        }}
      >
        <span style={{ color: 'rgba(233,236,239,0.75)', fontSize: 13, lineHeight: 1.4 }}>
          {loadError}
        </span>
      </div>
    )
  }

  return (
    <div
      ref={containerRef}
      className="nadoo-map2gis"
      style={{
        width,
        height,
        minHeight: typeof height === 'number' ? height : undefined,
        borderRadius: 8,
        overflow: 'hidden',
        position: 'relative',
        ...style,
      }}
    />
  )
}
