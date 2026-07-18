import { useState } from 'react'
import { Link, useNavigate, useSearchParams } from 'react-router-dom'
import { api, useAuth } from '../auth'
import { isChildAgeFromDob } from '../lib/childProfile'
import { RussianDateOfBirth } from '../components/RussianDateOfBirth'
import { LegalConsentBlock } from '../components/LegalConsentBlock'
import {
  EMPTY_REGISTRATION_CONSENTS,
  registrationConsentsRequiredOk,
  type RegistrationConsents,
} from '../lib/legalConsents'
import { GradientButton } from '../ui/GradientButton'
import { Icon } from '../ui/Icon'
import { VkidOAuthList } from '../components/VkidOAuthList'
import type { OAuthName, Scheme } from '@vkid/sdk'

const fieldClass =
  'w-full bg-surface-container-highest text-on-surface border border-white/10 rounded-lg px-3 py-3 text-sm placeholder:text-on-surface-variant/40 focus:outline-none focus:ring-2 focus:ring-primary/50 focus:border-primary'

const PIN_EMAIL_KEY = 'nadoo_pin_email'

function VkidAuthFooter() {
  return (
    <div className="space-y-3 pt-1">
      <div className="flex items-center gap-3">
        <div className="h-px flex-1 bg-white/10" />
        <div className="text-xs text-on-surface-variant">или</div>
        <div className="h-px flex-1 bg-white/10" />
      </div>
      <VkidOAuthList scheme={'dark' as Scheme} oauthList={['vkid' as OAuthName]} />
    </div>
  )
}

function normalizeEmailInput(value: string): string {
  return value.trim().toLowerCase()
}

async function navigateAfterAuth(
  navigate: ReturnType<typeof useNavigate>,
  setAuth: (token: string, email?: string, refresh?: string) => void,
  data: { access_token: string; refresh_token?: string },
  email: string,
  opts?: { setupPin?: boolean; setupPassword?: boolean; isChild?: boolean },
) {
  setAuth(data.access_token, email, data.refresh_token)
  if (opts?.setupPassword) {
    navigate('/app/auth/set-password', { replace: true, state: { setupPinNext: true } })
    return
  }
  if (opts?.setupPin) {
    navigate('/app/auth/pin-setup', { replace: true, state: { isChild: opts.isChild } })
    return
  }
  const me = await api.get<{ date_of_birth?: string; child_account_mode?: boolean }>('/v1/users/me')
  const child =
    opts?.isChild ||
    me.child_account_mode ||
    (me.date_of_birth ? isChildAgeFromDob(me.date_of_birth) : false)
  navigate(child ? '/app/child/onboarding' : '/app/profile', { replace: true })
}

export default function RegisterRequest() {
  const [searchParams] = useSearchParams()
  const initialMode = searchParams.get('mode') === 'login' ? 'login' : 'register'
  const [mode, setMode] = useState<'login' | 'register'>(initialMode)
  const [loginWithPin, setLoginWithPin] = useState(false)
  const [firstName, setFirstName] = useState('')
  const [dateOfBirth, setDateOfBirth] = useState('')
  const [email, setEmail] = useState(() => {
    try {
      return localStorage.getItem(PIN_EMAIL_KEY) || ''
    } catch {
      return ''
    }
  })
  const [password, setPassword] = useState('')
  const [passwordConfirm, setPasswordConfirm] = useState('')
  const [pin, setPin] = useState('')
  const [consents, setConsents] = useState<RegistrationConsents>(EMPTY_REGISTRATION_CONSENTS)
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState('')
  const [info, setInfo] = useState('')
  const [devCodeHint, setDevCodeHint] = useState('')
  const navigate = useNavigate()
  const { setAuth } = useAuth()

  const setConsent = (key: keyof RegistrationConsents, value: boolean) =>
    setConsents((prev) => ({ ...prev, [key]: value }))

  const isChild = dateOfBirth ? isChildAgeFromDob(dateOfBirth) : false
  const requiredConsentsOk = registrationConsentsRequiredOk(consents, isChild)

  const submitLogin = async (e: React.FormEvent) => {
    e.preventDefault()
    setError('')
    setInfo('')
    setDevCodeHint('')
    const normalized = normalizeEmailInput(email)
    if (!normalized) {
      setError('Введите email')
      return
    }
    if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(normalized)) {
      setError('Некорректный email')
      return
    }
    setLoading(true)
    try {
      if (loginWithPin) {
        if (!/^\d{4}$/.test(pin.trim())) {
          setError('PIN — ровно 4 цифры')
          setLoading(false)
          return
        }
        const data = await api.post<{
          user_id: string
          access_token: string
          refresh_token?: string
        }>('/v1/auth/login-pin', { email: normalized, pin: pin.trim() })
        if (!data?.access_token) {
          setError('Не удалось войти')
          return
        }
        try {
          localStorage.setItem(PIN_EMAIL_KEY, normalized)
        } catch {
          /* ignore */
        }
        await navigateAfterAuth(navigate, setAuth, data, normalized)
        return
      }
      if (!password) {
        setError('Введите пароль')
        return
      }
      const data = await api.post<{
        user_id: string
        access_token: string
        refresh_token?: string
        has_pin?: boolean
      }>('/v1/auth/login-password', { email: normalized, password })
      if (!data?.access_token) {
        setError('Не удалось войти')
        return
      }
      if (data.has_pin) {
        try {
          localStorage.setItem(PIN_EMAIL_KEY, normalized)
        } catch {
          /* ignore */
        }
      }
      await navigateAfterAuth(navigate, setAuth, data, normalized)
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Не удалось войти')
    } finally {
      setLoading(false)
    }
  }

  const submitRegister = async (e: React.FormEvent) => {
    e.preventDefault()
    setError('')
    setInfo('')
    setDevCodeHint('')
    const normalized = normalizeEmailInput(email)
    if (!normalized) {
      setError('Введите email')
      return
    }
    if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(normalized)) {
      setError('Некорректный email')
      return
    }
    if (!password || password.length < 8) {
      setError('Пароль должен содержать не менее 8 символов')
      return
    }
    if (password !== passwordConfirm) {
      setError('Пароли не совпадают')
      return
    }
    if (!requiredConsentsOk) {
      setError('Подтвердите обязательные юридические согласия')
      return
    }
    if (!dateOfBirth.trim()) {
      setError('Укажите дату рождения')
      return
    }
    const dm = /^(\d{4})-(\d{2})-(\d{2})$/.exec(dateOfBirth.trim())
    if (!dm) {
      setError('Выберите день, месяц и год')
      return
    }
    const dobDate = new Date(Number(dm[1]), Number(dm[2]) - 1, Number(dm[3]))
    if (Number.isNaN(dobDate.getTime())) {
      setError('Некорректная дата рождения')
      return
    }
    setLoading(true)
    try {
      const res = await api.post<{
        expires_in?: number
        already_registered?: boolean
        has_password?: boolean
        dev_code?: string
      }>('/v1/auth/register-email-request', {
        email: normalized,
        firstName: firstName.trim() || undefined,
        dateOfBirth: dateOfBirth.trim(),
        isChild: isChildAgeFromDob(dateOfBirth),
        password,
      })
      if (res?.dev_code) setDevCodeHint(`Код для разработки: ${res.dev_code}`)
      if (res.already_registered) {
        setInfo('Этот email уже зарегистрирован — войдите с паролем.')
        setMode('login')
        return
      }
      navigate('/app/auth/register-confirm', {
        state: {
          email: normalized,
          firstName: firstName.trim(),
          dateOfBirth: dateOfBirth.trim(),
          isChild: isChildAgeFromDob(dateOfBirth),
          registrationConsents: consents,
          password,
        },
      })
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Ошибка запроса')
    } finally {
      setLoading(false)
    }
  }

  return (
    <div className="px-5 pt-6 pb-10 max-w-md mx-auto">
      <div className="glass-panel rounded-xl p-6 space-y-4">
        <div className="flex rounded-xl bg-surface-container-high p-1 gap-1">
          <button
            type="button"
            onClick={() => {
              setMode('login')
              setError('')
              setInfo('')
              setDevCodeHint('')
            }}
            className={`flex-1 py-2 rounded-lg text-sm font-bold transition-colors ${
              mode === 'login' ? 'bg-primary text-on-primary' : 'text-on-surface-variant'
            }`}
          >
            Вход
          </button>
          <button
            type="button"
            onClick={() => {
              setMode('register')
              setError('')
              setInfo('')
              setDevCodeHint('')
            }}
            className={`flex-1 py-2 rounded-lg text-sm font-bold transition-colors ${
              mode === 'register' ? 'bg-primary text-on-primary' : 'text-on-surface-variant'
            }`}
          >
            Регистрация
          </button>
        </div>

        {mode === 'login' ? (
          <>
            <div className="space-y-1">
              <h1 className="headline text-2xl font-extrabold text-on-surface">Вход</h1>
              <p className="text-sm text-on-surface-variant">
                {loginWithPin
                  ? 'Быстрый вход по email и 4-значному PIN.'
                  : 'Для зарегистрированных пользователей — email и пароль.'}
              </p>
            </div>

            <form onSubmit={submitLogin} className="space-y-3">
              <div>
                <label className="text-xs text-on-surface-variant block mb-1">Email</label>
                <input
                  type="email"
                  required
                  className={fieldClass}
                  value={email}
                  onChange={(e) => setEmail(e.target.value)}
                  placeholder="name@mail.ru"
                  autoComplete="email"
                />
              </div>
              {loginWithPin ? (
                <div>
                  <label className="text-xs text-on-surface-variant block mb-1">PIN (4 цифры)</label>
                  <input
                    required
                    className={`${fieldClass} text-center text-lg tracking-[0.5em] font-bold`}
                    value={pin}
                    onChange={(e) => setPin(e.target.value.replace(/\D/g, '').slice(0, 4))}
                    placeholder="••••"
                    maxLength={4}
                    inputMode="numeric"
                    autoComplete="one-time-code"
                  />
                </div>
              ) : (
                <div>
                  <label className="text-xs text-on-surface-variant block mb-1">Пароль</label>
                  <input
                    type="password"
                    required
                    className={fieldClass}
                    value={password}
                    onChange={(e) => setPassword(e.target.value)}
                    placeholder="Ваш пароль"
                    autoComplete="current-password"
                  />
                </div>
              )}
              {error && (
                <div className="rounded-lg border border-red-500/30 bg-red-500/10 p-3 text-sm text-red-300">
                  {error}
                </div>
              )}
              {info && (
                <div className="rounded-lg border border-primary/30 bg-primary/10 p-3 text-sm text-primary">
                  {info}
                </div>
              )}
              <GradientButton variant="cta" fullWidth disabled={loading} type="submit">
                {loading ? 'Входим…' : 'Войти'}
              </GradientButton>
              <div className="flex flex-wrap items-center justify-between gap-2 text-sm">
                <button
                  type="button"
                  className="text-primary font-semibold"
                  onClick={() => {
                    setLoginWithPin((v) => !v)
                    setError('')
                    setPin('')
                  }}
                >
                  {loginWithPin ? 'Войти по паролю' : 'Быстрый вход (PIN)'}
                </button>
                <Link to="/app/auth/forgot-password" className="text-on-surface-variant hover:text-primary">
                  Забыли пароль?
                </Link>
              </div>
              <VkidAuthFooter />
            </form>
          </>
        ) : (
          <>
            <div className="space-y-1">
              <h1 className="headline text-2xl font-extrabold text-on-surface">Регистрация</h1>
              <p className="text-sm text-on-surface-variant">
                Укажите email, имя, дату рождения и пароль. Дата рождения нужна для детского кабинета (до 14
                лет). Gmail и Apple (iCloud) недоступны — используйте Mail.ru, Yandex и др.
              </p>
            </div>

            <form onSubmit={submitRegister} className="space-y-3">
              <div>
                <label className="text-xs text-on-surface-variant block mb-1">Имя</label>
                <input
                  className={fieldClass}
                  value={firstName}
                  onChange={(e) => setFirstName(e.target.value)}
                  placeholder="Например: Алексей"
                  autoComplete="given-name"
                />
              </div>
              <div>
                <label className="text-xs text-on-surface-variant block mb-1">Дата рождения *</label>
                <RussianDateOfBirth value={dateOfBirth} onChange={setDateOfBirth} required />
                {dateOfBirth && isChildAgeFromDob(dateOfBirth) && (
                  <p className="text-[11px] text-secondary mt-1">
                    До 14 лет — после регистрации откроется детский кабинет.
                  </p>
                )}
              </div>
              <div>
                <label className="text-xs text-on-surface-variant block mb-1">Email *</label>
                <input
                  type="email"
                  required
                  className={fieldClass}
                  value={email}
                  onChange={(e) => setEmail(e.target.value)}
                  placeholder="name@mail.ru"
                  autoComplete="email"
                />
              </div>
              <div>
                <label className="text-xs text-on-surface-variant block mb-1">Пароль *</label>
                <input
                  type="password"
                  required
                  className={fieldClass}
                  value={password}
                  onChange={(e) => setPassword(e.target.value)}
                  placeholder="Не менее 8 символов"
                  autoComplete="new-password"
                  minLength={8}
                />
              </div>
              <div>
                <label className="text-xs text-on-surface-variant block mb-1">Повторите пароль *</label>
                <input
                  type="password"
                  required
                  className={fieldClass}
                  value={passwordConfirm}
                  onChange={(e) => setPasswordConfirm(e.target.value)}
                  placeholder="Ещё раз"
                  autoComplete="new-password"
                  minLength={8}
                />
              </div>
              <LegalConsentBlock consents={consents} onChange={setConsent} isChild={isChild} />
              {devCodeHint && <p className="text-[11px] text-secondary">{devCodeHint}</p>}
              {info && (
                <div className="rounded-lg border border-primary/30 bg-primary/10 p-3 text-sm text-primary">
                  {info}
                </div>
              )}
              {error && (
                <div className="rounded-lg border border-red-500/30 bg-red-500/10 p-3 text-sm text-red-300">
                  <Icon name="error_outline" size={16} className="mr-1 align-text-bottom" />
                  {error}
                </div>
              )}
              <GradientButton variant="cta" fullWidth disabled={loading || !requiredConsentsOk} type="submit">
                {loading ? 'Отправляем…' : 'Получить код на email'}
              </GradientButton>
              <VkidAuthFooter />
            </form>
          </>
        )}

        {mode === 'login' ? (
          <p className="text-center text-sm text-on-surface-variant">
            Впервые здесь?{' '}
            <button type="button" className="text-primary font-semibold" onClick={() => setMode('register')}>
              Зарегистрироваться
            </button>
          </p>
        ) : (
          <p className="text-center text-sm text-on-surface-variant">
            Уже есть аккаунт?{' '}
            <Link to="/app/auth/register-request?mode=login" className="text-primary font-semibold">
              Войти
            </Link>
          </p>
        )}
      </div>
    </div>
  )
}
