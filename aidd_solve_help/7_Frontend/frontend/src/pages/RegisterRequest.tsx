import { useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { api } from '../auth'
import { RegistrationPhoneFields } from '../components/RegistrationPhoneFields'
import { buildFullPhone } from '../lib/registrationCountries'
import { isUnder16FromDob } from '../lib/childProfile'
import { RussianDateOfBirth } from '../components/RussianDateOfBirth'
import { LegalConsentBlock } from '../components/LegalConsentBlock'
import {
  EMPTY_REGISTRATION_CONSENTS,
  registrationConsentsRequiredOk,
  type RegistrationConsents,
} from '../lib/legalConsents'
import { GradientButton } from '../ui/GradientButton'
import { Icon } from '../ui/Icon'

const fieldClass =
  'w-full bg-surface-container-highest text-on-surface border border-white/10 rounded-lg px-3 py-3 text-sm placeholder:text-on-surface-variant/40 focus:outline-none focus:ring-2 focus:ring-primary/50 focus:border-primary'

export default function RegisterRequest() {
  const [firstName, setFirstName] = useState('')
  const [dateOfBirth, setDateOfBirth] = useState('')
  const [countryId, setCountryId] = useState('RU')
  const [national, setNational] = useState('')
  const [consents, setConsents] = useState<RegistrationConsents>(EMPTY_REGISTRATION_CONSENTS)
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState('')
  const navigate = useNavigate()

  const setConsent = (key: keyof RegistrationConsents, value: boolean) =>
    setConsents((prev) => ({ ...prev, [key]: value }))

  const requiredConsentsOk = registrationConsentsRequiredOk(consents)

  const submit = async (e: React.FormEvent) => {
    e.preventDefault()
    setError('')
    if (!national.trim()) {
      setError('Введите номер телефона')
      return
    }
    if (countryId === 'RU' && national.length !== 10) {
      setError('Российский номер: 10 цифр после +7 (например, 9001234567)')
      return
    }
    if (countryId === 'KG' && national.length !== 9) {
      setError('Номер Кыргызстана: 9 цифр после +996')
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
    const phone = buildFullPhone(countryId, national)
    setLoading(true)
    try {
      await api.post<{ expires_in?: number }>('/v1/auth/register-request', {
        phone,
        firstName: firstName.trim() || undefined,
      })
      navigate('/app/auth/register-confirm', {
        state: {
          phone,
          firstName: firstName.trim(),
          dateOfBirth: dateOfBirth.trim(),
          isChild: isUnder16FromDob(dateOfBirth),
          registrationConsents: consents,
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
        <div className="space-y-1">
          <h1 className="headline text-2xl font-extrabold text-on-surface">Регистрация</h1>
          <p className="text-sm text-on-surface-variant">
            Единая регистрация для всех. Дата рождения нужна для детского кабинета (до 16 лет).
          </p>
        </div>

        <form onSubmit={submit} className="space-y-3">
          <div>
            <label className="text-xs text-on-surface-variant block mb-1">Имя</label>
            <input
              className={fieldClass}
              value={firstName}
              onChange={(e) => setFirstName(e.target.value)}
              placeholder="Например: Алексей"
            />
          </div>

          <div>
            <label className="text-xs text-on-surface-variant block mb-1">Дата рождения *</label>
            <RussianDateOfBirth value={dateOfBirth} onChange={setDateOfBirth} required />
            {dateOfBirth && isUnder16FromDob(dateOfBirth) && (
              <p className="text-[11px] text-secondary mt-1">
                До 16 лет — после регистрации откроется только детский кабинет (задания от родителя, маркет, кошелёк).
              </p>
            )}
          </div>

          <RegistrationPhoneFields
            countryId={countryId}
            national={national}
            onCountryIdChange={setCountryId}
            onNationalChange={setNational}
          />

          <LegalConsentBlock consents={consents} onChange={setConsent} />

          {error && (
            <div className="rounded-lg border border-red-500/30 bg-red-500/10 p-3 text-sm text-red-300">
              <Icon name="error_outline" size={16} className="mr-1 align-text-bottom" />
              {error}
            </div>
          )}

          <GradientButton variant="cta" fullWidth disabled={loading || !requiredConsentsOk} type="submit">
            {loading ? 'Отправляем…' : 'Получить код'}
          </GradientButton>
        </form>
      </div>
    </div>
  )
}
