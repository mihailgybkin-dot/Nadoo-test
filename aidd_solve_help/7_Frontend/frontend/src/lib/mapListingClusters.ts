export type ListingPin = {
  id: string
  kind: 'rental' | 'task'
  latitude: number
  longitude: number
}

export type MapCluster = {
  key: string
  latitude: number
  longitude: number
  items: ListingPin[]
  /** true = дальше зум, false = открыть стек мини-карточек */
  expandOnClick: boolean
}

function gridStep(zoom: number): number {
  if (zoom < 10) return 0.08
  if (zoom < 12) return 0.03
  if (zoom < 14) return 0.01
  if (zoom < 16) return 0.003
  return 0.0008 // ~ дом / подъезд
}

function cellKey(lat: number, lon: number, step: number): string {
  const r = 1 / step
  return `${Math.round(lat * r)}_${Math.round(lon * r)}`
}

/** Разброс точек в кластере (метры, грубо). */
function spreadMeters(items: ListingPin[]): number {
  if (items.length < 2) return 0
  let minLat = items[0]!.latitude
  let maxLat = minLat
  let minLon = items[0]!.longitude
  let maxLon = minLon
  for (const it of items) {
    minLat = Math.min(minLat, it.latitude)
    maxLat = Math.max(maxLat, it.latitude)
    minLon = Math.min(minLon, it.longitude)
    maxLon = Math.max(maxLon, it.longitude)
  }
  const dy = (maxLat - minLat) * 111_320
  const midLat = (minLat + maxLat) / 2
  const dx = (maxLon - minLon) * 111_320 * Math.cos((midLat * Math.PI) / 180)
  return Math.hypot(dx, dy)
}

/**
 * Клиентская кластеризация для карты Home.
 * На мелком зуме — крупные ячейки; у дома (маленький разброс) — стек объявлений.
 */
export function buildMapClusters(pins: ListingPin[], zoom: number): MapCluster[] {
  if (pins.length === 0) return []
  const step = gridStep(zoom)
  const buckets = new Map<string, ListingPin[]>()
  for (const p of pins) {
    if (!Number.isFinite(p.latitude) || !Number.isFinite(p.longitude)) continue
    const k = cellKey(p.latitude, p.longitude, step)
    const arr = buckets.get(k)
    if (arr) arr.push(p)
    else buckets.set(k, [p])
  }
  const out: MapCluster[] = []
  for (const [key, items] of buckets) {
    const lat = items.reduce((s, i) => s + i.latitude, 0) / items.length
    const lon = items.reduce((s, i) => s + i.longitude, 0) / items.length
    const spread = spreadMeters(items)
    // Несколько объявлений почти в одной точке → стек; иначе при зуме < 16 раскрываем кластер.
    const sameSpot = spread < 35
    const expandOnClick = items.length > 1 && !sameSpot && zoom < 16
    out.push({
      key: `c:${key}`,
      latitude: lat,
      longitude: lon,
      items,
      expandOnClick,
    })
  }
  return out
}

export function clusterTone(items: ListingPin[]): 'rental' | 'task' | 'mixed' {
  const hasR = items.some((i) => i.kind === 'rental')
  const hasT = items.some((i) => i.kind === 'task')
  if (hasR && hasT) return 'mixed'
  if (hasT) return 'task'
  return 'rental'
}
