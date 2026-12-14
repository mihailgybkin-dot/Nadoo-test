/**
 * Токены сотрудника админ-панели. Отдельно от пользовательских (solvehelp_token) — не пересекаются.
 */

export const STAFF_ACCESS_KEY = 'nadoo_staff_access'
export const STAFF_REFRESH_KEY = 'nadoo_staff_refresh'

type Listener = (access: string | null) => void

const listeners = new Set<Listener>()
let refreshInFlight: Promise<string | null> | null = null

function lsGet(key: string): string | null {
  try {
    return localStorage.getItem(key)
  } catch {
    return null
  }
}

function lsSet(key: string, value: string) {
  try {
    localStorage.setItem(key, value)
  } catch {
    /* ignore */
  }
}

function lsRemove(key: string) {
  try {
    localStorage.removeItem(key)
  } catch {
    /* ignore */
  }
}

export function getStaffAccessSync(): string | null {
  return lsGet(STAFF_ACCESS_KEY)
}

export function getStaffRefreshSync(): string | null {
  return lsGet(STAFF_REFRESH_KEY)
}

/** Подписка на смену access-токена (refresh из api-клиента, logout, 401). */
export function onStaffTokensChanged(listener: Listener): () => void {
  listeners.add(listener)
  return () => listeners.delete(listener)
}

function notify(access: string | null) {
  for (const l of listeners) l(access)
}

export function persistStaffTokens(access: string, refresh?: string | null): void {
  lsSet(STAFF_ACCESS_KEY, access)
  if (refresh) lsSet(STAFF_REFRESH_KEY, refresh)
  notify(access)
}

export function clearStaffTokens(): void {
  lsRemove(STAFF_ACCESS_KEY)
  lsRemove(STAFF_REFRESH_KEY)
  notify(null)
}

/**
 * Ротация refresh-токена (POST /v1/staff/auth/refresh). Один запрос на всех одновременно ждущих:
 * сервер закрывает сессию при повторном использовании старого refresh.
 */
export async function refreshStaffAccessToken(baseUrl: string): Promise<string | null> {
  if (refreshInFlight) return refreshInFlight
  refreshInFlight = (async () => {
    const refresh = getStaffRefreshSync()
    if (!refresh) return null
    try {
      const res = await fetch(`${baseUrl.replace(/\/$/, '')}/v1/staff/auth/refresh`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ refresh_token: refresh }),
      })
      if (!res.ok) {
        if (res.status === 401 || res.status === 403) clearStaffTokens()
        return null
      }
      const data = (await res.json()) as { access_token?: string; refresh_token?: string }
      if (!data.access_token) return null
      persistStaffTokens(data.access_token, data.refresh_token)
      return data.access_token
    } catch {
      return null
    }
  })().finally(() => {
    refreshInFlight = null
  })
  return refreshInFlight
}
