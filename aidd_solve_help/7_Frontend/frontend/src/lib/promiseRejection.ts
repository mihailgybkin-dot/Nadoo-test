/** Текст причины unhandledrejection. Safari/MapGL часто reject-ит без reason. */
export function rejectionMessage(reason: unknown): string {
  if (reason == null) return ''
  if (reason instanceof Error) {
    return (reason.message || reason.name || '').trim()
  }
  if (typeof reason === 'string') {
    const s = reason.trim()
    return s === 'undefined' || s === 'null' ? '' : s
  }
  if (typeof reason === 'object' && 'message' in reason) {
    const m = (reason as { message?: unknown }).message
    if (typeof m === 'string' && m.trim()) return m.trim()
  }
  try {
    const s = String(reason).trim()
    if (!s || s === 'undefined' || s === 'null' || s === '[object Object]') return ''
    return s
  } catch {
    return ''
  }
}

export function isEmptyPromiseRejection(reason: unknown): boolean {
  return !rejectionMessage(reason)
}
