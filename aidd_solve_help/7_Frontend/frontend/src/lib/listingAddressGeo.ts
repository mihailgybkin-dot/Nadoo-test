import { geocodeForward } from '../services/geocode2gis'

/** Запрос к 2GIS: город + улица + номер дома (без «кв./подъезд»). */
export function buildListingGeocodeQuery(city: string, street: string, house?: string): string {
  const c = city.trim()
  const s = street.trim()
  const h = (house ?? '').trim().replace(/^д\.?\s*/i, '')
  if (!c || !s) return ''
  if (!h) return `${c}, ${s}`
  return `${c}, ${s}, ${h}`
}

/**
 * Координаты по адресу объявления.
 * Сначала «город, улица, 162», затем вариант с «д. 162».
 */
export async function resolveListingCoordinates(
  city: string,
  street: string,
  house?: string,
): Promise<{ lat: number; lon: number; label: string } | null> {
  const base = buildListingGeocodeQuery(city, street, house)
  if (!base) return null
  const hit = await geocodeForward(base)
  if (hit) return hit
  const h = (house ?? '').trim().replace(/^д\.?\s*/i, '')
  if (!h) return null
  return geocodeForward(`${city.trim()}, ${street.trim()}, д. ${h}`)
}
