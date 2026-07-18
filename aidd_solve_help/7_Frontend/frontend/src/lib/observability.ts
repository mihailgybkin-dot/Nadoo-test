/**
 * Crash reporting. TODO(owner): заполните VITE_SENTRY_DSN в env при деплое.
 */
import * as Sentry from '@sentry/react'

let sentryReady = false

export function initObservability(): void {
  const dsn = (import.meta.env.VITE_SENTRY_DSN as string | undefined)?.trim()
  if (!dsn) return
  Sentry.init({
    dsn,
    environment: import.meta.env.MODE,
    tracesSampleRate: import.meta.env.PROD ? 0.1 : 1.0,
    beforeSend(event) {
      if (import.meta.env.DEV) return null
      return event
    },
  })
  sentryReady = true
}

export function captureException(error: unknown, context?: Record<string, string>): void {
  if (sentryReady) {
    Sentry.captureException(error, context ? { extra: context } : undefined)
    return
  }
  console.error('[error]', error, context)
}
