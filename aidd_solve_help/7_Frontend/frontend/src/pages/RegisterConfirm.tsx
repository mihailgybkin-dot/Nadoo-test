import { useState } from 'react'
import { useNavigate, useLocation } from 'react-router-dom'
import { api, useAuth } from '../auth'
import { RegistrationPhoneFields } from '../components/RegistrationPhoneFields'
import { LegalConsentBlock } from '../components/LegalConsentBlock'
import { buildFullPhone, parsePhoneToCountryAndNational } from '../lib/registrationCountries'
import {
  EMPTY_REGISTRATION_CONSENTS,
  postRegistrationConsents,
  registrationConsentsRequiredOk,
  type RegistrationConsents,
} from '../lib/legalConsents'
import { GradientButton } from '../ui/GradientButton'
import { Icon } from '../ui/Icon'

const fieldClass =
  'w-full bg-surface-container-highest text-on-surface border border-white/10 rounded-lg px-3 py-3 text-sm placeholder:text-on-surface-variant/40 focus:outline-none focus:ring-2 focus:ring-primary/50 focus:border-primary'

export default function RegisterConfirm() {
  const location = useLocation()
  const state = (location.state as {
    phone?: string
    firstName?: string
    dateOfBirth?: string
    isChild?: boolean
    registrationConsents?: RegistrationConsents
  } | null) ?? {}

  const initial = parsePhoneToCountryAndNational(state.phone ?? '')
  const [countryId, setCountryId] = useState(initial.countryId)
  const [national, setNational] = useState(initial.national)
  const [firstName, setFirstName] = useState(state.firstName ?? '')
  const [code, setCode] = useState('')
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState('')
  const [consents, setConsents] = useState<RegistrationConsents>(
    () => state.registrationConsents ?? EMPTY_REGISTRATION_CONSENTS,
  )
  const { setAuth } = useAuth()
  const navigate = useNavigate()

  const setConsent = (key: keyof RegistrationConsents, value: boolean) =>
    setConsents((prev) => ({ ...prev, [key]: value }))

  const requiredOk = registrationConsentsRequiredOk(consents)

  const submit = async (e: React.FormEvent) => {
    e.preventDefault()
    setError('')
    if (!requiredOk) {
      setError('Подтвердите обязательные согласия')
      return
    }
    if (!national.trim()) {
      setError('Введите номер телефона')
      return
    }
    if (countryId === 'RU' && national.length !== 10) {
      setError('Российский номер: 10 цифр после +7')
      return
    }
    if (countryId === 'KG' && national.length !== 9) {
      setError('Номер Кыргызстана: 9 цифр после +996')
      return
    }
    const phone = buildFullPhone(countryId, national)
    setLoading(true)
    try {
      const data = await api.post<{ user_id: string; access_token: string }>('/v1/auth/register-confirm', {
        phone,
        code,
        firstName: firstName.trim() || undefined,
        dateOfBirth: state.dateOfBirth?.trim() || undefined,
      })
      if (data?.access_token) {
        setAuth(data.access_token, phone || undefined)
        try {
          await postRegistrationConsents(consents)
        } catch {
          /* consents best-effort after register */
        }
        if (state.isChild) {
          navigate('/app/child/onboarding', { replace: true })
        } else {
          navigate('/app/profile')
        }
      }
    } catch (err) {
      const msg = err instanceof Error ? err.message : 'Неверный или истёкший код'
      setError(msg)
    } finally {
      setLoading(false)
    }
  }

  return (
    <div className="px-5 pt-6 pb-10 max-w-md mx-auto">
      <div className="glass-panel rounded-xl p-6 space-y-4">
        <h1 className="headline text-2xl font-extrabold text-on-surface">Подтверждение регистрации</h1>
        <form onSubmit={submit} className="space-y-3">
          <div>
            <label className="text-xs text-on-surface-variant block mb-1">Имя</label>
            <input className={fieldClass} value={firstName} onChange={(e) => setFirstName(e.target.value)} />
          </div>

          <RegistrationPhoneFields
            countryId={countryId}
            national={national}
            onCountryIdChange={setCountryId}
            onNationalChange={setNational}
          />

          <div>
            <label className="text-xs text-on-surface-variant block mb-1">Код из SMS</label>
            <input
              required
              className={`${fieldClass} text-center text-lg tracking-[0.5em] font-bold`}
              value={code}
              onChange={(e) => setCode(e.target.value)}
              placeholder="000000"
              maxLength={6}
              inputMode="numeric"
            />
          </div>

          <LegalConsentBlock consents={consents} onChange={setConsent} />

          {error && (
            <div className="rounded-lg border border-red-500/30 bg-red-500/10 p-3 text-sm text-red-300">
              <Icon name="error_outline" size={16} className="mr-1 align-text-bottom" />
              {error}
            </div>
          )}

          <GradientButton variant="cta" fullWidth disabled={loading || !requiredOk} type="submit">
            {loading ? 'Подтверждаем…' : 'Подтвердить'}
          </GradientButton>
        </form>
      </div>
    </div>
  )
}
