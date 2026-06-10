/** Статичная карта без Яндекса (OpenStreetMap staticmap). */
export function osmStaticMapUrl(lat: number, lon: number, w = 600, h = 200, zoom = 15): string {
  const z = Math.max(1, Math.min(18, Math.round(zoom)))
  return `https://staticmap.openstreetmap.de/staticmap.php?center=${lat},${lon}&zoom=${z}&size=${w}x${h}&markers=${lat},${lon},red-pushpin`
}
