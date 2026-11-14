import { useState } from 'react'
import { Link, useNavigate, useLocation } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { api, useAuth } from '../auth'
import { GradientButton } from '../ui/GradientButton'
import { Icon } from '../ui/Icon'

const fieldClass =
  'w-full bg-surface-container-highest text-on-surface border border-white/10 rounded-lg px-3 py-3 text-sm placeholder:text-on-surface-variant/40 focus:outline-none focus:ring-2 focus:ring-primary/50 focus:border-primary'

type Step = 'email' | 'code'

export default function ForgotPassword() {
  const { t } = useTranslation()
  const location = useLocation()
  const initialEmail = (location.state as { email?: string } | null)?.email ?? ''
  const [step, setStep] = useState<Step>('email')
  const [email, setEmail] = useState(initialEmail)
  const [code, setCode] = useState('')
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState('')
  const [devCodeHint, setDevCodeHint] = useState('')
  const { setAuth } = useAuth()
  const navigate = useNavigate()

  const requestCode = async (e: React.FormEvent) => {
    e.preventDefault()
    setError('')
    setDevCodeHint('')
    const normalized = email.trim().toLowerCase()
    if (!normalized) {
      setError(t('auth.enterEmail'))
      return
    }
    setLoading(true)
    try {
      const res = await api.post<{ expires_in?: number; dev_code?: string }>(
        '/v1/auth/forgot-password-request',
        { email: normalized },
      )
      if (res?.dev_code) setDevCodeHint(t('auth.devCode', { code: res.dev_code }))
      setStep('code')
    } catch (err) {
      setError(err instanceof Error ? err.message : t('auth.sendCodeFailed'))
    } finally {
      setLoading(false)
    }
  }

  const confirmCode = async (e: React.FormEvent) => {
    e.preventDefault()
    setError('')
    const normalized = email.trim().toLowerCase()
    setLoading(true)
    try {
      const data = await api.post<{
        access_token: string
        refresh_token?: string
        password_setup_required?: boolean
      }>('/v1/auth/forgot-password-confirm', { email: normalized, code })
      if (!data?.access_token) {
        setError(t('auth.loginFailed'))
        return
      }
      setAuth(data.access_token, normalized, data.refresh_token)
      navigate('/app/auth/set-password', { replace: true, state: { fromForgot: true } })
    } catch (err) {
      setError(err instanceof Error ? err.message : t('auth.invalidOrExpiredCode'))
    } finally {
      setLoading(false)
    }
  }

  return (
    <div className="px-5 pt-6 pb-10 max-w-md mx-auto">
      <div className="glass-panel rounded-xl p-6 space-y-4">
        <div className="space-y-1">
          <h1 className="headline text-2xl font-extrabold text-on-surface">{t('auth.forgotTitle')}</h1>
          <p className="text-sm text-on-surface-variant">
            {step === 'email' ? t('auth.forgotHintEmail') : t('auth.forgotHintCode')}
          </p>
        </div>

        {step === 'email' ? (
          <form onSubmit={requestCode} className="space-y-3">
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
            {devCodeHint && <p className="text-[11px] text-secondary">{devCodeHint}</p>}
            {error && (
              <div className="rounded-lg border border-red-500/30 bg-red-500/10 p-3 text-sm text-red-300">
                <Icon name="error_outline" size={16} className="mr-1 align-text-bottom" />
                {error}
              </div>
            )}
            <GradientButton variant="cta" fullWidth disabled={loading} type="submit">
              {loading ? t('auth.sending') : t('auth.getCode')}
            </GradientButton>
          </form>
        ) : (
          <form onSubmit={confirmCode} className="space-y-3">
            <div>
              <label className="text-xs text-on-surface-variant block mb-1">{t('auth.email')}</label>
              <input type="email" className={fieldClass} value={email} readOnly />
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
            {devCodeHint && <p className="text-[11px] text-secondary">{devCodeHint}</p>}
            {error && (
              <div className="rounded-lg border border-red-500/30 bg-red-500/10 p-3 text-sm text-red-300">
                <Icon name="error_outline" size={16} className="mr-1 align-text-bottom" />
                {error}
              </div>
            )}
            <GradientButton variant="cta" fullWidth disabled={loading} type="submit">
              {loading ? t('auth.checking') : t('auth.loginByCode')}
            </GradientButton>
            <button
              type="button"
              className="w-full text-sm text-on-surface-variant"
              onClick={() => {
                setStep('email')
                setCode('')
                setError('')
              }}
            >
              {t('auth.otherEmail')}
            </button>
          </form>
        )}

        <p className="text-center text-sm text-on-surface-variant">
          {t('auth.rememberedPassword')}{' '}
          <Link to="/app/auth/register-request?mode=login" className="text-primary font-semibold">
            {t('auth.submitLogin')}
          </Link>
        </p>
      </div>
    </div>
  )
}
