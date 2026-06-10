/** Ответ прокси `/v1/geocode/forward` и `/v1/geocode/reverse` (2GIS Catalog 3.0). */

export type GeocodeSuggestion = {
  id: string
  label: string
  lat: number
  lon: number
}

function asRecord(v: unknown): Record<string, unknown> | null {
  return v && typeof v === 'object' ? (v as Record<string, unknown>) : null
}

function pointFromItem(item: Record<string, unknown>): { lat: number; lon: number } | null {
  const p = asRecord(item.point)
  if (!p) return null
  if (typeof p.lat === 'number' && typeof p.lon === 'number') {
    return { lat: p.lat, lon: p.lon }
  }
  const coords = p.coordinates
  if (Array.isArray(coords) && coords.length >= 2) {
    const lon = Number(coords[0])
    const lat = Number(coords[1])
    if (Number.isFinite(lat) && Number.isFinite(lon)) return { lat, lon }
  }
  return null
}

function labelFromItem(item: Record<string, unknown>): string {
  const fn = item.full_name
  if (typeof fn === 'string' && fn.trim()) return fn.trim()
  const an = item.address_name
  if (typeof an === 'string' && an.trim()) return an.trim()
  return ''
}

/** Разбор тела ответа 2GIS (result.items или meta). */
export function parseGeocodeItems(raw: unknown): GeocodeSuggestion[] {
  const root = asRecord(raw)
  if (!root) return []
  const result = asRecord(root.result)
  const items = (result?.items ?? root.items) as unknown
  if (!Array.isArray(items)) return []
  const out: GeocodeSuggestion[] = []
  for (let i = 0; i < items.length; i++) {
    const item = asRecord(items[i])
    if (!item) continue
    const pt = pointFromItem(item)
    const label = labelFromItem(item)
    if (!pt || !label) continue
    const id =
      typeof item.id === 'string'
        ? item.id
        : typeof item.search_attributes === 'object' && item.search_attributes != null
          ? `${i}`
          : `item-${i}`
    out.push({ id, label, lat: pt.lat, lon: pt.lon })
  }
  return out
}

/** Разбор подписи геокодера «Город, улица …» в поля формы. */
export function splitAddressFromGeocodeLabel(full: string): { city: string; street: string } {
  const t = full.trim()
  if (!t) return { city: '', street: '' }
  const parts = t.split(',').map((s) => s.trim()).filter(Boolean)
  if (parts.length >= 2) {
    return { city: parts[0], street: parts.slice(1).join(', ') }
  }
  return { city: '', street: t }
}
