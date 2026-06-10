/** Приблизительная видимая область карты по центру и масштабу (для фильтрации объявлений). */
export type MapBBox = { latMin: number; latMax: number; lonMin: number; lonMax: number }

export function bboxFromCenterZoom(
  centerLat: number,
  centerLon: number,
  zoom: number,
  widthPx = 400,
  heightPx = 280,
): MapBBox {
  const z = Math.max(1, Math.min(21, zoom))
  const latRad = (centerLat * Math.PI) / 180
  const metersPerPx = (156543.03392 * Math.cos(latRad)) / 2 ** z
  const halfNs = (heightPx * metersPerPx) / 111_111 / 2
  const cos = Math.max(0.2, Math.cos(latRad))
  const halfEw = (widthPx * metersPerPx) / (111_111 * cos) / 2
  return {
    latMin: centerLat - halfNs,
    latMax: centerLat + halfNs,
    lonMin: centerLon - halfEw,
    lonMax: centerLon + halfEw,
  }
}

export function pointInBBox(lat: number, lon: number, b: MapBBox): boolean {
  return lat >= b.latMin && lat <= b.latMax && lon >= b.lonMin && lon <= b.lonMax
}
