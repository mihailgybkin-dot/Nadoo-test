import { useState } from 'react'
import { Link, useNavigate, useLocation } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { api, useAuth } from '../auth'
import { LegalConsentBlock } from '../components/LegalConsentBlock'
import {
  EMPTY_REGISTRATION_CONSENTS,
  registrationConsentsPayload,
  registrationConsentsRequiredOk,
  type RegistrationConsents,
} from '../lib/legalConsents'
import { trackRegistration } from '../lib/analytics'
import { GradientButton } from '../ui/GradientButton'
import { Icon } from '../ui/Icon'

const fieldClass =
  'w-full bg-surface-container-highest text-on-surface border border-white/10 rounded-lg px-3 py-3 text-sm placeholder:text-on-surface-variant/40 focus:outline-none focus:ring-2 focus:ring-primary/50 focus:border-primary'

export default function RegisterConfirm() {
  const { t } = useTranslation()
  const location = useLocation()
  const state = (location.state as {
    email?: string
    firstName?: string
    dateOfBirth?: string
    isChild?: boolean
    password?: string
    registrationConsents?: RegistrationConsents
  } | null) ?? {}

  const [email, setEmail] = useState(state.email ?? '')
  const [firstName, setFirstName] = useState(state.firstName ?? '')
  const [code, setCode] = useState('')
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState('')
  const [consents, setConsents] = useState<RegistrationConsents>(
    () => state.registrationConsents ?? EMPTY_REGISTRATION_CONSENTS,
  )
  const { setAuth } = useAuth()
  const navigate = useNavigate()

  const isChild = !!state.isChild
  const setConsent = (key: keyof RegistrationConsents, value: boolean) =>
    setConsents((prev) => ({ ...prev, [key]: value }))

  const requiredOk = registrationConsentsRequiredOk(consents, isChild)

  const submit = async (e: React.FormEvent) => {
    e.preventDefault()
    setError('')
    if (!requiredOk) {
      setError(isChild ? t('auth.confirmChildPrivacy') : t('auth.confirmRequiredConsents'))
      return
    }
    const normalized = email.trim().toLowerCase()
    if (!normalized) {
      setError(t('auth.enterEmail'))
      return
    }
    setLoading(true)
    try {
      const data = await api.post<{ user_id: string; access_token: string; refresh_token?: string }>(
        '/v1/auth/register-email-confirm',
        {
          email: normalized,
          code,
          firstName: firstName.trim() || undefined,
          dateOfBirth: state.dateOfBirth?.trim() || undefined,
          isChild,
          password: state.password || undefined,
          consents: registrationConsentsPayload(consents),
        },
      )
      if (data?.access_token) {
        setAuth(data.access_token, normalized, data.refresh_token)
        trackRegistration()
        navigate('/app/auth/pin-setup', { replace: true, state: { isChild } })
      }
    } catch (err) {
      const msg = err instanceof Error ? err.message : t('auth.invalidOrExpiredCode')
      setError(msg)
    } finally {
      setLoading(false)
    }
  }

  return (
    <div className="px-5 pt-6 pb-10 max-w-md mx-auto">
      <div className="glass-panel rounded-xl p-6 space-y-4">
        <h1 className="headline text-2xl font-extrabold text-on-surface">{t('auth.confirmTitle')}</h1>
        <p className="text-sm text-on-surface-variant">{t('auth.confirmHint')}</p>
        <form onSubmit={submit} className="space-y-3">
          <div>
            <label className="text-xs text-on-surface-variant block mb-1">{t('auth.firstName')}</label>
            <input className={fieldClass} value={firstName} onChange={(e) => setFirstName(e.target.value)} />
          </div>

          <div>
            <label className="text-xs text-on-surface-variant block mb-1">{t('auth.email')}</label>
            <input
              type="email"
              required
              className={fieldClass}
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              autoComplete="email"
            />
          </div>

          <div>
            <label className="text-xs text-on-surface-variant block mb-1">{t('auth.codeFromEmail')}</label>
            <input
              required
              className={`${fieldClass} text-center text-lg tracking-[0.5em] font-bold`}
              value={code}
              onChange={(e) => setCode(e.target.value)}
              placeholder="000000"
              maxLength={8}
              inputMode="numeric"
            />
          </div>

          <LegalConsentBlock consents={consents} onChange={setConsent} isChild={isChild} />

          {error && (
            <div className="rounded-lg border border-red-500/30 bg-red-500/10 p-3 text-sm text-red-300">
              <Icon name="error_outline" size={16} className="mr-1 align-text-bottom" />
              {error}
            </div>
          )}

          <GradientButton variant="cta" fullWidth disabled={loading || !requiredOk} type="submit">
            {loading ? t('auth.confirming') : t('auth.confirmSubmit')}
          </GradientButton>
        </form>
        <p className="text-center text-sm text-on-surface-variant">
          {t('auth.alreadyRegisteredLink')}{' '}
          <Link to="/app/auth/register-request?mode=login" className="text-primary font-semibold">
            {t('auth.loginWithPasswordLink')}
          </Link>
        </p>
      </div>
    </div>
  )
}
