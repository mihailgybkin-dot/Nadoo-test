import { getRefreshSync, persistAuthToStorage } from './authStorage'
import { accessTokenExpiresAtMs, isAccessTokenStale } from './jwt'

type TokenListener = (accessToken: string) => void

const listeners = new Set<TokenListener>()
let refreshInFlight: Promise<string | null> | null = null

export function onAccessTokenRefreshed(listener: TokenListener): () => void {
  listeners.add(listener)
  return () => listeners.delete(listener)
}

function notifyRefreshed(accessToken: string) {
  for (const listener of listeners) listener(accessToken)
}

const REFRESH_MAX_ATTEMPTS = 3
const REFRESH_RETRY_MS = 2000

export async function refreshAccessToken(baseUrl: string): Promise<string | null> {
  if (refreshInFlight) return refreshInFlight

  refreshInFlight = (async () => {
    const refresh = getRefreshSync()
    if (!refresh) return null
    const base = baseUrl.replace(/\/$/, '')

    for (let attempt = 0; attempt < REFRESH_MAX_ATTEMPTS; attempt++) {
      try {
        const res = await fetch(`${base}/v1/auth/refresh`, {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ refresh_token: refresh }),
        })
        if (res.ok) {
          const data = (await res.json()) as { access_token?: string; refresh_token?: string }
          if (!data.access_token) return null
          await persistAuthToStorage(data.access_token, undefined, data.refresh_token)
          notifyRefreshed(data.access_token)
          return data.access_token
        }
        if (res.status === 502 || res.status === 503 || res.status === 504) {
          if (attempt < REFRESH_MAX_ATTEMPTS - 1) {
            await new Promise((r) => setTimeout(r, REFRESH_RETRY_MS))
            continue
          }
        }
        return null
      } catch {
        if (attempt < REFRESH_MAX_ATTEMPTS - 1) {
          await new Promise((r) => setTimeout(r, REFRESH_RETRY_MS))
          continue
        }
        return null
      }
    }
    return null
  })().finally(() => {
    refreshInFlight = null
  })

  return refreshInFlight
}

/** Обновляет access, если он просрочен, но refresh ещё есть. */
export async function ensureValidAccessToken(
  currentAccess: string | null,
  baseUrl: string,
): Promise<string | null> {
  if (currentAccess && !isAccessTokenStale(currentAccess)) return currentAccess
  return refreshAccessToken(baseUrl)
}

export function msUntilAccessRefresh(accessToken: string | null): number {
  if (!accessToken) return 60_000
  const expMs = accessTokenExpiresAtMs(accessToken)
  if (!expMs) return 10 * 60_000
  const target = expMs - 5 * 60_000
  return Math.max(30_000, target - Date.now())
}
