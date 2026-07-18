export const NOTIF_PREF_KEYS = {
  chat: 'nadoo_notif_chat',
  deals: 'nadoo_notif_deals',
  system: 'nadoo_notif_system',
} as const

export function readBoolPref(key: string, defaultVal: boolean): boolean {
  try {
    const v = localStorage.getItem(key)
    if (v === null) return defaultVal
    return v === '1' || v === 'true'
  } catch {
    return defaultVal
  }
}

export function writeBoolPref(key: string, val: boolean): void {
  try {
    localStorage.setItem(key, val ? '1' : '0')
  } catch {
    /* ignore */
  }
}
