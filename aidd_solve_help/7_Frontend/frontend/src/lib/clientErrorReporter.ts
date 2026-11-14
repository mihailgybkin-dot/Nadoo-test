import { getTokenSync } from './authStorage'
import { resolveApiBaseUrl } from '../auth'

export type ClientErrorPayload = {
  source: string
  message: string
  stack?: string
  pageUrl?: string
  meta?: Record<string, unknown>
}

const recentKeys = new Map<string, number>()
const DEDUPE_MS = 15_000

function shouldSkip(key: string): boolean {
  const now = Date.now()
  const prev = recentKeys.get(key)
  if (prev != null && now - prev < DEDUPE_MS) return true
  recentKeys.set(key, now)
  if (recentKeys.size > 40) {
    for (const [k, t] of recentKeys) {
      if (now - t > DEDUPE_MS) recentKeys.delete(k)
    }
  }
  return false
}

/** Fire-and-forget отправка ошибки в журнал админки. */
export function reportClientError(payload: ClientErrorPayload): void {
  try {
    const message = (payload.message || 'Unknown error').slice(0, 500)
    const source = (payload.source || 'unknown').slice(0, 40)
    const key = `${source}|${message}|${payload.pageUrl ?? location.href}`
    if (shouldSkip(key)) return

    const body = {
      source,
      message,
      stack: payload.stack?.slice(0, 8000),
      page_url: (payload.pageUrl || (typeof location !== 'undefined' ? location.href : '')).slice(0, 1000),
      user_agent: typeof navigator !== 'undefined' ? navigator.userAgent.slice(0, 500) : undefined,
      client_meta: JSON.stringify({
        ...(payload.meta ?? {}),
        lang: typeof navigator !== 'undefined' ? navigator.language : undefined,
        viewport:
          typeof window !== 'undefined'
            ? { w: window.innerWidth, h: window.innerHeight }
            : undefined,
        ts: new Date().toISOString(),
      }).slice(0, 4000),
    }

    const headers: Record<string, string> = { 'Content-Type': 'application/json' }
    const token = getTokenSync()
    if (token) headers.Authorization = `Bearer ${token}`

    const url = `${resolveApiBaseUrl().replace(/\/$/, '')}/v1/client-errors`
    void fetch(url, {
      method: 'POST',
      headers,
      body: JSON.stringify(body),
      keepalive: true,
    }).catch(() => {
      /* never break UX */
    })
  } catch {
    /* ignore */
  }
}

export function reportUnknownError(source: string, error: unknown, meta?: Record<string, unknown>): void {
  const message = error instanceof Error
    ? error.message || String(error)
    : (error == null ? '' : String(error)).trim()
  if (!message || message === 'undefined' || message === 'null') {
    return
  }
  // После деплоя старый чанк 404 — не шумим в журнал (страница сама перезагрузится).
  if (/Failed to fetch dynamically imported module|Importing a module script failed|Loading chunk/i.test(message)) {
    return
  }
  if (error instanceof Error) {
    reportClientError({
      source,
      message,
      stack: error.stack,
      meta,
    })
    return
  }
  reportClientError({
    source,
    message,
    meta,
  })
}
