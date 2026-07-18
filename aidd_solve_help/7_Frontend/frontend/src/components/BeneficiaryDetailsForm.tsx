import { useCallback, useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { api, resolveApiBaseUrl } from '../auth'
import { ensureValidAccessToken } from '../lib/authSession'
import { getTokenSync } from '../lib/authStorage'
import { GradientButton } from '../ui/GradientButton'
import { findLegalDoc, legalDocViewPath } from '../lib/legalDocs'

type BeneficiaryStatus = {
  registered: boolean
  status: string
  can_receive_payouts: boolean
  message?: string
  inn?: string
  last_error?: string
  payout_type?: string
}

type Profile = {
  first_name?: string
  last_name?: string
  email?: string
  phone?: string
  wallet_card_last4?: string
  wallet_card_attached?: boolean
}

export type BeneficiaryFormMode = 'full' | 'inn' | 'payout'

type Props = {
  embedded?: boolean
  /** inn — только ИНН; payout — реквизиты выплат; full — всё сразу */
  mode?: BeneficiaryFormMode
  /** ИНН с предыдущего шага (для mode=payout) */
  innValue?: string
  onInnReady?: (inn: string) => void
  onPayoutSaved?: () => void
}

const INN_DRAFT_KEY = 'nadoo_verification_inn_draft'

export function readInnDraft(): string {
  try {
    return (sessionStorage.getItem(INN_DRAFT_KEY) || '').replace(/\D/g, '').slice(0, 12)
  } catch {
    return ''
  }
}

export function writeInnDraft(inn: string) {
  try {
    sessionStorage.setItem(INN_DRAFT_KEY, inn.replace(/\D/g, '').slice(0, 12))
  } catch {
    /* ignore */
  }
}

export function BeneficiaryDetailsForm({
  embedded = false,
  mode = 'full',
  innValue,
  onInnReady,
  onPayoutSaved,
}: Props) {
  const [status, setStatus] = useState<BeneficiaryStatus | null>(null)
  const [profile, setProfile] = useState<Profile | null>(null)
  const [loading, setLoading] = useState(true)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const [success, setSuccess] = useState<string | null>(null)

  const [inn, setInn] = useState(() => (innValue || readInnDraft()).replace(/\D/g, '').slice(0, 12))
  const [payoutType, setPayoutType] = useState<'sbp' | 'card' | 'account'>('account')
  const [accountNumber, setAccountNumber] = useState('')
  const [bankBic, setBankBic] = useState('')
  const [bankCorrAccount, setBankCorrAccount] = useState('')
  const [bankName, setBankName] = useState('')
  const [destination, setDestination] = useState('')

  const privacyDoc = findLegalDoc('privacy_policy')

  const reload = useCallback(async () => {
    setLoading(true)
    try {
      const [st, me] = await Promise.all([
        api.get<BeneficiaryStatus>('/v1/wallet/beneficiary/status').catch(() => null),
        api.get<Profile>('/v1/users/me').catch(() => null),
      ])
      setStatus(st)
      setProfile(me)
      if (me?.phone) setDestination((d) => d || me.phone || '')
    } finally {
      setLoading(false)
    }
  }, [])

  useEffect(() => {
    void reload()
  }, [reload])

  useEffect(() => {
    if (innValue) setInn(innValue.replace(/\D/g, '').slice(0, 12))
  }, [innValue])

  const displayName = [profile?.last_name, profile?.first_name].filter(Boolean).join(' ') || '—'
  const phone = profile?.phone?.trim() || '—'
  const email = profile?.email?.trim() || '—'

  const setInnDigits = (raw: string) => {
    const digits = raw.replace(/\D/g, '').slice(0, 12)
    setInn(digits)
    writeInnDraft(digits)
  }

  const submitPayout = async () => {
    setBusy(true)
    setError(null)
    setSuccess(null)
    try {
      await ensureValidAccessToken(getTokenSync(), resolveApiBaseUrl())
      const innDigits = (innValue || inn || readInnDraft()).replace(/\D/g, '').slice(0, 12)
      if (innDigits.length !== 10 && innDigits.length !== 12) {
        setError('ИНН должен содержать 10 или 12 цифр')
        setBusy(false)
        return
      }
      const body: Record<string, string> = {
        inn: innDigits,
        payout_type: payoutType,
        last_name: profile?.last_name?.trim() || '',
        first_name: profile?.first_name?.trim() || '',
        phone: profile?.phone?.trim() || '',
        email: profile?.email?.trim() || '',
      }
      if (payoutType === 'account') {
        body.account_number = accountNumber.replace(/\D/g, '').slice(0, 20)
        body.bank_bic = bankBic.replace(/\D/g, '').slice(0, 9)
        body.bank_corr_account = bankCorrAccount.replace(/\D/g, '').slice(0, 20)
        body.bank_name = bankName.trim()
      } else if (payoutType === 'card') {
        body.payout_destination =
          destination.trim() || (profile?.wallet_card_last4 ? profile.wallet_card_last4 : '')
      } else {
        body.payout_destination = destination.trim() || profile?.phone?.trim() || ''
      }
      const res = await api.post<{ ok?: boolean; message?: string; error?: string }>(
        '/v1/wallet/beneficiary/register',
        body,
      )
      if (res.error) {
        setError(res.message || res.error)
        return
      }
      if (res.message) setSuccess(res.message)
      writeInnDraft(innDigits)
      await reload()
      onPayoutSaved?.()
    } catch (e) {
      const msg = e instanceof Error ? e.message : 'Не удалось сохранить'
      if (msg === 'Unauthorized') {
        setError('Сессия истекла. Обновите страницу и войдите снова.')
      } else {
        setError(msg)
      }
    } finally {
      setBusy(false)
    }
  }

  const activated = status?.can_receive_payouts
  const innOk = (() => {
    const n = inn.replace(/\D/g, '').length
    return n === 10 || n === 12
  })()
  const canSubmitPayout =
    innOk &&
    (payoutType === 'account'
      ? accountNumber.replace(/\D/g, '').length === 20 &&
        bankBic.replace(/\D/g, '').length === 9 &&
        bankCorrAccount.replace(/\D/g, '').length === 20 &&
        bankName.trim().length > 1
      : payoutType === 'sbp'
        ? Boolean((destination || profile?.phone || '').trim())
        : Boolean(profile?.wallet_card_attached || (destination || profile?.wallet_card_last4 || '').trim()))

  const missingFio =
    !profile?.first_name?.trim() || !profile?.last_name?.trim()

  if (activated && mode !== 'full') {
    return (
      <div className="glass-panel rounded-xl p-md text-sm text-secondary">
        Данные для выплат уже сохранены{status?.inn ? ` · ИНН ${status.inn}` : ''}.
      </div>
    )
  }

  if (mode === 'inn') {
    return (
      <div className="glass-panel rounded-xl p-md space-y-3">
        <p className="text-sm text-on-surface-variant">
          Шаг: укажите ИНН (10 или 12 цифр). ФИО и контакты уже в профиле.
        </p>
        {loading ? (
          <p className="text-xs text-on-surface-variant">Загрузка…</p>
        ) : (
          <div className="text-xs text-on-surface-variant space-y-1">
            <p>
              <span className="font-semibold text-on-surface">ФИО:</span> {displayName}
            </p>
            <p>
              <span className="font-semibold text-on-surface">Телефон:</span> {phone}
            </p>
            <p>
              <span className="font-semibold text-on-surface">Email:</span> {email}
            </p>
          </div>
        )}
        <label className="block text-xs font-semibold text-on-surface-variant" htmlFor="verification-inn">
          ИНН <span className="text-red-400">*</span>
        </label>
        <input
          id="verification-inn"
          value={inn}
          onChange={(e) => setInnDigits(e.target.value)}
          placeholder="10 или 12 цифр"
          inputMode="numeric"
          maxLength={12}
          autoComplete="off"
          className="w-full bg-surface-container-highest border border-white/10 rounded-lg px-3 py-3 text-sm tracking-wider"
        />
        <p className="text-[10px] text-on-surface-variant">{inn.replace(/\D/g, '').length} / 12</p>
        {error && <p className="text-xs text-red-300">{error}</p>}
        <GradientButton
          variant="cta"
          fullWidth
          disabled={!innOk}
          type="button"
          onClick={() => {
            if (!innOk) {
              setError('ИНН: ровно 10 или 12 цифр')
              return
            }
            writeInnDraft(inn)
            onInnReady?.(inn.replace(/\D/g, ''))
          }}
        >
          Далее — расчётный счёт
        </GradientButton>
      </div>
    )
  }

  if (mode === 'payout') {
    return (
      <div className="space-y-3">
        <div className="glass-panel rounded-xl p-md space-y-3">
          <p className="text-sm text-on-surface-variant">
            Выберите один способ выплат — достаточно одного варианта. ФИО берётся из профиля (шаг «ФИО»),
            отдельно вводить его здесь не нужно.
          </p>
          <button
            type="button"
            onClick={() => setPayoutType('account')}
            className={`w-full text-left rounded-lg p-3 border text-sm font-semibold ${
              payoutType === 'account' ? 'border-primary/40 bg-primary/5' : 'border-white/10'
            }`}
          >
            Расчётный счёт
            <span className="block text-[10px] font-normal text-on-surface-variant mt-0.5">
              Для ИП/ООО и банковских выплат — номер счёта, БИК, корр. счёт
            </span>
          </button>
          <button
            type="button"
            onClick={() => {
              setPayoutType('sbp')
              if (profile?.phone) setDestination(profile.phone)
            }}
            className={`w-full text-left rounded-lg p-3 border text-sm font-semibold ${
              payoutType === 'sbp' ? 'border-primary/40 bg-primary/5' : 'border-white/10'
            }`}
          >
            СБП (альтернатива)
            <span className="block text-[10px] font-normal text-on-surface-variant mt-0.5">
              На телефон из профиля — без расчётного счёта
            </span>
          </button>
          <button
            type="button"
            onClick={() => setPayoutType('card')}
            className={`w-full text-left rounded-lg p-3 border text-sm font-semibold ${
              payoutType === 'card' ? 'border-primary/40 bg-primary/5' : 'border-white/10'
            }`}
          >
            Карта (альтернатива)
            <span className="block text-[10px] font-normal text-on-surface-variant mt-0.5">
              {profile?.wallet_card_attached
                ? `Привязанная карта ···· ${profile.wallet_card_last4 || ''}`
                : 'Достаточно номера карты — ФИО уже в профиле'}
            </span>
          </button>

          {payoutType === 'account' && (
            <>
              <input
                value={accountNumber}
                onChange={(e) => setAccountNumber(e.target.value.replace(/\D/g, '').slice(0, 20))}
                placeholder="Номер счёта (20 цифр)"
                inputMode="numeric"
                maxLength={20}
                className="w-full bg-surface-container-highest border border-white/10 rounded-lg px-3 py-3 text-sm"
              />
              <input
                value={bankBic}
                onChange={(e) => setBankBic(e.target.value.replace(/\D/g, '').slice(0, 9))}
                placeholder="БИК (9 цифр)"
                inputMode="numeric"
                maxLength={9}
                className="w-full bg-surface-container-highest border border-white/10 rounded-lg px-3 py-3 text-sm"
              />
              <input
                value={bankCorrAccount}
                onChange={(e) => setBankCorrAccount(e.target.value.replace(/\D/g, '').slice(0, 20))}
                placeholder="Корр. счёт (20 цифр)"
                inputMode="numeric"
                maxLength={20}
                className="w-full bg-surface-container-highest border border-white/10 rounded-lg px-3 py-3 text-sm"
              />
              <input
                value={bankName}
                onChange={(e) => setBankName(e.target.value)}
                placeholder="Наименование банка"
                className="w-full bg-surface-container-highest border border-white/10 rounded-lg px-3 py-3 text-sm"
              />
            </>
          )}
          {payoutType === 'sbp' && (
            <input
              value={destination}
              onChange={(e) => setDestination(e.target.value)}
              placeholder="Телефон для СБП"
              className="w-full bg-surface-container-highest border border-white/10 rounded-lg px-3 py-3 text-sm"
            />
          )}
          {payoutType === 'card' && !profile?.wallet_card_attached && (
            <input
              value={destination}
              onChange={(e) => setDestination(e.target.value.replace(/\D/g, '').slice(0, 19))}
              placeholder="Номер карты (достаточно номера)"
              inputMode="numeric"
              className="w-full bg-surface-container-highest border border-white/10 rounded-lg px-3 py-3 text-sm"
            />
          )}
          {payoutType === 'card' && profile?.wallet_card_attached && (
            <p className="text-xs text-secondary">Будет использована привязанная карта кошелька.</p>
          )}
          {missingFio && (
            <p className="text-xs text-amber-200">
              В профиле нет ФИО — вернитесь к шагу «ФИО» и заполните имя и фамилию.
            </p>
          )}
        </div>
        {error && (
          <div className="rounded-xl bg-red-500/10 border border-red-500/30 p-3 text-sm text-red-300">{error}</div>
        )}
        {success && (
          <div className="rounded-xl bg-secondary/10 border border-secondary/30 p-3 text-sm text-secondary">{success}</div>
        )}
        <GradientButton
          fullWidth
          variant="cta"
          disabled={busy || !canSubmitPayout || missingFio}
          onClick={() => void submitPayout()}
        >
          {busy ? 'Сохраняем…' : 'Сохранить и продолжить'}
        </GradientButton>
      </div>
    )
  }

  // mode === 'full' (legacy / standalone)
  return (
    <div className="space-y-md">
      <div className="glass-panel rounded-card p-md space-y-2">
        {!embedded && <p className="text-sm font-bold text-on-surface">Выплаты</p>}
        <p className="text-xs text-on-surface-variant leading-relaxed">
          Укажите ИНН и реквизиты — ФИО, телефон и email уже в профиле.
          {privacyDoc && (
            <>
              {' '}
              (
              <Link to={legalDocViewPath(privacyDoc)} className="text-primary underline">
                политика обработки ПДн
              </Link>
              ).
            </>
          )}
        </p>
        {loading ? (
          <p className="text-xs text-on-surface-variant">Загрузка…</p>
        ) : status?.registered ? (
          <p className="text-sm font-semibold text-on-surface">
            Статус:{' '}
            <span className={activated ? 'text-green-400' : 'text-amber-300'}>
              {activated ? 'Готово' : status.status === 'pending' ? 'На проверке' : status.status}
            </span>
            {status.inn ? ` · ИНН ${status.inn}` : ''}
          </p>
        ) : null}
        {status?.last_error && <p className="text-xs text-red-300">{status.last_error}</p>}
      </div>

      {!activated && (
        <>
          <div className="glass-panel rounded-card p-md space-y-3">
            <label className="block text-xs font-bold uppercase tracking-widest text-on-surface-variant">
              ИНН
            </label>
            <input
              value={inn}
              onChange={(e) => setInnDigits(e.target.value)}
              placeholder="10 или 12 цифр"
              inputMode="numeric"
              maxLength={12}
              className="w-full bg-surface-container-highest border border-outline-variant/40 rounded-card px-3 py-3 text-sm"
            />
          </div>
          <div className="glass-panel rounded-card p-md space-y-3">
            <p className="text-sm font-bold text-on-surface">Куда получать выплаты</p>
            <button
              type="button"
              onClick={() => setPayoutType('account')}
              className={`w-full text-left rounded-card p-3 border text-sm font-semibold ${
                payoutType === 'account' ? 'border-primary/40 bg-primary/5' : 'border-white/5'
              }`}
            >
              Расчётный счёт
            </button>
            <button
              type="button"
              onClick={() => {
                setPayoutType('sbp')
                if (profile?.phone) setDestination(profile.phone)
              }}
              className={`w-full text-left rounded-card p-3 border text-sm font-semibold ${
                payoutType === 'sbp' ? 'border-primary/40 bg-primary/5' : 'border-white/5'
              }`}
            >
              СБП
            </button>
            {payoutType === 'account' && (
              <>
                <input
                  value={accountNumber}
                  onChange={(e) => setAccountNumber(e.target.value.replace(/\D/g, '').slice(0, 20))}
                  placeholder="Номер счёта (20 цифр)"
                  inputMode="numeric"
                  maxLength={20}
                  className="w-full bg-surface-container-highest border border-outline-variant/40 rounded-card px-3 py-3 text-sm"
                />
                <input
                  value={bankBic}
                  onChange={(e) => setBankBic(e.target.value.replace(/\D/g, '').slice(0, 9))}
                  placeholder="БИК"
                  inputMode="numeric"
                  maxLength={9}
                  className="w-full bg-surface-container-highest border border-outline-variant/40 rounded-card px-3 py-3 text-sm"
                />
                <input
                  value={bankCorrAccount}
                  onChange={(e) => setBankCorrAccount(e.target.value.replace(/\D/g, '').slice(0, 20))}
                  placeholder="Корр. счёт (20 цифр)"
                  inputMode="numeric"
                  maxLength={20}
                  className="w-full bg-surface-container-highest border border-outline-variant/40 rounded-card px-3 py-3 text-sm"
                />
                <input
                  value={bankName}
                  onChange={(e) => setBankName(e.target.value)}
                  placeholder="Наименование банка"
                  className="w-full bg-surface-container-highest border border-outline-variant/40 rounded-card px-3 py-3 text-sm"
                />
              </>
            )}
            {payoutType === 'sbp' && (
              <input
                value={destination}
                onChange={(e) => setDestination(e.target.value)}
                placeholder="Телефон для СБП"
                className="w-full bg-surface-container-highest border border-outline-variant/40 rounded-card px-3 py-3 text-sm"
              />
            )}
          </div>
          {error && (
            <div className="rounded-card bg-red-500/10 border border-red-500/30 p-3 text-sm text-red-300">{error}</div>
          )}
          {success && (
            <div className="rounded-card bg-green-500/10 border border-green-500/30 p-3 text-sm text-green-300">
              {success}
            </div>
          )}
          <GradientButton fullWidth variant="cta" disabled={busy || !canSubmitPayout} onClick={() => void submitPayout()}>
            {busy ? 'Сохраняем…' : 'Сохранить'}
          </GradientButton>
        </>
      )}

      {activated && (
        <div className="glass-panel rounded-card p-md">
          <p className="text-sm text-on-surface">Данные для выплат сохранены.</p>
        </div>
      )}
    </div>
  )
}
