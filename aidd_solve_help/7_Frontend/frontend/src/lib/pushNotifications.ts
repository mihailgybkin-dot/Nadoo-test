import { api } from '../auth'
import { isCapacitorNative } from './authStorage'
import { readBoolPref, NOTIF_PREF_KEYS } from './notificationPrefs'

/**
 * Push-уведомления (Capacitor). TODO(owner): настройте провайдеры пушей для Android и iOS,
 * добавьте конфиги (json/plist) и ключи в CI.
 */
export async function registerPushIfEnabled(): Promise<void> {
  if (!isCapacitorNative()) return
  const systemOn = readBoolPref(NOTIF_PREF_KEYS.system, true)
  const dealsOn = readBoolPref(NOTIF_PREF_KEYS.deals, true)
  if (!systemOn && !dealsOn) return

  try {
    const { registerPlugin } = await import('@capacitor/core')
    const RuStorePush = registerPlugin<{
      getToken: () => Promise<{ token?: string }>
    }>('RuStorePush')
    // Не вызываем requestPermissions и Firebase: исключение плагина Capacitor
    // уходит на главный поток и закрывает приложение сразу после входа.
    const rustore = await RuStorePush.getToken().catch(() => null)
    if (rustore?.token) {
      await api.post('/v1/users/me/push-token', { token: rustore.token, platform: 'rustore' }).catch(() => {})
    }
  } catch {
    /* плагин недоступен в web-сборке */
  }
}

export async function unregisterPushToken(): Promise<void> {
  if (!isCapacitorNative()) return
  try {
    await api.delete('/v1/users/me/push-token')
  } catch {
    /* ignore */
  }
}
