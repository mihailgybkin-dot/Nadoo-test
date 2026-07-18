import { useEffect, useRef, useState } from 'react'

const YA_KEY = (import.meta.env.VITE_YANDEX_MAPS_API_KEY ?? '').trim()

export type YandexMarker = {
  id: string
  latitude: number
  longitude: number
  kind?: 'rental' | 'task' | 'user'
  iconUrl?: string
}

type Props = {
  center: [number, number]
  zoom?: number
  markers?: YandexMarker[]
  onMarkerClick?: (marker: YandexMarker) => void
  onMapClick?: (lat: number, lng: number) => void
  onViewportChange?: (center: [number, number], zoom: number) => void
  width?: string | number
  height?: number | string
  style?: React.CSSProperties
}

declare global {
  interface Window {
    ymaps?: {
      ready: (cb: () => void) => void
      Map: new (
        element: HTMLElement,
        state: { center: [number, number]; zoom: number; controls?: string[] },
        options?: Record<string, unknown>,
      ) => YandexMapInstance
      Placemark: new (
        coords: [number, number],
        properties: Record<string, unknown>,
        options: Record<string, unknown>,
      ) => YandexPlacemark
    }
  }
}

type YandexEvent = { get: (key: string) => unknown }
type YandexMapInstance = {
  destroy: () => void
  geoObjects: { add: (p: YandexPlacemark) => void; removeAll: () => void }
  setCenter: (c: [number, number], z?: number) => void
  setZoom: (z: number) => void
  getCenter: () => [number, number]
  getZoom: () => number
  events: { add: (name: string, cb: (ev: YandexEvent) => void) => void }
  container: { fitToViewport: () => void }
}
type YandexPlacemark = {
  events: { add: (name: string, cb: () => void) => void }
}

let loadPromise: Promise<typeof window.ymaps> | null = null

function loadYmaps(): Promise<typeof window.ymaps> {
  if (typeof window === 'undefined') return Promise.reject(new Error('SSR'))
  if (window.ymaps) return Promise.resolve(window.ymaps)
  if (loadPromise) return loadPromise

  const params = new URLSearchParams({ lang: 'ru_RU' })
  if (YA_KEY) params.set('apikey', YA_KEY)

  loadPromise = new Promise((resolve, reject) => {
    const existing = document.querySelector('script[data-ya-maps]') as HTMLScriptElement | null
    if (existing) {
      const done = () => window.ymaps?.ready(() => resolve(window.ymaps!))
      if (window.ymaps) {
        done()
        return
      }
      existing.addEventListener('load', done)
      return
    }
    const script = document.createElement('script')
    script.src = `https://api-maps.yandex.ru/2.1/?${params.toString()}`
    script.async = true
    script.dataset.yaMaps = '1'
    script.onload = () => {
      window.ymaps?.ready(() => resolve(window.ymaps))
    }
    script.onerror = () => reject(new Error('Yandex Maps script load error'))
    document.head.appendChild(script)
  })
  return loadPromise
}

function makeIcon(color: string, size = 28): string {
  const c = size / 2
  const svg = `<svg xmlns="http://www.w3.org/2000/svg" width="${size}" height="${size}">
    <circle cx="${c}" cy="${c}" r="${size / 2 - 2}" fill="${color}" stroke="white" stroke-width="2.5"/>
    <circle cx="${c}" cy="${c}" r="${Math.round((size / 2 - 2) * 0.42)}" fill="white" opacity="0.6"/>
  </svg>`
  return `data:image/svg+xml;charset=utf-8,${encodeURIComponent(svg)}`
}

/** Маркер задания — логотип Надлика (без «лапок»/чужих торговых знаков). */
function makeNadlikTaskIcon(size = 32): string {
  const c = size / 2
  const r = size / 2 - 1
  const svg = `<svg xmlns="http://www.w3.org/2000/svg" width="${size}" height="${size}" viewBox="0 0 ${size} ${size}">
    <defs>
      <radialGradient id="nadlikPinY" cx="35%" cy="30%" r="65%">
        <stop offset="0%" stop-color="#ffb8f8"/>
        <stop offset="55%" stop-color="#ff51fa"/>
        <stop offset="100%" stop-color="#a818c8"/>
      </radialGradient>
    </defs>
    <circle cx="${c}" cy="${c}" r="${r}" fill="url(#nadlikPinY)" stroke="#fff" stroke-width="2.5"/>
    <text x="${c}" y="${c + size * 0.12}" text-anchor="middle" font-family="Arial,sans-serif" font-size="${Math.round(size * 0.42)}" font-weight="800" fill="#fff">N</text>
  </svg>`
  return `data:image/svg+xml;charset=utf-8,${encodeURIComponent(svg)}`
}

const ICONS: Record<string, string> = {
  rental: makeIcon('#7c3aed'),
  task: makeNadlikTaskIcon(),
  user: makeIcon('#ff51fa'),
}
const ICON_SIZE = 28
const PHOTO_SIZE = 44

/**
 * Яндекс.Карты JS API 2.1.
 * Без API-ключа работает с водяным знаком (для prod лучше задать VITE_YANDEX_MAPS_API_KEY).
 */
export function MapYandex({
  center,
  zoom = 13,
  markers = [],
  onMarkerClick,
  onMapClick,
  onViewportChange,
  width = '100%',
  height = 400,
  style,
}: Props) {
  const containerRef = useRef<HTMLDivElement>(null)
  const mapRef = useRef<YandexMapInstance | null>(null)
  const readyRef = useRef(false)
  const [error, setError] = useState<string | null>(null)

  const onMarkerClickRef = useRef(onMarkerClick)
  const onMapClickRef = useRef(onMapClick)
  const onViewportChangeRef = useRef(onViewportChange)
  onMarkerClickRef.current = onMarkerClick
  onMapClickRef.current = onMapClick
  onViewportChangeRef.current = onViewportChange

  useEffect(() => {
    if (!containerRef.current) return
    let cancelled = false

    loadYmaps()
      .then((ymaps) => {
        if (cancelled || !ymaps || !containerRef.current) return
        const map = new ymaps.Map(
          containerRef.current,
          { center: [center[0], center[1]], zoom, controls: ['zoomControl'] },
          { suppressMapOpenBlock: true },
        )
        mapRef.current = map
        readyRef.current = true

        map.events.add('click', (ev) => {
          const coords = ev.get('coords') as [number, number] | undefined
          if (Array.isArray(coords)) onMapClickRef.current?.(coords[0], coords[1])
        })

        map.events.add('boundschange', () => {
          const c = map.getCenter()
          const z = map.getZoom()
          onViewportChangeRef.current?.([c[0], c[1]], z)
        })

        rebuild(markers)
        requestAnimationFrame(() => map.container.fitToViewport())
      })
      .catch((e) => {
        if (!cancelled) setError(e instanceof Error ? e.message : 'Ошибка Яндекс.Карт')
      })

    return () => {
      cancelled = true
      readyRef.current = false
      mapRef.current?.destroy?.()
      mapRef.current = null
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])

  useEffect(() => {
    if (!mapRef.current || !readyRef.current) return
    mapRef.current.setCenter([center[0], center[1]], zoom)
  }, [center[0], center[1], zoom])

  useEffect(() => {
    rebuild(markers)
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [markers])

  const rebuild = (list: YandexMarker[]) => {
    const map = mapRef.current
    if (!map || !readyRef.current || !window.ymaps) return
    map.geoObjects.removeAll()
    list.forEach((m) => {
      const kind = m.kind ?? 'rental'
      const icon = m.iconUrl?.trim() || ICONS[kind] || ICONS.rental
      const size = m.iconUrl ? PHOTO_SIZE : ICON_SIZE
      const placemark = new window.ymaps!.Placemark(
        [m.latitude, m.longitude],
        {},
        {
          iconLayout: 'default#image',
          iconImageHref: icon,
          iconImageSize: [size, size],
          iconImageOffset: [-size / 2, -size / 2],
          interactivityModel: 'default#opaque',
        },
      )
      placemark.events.add('click', () => onMarkerClickRef.current?.(m))
      map.geoObjects.add(placemark)
    })
  }

  if (error) {
    return (
      <div
        style={{
          width,
          height,
          display: 'flex',
          alignItems: 'center',
          justifyContent: 'center',
          background: 'rgba(255,255,255,0.04)',
          border: '1px solid rgba(255,255,255,0.08)',
          borderRadius: 12,
          padding: 16,
          textAlign: 'center',
          ...style,
        }}
      >
        <span style={{ color: '#ff5c7a', fontSize: 13 }}>Ошибка карты: {error}</span>
      </div>
    )
  }

  return (
    <div
      ref={containerRef}
      style={{
        width,
        height,
        minHeight: typeof height === 'number' ? height : undefined,
        position: 'relative',
        overflow: 'hidden',
        ...style,
      }}
    />
  )
}
