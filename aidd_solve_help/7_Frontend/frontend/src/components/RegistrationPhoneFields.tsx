import { useTranslation } from 'react-i18next'
import {
  REGISTRATION_COUNTRIES,
  buildFullPhone,
  digitsOnly,
  getCountryById,
} from '../lib/registrationCountries'

const fieldClass =
  'w-full bg-surface-container-highest text-on-surface border border-white/10 rounded-lg px-3 py-3 text-sm placeholder:text-on-surface-variant/40 focus:outline-none focus:ring-2 focus:ring-primary/50 focus:border-primary'

function maxNationalDigits(countryId: string): number {
  return countryId === 'KG' ? 9 : 10
}

type Props = {
  countryId: string
  national: string
  onCountryIdChange: (id: string) => void
  onNationalChange: (digits: string) => void
}

/** Выбор страны (код) + ввод национальной части номера. */
export function RegistrationPhoneFields({
  countryId,
  national,
  onCountryIdChange,
  onNationalChange,
}: Props) {
  const { t } = useTranslation()
  const dial = getCountryById(countryId)?.dial ?? '+7'
  const maxLen = maxNationalDigits(countryId)
  const placeholder = countryId === 'KG' ? '555 123 456' : '900 123 45 67'

  return (
    <div className="space-y-2">
      <label className="text-xs text-on-surface-variant block">{t('ui.country')}</label>
      <select
        className={fieldClass}
        value={countryId}
        onChange={(e) => {
          onCountryIdChange(e.target.value)
          onNationalChange('')
        }}
      >
        {REGISTRATION_COUNTRIES.map((c) => (
          <option key={c.id} value={c.id}>
            {c.name} ({c.dial})
          </option>
        ))}
      </select>

      <label className="text-xs text-on-surface-variant block">{t('ui.phone')}</label>
      <div className="flex gap-2 items-stretch">
        <span
          className="shrink-0 flex items-center px-3 rounded-lg border border-white/10 bg-surface-container-high text-on-surface text-sm font-bold tabular-nums"
          style={{ minWidth: '3.25rem' }}
        >
          {dial}
        </span>
        <input
          type="tel"
          inputMode="numeric"
          autoComplete="tel-national"
          required
          maxLength={maxLen}
          className={`${fieldClass} flex-1 min-w-0`}
          value={national}
          onChange={(e) => {
            const next = digitsOnly(e.target.value).slice(0, maxLen)
            onNationalChange(next)
          }}
          placeholder={placeholder}
          aria-label={t('ui.phoneNationalAria')}
        />
      </div>
      <p className="text-[11px] text-on-surface-variant leading-snug">
        {t('ui.fullPhone')}{' '}
        <span className="font-mono font-semibold text-on-surface/90">
          {national ? buildFullPhone(countryId, national) : dial}
        </span>
      </p>
    </div>
  )
}
