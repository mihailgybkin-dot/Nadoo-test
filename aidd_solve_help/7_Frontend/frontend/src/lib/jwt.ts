/** Декодирует payload JWT без проверки подписи (только для client-side TTL). */
export function decodeJwtPayload(token: string): Record<string, unknown> | null {
  try {
    const part = token.split('.')[1]
    if (!part) return null
    const json = atob(part.replace(/-/g, '+').replace(/_/g, '/'))
    return JSON.parse(json) as Record<string, unknown>
  } catch {
    return null
  }
}

export function accessTokenExpiresAtMs(token: string): number | null {
  const payload = decodeJwtPayload(token)
  const exp = payload?.exp
  if (typeof exp !== 'number') return null
  return exp * 1000
}

/** true, если access истёк или истечёт в ближайшие skewSec секунд. */
export function isAccessTokenStale(token: string | null, skewSec = 120): boolean {
  if (!token) return true
  const expMs = accessTokenExpiresAtMs(token)
  if (!expMs) return false
  return Date.now() >= expMs - skewSec * 1000
}
