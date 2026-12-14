import { createContext, useContext, useState, useCallback, useEffect, useRef, type ReactNode } from 'react'
import {
  isCapacitorNative,
  loadAuthFromStorage,
  persistAuthToStorage,
  clearAuthStorage,
  getTokenSync,
  getRefreshSync,
} from './lib/authStorage'
import {
  ensureValidAccessToken,
  msUntilAccessRefresh,
  onAccessTokenRefreshed,
  refreshAccessToken,
} from './lib/authSession'
import { isAccessTokenStale } from './lib/jwt'
import { isStaffHost } from './lib/staffHost'
import {
  clearStaffTokens,
  getStaffAccessSync,
  getStaffRefreshSync,
  refreshStaffAccessToken,
} from './lib/staffAuthStorage'
import i18n from './i18n'

type AuthContextType = {
  token: string | null
  phone: string | null
  setAuth: (token: string, phone?: string, refreshToken?: string) => void
  logout: () => void
  /** false до завершения восстановления сессии из storage / refresh. */
  sessionReady: boolean
}

const AuthContext = createContext<AuthContextType | null>(null)

export function AuthProvider({ children }: { children: ReactNode }) {
  const [token, setToken] = useState<string | null>(() => getTokenSync())
  const [phone, setPhone] = useState<string | null>(null)
  const [sessionReady, setSessionReady] = useState(false)
  const refreshTimerRef = useRef<number | null>(null)

  const scheduleRefresh = useCallback((access: string | null) => {
    if (refreshTimerRef.current != null) {
      window.clearTimeout(refreshTimerRef.current)
      refreshTimerRef.current = null
    }
    if (!access || !getRefreshSync()) return
    refreshTimerRef.current = window.setTimeout(() => {
      void refreshAccessToken(resolveApiBaseUrl()).then((next) => {
        if (next) {
          setToken(next)
          scheduleRefresh(next)
        }
      })
    }, msUntilAccessRefresh(access))
  }, [])

  useEffect(() => {
    let cancelled = false
    void (async () => {
      const { token: stored, phone: storedPhone, refresh } = await loadAuthFromStorage()
      if (cancelled) return
      if (storedPhone) setPhone(storedPhone)

      const baseUrl = resolveApiBaseUrl()
      let access = stored ?? getTokenSync()
      if (refresh && isAccessTokenStale(access)) {
        const renewed = await ensureValidAccessToken(access, baseUrl)
        if (renewed && !cancelled) access = renewed
      }
      if (!cancelled) {
        setToken(access)
        setSessionReady(true)
        scheduleRefresh(access)
      }
    })()
    return () => {
      cancelled = true
    }
  }, [scheduleRefresh])

  useEffect(() => {
    return onAccessTokenRefreshed((access) => {
      setToken(access)
      scheduleRefresh(access)
    })
  }, [scheduleRefresh])

  useEffect(() => {
    const onVisible = () => {
      if (document.visibilityState !== 'visible') return
      const access = getTokenSync()
      if (!access || !getRefreshSync()) return
      if (!isAccessTokenStale(access)) return
      void ensureValidAccessToken(access, resolveApiBaseUrl()).then((next) => {
        if (next) setToken(next)
      })
    }
    document.addEventListener('visibilitychange', onVisible)
    return () => document.removeEventListener('visibilitychange', onVisible)
  }, [])

  useEffect(() => {
    return () => {
      if (refreshTimerRef.current != null) window.clearTimeout(refreshTimerRef.current)
    }
  }, [])

  const setAuth = useCallback((newToken: string, newPhone?: string, refreshToken?: string) => {
    setToken(newToken)
    void persistAuthToStorage(newToken, newPhone, refreshToken)
    if (newPhone != null) {
      setPhone(newPhone)
    }
    scheduleRefresh(newToken)
  }, [scheduleRefresh])

  const logout = useCallback(() => {
    const refresh = getRefreshSync()
    if (refresh) {
      void fetch(`${resolveApiBaseUrl().replace(/\/$/, '')}/v1/auth/logout`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ refresh_token: refresh }),
      }).catch(() => {})
    }
    setToken(null)
    setPhone(null)
    void clearAuthStorage()
  }, [])

  return (
    <AuthContext.Provider value={{ token, phone, setAuth, logout, sessionReady }}>
      {children}
    </AuthContext.Provider>
  )
}

export function useAuth() {
  const ctx = useContext(AuthContext)
  if (!ctx) throw new Error('useAuth must be used within AuthProvider')
  return ctx
}

type ApiClient = {
  request<T>(path: string, options?: RequestInit): Promise<T>
  get<T>(path: string): Promise<T>
  post<T>(path: string, body?: unknown): Promise<T>
  delete<T>(path: string): Promise<T>
  /** multipart/form-data (без Content-Type — boundary задаёт браузер) */
  postForm<T>(path: string, formData: FormData): Promise<T>
  put<T>(path: string, body?: unknown): Promise<T>
  patch<T>(path: string, body?: unknown): Promise<T>
}

/**
 * База URL бэкенда.
 * - dev: пусто → относительные /v1/... (прокси Vite на :5173).
 * - production в браузере: пусто → тот же origin (nginx в Docker проксирует /v1 на backend).
 * - Capacitor (натив): при сборке `build-android.ps1` / `scripts/ensure-capacitor-api-url.ps1` подставляют
 *   VITE_API_BASE_URL=http://LAN_IP:8080, если не задано в infra/.env. Иначе в рантайме http://10.0.2.2:8080 (эмулятор).
 */
/** Ошибка API с телом JSON (`error`, `message`). */
export type ApiRequestError = Error & { code?: string; status?: number }

const GATEWAY_RETRY_STATUSES = new Set([502, 503, 504])
const GATEWAY_RETRY_MS = import.meta.env.DEV ? 4000 : 1200
const NETWORK_RETRY_MS = import.meta.env.DEV ? 2500 : 800
/** В dev ждём долгий рестарт Docker; в проде не крутим спиннер до двух минут. */
const GATEWAY_MAX_ATTEMPTS = import.meta.env.DEV ? 25 : 3
const MUTATION_GATEWAY_MAX_ATTEMPTS = 3
const NETWORK_MAX_ATTEMPTS = 3

function networkUnavailableMessage(): string {
  return i18n.t('auth.networkUnavailable')
}

function isBusinessForbidden403(text: string): boolean {
  try {
    const j = JSON.parse(text) as { error?: string }
    const code = (j.error ?? '').toLowerCase()
    return (
      code === 'forbidden' ||
      code === 'cancel_forbidden' ||
      code.startsWith('forbidden_') ||
      code === 'user_not_found' ||
      code === 'account_deleted' ||
      code === 'session_revoked'
    )
  } catch {
    return false
  }
}

function shouldTryRefreshOn403(text: string): boolean {
  if (!text.trim()) return true
  try {
    const j = JSON.parse(text) as { error?: string }
    const code = (j.error ?? '').toLowerCase()
    return code === 'unauthorized'
  } catch {
    return !isBusinessForbidden403(text)
  }
}

function gatewayUnavailableMessage(status: number): string {
  return status === 502
    ? i18n.t('auth.gateway502')
    : i18n.t('auth.gatewayUnavailable', { status })
}

function throwParsedHttpError(text: string, status: number): never {
  let msg = text || `HTTP ${status}`
  let code: string | undefined
  if (GATEWAY_RETRY_STATUSES.has(status) && (text.includes('Bad Gateway') || text.includes('<html'))) {
    msg = gatewayUnavailableMessage(status)
    code = 'gateway_unavailable'
  } else {
    try {
      const j = JSON.parse(text) as { message?: string; error?: string }
      if (j && typeof j.message === 'string') msg = j.message
      if (j && typeof j.error === 'string') code = j.error
    } catch {
      if (GATEWAY_RETRY_STATUSES.has(status)) {
        msg = gatewayUnavailableMessage(status)
        code = 'gateway_unavailable'
      }
    }
  }
  const e = new Error(msg) as ApiRequestError
  e.code = code
  e.status = status
  throw e
}

/** Ответ шлюза (HTML 502/503), который приложение само не записало в журнал. */
function reportGatewayFailure(path: string, status: number, text: string): void {
  if (status < 500) return
  const body = (text || '').trim()
  if (body.startsWith('{') && body.includes('"message"')) return
  const message = `Сервер недоступен (HTTP ${status}) ${path}`
  void import('./lib/clientErrorReporter')
    .then((m) => m.reportClientError({ source: 'api', message, meta: { status, path } }))
    .catch(() => {
      /* журнал не должен ломать экран */
    })
}

async function fetchWithGatewayRetry(input: RequestInfo | URL, init?: RequestInit): Promise<Response> {
  const method = init?.method?.toUpperCase() ?? 'GET'
  const maxAttempts =
    method === 'GET' || method === 'HEAD' ? GATEWAY_MAX_ATTEMPTS : MUTATION_GATEWAY_MAX_ATTEMPTS
  const networkAttempts = NETWORK_MAX_ATTEMPTS
  let last: Response | null = null
  for (let attempt = 0; attempt < maxAttempts; attempt++) {
    try {
      const res = await fetch(input, init)
      if (!GATEWAY_RETRY_STATUSES.has(res.status)) return res
      const peek = await res.clone().text()
      if (peek.trim().startsWith('{') && peek.includes('"error"')) return res
      last = res
    } catch {
      if (attempt < networkAttempts - 1) {
        await new Promise((r) => setTimeout(r, NETWORK_RETRY_MS))
        continue
      }
      throw new Error(networkUnavailableMessage())
    }
    if (attempt < maxAttempts - 1) {
      await new Promise((r) => setTimeout(r, GATEWAY_RETRY_MS))
    }
  }
  return last!
}

export function resolveApiBaseUrl(): string {
  const fromEnv = (import.meta.env.VITE_API_BASE_URL ?? '').trim()

  // Docker / nginx: UI на :5173 или :3000 — API только через тот же origin (/v1 → backend).
  // Иначе при сборке с VITE_API_BASE_URL=:8080 браузер ловит CORS / «Failed to fetch».
  if (typeof window !== 'undefined' && import.meta.env.PROD && !isCapacitorNative()) {
    const { port, protocol } = window.location
    if (protocol === 'http:' || protocol === 'https:') {
      if (!port || port === '80' || port === '443' || port === '5173' || port === '3000') {
        return ''
      }
    }
  }

  if (fromEnv) return fromEnv.replace(/\/$/, '')
  if (!import.meta.env.PROD || typeof window === 'undefined') return ''

  if (isCapacitorNative()) {
    // Production native: задайте VITE_API_BASE_URL=https://api.<домен> при сборке.
    // Dev/debug: scripts/ensure-capacitor-api-url.ps1 подставляет http://<LAN>:8080.
    if (import.meta.env.DEV) {
      try {
        const plat = (window as unknown as { Capacitor?: { getPlatform?: () => string } }).Capacitor?.getPlatform?.()
        if (plat === 'android') return 'http://10.0.2.2:8080'
      } catch {
        /* ignore */
      }
    }
    return ''
  }

  const { protocol } = window.location
  if (protocol !== 'http:' && protocol !== 'https:') return ''
  return ''
}

/** На staff-хосте api ходит со staff-токеном; пользовательская сессия там не используется. */
function currentAccessToken(): string | null {
  return isStaffHost() ? getStaffAccessSync() : getTokenSync()
}

function currentRefreshToken(): string | null {
  return isStaffHost() ? getStaffRefreshSync() : getRefreshSync()
}

async function tryRefreshAccessToken(baseUrl: string): Promise<string | null> {
  return isStaffHost() ? refreshStaffAccessToken(baseUrl) : refreshAccessToken(baseUrl)
}

function handleFinalUnauthorized(): void {
  const hadToken = !!currentAccessToken() || !!currentRefreshToken()
  if (isStaffHost()) {
    clearStaffTokens()
    if (hadToken && window.location.pathname !== '/login') window.location.href = '/login'
    return
  }
  void clearAuthStorage()
  if (hadToken) window.location.href = '/app/auth/register-request'
}

function shouldForceLogoutOnError(status: number, text: string): boolean {
  if (status !== 403 || isStaffHost()) return false
  try {
    const j = JSON.parse(text) as { error?: string; message?: string }
    const code = (j.error ?? '').toLowerCase()
    // user_not_found больше не выкидывает — часто это бизнес-ошибка API, не «аккаунт удалён»
    return code === 'account_deleted' || code === 'session_revoked'
  } catch {
    return false
  }
}

async function forceLogoutIfNeeded(status: number, text: string): Promise<void> {
  if (!shouldForceLogoutOnError(status, text)) return
  const hadToken = !!getTokenSync() || !!getRefreshSync()
  await clearAuthStorage()
  if (hadToken) window.location.href = '/app/auth/register-request'
}

async function tryRefreshAndRetry<T>(
  status: number,
  text: string,
  retried: boolean,
  baseUrl: string,
  retry: () => Promise<T>,
): Promise<T | null> {
  if (retried || !currentRefreshToken()) return null
  const authStatus = status === 401 || (status === 403 && shouldTryRefreshOn403(text))
  if (!authStatus) return null
  const newToken = await tryRefreshAccessToken(baseUrl)
  if (!newToken) return null
  return retry()
}

export function apiClient(baseUrl: string = resolveApiBaseUrl()): ApiClient {
  const getToken = () => currentAccessToken()
  function assertNativeIosHasApiBase() {
    if (!baseUrl?.trim() && isCapacitorNative()) {
      const plat = (window as unknown as { Capacitor?: { getPlatform?: () => string } }).Capacitor?.getPlatform?.()
      if (plat === 'ios') {
        throw new Error(
          'Сборка для iOS без VITE_API_BASE_URL. На Mac перед vite build задайте http://<LAN_ПК>:8080 (см. scripts/ensure-capacitor-api-url.sh).',
        )
      }
    }
  }
  /** Если base уже заканчивается на /v1, пути вида /v1/... не дублируем (/v1/v1/...). */
  const url = (path: string) => {
    const base = baseUrl.replace(/\/$/, '')
    let p = path.startsWith('/') ? path : `/${path}`
    if (base.endsWith('/v1') && p.startsWith('/v1/')) {
      p = p.slice(3)
    }
    return `${base}${p}`
  }

  async function request<T>(path: string, options: RequestInit = {}, retried = false): Promise<T> {
    assertNativeIosHasApiBase()
    const token = getToken()
    const headers: HeadersInit = {
      'Content-Type': 'application/json',
      ...(options.headers as Record<string, string>),
    }
    if (token) (headers as Record<string, string>)['Authorization'] = `Bearer ${token}`

    const res = await fetchWithGatewayRetry(url(path), { ...options, headers })
    if (res.status === 401 || res.status === 403) {
      const text = await res.clone().text()
      await forceLogoutIfNeeded(res.status, text)
      const retriedRes = await tryRefreshAndRetry(res.status, text, retried, baseUrl, () =>
        request<T>(path, options, true),
      )
      if (retriedRes !== null) return retriedRes
    }
    if (res.status === 401) {
      handleFinalUnauthorized()
      throw new Error('Unauthorized')
    }
    if (!res.ok) {
      const text = await res.text()
      reportGatewayFailure(path, res.status, text)
      await forceLogoutIfNeeded(res.status, text)
      throwParsedHttpError(text, res.status)
    }
    const contentType = res.headers.get('content-type')
    if (contentType?.includes('application/json')) return res.json() as Promise<T>
    return undefined as T
  }

  async function postForm<T>(path: string, formData: FormData, retried = false): Promise<T> {
    assertNativeIosHasApiBase()
    const token = getToken()
    const headers: HeadersInit = {}
    if (token) (headers as Record<string, string>)['Authorization'] = `Bearer ${token}`
    const res = await fetchWithGatewayRetry(url(path), { method: 'POST', body: formData, headers })
    if (res.status === 401 || res.status === 403) {
      const text = await res.clone().text()
      await forceLogoutIfNeeded(res.status, text)
      const retriedRes = await tryRefreshAndRetry(res.status, text, retried, baseUrl, () =>
        postForm<T>(path, formData, true),
      )
      if (retriedRes !== null) return retriedRes
    }
    if (res.status === 401) {
      handleFinalUnauthorized()
      throw new Error('Unauthorized')
    }
    if (!res.ok) {
      const text = await res.text()
      reportGatewayFailure(path, res.status, text)
      await forceLogoutIfNeeded(res.status, text)
      throwParsedHttpError(text, res.status)
    }
    const contentType = res.headers.get('content-type')
    if (contentType?.includes('application/json')) return res.json() as Promise<T>
    return undefined as T
  }

  return {
    request,
    get: <T,>(path: string) => request<T>(path, { method: 'GET' }),
    post: <T,>(path: string, body?: unknown) =>
      request<T>(path, {
        method: 'POST',
        body: body !== undefined ? JSON.stringify(body) : '{}',
      }),
    postForm,
    put: <T,>(path: string, body?: unknown) =>
      request<T>(path, { method: 'PUT', body: body != null ? JSON.stringify(body) : undefined }),
    patch: <T,>(path: string, body?: unknown) =>
      request<T>(path, { method: 'PATCH', body: body != null ? JSON.stringify(body) : undefined }),
    delete: <T,>(path: string) => request<T>(path, { method: 'DELETE' }),
  }
}

export const api = apiClient()
