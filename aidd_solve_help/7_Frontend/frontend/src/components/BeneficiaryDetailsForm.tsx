import { useCallback, useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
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
  const { t } = useTranslation()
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
        setError(t('wallet.innInvalid'))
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
      const msg = e instanceof Error ? e.message : t('wallet.saveFailed')
      if (msg === 'Unauthorized') {
        setError(t('wallet.sessionExpired'))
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
        {status?.inn
          ? t('wallet.beneficiarySavedInn', { inn: status.inn })
          : t('wallet.beneficiarySaved')}
        .
      </div>
    )
  }

  if (mode === 'inn') {
    return (
      <div className="glass-panel rounded-xl p-md space-y-3">
        <p className="text-sm text-on-surface-variant">{t('wallet.innStepHint')}</p>
        {loading ? (
          <p className="text-xs text-on-surface-variant">{t('wallet.loading')}</p>
        ) : (
          <div className="text-xs text-on-surface-variant space-y-1">
            <p>
              <span className="font-semibold text-on-surface">{t('wallet.fio')}</span> {displayName}
            </p>
            <p>
              <span className="font-semibold text-on-surface">{t('wallet.phone')}</span> {phone}
            </p>
            <p>
              <span className="font-semibold text-on-surface">Email:</span> {email}
            </p>
          </div>
        )}
        <label className="block text-xs font-semibold text-on-surface-variant" htmlFor="verification-inn">
          {t('wallet.inn')} <span className="text-red-400">*</span>
        </label>
        <input
          id="verification-inn"
          value={inn}
          onChange={(e) => setInnDigits(e.target.value)}
          placeholder={t('wallet.innPlaceholder')}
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
              setError(t('wallet.innExact'))
              return
            }
            writeInnDraft(inn)
            onInnReady?.(inn.replace(/\D/g, ''))
          }}
        >
          {t('wallet.nextAccount')}
        </GradientButton>
      </div>
    )
  }

  if (mode === 'payout') {
    return (
      <div className="space-y-3">
        <div className="glass-panel rounded-xl p-md space-y-3">
          <p className="text-sm text-on-surface-variant">{t('wallet.payoutStepHint')}</p>
          <button
            type="button"
            onClick={() => setPayoutType('account')}
            className={`w-full text-left rounded-lg p-3 border text-sm font-semibold ${
              payoutType === 'account' ? 'border-primary/40 bg-primary/5' : 'border-white/10'
            }`}
          >
            {t('wallet.accountTitle')}
            <span className="block text-[10px] font-normal text-on-surface-variant mt-0.5">
              {t('wallet.accountHint')}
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
            {t('wallet.sbpAlt')}
            <span className="block text-[10px] font-normal text-on-surface-variant mt-0.5">
              {t('wallet.sbpAltHint')}
            </span>
          </button>
          <button
            type="button"
            onClick={() => setPayoutType('card')}
            className={`w-full text-left rounded-lg p-3 border text-sm font-semibold ${
              payoutType === 'card' ? 'border-primary/40 bg-primary/5' : 'border-white/10'
            }`}
          >
            {t('wallet.cardAlt')}
            <span className="block text-[10px] font-normal text-on-surface-variant mt-0.5">
              {profile?.wallet_card_attached
                ? t('wallet.cardAltBound', { last4: profile.wallet_card_last4 || '' })
                : t('wallet.cardAltHint')}
            </span>
          </button>

          {payoutType === 'account' && (
            <>
              <input
                value={accountNumber}
                onChange={(e) => setAccountNumber(e.target.value.replace(/\D/g, '').slice(0, 20))}
                placeholder={t('wallet.accountNumberPlaceholder')}
                inputMode="numeric"
                maxLength={20}
                className="w-full bg-surface-container-highest border border-white/10 rounded-lg px-3 py-3 text-sm"
              />
              <input
                value={bankBic}
                onChange={(e) => setBankBic(e.target.value.replace(/\D/g, '').slice(0, 9))}
                placeholder={t('wallet.bicPlaceholder')}
                inputMode="numeric"
                maxLength={9}
                className="w-full bg-surface-container-highest border border-white/10 rounded-lg px-3 py-3 text-sm"
              />
              <input
                value={bankCorrAccount}
                onChange={(e) => setBankCorrAccount(e.target.value.replace(/\D/g, '').slice(0, 20))}
                placeholder={t('wallet.corrAccountPlaceholder')}
                inputMode="numeric"
                maxLength={20}
                className="w-full bg-surface-container-highest border border-white/10 rounded-lg px-3 py-3 text-sm"
              />
              <input
                value={bankName}
                onChange={(e) => setBankName(e.target.value)}
                placeholder={t('wallet.bankNamePlaceholder')}
                className="w-full bg-surface-container-highest border border-white/10 rounded-lg px-3 py-3 text-sm"
              />
            </>
          )}
          {payoutType === 'sbp' && (
            <input
              value={destination}
              onChange={(e) => setDestination(e.target.value)}
              placeholder={t('wallet.sbpPhonePlaceholder')}
              className="w-full bg-surface-container-highest border border-white/10 rounded-lg px-3 py-3 text-sm"
            />
          )}
          {payoutType === 'card' && !profile?.wallet_card_attached && (
            <input
              value={destination}
              onChange={(e) => setDestination(e.target.value.replace(/\D/g, '').slice(0, 19))}
              placeholder={t('wallet.cardNumberPlaceholder')}
              inputMode="numeric"
              className="w-full bg-surface-container-highest border border-white/10 rounded-lg px-3 py-3 text-sm"
            />
          )}
          {payoutType === 'card' && profile?.wallet_card_attached && (
            <p className="text-xs text-secondary">{t('wallet.willUseBoundCard')}</p>
          )}
          {missingFio && <p className="text-xs text-amber-200">{t('wallet.missingFio')}</p>}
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
          {busy ? t('wallet.saving') : t('wallet.saveAndContinue')}
        </GradientButton>
      </div>
    )
  }

  // mode === 'full' (legacy / standalone)
  return (
    <div className="space-y-md">
      <div className="glass-panel rounded-card p-md space-y-2">
        {!embedded && <p className="text-sm font-bold text-on-surface">{t('wallet.payouts')}</p>}
        <p className="text-xs text-on-surface-variant leading-relaxed">
          {t('wallet.payoutFullHint')}
          {privacyDoc && (
            <>
              {' '}
              (
              <Link to={legalDocViewPath(privacyDoc)} className="text-primary underline">
                {t('wallet.privacyPdLink')}
              </Link>
              ).
            </>
          )}
        </p>
        {loading ? (
          <p className="text-xs text-on-surface-variant">{t('wallet.loading')}</p>
        ) : status?.registered ? (
          <p className="text-sm font-semibold text-on-surface">
            {t('wallet.statusLabel')}{' '}
            <span className={activated ? 'text-green-400' : 'text-amber-300'}>
              {activated
                ? t('wallet.statusReady')
                : status.status === 'pending'
                  ? t('wallet.statusPendingReview')
                  : status.status}
            </span>
            {status.inn ? ` · ${t('wallet.inn')} ${status.inn}` : ''}
          </p>
        ) : null}
        {status?.last_error && <p className="text-xs text-red-300">{status.last_error}</p>}
      </div>

      {!activated && (
        <>
          <div className="glass-panel rounded-card p-md space-y-3">
            <label className="block text-xs font-bold uppercase tracking-widest text-on-surface-variant">
              {t('wallet.inn')}
            </label>
            <input
              value={inn}
              onChange={(e) => setInnDigits(e.target.value)}
              placeholder={t('wallet.innPlaceholder')}
              inputMode="numeric"
              maxLength={12}
              className="w-full bg-surface-container-highest border border-outline-variant/40 rounded-card px-3 py-3 text-sm"
            />
          </div>
          <div className="glass-panel rounded-card p-md space-y-3">
            <p className="text-sm font-bold text-on-surface">{t('wallet.whereReceive')}</p>
            <button
              type="button"
              onClick={() => setPayoutType('account')}
              className={`w-full text-left rounded-card p-3 border text-sm font-semibold ${
                payoutType === 'account' ? 'border-primary/40 bg-primary/5' : 'border-white/5'
              }`}
            >
              {t('wallet.accountTitle')}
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
              {t('wallet.sbp')}
            </button>
            {payoutType === 'account' && (
              <>
                <input
                  value={accountNumber}
                  onChange={(e) => setAccountNumber(e.target.value.replace(/\D/g, '').slice(0, 20))}
                  placeholder={t('wallet.accountNumberPlaceholder')}
                  inputMode="numeric"
                  maxLength={20}
                  className="w-full bg-surface-container-highest border border-outline-variant/40 rounded-card px-3 py-3 text-sm"
                />
                <input
                  value={bankBic}
                  onChange={(e) => setBankBic(e.target.value.replace(/\D/g, '').slice(0, 9))}
                  placeholder={t('wallet.bicShort')}
                  inputMode="numeric"
                  maxLength={9}
                  className="w-full bg-surface-container-highest border border-outline-variant/40 rounded-card px-3 py-3 text-sm"
                />
                <input
                  value={bankCorrAccount}
                  onChange={(e) => setBankCorrAccount(e.target.value.replace(/\D/g, '').slice(0, 20))}
                  placeholder={t('wallet.corrAccountPlaceholder')}
                  inputMode="numeric"
                  maxLength={20}
                  className="w-full bg-surface-container-highest border border-outline-variant/40 rounded-card px-3 py-3 text-sm"
                />
                <input
                  value={bankName}
                  onChange={(e) => setBankName(e.target.value)}
                  placeholder={t('wallet.bankNamePlaceholder')}
                  className="w-full bg-surface-container-highest border border-outline-variant/40 rounded-card px-3 py-3 text-sm"
                />
              </>
            )}
            {payoutType === 'sbp' && (
              <input
                value={destination}
                onChange={(e) => setDestination(e.target.value)}
                placeholder={t('wallet.sbpPhonePlaceholder')}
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
            {busy ? t('wallet.saving') : t('wallet.save')}
          </GradientButton>
        </>
      )}

      {activated && (
        <div className="glass-panel rounded-card p-md">
          <p className="text-sm text-on-surface">{t('wallet.beneficiarySavedShort')}</p>
        </div>
      )}
    </div>
  )
}
