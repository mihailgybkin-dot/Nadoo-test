/**
 * Каркас аналитики. TODO(owner): подключить AppMetrica / Firebase Analytics —
 * заполнить VITE_ANALYTICS_PROVIDER и VITE_ANALYTICS_KEY при сборке.
 */
type AnalyticsProps = Record<string, string | number | boolean | undefined>

let enabled = false

export function initAnalytics(): void {
  const key = (import.meta.env.VITE_ANALYTICS_KEY as string | undefined)?.trim()
  const provider = (import.meta.env.VITE_ANALYTICS_PROVIDER as string | undefined)?.trim()
  enabled = Boolean(key && provider)
  if (enabled && import.meta.env.DEV) {
    console.debug('[analytics] stub ready', provider)
  }
}

export function trackEvent(name: string, props?: AnalyticsProps): void {
  if (!enabled) return
  if (import.meta.env.DEV) {
    console.debug('[analytics]', name, props ?? {})
  }
  // TODO(owner): отправка в выбранный провайдер
}

export function trackScreen(screen: string): void {
  trackEvent('screen_view', { screen })
}
