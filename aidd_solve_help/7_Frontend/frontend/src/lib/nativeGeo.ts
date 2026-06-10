/**
 * Геолокация: в Capacitor — разрешения ОС; в браузере — navigator.geolocation (нужен user gesture для prompt).
 */

export type GeolocationErrorCode =
  | 'denied'
  | 'unavailable'
  | 'timeout'
  | 'insecure'
  | 'unsupported'

export type GeolocationResult =
  | { ok: true; latitude: number; longitude: number }
  | { ok: false; code: GeolocationErrorCode; message: string }

const DEFAULT_MESSAGES: Record<GeolocationErrorCode, string> = {
  denied:
    'Доступ к геолокации запрещён. Разрешите его в настройках браузера или телефона и нажмите кнопку снова.',
  unavailable: 'Не удалось определить местоположение. Проверьте GPS или Wi‑Fi.',
  timeout: 'Геолокация не ответила вовремя. Попробуйте ещё раз на открытом месте.',
  insecure: 'Геолокация работает только по HTTPS или на localhost.',
  unsupported: 'Геолокация не поддерживается на этом устройстве.',
}

function webErrorCode(err: GeolocationPositionError): GeolocationErrorCode {
  switch (err.code) {
    case err.PERMISSION_DENIED:
      return 'denied'
    case err.POSITION_UNAVAILABLE:
      return 'unavailable'
    case err.TIMEOUT:
      return 'timeout'
    default:
      return 'unavailable'
  }
}

async function getNativePosition(timeout: number): Promise<GeolocationResult> {
  const { Capacitor } = await import('@capacitor/core')
  if (!Capacitor.isNativePlatform()) {
    return { ok: false, code: 'unsupported', message: DEFAULT_MESSAGES.unsupported }
  }
  const { Geolocation } = await import('@capacitor/geolocation')
  const perm = await Geolocation.requestPermissions()
  const state = perm.location
  if (state === 'denied') {
    return { ok: false, code: 'denied', message: DEFAULT_MESSAGES.denied }
  }
  try {
    const pos = await Geolocation.getCurrentPosition({ enableHighAccuracy: true, timeout })
    const lat = pos.coords.latitude
    const lon = pos.coords.longitude
    if (!Number.isFinite(lat) || !Number.isFinite(lon)) {
      return { ok: false, code: 'unavailable', message: DEFAULT_MESSAGES.unavailable }
    }
    return { ok: true, latitude: lat, longitude: lon }
  } catch {
    return { ok: false, code: 'unavailable', message: DEFAULT_MESSAGES.unavailable }
  }
}

async function getWebPosition(timeout: number): Promise<GeolocationResult> {
  if (typeof window !== 'undefined' && !window.isSecureContext) {
    return { ok: false, code: 'insecure', message: DEFAULT_MESSAGES.insecure }
  }
  if (!navigator.geolocation) {
    return { ok: false, code: 'unsupported', message: DEFAULT_MESSAGES.unsupported }
  }
  return await new Promise((resolve) => {
    navigator.geolocation.getCurrentPosition(
      (pos) => {
        const lat = pos.coords.latitude
        const lon = pos.coords.longitude
        if (!Number.isFinite(lat) || !Number.isFinite(lon)) {
          resolve({ ok: false, code: 'unavailable', message: DEFAULT_MESSAGES.unavailable })
          return
        }
        resolve({ ok: true, latitude: lat, longitude: lon })
      },
      (err) => {
        const code = webErrorCode(err)
        resolve({ ok: false, code, message: DEFAULT_MESSAGES[code] })
      },
      { timeout, maximumAge: 0, enableHighAccuracy: true },
    )
  })
}

/** Уже выдано разрешение (без запроса prompt). */
export async function isGeolocationGranted(): Promise<boolean> {
  try {
    const { Capacitor } = await import('@capacitor/core')
    if (Capacitor.isNativePlatform()) {
      const { Geolocation } = await import('@capacitor/geolocation')
      const perm = await Geolocation.checkPermissions()
      return perm.location === 'granted' || String(perm.location) === 'limited'
    }
  } catch {
    /* web fallback */
  }
  if (typeof navigator === 'undefined' || !navigator.permissions?.query) return false
  try {
    const status = await navigator.permissions.query({ name: 'geolocation' })
    return status.state === 'granted'
  } catch {
    return false
  }
}

/** Запрос координат с явным запросом разрешения (вызывать из обработчика клика). */
export async function requestGeolocation(opts?: {
  timeoutMs?: number
}): Promise<GeolocationResult> {
  const timeout = opts?.timeoutMs ?? 15_000
  try {
    const { Capacitor } = await import('@capacitor/core')
    if (Capacitor.isNativePlatform()) {
      return getNativePosition(timeout)
    }
  } catch {
    /* web */
  }
  return getWebPosition(timeout)
}

/** @deprecated Используйте requestGeolocation для UI с кнопкой; оставлено для совместимости. */
export async function getCurrentMapPosition(opts?: {
  timeoutMs?: number
}): Promise<{ latitude: number; longitude: number } | null> {
  const r = await requestGeolocation(opts)
  if (!r.ok) return null
  return { latitude: r.latitude, longitude: r.longitude }
}
