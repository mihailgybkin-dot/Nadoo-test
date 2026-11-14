import { useState } from 'react'
import { useNavigate, useLocation } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { api, useAuth } from '../auth'
import { isChildAgeFromDob } from '../lib/childProfile'
import { GradientButton } from '../ui/GradientButton'
import { Icon } from '../ui/Icon'

const fieldClass =
  'w-full bg-surface-container-highest text-on-surface border border-white/10 rounded-lg px-3 py-3 text-sm placeholder:text-on-surface-variant/40 focus:outline-none focus:ring-2 focus:ring-primary/50 focus:border-primary'

const PIN_EMAIL_KEY = 'nadoo_pin_email'

export default function PinSetup() {
  const { t } = useTranslation()
  const location = useLocation()
  const state = (location.state as { isChild?: boolean } | null) ?? {}
  const [wantPin, setWantPin] = useState<boolean | null>(null)
  const [pin, setPin] = useState('')
  const [pinConfirm, setPinConfirm] = useState('')
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState('')
  const navigate = useNavigate()
  const { phone } = useAuth()

  const finish = async () => {
    const me = await api.get<{ date_of_birth?: string; child_account_mode?: boolean }>('/v1/users/me')
    const child =
      state.isChild ||
      me.child_account_mode ||
      (me.date_of_birth ? isChildAgeFromDob(me.date_of_birth) : false)
    navigate(child ? '/app/child/onboarding' : '/app/profile', { replace: true })
  }

  const skip = async () => {
    setLoading(true)
    setError('')
    try {
      await finish()
    } catch {
      navigate('/app/profile', { replace: true })
    } finally {
      setLoading(false)
    }
  }

  const savePin = async (e: React.FormEvent) => {
    e.preventDefault()
    setError('')
    if (!/^\d{4}$/.test(pin)) {
      setError(t('auth.pinMustBeFour'))
      return
    }
    if (pin !== pinConfirm) {
      setError(t('auth.pinMismatch'))
      return
    }
    setLoading(true)
    try {
      await api.post('/v1/auth/pin/set', { pin })
      if (phone) {
        try {
          localStorage.setItem(PIN_EMAIL_KEY, phone)
        } catch {
          /* ignore */
        }
      }
      await finish()
    } catch (err) {
      setError(err instanceof Error ? err.message : t('auth.savePinFailed'))
    } finally {
      setLoading(false)
    }
  }

  return (
    <div className="px-5 pt-6 pb-10 max-w-md mx-auto">
      <div className="glass-panel rounded-xl p-6 space-y-4">
        <div className="space-y-1">
          <h1 className="headline text-2xl font-extrabold text-on-surface">{t('auth.pinSetupTitle')}</h1>
          <p className="text-sm text-on-surface-variant">{t('auth.pinSetupHint')}</p>
        </div>

        {wantPin === null && (
          <div className="space-y-3">
            <GradientButton variant="cta" fullWidth disabled={loading} type="button" onClick={() => setWantPin(true)}>
              {t('auth.yesAddPin')}
            </GradientButton>
            <button
              type="button"
              disabled={loading}
              onClick={skip}
              className="w-full rounded-2xl border border-white/10 bg-white/[0.06] px-4 py-3 text-sm font-bold text-on-surface transition hover:bg-white/[0.1]"
            >
              {t('auth.noThanks')}
            </button>
          </div>
        )}

        {wantPin === true && (
          <form onSubmit={savePin} className="space-y-3">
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
                autoComplete="off"
              />
            </div>
            <div>
              <label className="text-xs text-on-surface-variant block mb-1">{t('auth.pinRepeat')}</label>
              <input
                required
                className={`${fieldClass} text-center text-lg tracking-[0.5em] font-bold`}
                value={pinConfirm}
                onChange={(e) => setPinConfirm(e.target.value.replace(/\D/g, '').slice(0, 4))}
                placeholder="••••"
                maxLength={4}
                inputMode="numeric"
                autoComplete="off"
              />
            </div>
            {error && (
              <div className="rounded-lg border border-red-500/30 bg-red-500/10 p-3 text-sm text-red-300">
                <Icon name="error_outline" size={16} className="mr-1 align-text-bottom" />
                {error}
              </div>
            )}
            <GradientButton variant="cta" fullWidth disabled={loading} type="submit">
              {loading ? t('auth.savingPassword') : t('auth.savePin')}
            </GradientButton>
            <button type="button" className="w-full text-sm text-on-surface-variant" onClick={skip} disabled={loading}>
              {t('auth.skip')}
            </button>
          </form>
        )}
      </div>
    </div>
  )
}
