/** Ошибка внутри скрипта 2GIS, не нашего кода. Карта сама показывает запасной экран. */
export function isExternalMapGlError(message: string, filename = '', stack = ''): boolean {
  const src = `${filename}\n${stack}`
  if (src.includes('mapgl.2gis.com') || src.includes('2gis.com/api')) return true
  if (/mapgl key is invalid/i.test(message)) return true
  if (/2gis/i.test(message) && /key is invalid/i.test(message)) return true
  return false
}

/** MapGL создаёт воркер через new Blob. Если конструктор подменён, скрипт карты роняет страницу. */
export function mapGlRuntimeReady(): boolean {
  try {
    return typeof Blob === 'function' && typeof Worker !== 'undefined'
  } catch {
    return false
  }
}
