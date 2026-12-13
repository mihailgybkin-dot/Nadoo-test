/**
 * Кастомный стиль 2GIS (экспорт из Style Editor → public/map/2gis-style).
 * @see manifest.json в папке стиля
 */
/** Локальный экспорт из Style Editor (public/map/2gis-style/styles/…). */
export const MAP2GIS_STYLE_ID =
  import.meta.env.VITE_2GIS_STYLE_ID || 'a3cb171e-51b8-40a6-94e2-1bfcaf918aed'

/**
 * Опубликованные стили 2GIS (Style Editor presets).
 * Night — тёмная тема приложения; Day — светлая.
 */
export const MAP2GIS_REMOTE_STYLE_ID_DARK =
  import.meta.env.VITE_2GIS_REMOTE_STYLE_ID || 'e05ac437-fcc2-4845-ad74-b1de9ce07555'
export const MAP2GIS_REMOTE_STYLE_ID_LIGHT =
  import.meta.env.VITE_2GIS_REMOTE_STYLE_ID_LIGHT || 'c080bb6a-8134-4993-93a1-5b4d8c36a59b'

/** @deprecated alias — тёмный стиль */
export const MAP2GIS_REMOTE_STYLE_ID = MAP2GIS_REMOTE_STYLE_ID_DARK

export const MAP2GIS_STYLE_BG_DARK = '#12141c'
export const MAP2GIS_STYLE_BG_LIGHT = '#f5f5fa'
/** Фон пока грузится стиль (по умолчанию тёмный) */
export const MAP2GIS_STYLE_BG = MAP2GIS_STYLE_BG_DARK

export function map2gisStyleForTheme(isDark: boolean): {
  styleId: string
  background: string
} {
  return isDark
    ? { styleId: MAP2GIS_REMOTE_STYLE_ID_DARK, background: MAP2GIS_STYLE_BG_DARK }
    : { styleId: MAP2GIS_REMOTE_STYLE_ID_LIGHT, background: MAP2GIS_STYLE_BG_LIGHT }
}

/** Встроенные кнопки 2GIS (+/−, трафик и т.д.) — используем только UI приложения. */
export const MAP2GIS_NATIVE_CONTROLS = {
  zoomControl: false,
  trafficControl: false,
  scaleControl: false,
  floorControl: false,
} as const

function styleFolderPath(): string {
  const base = import.meta.env.BASE_URL || '/'
  const prefix = base.endsWith('/') ? base : `${base}/`
  return `${prefix}map/2gis-style/styles/${MAP2GIS_STYLE_ID}/`
}

/** Абсолютный URL каталога стиля (нужен для setStyleFromUrl в MapGL). */
export function resolveMap2gisStyleBaseUrl(): string {
  const rel = styleFolderPath()
  if (typeof window === 'undefined') return rel
  return new URL(rel, window.location.origin).href
}

export function getMap2gisStyleOptions(baseUrl: string) {
  const base = baseUrl.endsWith('/') ? baseUrl : `${baseUrl}/`
  return {
    stylePath: base,
    iconsPath: `${base}icons/`,
    fontsPath: `${base}fonts/`,
    modelsPath: `${base}icons/`,
  }
}
