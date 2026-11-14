import { useState } from 'react'
import { Link, useNavigate, useSearchParams } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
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
import { VkidOneTap } from '../components/VkidOneTap'
import type { Scheme } from '@vkid/sdk'

const fieldClass =
  'w-full bg-surface-container-highest text-on-surface border border-white/10 rounded-lg px-3 py-3 text-sm placeholder:text-on-surface-variant/40 focus:outline-none focus:ring-2 focus:ring-primary/50 focus:border-primary'

const PIN_EMAIL_KEY = 'nadoo_pin_email'

function VkidAuthFooter() {
  const { t } = useTranslation()
  return (
    <div className="space-y-3 pt-1">
      <div className="flex items-center gap-3">
        <div className="h-px flex-1 bg-white/10" />
        <div className="text-xs text-on-surface-variant">{t('auth.or')}</div>
        <div className="h-px flex-1 bg-white/10" />
      </div>
      <div className="flex justify-center">
        <VkidOneTap scheme={'dark' as Scheme} showAlternativeLogin={false} />
      </div>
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
  const { t } = useTranslation()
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
      setError(t('auth.enterEmail'))
      return
    }
    if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(normalized)) {
      setError(t('auth.invalidEmail'))
      return
    }
    setLoading(true)
    try {
      if (loginWithPin) {
        if (!/^\d{4}$/.test(pin.trim())) {
          setError(t('auth.pinFourDigits'))
          setLoading(false)
          return
        }
        const data = await api.post<{
          user_id: string
          access_token: string
          refresh_token?: string
        }>('/v1/auth/login-pin', { email: normalized, pin: pin.trim() })
        if (!data?.access_token) {
          setError(t('auth.loginFailed'))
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
        setError(t('auth.enterPassword'))
        return
      }
      const data = await api.post<{
        user_id: string
        access_token: string
        refresh_token?: string
        has_pin?: boolean
      }>('/v1/auth/login-password', { email: normalized, password })
      if (!data?.access_token) {
        setError(t('auth.loginFailed'))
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
      setError(err instanceof Error ? err.message : t('auth.loginFailed'))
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
      setError(t('auth.enterEmail'))
      return
    }
    if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(normalized)) {
      setError(t('auth.invalidEmail'))
      return
    }
    if (!password || password.length < 8) {
      setError(t('auth.passwordMinLength'))
      return
    }
    if (password !== passwordConfirm) {
      setError(t('auth.passwordsMismatch'))
      return
    }
    if (!requiredConsentsOk) {
      setError(t('auth.confirmLegalRequired'))
      return
    }
    if (!dateOfBirth.trim()) {
      setError(t('auth.enterDob'))
      return
    }
    const dm = /^(\d{4})-(\d{2})-(\d{2})$/.exec(dateOfBirth.trim())
    if (!dm) {
      setError(t('auth.selectDayMonthYear'))
      return
    }
    const dobDate = new Date(Number(dm[1]), Number(dm[2]) - 1, Number(dm[3]))
    if (Number.isNaN(dobDate.getTime())) {
      setError(t('auth.invalidDob'))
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
      if (res?.dev_code) setDevCodeHint(t('auth.devCode', { code: res.dev_code }))
      if (res.already_registered) {
        setInfo(t('auth.alreadyRegistered'))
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
      setError(err instanceof Error ? err.message : t('auth.requestError'))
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
            {t('auth.login')}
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
            {t('auth.register')}
          </button>
        </div>

        {mode === 'login' ? (
          <>
            <div className="space-y-1">
              <h1 className="headline text-2xl font-extrabold text-on-surface">{t('auth.loginTitle')}</h1>
              <p className="text-sm text-on-surface-variant">
                {loginWithPin ? t('auth.loginHintPin') : t('auth.loginHintPassword')}
              </p>
            </div>

            <form onSubmit={submitLogin} className="space-y-3">
              <div>
                <label className="text-xs text-on-surface-variant block mb-1">{t('auth.email')}</label>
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
                  <label className="text-xs text-on-surface-variant block mb-1">{t('auth.pinLabel')}</label>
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
                  <label className="text-xs text-on-surface-variant block mb-1">{t('auth.password')}</label>
                  <input
                    type="password"
                    required
                    className={fieldClass}
                    value={password}
                    onChange={(e) => setPassword(e.target.value)}
                    placeholder={t('auth.placeholderPassword')}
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
                {loading ? t('auth.submittingLogin') : t('auth.submitLogin')}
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
                  {loginWithPin ? t('auth.loginWithPassword') : t('auth.quickPinLogin')}
                </button>
                <Link to="/app/auth/forgot-password" className="text-on-surface-variant hover:text-primary">
                  {t('auth.forgotPassword')}
                </Link>
              </div>
              <VkidAuthFooter />
            </form>
          </>
        ) : (
          <>
            <div className="space-y-1">
              <h1 className="headline text-2xl font-extrabold text-on-surface">{t('auth.registerTitle')}</h1>
            </div>

            <form onSubmit={submitRegister} className="space-y-3">
              <div>
                <label className="text-xs text-on-surface-variant block mb-1">{t('auth.firstName')}</label>
                <input
                  className={fieldClass}
                  value={firstName}
                  onChange={(e) => setFirstName(e.target.value)}
                  placeholder={t('auth.placeholderName')}
                  autoComplete="given-name"
                />
              </div>
              <div>
                <label className="text-xs text-on-surface-variant block mb-1">{t('auth.dobRequired')}</label>
                <RussianDateOfBirth value={dateOfBirth} onChange={setDateOfBirth} required />
                {dateOfBirth && isChildAgeFromDob(dateOfBirth) && (
                  <p className="text-[11px] text-secondary mt-1">{t('auth.childCabinetHint')}</p>
                )}
              </div>
              <div>
                <label className="text-xs text-on-surface-variant block mb-1">{t('auth.emailRequired')}</label>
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
                <label className="text-xs text-on-surface-variant block mb-1">{t('auth.passwordRequired')}</label>
                <input
                  type="password"
                  required
                  className={fieldClass}
                  value={password}
                  onChange={(e) => setPassword(e.target.value)}
                  placeholder={t('auth.placeholderPasswordMin')}
                  autoComplete="new-password"
                  minLength={8}
                />
              </div>
              <div>
                <label className="text-xs text-on-surface-variant block mb-1">{t('auth.passwordConfirm')}</label>
                <input
                  type="password"
                  required
                  className={fieldClass}
                  value={passwordConfirm}
                  onChange={(e) => setPasswordConfirm(e.target.value)}
                  placeholder={t('auth.placeholderPasswordAgain')}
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
                {loading ? t('auth.submittingRegister') : t('auth.submitRegister')}
              </GradientButton>
              <VkidAuthFooter />
            </form>
          </>
        )}

        {mode === 'login' ? (
          <p className="text-center text-sm text-on-surface-variant">
            {t('auth.firstTimeHere')}{' '}
            <button type="button" className="text-primary font-semibold" onClick={() => setMode('register')}>
              {t('auth.signUp')}
            </button>
          </p>
        ) : (
          <p className="text-center text-sm text-on-surface-variant">
            {t('auth.alreadyHaveAccount')}{' '}
            <Link to="/app/auth/register-request?mode=login" className="text-primary font-semibold">
              {t('auth.submitLogin')}
            </Link>
          </p>
        )}
      </div>
    </div>
  )
}
