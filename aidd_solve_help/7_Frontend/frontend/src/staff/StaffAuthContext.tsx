import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from 'react'
import { api, resolveApiBaseUrl } from '../auth'
import { fetchStaffMe } from '../lib/adminApi'
import { msUntilAccessRefresh } from '../lib/authSession'
import { isAccessTokenStale } from '../lib/jwt'
import {
  clearStaffTokens,
  getStaffAccessSync,
  getStaffRefreshSync,
  onStaffTokensChanged,
  persistStaffTokens,
  refreshStaffAccessToken,
} from '../lib/staffAuthStorage'
import type { StaffMe } from '../lib/staffRoles'

type LoginResponse = {
  staff_id: string
  access_token: string
  refresh_token: string
  expires_in?: number
  password_change_required?: boolean
  password_change_reason?: string | null
  staff?: StaffMe
}

type StaffAuthContextValue = {
  me: StaffMe | null
  /** false, пока восстанавливаем сессию из localStorage. */
  ready: boolean
  login: (email: string, password: string) => Promise<StaffMe>
  logout: () => Promise<void>
  reloadMe: () => Promise<StaffMe | null>
  setPassword: (password: string) => Promise<StaffMe>
  changePassword: (current: string, next: string) => Promise<void>
  hasSection: (section: string) => boolean
  hasPermission: (permission: string) => boolean
}

const StaffAuthContext = createContext<StaffAuthContextValue | null>(null)

function base(): string {
  return resolveApiBaseUrl().replace(/\/$/, '')
}

/** Ошибка из тела ответа staff-эндпоинтов: {error, message}. */
async function readError(res: Response): Promise<Error & { code?: string; status?: number }> {
  let message = `Ошибка ${res.status}`
  let code: string | undefined
  try {
    const j = (await res.json()) as { message?: string; error?: string }
    if (j?.message) message = j.message
    code = j?.error
  } catch {
    /* ignore */
  }
  const e = new Error(message) as Error & { code?: string; status?: number }
  e.code = code
  e.status = res.status
  return e
}

export function StaffAuthProvider({ children }: { children: ReactNode }) {
  const [me, setMe] = useState<StaffMe | null>(null)
  const [ready, setReady] = useState(false)
  const timerRef = useRef<number | null>(null)

  const scheduleRefresh = useCallback((access: string | null) => {
    if (timerRef.current != null) {
      window.clearTimeout(timerRef.current)
      timerRef.current = null
    }
    if (!access || !getStaffRefreshSync()) return
    timerRef.current = window.setTimeout(() => {
      void refreshStaffAccessToken(base())
    }, msUntilAccessRefresh(access))
  }, [])

  const reloadMe = useCallback(async (): Promise<StaffMe | null> => {
    if (!getStaffAccessSync()) {
      setMe(null)
      return null
    }
    try {
      const next = await fetchStaffMe()
      setMe(next)
      return next
    } catch {
      setMe(null)
      return null
    }
  }, [])

  useEffect(() => {
    let cancelled = false
    void (async () => {
      let access = getStaffAccessSync()
      if (getStaffRefreshSync() && isAccessTokenStale(access)) {
        access = await refreshStaffAccessToken(base())
      }
      if (cancelled) return
      if (access) {
        await reloadMe()
        scheduleRefresh(access)
      }
      if (!cancelled) setReady(true)
    })()
    return () => {
      cancelled = true
    }
  }, [reloadMe, scheduleRefresh])

  useEffect(() => {
    return onStaffTokensChanged((access) => {
      if (!access) setMe(null)
      scheduleRefresh(access)
    })
  }, [scheduleRefresh])

  useEffect(() => {
    return () => {
      if (timerRef.current != null) window.clearTimeout(timerRef.current)
    }
  }, [])

  const login = useCallback(async (email: string, password: string): Promise<StaffMe> => {
    // Прямой fetch: 401 «неверный пароль» не должен уходить в refresh/redirect api-клиента.
    const res = await fetch(`${base()}/v1/staff/auth/login`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ email: email.trim(), password }),
    })
    if (!res.ok) throw await readError(res)
    const data = (await res.json()) as LoginResponse
    persistStaffTokens(data.access_token, data.refresh_token)
    const profile = (await reloadMe()) ?? data.staff ?? null
    if (!profile) throw new Error('Не удалось загрузить профиль сотрудника')
    setMe(profile)
    return profile
  }, [reloadMe])

  const logout = useCallback(async () => {
    const access = getStaffAccessSync()
    const refresh = getStaffRefreshSync()
    try {
      await fetch(`${base()}/v1/staff/auth/logout`, {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          ...(access ? { Authorization: `Bearer ${access}` } : {}),
        },
        body: JSON.stringify(refresh ? { refresh_token: refresh } : {}),
      })
    } catch {
      /* выходим локально в любом случае */
    }
    clearStaffTokens()
    setMe(null)
  }, [])

  const setPassword = useCallback(async (password: string): Promise<StaffMe> => {
    const r = await api.post<{ ok: boolean; staff?: StaffMe }>('/v1/staff/auth/set-password', { password })
    const next = r.staff ?? (await reloadMe())
    if (!next) throw new Error('Не удалось обновить профиль')
    setMe(next)
    return next
  }, [reloadMe])

  const changePassword = useCallback(async (current: string, next: string) => {
    await api.post('/v1/staff/auth/change-password', { current, new: next })
    await reloadMe()
  }, [reloadMe])

  const value = useMemo<StaffAuthContextValue>(() => ({
    me,
    ready,
    login,
    logout,
    reloadMe,
    setPassword,
    changePassword,
    hasSection: (s) => !!me?.sections?.includes(s),
    hasPermission: (p) => !!me?.permissions?.includes(p),
  }), [me, ready, login, logout, reloadMe, setPassword, changePassword])

  return <StaffAuthContext.Provider value={value}>{children}</StaffAuthContext.Provider>
}

export function useStaffAuth(): StaffAuthContextValue {
  const ctx = useContext(StaffAuthContext)
  if (!ctx) throw new Error('useStaffAuth must be used within StaffAuthProvider')
  return ctx
}

/** Для общих admin-страниц: вне staff-хоста провайдера нет. */
export function useStaffAuthOptional(): StaffAuthContextValue | null {
  return useContext(StaffAuthContext)
}
