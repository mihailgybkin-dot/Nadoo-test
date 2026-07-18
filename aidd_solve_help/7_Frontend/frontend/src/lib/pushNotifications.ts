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
    const { PushNotifications } = await import('@capacitor/push-notifications')
    const perm = await PushNotifications.checkPermissions()
    if (perm.receive !== 'granted') {
      const req = await PushNotifications.requestPermissions()
      if (req.receive !== 'granted') return
    }
    await PushNotifications.register()
    PushNotifications.addListener('registration', (ev) => {
      const token = ev.value
      if (!token) return
      const plat =
        (window as unknown as { Capacitor?: { getPlatform?: () => string } }).Capacitor?.getPlatform?.() ??
        'unknown'
      void api.post('/v1/users/me/push-token', { token, platform: plat }).catch(() => {})
    })
    PushNotifications.addListener('registrationError', () => {
      /* TODO(owner): лог в Sentry при настроенном DSN */
    })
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
