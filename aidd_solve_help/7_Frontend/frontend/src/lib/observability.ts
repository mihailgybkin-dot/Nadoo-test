/**
 * Crash reporting: Sentry (optional) + журнал ошибок в админке Nadoo.
 */
import * as Sentry from '@sentry/react'
import { reportUnknownError } from './clientErrorReporter'
import { isEmptyPromiseRejection, rejectionMessage } from './promiseRejection'
import { isExternalMapGlError } from './mapGlErrors'

let sentryReady = false
let globalHandlersInstalled = false

export function initObservability(): void {
  const dsn = (import.meta.env.VITE_SENTRY_DSN as string | undefined)?.trim()
  if (dsn) {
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
  installGlobalErrorHandlers()
}

function installGlobalErrorHandlers(): void {
  if (typeof window === 'undefined' || globalHandlersInstalled) return
  globalHandlersInstalled = true

  window.addEventListener('error', (ev) => {
    const err = ev.error instanceof Error ? ev.error : null
    const msg = err?.message || String(ev.message || '')
    if (/plugin is not implemented/i.test(msg) || /not implemented on (android|ios)/i.test(msg)) {
      return
    }
    if (isExternalMapGlError(msg, String(ev.filename || ''), err?.stack || '')) {
      return
    }
    reportUnknownError('window.onerror', err ?? msg, {
      filename: ev.filename || '',
      lineno: String(ev.lineno ?? ''),
      colno: String(ev.colno ?? ''),
    })
  })

  window.addEventListener('unhandledrejection', (ev) => {
    const r = (ev as PromiseRejectionEvent).reason
    // iOS Safari / MapGL: Promise.reject() без текста — не журнал и не оверлей.
    if (isEmptyPromiseRejection(r)) {
      ev.preventDefault()
      return
    }
    const message = r instanceof Error ? r.message : rejectionMessage(r)
    const stack = r instanceof Error ? r.stack ?? '' : ''
    if (/plugin is not implemented/i.test(message) || /not implemented on (android|ios)/i.test(message)) {
      return
    }
    if (isExternalMapGlError(message, '', stack)) return

    reportUnknownError('unhandledrejection', r instanceof Error ? r : message)
  })
}

export function captureException(error: unknown, context?: Record<string, string>): void {
  reportUnknownError('react', error, context)
  if (sentryReady) {
    Sentry.captureException(error, context ? { extra: context } : undefined)
    return
  }
  console.error('[error]', error, context)
}
