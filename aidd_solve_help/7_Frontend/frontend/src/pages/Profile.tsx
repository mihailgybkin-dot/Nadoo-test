import { useEffect, useMemo, useRef, useState, type ReactNode } from 'react'
import { useLocation, useNavigate, useSearchParams } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { api, useAuth } from '../auth'
import { isAdminRole } from '../lib/adminApi'
import { coinName, heroName } from '../lib/childProfile'
import { isVerificationVerified, resolveAvatarImgSrc } from '../lib/userProfile'
import { Icon } from '../ui/Icon'
import { Spinner } from '../ui/Spinner'
import { Modal } from '../ui/Modal'
import { GradientButton } from '../ui/GradientButton'
import { useThemeMode } from '../theme/useThemeMode'
import { useAppLanguage } from '../i18n/useAppLanguage'
import { APP_LANGUAGES } from '../i18n/languages'
import { useMantineColorScheme } from '@mantine/core'
import { NOTIF_PREF_KEYS, readBoolPref, writeBoolPref } from '../lib/notificationPrefs'
import { registerPushIfEnabled, unregisterPushToken } from '../lib/pushNotifications'

type DisciplineScale = {
  month_ym?: string
  month_count?: number
  month_limit?: number
  blocked_until?: string
  blocked?: boolean
}

function DisciplineMeter({
  label,
  scale,
  okText,
  blockedText,
}: {
  label: string
  scale?: DisciplineScale
  okText: string
  blockedText: (date: string) => string
}) {
  const limit = Math.max(1, scale?.month_limit ?? 3)
  const count = Math.min(limit, Math.max(0, scale?.month_count ?? 0))
  const pct = Math.round((count / limit) * 100)
  const blocked = Boolean(scale?.blocked)
  const until = scale?.blocked_until
    ? new Date(scale.blocked_until).toLocaleString()
    : '—'
  const hot = count > 0 || blocked
  return (
    <div className="p-md space-y-2">
      <div className="flex items-center justify-between gap-2">
        <span className="text-sm font-semibold text-on-surface">{label}</span>
        <span className={`text-xs font-bold tabular-nums ${hot ? 'text-red-400' : 'text-on-surface-variant'}`}>
          {count}/{limit}
        </span>
      </div>
      <div
        className="h-2.5 rounded-full bg-red-950/40 overflow-hidden border border-red-500/20"
        role="progressbar"
        aria-valuenow={count}
        aria-valuemin={0}
        aria-valuemax={limit}
      >
        <div
          className={`h-full rounded-full transition-all duration-300 ${
            count >= limit || blocked
              ? 'bg-gradient-to-r from-red-600 to-red-400'
              : count > 0
                ? 'bg-gradient-to-r from-red-700/90 to-red-500'
                : 'bg-transparent'
          }`}
          style={{ width: `${pct}%` }}
        />
      </div>
      <p className={`text-xs ${blocked ? 'text-red-300 font-semibold' : 'text-on-surface-variant'}`}>
        {blocked ? blockedText(until) : okText}
      </p>
    </div>
  )
}

type User = {
  id: string
  phone: string
  first_name: string
  last_name: string
  display_name?: string
  /** Сервер: `/v1/uploads/…` после загрузки */
  avatar_url?: string
  email: string
  verification_status: string
  verification_level?: number
  listings_remaining_this_month?: number
  registered_at: string
  role: string
  date_of_birth?: string | null
  gender?: string | null
  child_mascot?: string | null
  preferred_coin?: string | null
  nadlik_balance?: number
  child_profile_features?: boolean
  child_account_mode?: boolean
  balance_rub?: string | number
  frozen_balance_rub?: string | number
  earned_all_time_rub?: string | number
  discipline?: {
    task?: DisciplineScale
    rental?: DisciplineScale
  }
}

type ReviewsApiResponse = {
  received: Array<unknown>
}

function formatRub(v: string | number | undefined | null): string {
  const raw = v == null ? '0' : typeof v === 'string' ? v.replace(',', '.') : String(v)
  const n = parseFloat(raw)
  if (!Number.isFinite(n)) return '0'
  return n.toLocaleString('ru-RU', { minimumFractionDigits: 0, maximumFractionDigits: 2 })
}

function formatPhoneDisplay(phone: string | undefined | null): string {
  if (!phone?.trim()) return '—'
  const digits = phone.replace(/\D/g, '')
  if (digits.length === 11 && digits.startsWith('7')) {
    const p = digits.slice(1)
    return `+7 ${p.slice(0, 3)} ${p.slice(3, 6)}-${p.slice(6, 8)}-${p.slice(8)}`
  }
  if (digits.length === 10) {
    return `+7 ${digits.slice(0, 3)} ${digits.slice(3, 6)}-${digits.slice(6, 8)}-${digits.slice(8)}`
  }
  return phone.trim()
}

function SettingRow({
  icon,
  iconTone = 'primary',
  label,
  value,
  rightSlot,
  onClick,
  destructive,
  badge,
}: {
  icon: string
  iconTone?: 'primary' | 'secondary' | 'tertiary' | 'danger'
  label: string
  value?: string
  rightSlot?: ReactNode
  onClick?: () => void
  destructive?: boolean
  badge?: ReactNode
}) {
  const iconColor = destructive
    ? 'text-red-400'
    : iconTone === 'secondary'
    ? 'text-secondary'
    : iconTone === 'tertiary'
    ? 'text-tertiary'
    : 'text-primary'

  return (
    <button
      type="button"
      onClick={onClick}
      className="w-full flex items-center justify-between p-md active:bg-white/5 hover:bg-white/[0.03] transition-colors text-left"
    >
      <div className="flex items-center gap-md min-w-0">
        <Icon name={icon} size={20} className={`opacity-80 shrink-0 ${iconColor}`} />
        <span className={`text-sm font-semibold truncate ${destructive ? 'text-red-400' : 'text-on-surface'}`}>
          {label}
        </span>
      </div>
      <div className="flex items-center gap-2 shrink-0">
        {badge}
        {value && (
          <span className="text-xs font-medium text-on-surface-variant">{value}</span>
        )}
        {rightSlot ?? (onClick && !rightSlot && (
          <Icon name="chevron_right" size={18} className="text-on-surface-variant" />
        ))}
      </div>
    </button>
  )
}

/** Одноразовая синхронизация локального data URL аватара на сервер (видимость для других пользователей). */
const PROFILE_AVATAR_SYNCED_KEY = 'nadoo_profile_avatar_synced_v1'

function dataUrlToBlob(dataUrl: string): Blob {
  const comma = dataUrl.indexOf(',')
  if (comma < 0) throw new Error('bad data url')
  const head = dataUrl.slice(0, comma)
  const b64 = dataUrl.slice(comma + 1)
  const mime = head.match(/data:(.*?);/)?.[1] ?? 'image/jpeg'
  const bin = atob(b64)
  const arr = new Uint8Array(bin.length)
  for (let i = 0; i < bin.length; i++) arr[i] = bin.charCodeAt(i)
  return new Blob([arr], { type: mime })
}

export default function Profile() {
  const { t } = useTranslation()
  const { language, setLanguage } = useAppLanguage()
  const { logout, token, setAuth } = useAuth()
  const navigate = useNavigate()
  const location = useLocation()
  const [searchParams, setSearchParams] = useSearchParams()
  const { mode: themeMode, toggle: toggleThemeRaw } = useThemeMode()
  const { setColorScheme } = useMantineColorScheme()
  const toggleTheme = () => {
    const next = themeMode === 'dark' ? 'light' : 'dark'
    setColorScheme(next)
    toggleThemeRaw()
  }

  const [user, setUser] = useState<User | null>(null)
  const [error, setError] = useState('')
  const [avatar, setAvatar] = useState<string | null>(null)
  const [langModal, setLangModal] = useState(false)
  const [deleteModal, setDeleteModal] = useState(false)
  const [deleteConfirm, setDeleteConfirm] = useState('')
  const [deleteBusy, setDeleteBusy] = useState(false)
  const [deleteError, setDeleteError] = useState('')
  const [phoneModal, setPhoneModal] = useState(false)
  const [newPhone, setNewPhone] = useState('')
  const [phoneSaving, setPhoneSaving] = useState(false)
  const [phoneError, setPhoneError] = useState('')
  const [settingsModal, setSettingsModal] = useState(false)
  const [editFirstName, setEditFirstName] = useState('')
  const [editLastName, setEditLastName] = useState('')
  const [settingsBusy, setSettingsBusy] = useState(false)
  const [settingsMsg, setSettingsMsg] = useState('')
  const [settingsError, setSettingsError] = useState('')
  const [pwdModal, setPwdModal] = useState(false)
  const [pwdStep, setPwdStep] = useState<'request' | 'confirm'>('request')
  const [pwdCode, setPwdCode] = useState('')
  const [pwdNew, setPwdNew] = useState('')
  const [pwdConfirm, setPwdConfirm] = useState('')
  const [pwdBusy, setPwdBusy] = useState(false)
  const [pwdError, setPwdError] = useState('')
  const [pwdMsg, setPwdMsg] = useState('')
  const [supportChatBusy, setSupportChatBusy] = useState(false)
  const fileInputRef = useRef<HTMLInputElement>(null)
  const [receivedReviewCount, setReceivedReviewCount] = useState(0)
  const [reviewsLoading, setReviewsLoading] = useState(true)
  const [notifModal, setNotifModal] = useState(false)
  const [notifChat, setNotifChat] = useState(true)
  const [notifDeals, setNotifDeals] = useState(true)
  const [notifSystem, setNotifSystem] = useState(true)
  const [childDob, setChildDob] = useState('')
  const [childSaving, setChildSaving] = useState(false)
  const [childMsg, setChildMsg] = useState('')
  const [subMsg, setSubMsg] = useState('')
  const [subLoading, setSubLoading] = useState(false)
  const [reloadBusy, setReloadBusy] = useState(false)

  const reloadUser = () => {
    setReloadBusy(true)
    return api
      .get<User>('/v1/users/me')
      .then((u) => {
        setUser(u)
        setError('')
        return u
      })
      .catch((e: Error) => {
        const msg =
          e.message === 'HTTP 403' || e.message === 'Unauthorized'
            ? t('profile.loadFail')
            : e.message
        setError(msg)
        return null
      })
      .finally(() => setReloadBusy(false))
  }

  useEffect(() => {
    void reloadUser()
    setNotifChat(readBoolPref(NOTIF_PREF_KEYS.chat, true))
    setNotifDeals(readBoolPref(NOTIF_PREF_KEYS.deals, true))
    setNotifSystem(readBoolPref(NOTIF_PREF_KEYS.system, true))
  }, [])

  useEffect(() => {
    if (!user || user.child_account_mode) {
      setReviewsLoading(false)
      return
    }
    api
      .get<ReviewsApiResponse>('/v1/users/me/reviews')
      .then((data) => {
        setReceivedReviewCount((data.received ?? []).length)
      })
      .catch(() => {})
      .finally(() => setReviewsLoading(false))
  }, [user?.id, user?.child_account_mode])

  useEffect(() => {
    if (!user) return
    const fromServer = user.avatar_url?.trim() ? resolveAvatarImgSrc(user.avatar_url) : null
    if (fromServer) setAvatar(fromServer)
    else {
      const savedAvatar = localStorage.getItem('profile_avatar')
      if (savedAvatar) setAvatar(savedAvatar)
    }
  }, [user?.id, user?.avatar_url])

  useEffect(() => {
    if (searchParams.get('subscription') !== 'done' && searchParams.get('stub_payment') !== 'success') return
    const paymentId = searchParams.get('stub_payment_id') ?? undefined
    void (async () => {
      setSubLoading(true)
      try {
        await api.post('/v1/subscriptions/legal/confirm', paymentId ? { payment_id: paymentId } : {})
        await reloadUser()
        setSubMsg(t('profile.subActivated'))
      } catch (e) {
        setSubMsg(e instanceof Error ? e.message : t('profile.subConfirmFail'))
      } finally {
        setSubLoading(false)
        setSearchParams({}, { replace: true })
      }
    })()
  }, [searchParams, setSearchParams])

  useEffect(() => {
    if (!user) return
    setChildDob(user.date_of_birth ? user.date_of_birth.slice(0, 10) : '')
  }, [user?.id, user?.date_of_birth])

  useEffect(() => {
    if (!token || !user?.id) return
    if (localStorage.getItem(PROFILE_AVATAR_SYNCED_KEY)) return
    const saved = localStorage.getItem('profile_avatar')
    if (!saved?.startsWith('data:image')) return
    if (user.avatar_url?.trim()) {
      localStorage.setItem(PROFILE_AVATAR_SYNCED_KEY, '1')
      return
    }
    let cancelled = false
    void (async () => {
      try {
        const blob = dataUrlToBlob(saved)
        const fd = new FormData()
        fd.append('file', blob, 'avatar.jpg')
        const res = await api.postForm<{ url: string }>('/v1/upload', fd)
        if (cancelled || !res?.url) return
        await api.patch('/v1/users/me', { avatar_url: res.url })
        const u = await api.get<User>('/v1/users/me')
        if (cancelled) return
        setUser(u)
        const disp = u.avatar_url?.trim() ? resolveAvatarImgSrc(u.avatar_url) : null
        if (disp) setAvatar(disp)
        localStorage.setItem(PROFILE_AVATAR_SYNCED_KEY, '1')
      } catch {
        /* остаётся локальный preview */
      }
    })()
    return () => {
      cancelled = true
    }
  }, [token, user?.id, user?.avatar_url])

  const childAccountAge = useMemo(() => {
    if (!user?.date_of_birth) return null
    const birth = new Date(user.date_of_birth)
    const now = new Date()
    let age = now.getFullYear() - birth.getFullYear()
    const m = now.getMonth() - birth.getMonth()
    if (m < 0 || (m === 0 && now.getDate() < birth.getDate())) age--
    return age
  }, [user?.date_of_birth])

  const handleAvatarChange = (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0]
    if (!file) return
    const reader = new FileReader()
    reader.onload = () => {
      const dataUrl = reader.result as string
      setAvatar(dataUrl)
      localStorage.setItem('profile_avatar', dataUrl)
    }
    reader.readAsDataURL(file)

    if (!token) {
      e.target.value = ''
      return
    }
    void (async () => {
      try {
        const fd = new FormData()
        fd.append('file', file)
        const res = await api.postForm<{ url: string }>('/v1/upload', fd)
        if (!res?.url) return
        await api.patch('/v1/users/me', { avatar_url: res.url })
        const u = await api.get<User>('/v1/users/me')
        setUser(u)
        const disp = u.avatar_url?.trim() ? resolveAvatarImgSrc(u.avatar_url) : null
        if (disp) setAvatar(disp)
        localStorage.setItem(PROFILE_AVATAR_SYNCED_KEY, '1')
      } catch {
        /* локальный preview уже показан */
      }
    })()
    e.target.value = ''
  }

  const selectLanguage = (code: string) => {
    setLanguage(code)
    setLangModal(false)
  }

  const handleLogout = () => {
    logout()
    navigate('/app')
  }

  const deleteConfirmWord = t('profile.deleteConfirmWord')

  const handleDeleteAccount = async () => {
    if (deleteConfirm.trim().toUpperCase() !== deleteConfirmWord.toUpperCase()) {
      setDeleteError(t('profile.deleteTypeError', { word: deleteConfirmWord }))
      return
    }
    setDeleteBusy(true)
    setDeleteError('')
    try {
      await api.delete<{ ok?: boolean }>('/v1/users/me')
      setDeleteModal(false)
      logout()
      navigate('/app/auth/register-request', { replace: true })
    } catch (err) {
      setDeleteError(err instanceof Error ? err.message : t('profile.deleteFail'))
    } finally {
      setDeleteBusy(false)
    }
  }

  const saveChildDob = async () => {
    setChildSaving(true)
    setChildMsg('')
    try {
      const body: Record<string, unknown> = {}
      body.date_of_birth = childDob.trim() ? childDob.trim() : null
      await api.patch('/v1/users/me', body)
      const u = await api.get<User>('/v1/users/me')
      setUser(u)
      setChildMsg(t('common.saved'))
    } catch (e) {
      setChildMsg(e instanceof Error ? e.message : t('common.error'))
    } finally {
      setChildSaving(false)
    }
  }

  const openSettingsModal = () => {
    if (!user) return
    setEditFirstName(user.first_name?.trim() ?? '')
    setEditLastName(user.last_name?.trim() ?? '')
    setSettingsMsg('')
    setSettingsError('')
    setSettingsModal(true)
  }

  const saveMySettings = async () => {
    const fn = editFirstName.trim()
    if (!fn) {
      setSettingsError(t('profile.settingsNameRequired'))
      return
    }
    setSettingsBusy(true)
    setSettingsError('')
    setSettingsMsg('')
    try {
      await api.patch('/v1/users/me', {
        first_name: fn,
        last_name: editLastName.trim() || null,
      })
      const u = await api.get<User>('/v1/users/me')
      setUser(u)
      setSettingsMsg(t('common.saved'))
    } catch (e) {
      setSettingsError(e instanceof Error ? e.message : t('common.error'))
    } finally {
      setSettingsBusy(false)
    }
  }

  const openPasswordChange = async () => {
    const email = user?.email?.trim()
    setPwdCode('')
    setPwdNew('')
    setPwdConfirm('')
    setPwdError('')
    setPwdMsg('')
    setPwdStep('request')
    setPwdModal(true)
    if (!email) {
      setPwdError('Укажите и подтвердите email в профиле для смены пароля.')
      return
    }
    setPwdBusy(true)
    try {
      await api.post('/v1/auth/forgot-password-request', { email })
      setPwdStep('confirm')
      setPwdMsg(`Код подтверждения отправлен на ${email}`)
    } catch (e) {
      setPwdError(e instanceof Error ? e.message : 'Не удалось отправить код на email')
    } finally {
      setPwdBusy(false)
    }
  }

  const confirmPasswordChange = async () => {
    const email = user?.email?.trim()
    if (!email) {
      setPwdError('Email не найден.')
      return
    }
    if (!pwdCode.trim()) {
      setPwdError('Введите код из письма.')
      return
    }
    const pwd = pwdNew.trim()
    if (pwd.length < 8) {
      setPwdError(t('auth.passwordMinLength'))
      return
    }
    if (pwd !== pwdConfirm.trim()) {
      setPwdError(t('auth.passwordsMismatch'))
      return
    }
    setPwdBusy(true)
    setPwdError('')
    setPwdMsg('')
    try {
      const res = await api.post<{ access_token?: string; refresh_token?: string }>(
        '/v1/auth/forgot-password-confirm',
        { email, code: pwdCode.trim() },
      )
      if (res?.access_token) {
        setAuth(res.access_token, res.refresh_token)
      }
      await api.post('/v1/auth/set-password', { password: pwd })
      setPwdMsg('Пароль успешно изменён.')
      setPwdCode('')
      setPwdNew('')
      setPwdConfirm('')
      window.setTimeout(() => setPwdModal(false), 900)
    } catch (e) {
      setPwdError(e instanceof Error ? e.message : 'Не удалось изменить пароль')
    } finally {
      setPwdBusy(false)
    }
  }

  const openSupportChat = async () => {
    if (supportChatBusy) return
    setSupportChatBusy(true)
    try {
      const res = await api.post<{ id?: string; chat_id?: string }>('/v1/chats/support', {})
      const id = res?.id ?? res?.chat_id
      if (id) navigate(`/app/chats/${id}`)
    } catch {
      /* ignore */
    } finally {
      setSupportChatBusy(false)
    }
  }

  const openPhoneModal = () => {
    if (!user) return
    setNewPhone(user.phone?.trim() ?? '')
    setPhoneError('')
    setPhoneModal(true)
  }

  const savePhone = async () => {
    const normalized = newPhone.replace(/\s/g, '').trim()
    if (!/^\+?[0-9]{10,15}$/.test(normalized)) {
      setPhoneError(t('profile.phoneInvalid'))
      return
    }
    setPhoneSaving(true)
    setPhoneError('')
    try {
      await api.patch('/v1/users/me', { phone: normalized })
      const u = await api.get<User>('/v1/users/me')
      setUser(u)
      if (token) setAuth(token, u.phone || undefined)
      setPhoneModal(false)
    } catch (e: unknown) {
      setPhoneError(e instanceof Error ? e.message : t('profile.phoneSaveFail'))
    } finally {
      setPhoneSaving(false)
    }
  }

  const fullName = user
    ? (user.display_name?.trim()
        || `${user.first_name ?? ''} ${user.last_name ?? ''}`.trim()
        || t('common.user'))
    : '...'

  const initials = user
    ? (() => {
        const dn = user.display_name?.trim()
        if (dn) {
          const parts = dn.split(/\s+/).filter(Boolean)
          if (parts.length >= 2) return `${parts[0][0]}${parts[1][0]}`.toUpperCase()
          return dn.slice(0, 2).toUpperCase()
        }
        const a = `${user.first_name?.[0] ?? ''}${user.last_name?.[0] ?? ''}`.toUpperCase()
        return a || '?'
      })()
    : '?'

  const currentLang = APP_LANGUAGES.find((l) => l.code === language)

  const openNotifModal = () => {
    setNotifChat(readBoolPref(NOTIF_PREF_KEYS.chat, true))
    setNotifDeals(readBoolPref(NOTIF_PREF_KEYS.deals, true))
    setNotifSystem(readBoolPref(NOTIF_PREF_KEYS.system, true))
    setNotifModal(true)
  }

  const persistNotif = (key: string, val: boolean, setter: (v: boolean) => void) => {
    setter(val)
    writeBoolPref(key, val)
    if (key === NOTIF_PREF_KEYS.system || key === NOTIF_PREF_KEYS.deals) {
      if (val) void registerPushIfEnabled()
      else void unregisterPushToken()
    }
  }

  const isVerified = isVerificationVerified(user?.verification_status, user?.verification_level)
  const isChildAccount = !!user?.child_account_mode

  if (error) {
    return (
      <div className="px-5 py-6 space-y-4">
        <div className="glass-panel rounded-card p-md border border-red-500/30 text-red-300 text-sm">{error}</div>
        <GradientButton type="button" disabled={reloadBusy} onClick={() => void reloadUser()}>
          {reloadBusy ? t('profile.loadingShort') : t('common.retry')}
        </GradientButton>
      </div>
    )
  }

  return (
    <div className="px-container-padding pt-2 pb-6 space-y-lg max-w-md mx-auto w-full">
      {(subMsg || subLoading) && (
        <div className={`glass-panel rounded-card p-md text-sm border ${subLoading ? 'border-primary/30 text-on-surface-variant' : 'border-secondary/30 text-secondary'}`}>
          {subLoading ? t('profile.subConfirming') : subMsg}
        </div>
      )}
      <input
        ref={fileInputRef}
        type="file"
        accept="image/*"
        className="hidden"
        onChange={handleAvatarChange}
      />

      {/* Profile Hero */}
      <section className="flex flex-col items-center text-center space-y-3 pt-2">
        {!user ? (
          <div className="py-6"><Spinner /></div>
        ) : (
          <>
            <button
              type="button"
              onClick={() => fileInputRef.current?.click()}
              className="relative"
              aria-label={t('profile.changeAvatar')}
            >
              <div className="w-24 h-24 rounded-2xl p-0.5 bg-gradient-to-tr from-secondary to-primary glow-cyan-heavy">
                <div className="w-full h-full rounded-[14px] bg-surface flex items-center justify-center overflow-hidden text-3xl font-extrabold text-on-surface">
                  {avatar ? (
                    <img src={avatar} alt="avatar" className="w-full h-full object-cover" />
                  ) : (
                    <span>{initials}</span>
                  )}
                </div>
              </div>
              <span className={`absolute -bottom-2 -right-2 w-8 h-8 rounded-lg flex items-center justify-center text-xs font-bold border-2 border-background ${
                isChildAccount
                  ? 'bg-secondary/20 text-secondary'
                  : isVerified
                    ? 'bg-secondary text-on-secondary'
                    : 'bg-tertiary text-white'
              }`}>
                <Icon
                  name={isChildAccount ? 'child_care' : isVerified ? 'verified' : 'shield'}
                  size={18}
                  filled
                />
              </span>
            </button>
            <div className="space-y-1">
              <h1 className="headline text-2xl font-extrabold text-on-surface uppercase tracking-tight">{fullName}</h1>
              <p className="text-sm text-on-surface-variant font-medium opacity-80 tracking-wide">
                {[user.email, user.phone ? formatPhoneDisplay(user.phone) : null].filter(Boolean).join(' · ') || '—'}
              </p>
            </div>
          </>
        )}
      </section>

      {/* Quick Stats */}
      {user && (
        <section className={`grid gap-gutter ${isChildAccount ? 'grid-cols-1' : 'grid-cols-2'}`}>
          <button
            type="button"
            onClick={() => navigate(isChildAccount ? '/app/child/wallet' : '/app/wallet')}
            className="glass-panel p-md rounded-card space-y-1 glow-cyan border-l-4 border-l-secondary text-left active:scale-[0.99] transition-transform h-full min-w-0"
          >
            <p className="text-[10px] font-bold text-on-surface-variant uppercase tracking-widest">
              {isChildAccount ? t('profile.nadliks') : t('profile.earned')}
            </p>
            <div className="flex items-baseline gap-1">
              <span className="text-xl font-black headline text-secondary">
                {isChildAccount
                  ? (user.nadlik_balance ?? 0).toLocaleString('ru-RU')
                  : formatRub(user.earned_all_time_rub)}
              </span>
              <span className="text-xs font-bold text-secondary/70">{isChildAccount ? t('profile.nadliksUnit') : '₽'}</span>
            </div>
            <p className="text-[10px] text-on-surface-variant/80">
              {isChildAccount ? t('profile.walletChildHint') : t('profile.earnedAllTimeHint')}
            </p>
          </button>
          {!isChildAccount && (
            <div className="glass-panel p-md rounded-card glow-cyan h-full min-w-0 overflow-hidden flex flex-col justify-between gap-2">
              <div className="flex items-center justify-between gap-2">
                <p className="text-[10px] font-bold text-on-surface-variant uppercase tracking-widest">{t('profile.level')}</p>
                <span className="shrink-0 w-8 h-8 rounded-full bg-primary/15 flex items-center justify-center">
                  <Icon name={isVerified ? 'verified' : 'badge'} size={18} filled className="text-primary" />
                </span>
              </div>
              <p className="whitespace-nowrap text-[13px] font-bold text-primary leading-none tracking-tight">
                {isVerified ? t('profile.levelPro') : t('profile.levelBasic')}
              </p>
            </div>
          )}
        </section>
      )}

      {/* Дата рождения / персонаж — для взрослых без даты */}
      {user && !isChildAccount && !user.date_of_birth && (
        <section className="glass-panel rounded-card overflow-hidden">
          <div className="p-md space-y-sm">
            <h3 className="headline font-bold text-on-surface">{t('profile.dobTitle')}</h3>
            <p className="text-xs text-on-surface-variant">
              {t('profile.dobHint')}
            </p>
            <input
              type="date"
              value={childDob}
              max={new Date().toISOString().slice(0, 10)}
              onChange={(e) => setChildDob(e.currentTarget.value)}
              className="w-full bg-surface-container-highest text-on-surface border border-white/10 rounded-lg px-3 py-2 text-sm focus:ring-1 focus:ring-primary focus:border-primary"
            />
            <GradientButton
              variant="cta"
              size="sm"
              fullWidth
              disabled={childSaving}
              onClick={() => void saveChildDob()}
            >
              {childSaving ? t('common.saving') : t('common.save')}
            </GradientButton>
            {childMsg && (
              <p className={`text-xs ${childMsg === t('common.saved') ? 'text-secondary' : 'text-red-400'}`}>{childMsg}</p>
            )}
          </div>
        </section>
      )}

      {/* Account Settings Group */}
      <section className="space-y-sm">
        <label className="text-[10px] font-black uppercase tracking-widest text-on-surface-variant/60 ml-2">
          {t('profile.accountSettings')}
        </label>
        <div className="glass-panel rounded-card overflow-hidden glow-cyan divide-y divide-white/5">
          <SettingRow
            icon="tune"
            iconTone="secondary"
            label={t('profile.mySettings')}
            value={t('common.manage')}
            onClick={openSettingsModal}
          />
          <SettingRow
            icon="credit_card"
            iconTone="secondary"
            label={t('profile.walletLabel')}
            value={t('common.manage')}
            onClick={() => navigate(isChildAccount ? '/app/child/wallet' : '/app/wallet')}
          />
        </div>
      </section>

      {!isChildAccount && user?.discipline && (
        <section className="space-y-sm">
          <label className="text-[10px] font-black uppercase tracking-widest text-on-surface-variant/60 ml-2">
            {t('profile.disciplineTitle')}
          </label>
          <div className="glass-panel rounded-card overflow-hidden border border-red-500/20 divide-y divide-red-500/10">
            <DisciplineMeter
              label={t('profile.disciplineTasks')}
              scale={user.discipline.task}
              okText={t('profile.disciplineOk')}
              blockedText={(date) => t('profile.disciplineBlockedUntil', { date })}
            />
            <DisciplineMeter
              label={t('profile.disciplineRentals')}
              scale={user.discipline.rental}
              okText={t('profile.disciplineOk')}
              blockedText={(date) => t('profile.disciplineBlockedUntil', { date })}
            />
          </div>
        </section>
      )}

      {/* Герой и монетка — детский кабинет */}
      {user && isChildAccount && (
        <section className="space-y-sm">
          <label className="text-[10px] font-black uppercase tracking-widest text-on-surface-variant/60 ml-2">
            {t('profile.playAndHero')}
          </label>
          <div className="glass-panel rounded-card overflow-hidden glow-cyan divide-y divide-white/5">
            <SettingRow
              icon="face"
              iconTone="secondary"
              label={t('profile.myHero')}
              value={heroName(user.child_mascot)}
              onClick={() => navigate('/app/hero')}
            />
            <SettingRow
              icon="monetization_on"
              iconTone="tertiary"
              label={t('profile.playCoin')}
              value={coinName(user.preferred_coin)}
              onClick={() => navigate('/app/coin')}
            />
          </div>
        </section>
      )}

      {/* Внешний вид */}
      <section className="space-y-sm">
        <label className="text-[10px] font-black uppercase tracking-widest text-on-surface-variant/60 ml-2">
          {t('profile.appearance')}
        </label>
        <div className="glass-panel rounded-card overflow-hidden divide-y divide-white/5">
          {/* Кастомная строка с тогглом — отдельно от SettingRow, чтобы не плодить вложенные кнопки. */}
          <div className="w-full flex items-center justify-between p-md">
            <div className="flex items-center gap-md min-w-0">
              <Icon
                name={themeMode === 'dark' ? 'dark_mode' : 'light_mode'}
                size={20}
                className="opacity-80 shrink-0 text-primary"
              />
              <span className="text-sm font-semibold text-on-surface">
                {themeMode === 'dark' ? t('profile.themeDark') : t('profile.themeLight')}
              </span>
            </div>
            <button
              type="button"
              onClick={toggleTheme}
              role="switch"
              aria-checked={themeMode === 'dark'}
              aria-label={themeMode === 'dark' ? t('profile.themeOff') : t('profile.themeOn')}
              className={`relative h-6 w-11 rounded-full transition-colors shrink-0 ${
                themeMode === 'dark' ? 'bg-primary' : 'bg-surface-container-highest'
              }`}
            >
              <span
                className={`absolute top-0.5 left-0.5 h-5 w-5 rounded-full bg-white shadow transition-transform duration-200 ease-out ${
                  themeMode === 'dark' ? 'translate-x-5' : 'translate-x-0'
                }`}
              />
            </button>
          </div>
        </div>
      </section>

      {/* Безопасность */}
      <section className="space-y-sm">
        <label className="text-[10px] font-black uppercase tracking-widest text-on-surface-variant/60 ml-2">
          {isChildAccount ? t('profile.docsAndNotifs') : t('profile.security')}
        </label>
        <div className="glass-panel rounded-card overflow-hidden glow-cyan divide-y divide-white/5">
          {!isChildAccount && (
            <SettingRow
              icon="verified_user"
              label={t('profile.verification')}
              badge={
                (user?.verification_level ?? 0) >= 3 ? (
                  <span className="text-[10px] font-bold text-tertiary uppercase bg-tertiary/10 px-2 py-1 rounded-inner">
                    {t('profile.level3')}
                  </span>
                ) : (user?.verification_level ?? 0) >= 2 ? (
                  <span className="text-[10px] font-bold text-secondary uppercase bg-secondary/10 px-2 py-1 rounded-inner">
                    {t('profile.level2')}
                  </span>
                ) : (
                  <span className="text-[10px] font-bold text-tertiary uppercase bg-tertiary/10 px-2 py-1 rounded-inner">
                    {t('profile.required')}
                  </span>
                )
              }
              onClick={() => navigate('/app/verification')}
            />
          )}
          {isAdminRole(user?.role) && (
            <SettingRow
              icon="admin_panel_settings"
              label={t('profile.adminPanel')}
              value={user?.role === 'CEO' ? t('profile.adminCeo') : t('profile.adminFull')}
              onClick={() => navigate('/app/admin')}
            />
          )}
          <SettingRow
            icon="gavel"
            label={t('profile.legalDocs')}
            onClick={() =>
              navigate('/app/legal', {
                state: {
                  returnTo: `${location.pathname}${location.search}`,
                  ...(isChildAccount ? { childMode: true } : {}),
                },
              })
            }
          />
          {!isChildAccount && (
            <div className="p-md grid grid-cols-2 gap-2 border-t border-white/5 bg-black/10">
              <div className="rounded-inner border border-white/10 p-2 text-center">
                <p className="text-[9px] font-bold uppercase text-on-surface-variant tracking-tight">{t('profile.tierBasic')}</p>
                <Icon name="check_circle" size={18} className="text-secondary mx-auto mt-1" filled />
                <p className="text-[9px] text-on-surface-variant mt-1">{t('common.active')}</p>
              </div>
              <div className="rounded-inner border border-white/10 p-2 text-center">
                <p className="text-[9px] font-bold uppercase text-on-surface-variant tracking-tight">{t('profile.tierPro')}</p>
                <Icon
                  name={isVerified ? 'verified' : 'lock'}
                  size={18}
                  className={`mx-auto mt-1 ${isVerified ? 'text-primary' : 'text-on-surface-variant/50'}`}
                  filled={isVerified}
                />
                <p className="text-[9px] text-on-surface-variant mt-1">{isVerified ? t('profile.level3') : t('profile.verificationShort')}</p>
              </div>
            </div>
          )}
        </div>
      </section>

      {!isChildAccount && (
        <section>
          <button
            type="button"
            disabled={supportChatBusy}
            onClick={() => void openSupportChat()}
            className="w-full glass-panel rounded-card py-3.5 px-md flex items-center justify-center gap-2 border border-secondary/40 text-secondary font-bold text-sm hover:bg-secondary/10 active:scale-[0.98] transition-all disabled:opacity-50"
          >
            <Icon name="support_agent" size={20} />
            <span>{supportChatBusy ? '...' : 'Чат с поддержкой'}</span>
          </button>
        </section>
      )}

      {/* Дополнительно — только для взрослых */}
      {!isChildAccount && (
      <section className="space-y-sm">
        <label className="text-[10px] font-black uppercase tracking-widest text-on-surface-variant/60 ml-2">
          {t('profile.extra')}
        </label>
        <div className="space-y-gutter">
          {user?.child_account_mode ? (
            <button
              type="button"
              onClick={() => navigate('/app/child')}
              className="glass-panel rounded-card p-md flex items-center justify-between w-full hover:bg-secondary/5 transition-colors group border border-transparent hover:border-secondary/20"
            >
              <div className="flex items-center gap-4">
                <div className="w-10 h-10 rounded-inner bg-secondary/10 flex items-center justify-center text-secondary">
                  <Icon name="child_care" size={22} />
                </div>
                <div className="text-left">
                  <h3 className="text-sm font-bold text-on-surface">{t('profile.myCabinet')}</h3>
                  <p className="text-[10px] text-on-surface-variant font-bold uppercase tracking-tighter">{t('profile.myCabinetSub')}</p>
                </div>
              </div>
              <Icon name="arrow_forward_ios" size={14} className="text-on-surface-variant group-hover:text-secondary transition-colors" />
            </button>
          ) : (
            <button
              type="button"
              onClick={() => navigate('/app/family')}
              className="glass-panel rounded-card p-md flex items-center justify-between w-full hover:bg-secondary/5 transition-colors group border border-transparent hover:border-secondary/20"
            >
              <div className="flex items-center gap-4">
                <div className="w-10 h-10 rounded-inner bg-secondary/10 flex items-center justify-center text-secondary">
                  <Icon name="family_restroom" size={22} />
                </div>
                <div className="text-left">
                  <h3 className="text-sm font-bold text-on-surface">{t('profile.familyCabinet')}</h3>
                  <p className="text-[10px] text-on-surface-variant font-bold uppercase tracking-tighter">{t('profile.familyCabinetSub')}</p>
                </div>
              </div>
              <Icon name="arrow_forward_ios" size={14} className="text-on-surface-variant group-hover:text-secondary transition-colors" />
            </button>
          )}

          {user?.child_profile_features && (
            <button
              type="button"
              onClick={() => navigate('/app/nado-market')}
              className="bg-gradient-emerald rounded-card p-md flex items-center justify-between hover:opacity-90 transition-opacity shadow-[0_8px_20px_rgba(0,236,236,0.2)] border border-white/10 group w-full"
            >
              <div className="flex items-center gap-4">
                <div className="w-10 h-10 rounded-inner bg-background/20 flex items-center justify-center text-background">
                  <Icon name="stars" size={22} filled />
                </div>
                <div className="text-left">
                  <h3 className="text-sm font-black headline text-background uppercase tracking-tight">
                    {t('profile.nadoMarket')}
                  </h3>
                  <p className="text-[10px] text-background/70 font-bold uppercase">
                    {childAccountAge !== null ? t('profile.ageOpen', { age: childAccountAge }) : t('profile.forKids')}
                  </p>
                </div>
              </div>
              <span className="bg-background text-secondary text-[10px] font-black px-4 py-2 rounded-lg headline uppercase">
                {t('common.open')}
              </span>
            </button>
          )}
        </div>
      </section>
      )}

      {/* Общение — взрослые: чаты и отзывы; дети: только чаты */}
      {user && (
      <section className="space-y-sm">
        <label className="text-[10px] font-black uppercase tracking-widest text-on-surface-variant/60 ml-2">
          {isChildAccount ? t('profile.social') : t('profile.socialAndReviews')}
        </label>
        <div className={`grid gap-gutter ${isChildAccount ? 'grid-cols-1' : 'grid-cols-2'}`}>
          <button
            type="button"
            onClick={() => navigate('/app/chats')}
            className="glass-panel rounded-card p-md flex flex-col gap-2 hover:bg-secondary/5 transition-colors group border border-transparent hover:border-secondary/20 text-left"
          >
            <div className="w-10 h-10 rounded-inner bg-secondary/10 flex items-center justify-center text-secondary">
              <Icon name="chat_bubble" size={22} />
            </div>
            <div>
              <h3 className="text-sm font-bold text-on-surface">{t('profile.chats')}</h3>
              <p className="text-[10px] text-on-surface-variant font-bold uppercase tracking-tighter">{t('common.open')}</p>
            </div>
          </button>
          {!isChildAccount && (
          <button
            type="button"
            onClick={() => navigate('/app/profile/reviews')}
            className="glass-panel rounded-card p-md flex flex-col gap-2 border border-transparent hover:bg-secondary/5 transition-colors text-left active:scale-[0.99]"
          >
            <div className="w-10 h-10 rounded-inner bg-secondary/10 flex items-center justify-center text-secondary">
              <Icon name="star" size={22} filled />
            </div>
            <div>
              <h3 className="text-sm font-bold text-on-surface">{t('profile.reviews')}</h3>
              <p className="text-[10px] text-on-surface-variant font-bold uppercase tracking-tighter">
                {reviewsLoading ? '…' : t('profile.reviewsReceived', { count: receivedReviewCount })}
              </p>
            </div>
          </button>
          )}
        </div>
      </section>
      )}

      {/* Logout */}
      <section className="mt-xl pb-lg space-y-3">
        <button
          type="button"
          onClick={handleLogout}
          className="w-full flex items-center justify-center gap-2 py-4 px-md rounded-card border border-red-500/20 bg-red-500/5 text-red-400 hover:bg-red-500/10 active:scale-[0.98] transition-all group"
        >
          <Icon name="logout" size={20} className="group-hover:scale-110 transition-transform" />
          <span className="text-sm font-bold uppercase tracking-widest headline">{t('profile.logout')}</span>
        </button>
      </section>

      <Modal
        open={deleteModal}
        onClose={() => !deleteBusy && setDeleteModal(false)}
        title={t('profile.deleteModalTitle')}
      >
        <div className="space-y-3 text-sm text-on-surface-variant">
          <p>
            {t('profile.deleteModalBody')}
          </p>
          <ul className="list-disc pl-5 space-y-1 text-xs">
            <li>{t('profile.deleteRule1')}</li>
            <li>{t('profile.deleteRule2')}</li>
            <li>{t('profile.deleteRule3')}</li>
          </ul>
          <label className="block text-xs text-on-surface-variant">
            {t('profile.deleteTypeLabel', { word: deleteConfirmWord }).includes(deleteConfirmWord) ? (
              <>
                {t('profile.deleteTypeLabel', { word: deleteConfirmWord }).split(deleteConfirmWord)[0]}
                <span className="font-bold text-on-surface">{deleteConfirmWord}</span>
                {t('profile.deleteTypeLabel', { word: deleteConfirmWord }).split(deleteConfirmWord).slice(1).join(deleteConfirmWord)}
              </>
            ) : (
              t('profile.deleteTypeLabel', { word: deleteConfirmWord })
            )}
          </label>
          <input
            value={deleteConfirm}
            onChange={(e) => setDeleteConfirm(e.target.value)}
            className="w-full bg-surface-container-highest text-on-surface border border-white/10 rounded-lg px-3 py-2 text-sm"
            placeholder={deleteConfirmWord}
            disabled={deleteBusy}
          />
          {deleteError && <p className="text-xs text-red-400">{deleteError}</p>}
          <GradientButton
            variant="cta"
            fullWidth
            disabled={deleteBusy || deleteConfirm.trim().toUpperCase() !== deleteConfirmWord.toUpperCase()}
            onClick={() => void handleDeleteAccount()}
          >
            {deleteBusy ? t('profile.deleting') : t('profile.deleteForever')}
          </GradientButton>
        </div>
      </Modal>

      {/* Phone modal */}
      <Modal open={phoneModal} onClose={() => setPhoneModal(false)} title={t('profile.phoneModalTitle')}>
        <p className="text-sm text-on-surface-variant mb-2">
          {t('profile.phoneCurrent')}{' '}
          <span className="font-semibold text-on-surface">
            {user?.phone?.trim() ? formatPhoneDisplay(user.phone) : t('common.notSpecifiedLower')}
          </span>
        </p>
        <label className="text-xs text-on-surface-variant block mb-1">{t('profile.phoneNew')}</label>
        <input
          type="tel"
          value={newPhone}
          onChange={(e) => setNewPhone(e.currentTarget.value)}
          placeholder="+79991234567"
          className="w-full bg-surface-container-highest text-on-surface border border-white/10 rounded-lg px-3 py-2 text-sm focus:ring-1 focus:ring-primary focus:border-primary mb-2"
        />
        {phoneError && <p className="text-xs text-red-400 mb-2">{phoneError}</p>}
        <GradientButton variant="cta" fullWidth disabled={phoneSaving} onClick={() => void savePhone()}>
          {phoneSaving ? t('common.saving') : t('common.save')}
        </GradientButton>
      </Modal>

      {/* Мои настройки */}
      <Modal
        open={settingsModal}
        onClose={() => !settingsBusy && setSettingsModal(false)}
        title={t('profile.mySettings')}
      >
        <div className="space-y-4">
          <div className="space-y-3">
            <div>
              <label className="text-xs text-on-surface-variant block mb-1">{t('profile.settingsFirstName')}</label>
              <input
                type="text"
                value={editFirstName}
                onChange={(e) => setEditFirstName(e.target.value)}
                placeholder={t('profile.settingsFirstNamePlaceholder')}
                className="w-full bg-surface-container-highest text-on-surface border border-white/10 rounded-lg px-3 py-2 text-sm focus:ring-1 focus:ring-primary focus:border-primary"
                autoComplete="given-name"
              />
            </div>
            <div>
              <label className="text-xs text-on-surface-variant block mb-1">{t('profile.settingsLastName')}</label>
              <input
                type="text"
                value={editLastName}
                onChange={(e) => setEditLastName(e.target.value)}
                placeholder={t('common.notSpecified')}
                className="w-full bg-surface-container-highest text-on-surface border border-white/10 rounded-lg px-3 py-2 text-sm focus:ring-1 focus:ring-primary focus:border-primary"
                autoComplete="family-name"
              />
            </div>
            {settingsError && <p className="text-xs text-red-400">{settingsError}</p>}
            {settingsMsg && <p className="text-xs text-secondary">{settingsMsg}</p>}
            <GradientButton
              variant="cta"
              fullWidth
              disabled={settingsBusy}
              onClick={() => void saveMySettings()}
            >
              {settingsBusy ? t('common.saving') : t('common.save')}
            </GradientButton>
          </div>

          <div className="border-t border-white/10 pt-3 divide-y divide-white/5 rounded-card bg-white/[0.02] overflow-hidden">
            <SettingRow
              icon="lock_reset"
              iconTone="secondary"
              label="Изменить пароль"
              value="Через email"
              onClick={() => {
                setSettingsModal(false)
                void openPasswordChange()
              }}
            />
            <SettingRow
              icon="call"
              iconTone="secondary"
              label={t('profile.phone')}
              value={user?.phone?.trim() ? formatPhoneDisplay(user.phone) : t('common.notSpecified')}
              onClick={() => {
                setSettingsModal(false)
                openPhoneModal()
              }}
            />
            <SettingRow
              icon="language"
              iconTone="secondary"
              label={t('profile.language')}
              value={`${currentLang?.flag ?? ''} ${currentLang?.label ?? 'Русский'}`}
              onClick={() => {
                setSettingsModal(false)
                setLangModal(true)
              }}
            />
            <SettingRow
              icon="notifications_active"
              iconTone="secondary"
              label={t('profile.notifs')}
              value={t('common.configure')}
              onClick={() => {
                setSettingsModal(false)
                openNotifModal()
              }}
            />
          </div>

          <button
            type="button"
            onClick={() => {
              setSettingsModal(false)
              setDeleteConfirm('')
              setDeleteError('')
              setDeleteModal(true)
            }}
            className="w-full flex items-center justify-center gap-2 py-2.5 px-md rounded-card border border-red-500/25 text-red-400 hover:bg-red-500/10 transition-all text-sm font-semibold"
          >
            <Icon name="delete_forever" size={18} />
            {t('profile.deleteAccount')}
          </button>
        </div>
      </Modal>

      {/* Password change via email confirmation */}
      <Modal
        open={pwdModal}
        onClose={() => !pwdBusy && setPwdModal(false)}
        title="Изменить пароль"
      >
        <div className="space-y-3">
          {pwdStep === 'request' ? (
            <p className="text-xs text-on-surface-variant">
              {pwdBusy
                ? 'Отправляем код подтверждения на ваш email...'
                : 'Для смены пароля требуется подтверждение через email, указанный при регистрации.'}
            </p>
          ) : (
            <>
              <div>
                <label className="text-xs text-on-surface-variant block mb-1">Код из письма</label>
                <input
                  type="text"
                  inputMode="numeric"
                  value={pwdCode}
                  onChange={(e) => setPwdCode(e.target.value)}
                  placeholder="Введите код"
                  className="w-full bg-surface-container-highest text-on-surface border border-white/10 rounded-lg px-3 py-2 text-sm focus:ring-1 focus:ring-primary focus:border-primary"
                />
              </div>
              <div>
                <label className="text-xs text-on-surface-variant block mb-1">{t('auth.newPassword')}</label>
                <input
                  type="password"
                  value={pwdNew}
                  onChange={(e) => setPwdNew(e.target.value)}
                  placeholder="Минимум 8 символов"
                  className="w-full bg-surface-container-highest text-on-surface border border-white/10 rounded-lg px-3 py-2 text-sm focus:ring-1 focus:ring-primary focus:border-primary"
                  autoComplete="new-password"
                  minLength={8}
                />
              </div>
              <div>
                <label className="text-xs text-on-surface-variant block mb-1">{t('auth.passwordConfirmLabel')}</label>
                <input
                  type="password"
                  value={pwdConfirm}
                  onChange={(e) => setPwdConfirm(e.target.value)}
                  placeholder={t('auth.placeholderPasswordAgain')}
                  className="w-full bg-surface-container-highest text-on-surface border border-white/10 rounded-lg px-3 py-2 text-sm focus:ring-1 focus:ring-primary focus:border-primary"
                  autoComplete="new-password"
                  minLength={8}
                />
              </div>
            </>
          )}
          {pwdError && <p className="text-xs text-red-400">{pwdError}</p>}
          {pwdMsg && <p className="text-xs text-secondary">{pwdMsg}</p>}
          {pwdStep === 'confirm' ? (
            <GradientButton
              variant="cta"
              fullWidth
              disabled={pwdBusy}
              onClick={() => void confirmPasswordChange()}
            >
              {pwdBusy ? t('common.saving') : 'Подтвердить и сохранить пароль'}
            </GradientButton>
          ) : (
            <GradientButton
              variant="cta"
              fullWidth
              disabled={pwdBusy}
              onClick={() => void openPasswordChange()}
            >
              Отправить код повторно
            </GradientButton>
          )}
        </div>
      </Modal>

      {/* Language modal */}
      <Modal open={langModal} onClose={() => setLangModal(false)} title={t('profile.langModalTitle')}>
        <div className="flex flex-col gap-1 max-h-[400px] overflow-y-auto no-scrollbar">
          {APP_LANGUAGES.map((l) => (
            <button
              key={l.code}
              type="button"
              onClick={() => selectLanguage(l.code)}
              className={`flex items-center gap-3 p-2.5 rounded-lg text-sm transition-colors ${
                language === l.code
                  ? 'bg-primary/15 text-primary font-bold'
                  : 'text-on-surface hover:bg-white/5'
              }`}
            >
              <span className="text-xl">{l.flag}</span>
              <span className="flex-1 text-left">{l.label}</span>
              {language === l.code && <Icon name="check" size={18} className="text-primary" />}
            </button>
          ))}
        </div>
      </Modal>

      {/* Уведомления: локальные настройки + регистрация push-токена на бэкенде */}
      <Modal open={notifModal} onClose={() => setNotifModal(false)} title={t('profile.notifs')}>
        <p className="text-xs text-on-surface-variant mb-3">
          {t('profile.notifModalHint')}
        </p>
        <div className="space-y-3">
          {[
            {
              key: NOTIF_PREF_KEYS.chat,
              label: t('profile.notifChat'),
              state: notifChat,
              set: setNotifChat,
            },
            {
              key: NOTIF_PREF_KEYS.deals,
              label: t('profile.notifDeals'),
              state: notifDeals,
              set: setNotifDeals,
            },
            {
              key: NOTIF_PREF_KEYS.system,
              label: t('profile.notifSystem'),
              state: notifSystem,
              set: setNotifSystem,
            },
          ].map(({ key, label, state, set }) => (
            <div key={key} className="flex items-center justify-between gap-3 py-1">
              <span className="text-sm font-semibold text-on-surface">{label}</span>
              <button
                type="button"
                role="switch"
                aria-checked={state}
                onClick={() => persistNotif(key, !state, set)}
                className={`relative h-6 w-11 shrink-0 rounded-full transition-colors ${
                  state ? 'bg-primary' : 'bg-surface-container-highest'
                }`}
              >
                <span
                  className={`absolute top-0.5 left-0.5 h-5 w-5 rounded-full bg-white shadow transition-transform duration-200 ease-out ${
                    state ? 'translate-x-5' : 'translate-x-0'
                  }`}
                />
              </button>
            </div>
          ))}
        </div>
      </Modal>
    </div>
  )
}
