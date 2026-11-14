/**
 * Auth tokens: localStorage always; Capacitor Preferences when native plugin is available.
 * Never throw — missing Preferences on Android must not crash the app (RuStore).
 */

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

function isPluginMissingError(e: unknown): boolean {
  const msg = e instanceof Error ? e.message : String(e ?? '')
  return /plugin is not implemented/i.test(msg) || /not implemented on/i.test(msg)
}

async function prefsApi(): Promise<typeof import('@capacitor/preferences').Preferences | null> {
  if (!isCapacitorNative()) return null
  try {
    const { Preferences } = await import('@capacitor/preferences')
    return Preferences
  } catch {
    return null
  }
}

async function prefGet(key: string): Promise<string | null> {
  const fromLs = lsGet(key)
  if (fromLs) return fromLs
  const Preferences = await prefsApi()
  if (!Preferences) return null
  try {
    const { value } = await Preferences.get({ key })
    if (value) lsSet(key, value)
    return value
  } catch (e) {
    if (!isPluginMissingError(e)) {
      console.warn('Preferences.get failed', key, e)
    }
    return null
  }
}

async function prefSet(key: string, value: string): Promise<void> {
  lsSet(key, value)
  const Preferences = await prefsApi()
  if (!Preferences) return
  try {
    await Preferences.set({ key, value })
  } catch (e) {
    if (!isPluginMissingError(e)) {
      console.warn('Preferences.set failed', key, e)
    }
  }
}

async function prefRemove(key: string): Promise<void> {
  lsRemove(key)
  const Preferences = await prefsApi()
  if (!Preferences) return
  try {
    await Preferences.remove({ key })
  } catch (e) {
    if (!isPluginMissingError(e)) {
      console.warn('Preferences.remove failed', key, e)
    }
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
