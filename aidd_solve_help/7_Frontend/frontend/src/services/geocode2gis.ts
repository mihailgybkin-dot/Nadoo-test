import { api } from '../auth'

type GeoItem = {
  point?: { lat?: number; lon?: number }
  lat?: number
  lon?: number
  full_name?: string
  address_name?: string
  name?: string
}

function firstItem(data: unknown): GeoItem | null {
  if (!data || typeof data !== 'object') return null
  const root = data as Record<string, unknown>
  const result = root.result as Record<string, unknown> | undefined
  const items = (result?.items ?? root.items) as unknown[] | undefined
  const first = items?.[0]
  if (!first || typeof first !== 'object') return null
  return first as GeoItem
}

function itemToCoords(item: GeoItem): { lat: number; lon: number; label: string } | null {
  const pt = item.point
  const lat = typeof pt?.lat === 'number' ? pt.lat : typeof item.lat === 'number' ? item.lat : NaN
  const lon = typeof pt?.lon === 'number' ? pt.lon : typeof item.lon === 'number' ? item.lon : NaN
  if (!Number.isFinite(lat) || !Number.isFinite(lon)) return null
  const label = String(item.full_name ?? item.address_name ?? item.name ?? '').trim()
  return { lat, lon, label }
}

/** Прямое геокодирование (адрес → координаты) через прокси бэкенда → 2GIS Catalog API. */
export async function geocodeForward(q: string): Promise<{ lat: number; lon: number; label: string } | null> {
  const trimmed = q.trim()
  if (!trimmed) return null
  const data = await api.get<unknown>(`/v1/geocode/forward?q=${encodeURIComponent(trimmed)}`)
  return itemToCoords(firstItem(data) ?? {})
}

/** Обратное геокодирование (координаты → текст адреса). */
export async function geocodeReverse(lat: number, lon: number): Promise<string | null> {
  if (!Number.isFinite(lat) || !Number.isFinite(lon)) return null
  const data = await api.get<unknown>(
    `/v1/geocode/reverse?lat=${encodeURIComponent(String(lat))}&lon=${encodeURIComponent(String(lon))}`,
  )
  const parsed = itemToCoords(firstItem(data) ?? {})
  return parsed?.label || null
}
