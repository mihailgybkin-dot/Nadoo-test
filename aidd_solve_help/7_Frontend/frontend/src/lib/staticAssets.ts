import { isCapacitorNative } from './authStorage'

/** Тяжёлые статические файлы (GLB, карты) — с CDN в Capacitor, локально в браузере. */
export function staticAssetPath(path: string): string {
  const p = path.startsWith('/') ? path : `/${path}`
  if (!isCapacitorNative()) return p
  const base =
    (import.meta.env.VITE_APP_URL as string | undefined)?.replace(/\/$/, '') ||
    'https://app.nadoo.ru'
  return `${base}${p}`
}
