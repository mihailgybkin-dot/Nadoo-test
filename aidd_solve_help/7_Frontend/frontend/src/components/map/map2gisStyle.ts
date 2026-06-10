/**
 * Кастомный стиль 2GIS (экспорт из Style Editor → public/map/2gis-style).
 * @see manifest.json в папке стиля
 */
/** Локальный экспорт из Style Editor (public/map/2gis-style/styles/…). */
export const MAP2GIS_STYLE_ID =
  import.meta.env.VITE_2GIS_STYLE_ID || 'a3cb171e-51b8-40a6-94e2-1bfcaf918aed'

/**
 * Опубликованный тёмный стиль на styles.api.2gis.com (работает с demo-ключом).
 * Кастомный MAP2GIS_STYLE_ID на сервере 2GIS отсутствует — без этого fallback карта не грузится.
 */
export const MAP2GIS_REMOTE_STYLE_ID =
  import.meta.env.VITE_2GIS_REMOTE_STYLE_ID || 'e05ac437-fcc2-4845-ad74-b1de9ce07555'

/** Фон пока грузится тёмный стиль */
export const MAP2GIS_STYLE_BG = '#12141c'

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
