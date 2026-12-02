/** Убрать повтор «Город, Город, …» из адреса. */
export function stripLeadingCityRepeats(address: string, city?: string | null): string {
  let s = (address ?? '').trim()
  if (!s) return ''
  const c = (city ?? '').trim()
  if (c) {
    const esc = c.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
    const re = new RegExp(`^(?:${esc}\\s*,\\s*)+`, 'i')
    s = s.replace(re, '').trim()
  }
  // «Краснодар, Краснодар, ул. …» без явного city
  s = s.replace(/^([^,]+)\s*,\s*\1(\s*,\s*)+/i, '$1$2').trim()
  // Схлопнуть подряд идущие одинаковые сегменты
  const parts = s.split(',').map((p) => p.trim()).filter(Boolean)
  const out: string[] = []
  for (const p of parts) {
    if (out.length && out[out.length - 1].toLowerCase() === p.toLowerCase()) continue
    out.push(p)
  }
  return out.join(', ')
}

/** Город + улица без дубля города в street. */
export function composeCityStreet(city: string, street: string): string {
  const c = (city ?? '').trim()
  const st = stripLeadingCityRepeats(street, c)
  return [c, st].filter(Boolean).join(', ').trim()
}
