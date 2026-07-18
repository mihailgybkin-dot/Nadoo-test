import { Preferences } from '@capacitor/preferences'

export const TOKEN_KEY = 'solvehelp_token'
export const REFRESH_KEY = 'solvehelp_refresh_token'
export const PHONE_KEY = 'solvehelp_phone'

export function isCapacitorNative(): boolean {
  try {
    const cap = (window as unknown as { Capacitor?: { isNativePlatform?: () => boolean } }).Capacitor
    return cap?.isNativePlatform?.() === true
  } catch {
    return false
  }
}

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

async function prefGet(key: string): Promise<string | null> {
  const fromLs = lsGet(key)
  if (fromLs) return fromLs
  if (!isCapacitorNative()) return null
  const { value } = await Preferences.get({ key })
  if (value) lsSet(key, value)
  return value
}

async function prefSet(key: string, value: string): Promise<void> {
  lsSet(key, value)
  if (isCapacitorNative()) {
    await Preferences.set({ key, value })
  }
}

async function prefRemove(key: string): Promise<void> {
  lsRemove(key)
  if (isCapacitorNative()) {
    await Preferences.remove({ key })
  }
}

export async function loadAuthFromStorage(): Promise<{
  token: string | null
  refresh: string | null
  phone: string | null
}> {
  const [token, refresh, phone] = await Promise.all([
    prefGet(TOKEN_KEY),
    prefGet(REFRESH_KEY),
    prefGet(PHONE_KEY),
  ])
  return { token, refresh, phone }
}

export async function persistAuthToStorage(
  token: string,
  phone?: string,
  refreshToken?: string,
): Promise<void> {
  await prefSet(TOKEN_KEY, token)
  if (refreshToken != null) {
    await prefSet(REFRESH_KEY, refreshToken)
  }
  if (phone != null) {
    await prefSet(PHONE_KEY, phone)
  }
}

export async function clearAuthStorage(): Promise<void> {
  await Promise.all([prefRemove(TOKEN_KEY), prefRemove(REFRESH_KEY), prefRemove(PHONE_KEY)])
}

export function getTokenSync(): string | null {
  return lsGet(TOKEN_KEY)
}

export function getRefreshSync(): string | null {
  return lsGet(REFRESH_KEY)
}
