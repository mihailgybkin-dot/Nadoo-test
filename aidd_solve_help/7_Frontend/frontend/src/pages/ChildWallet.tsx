import { useCallback, useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { api } from '../auth'
import { useMeProfile } from '../hooks/useMeProfile'
import { CoinShowcase } from '../components/coin3d/CoinShowcase'
import { GradientButton } from '../ui/GradientButton'
import { Icon } from '../ui/Icon'

type PayoutRequest = {
  id: string
  amount_rub: string
  destination: string
  status: string
  created_at: string
}

export default function ChildWallet() {
  const { t } = useTranslation()
  const { profile, reload } = useMeProfile()
  const [busy, setBusy] = useState(false)
  const [msg, setMsg] = useState<string | null>(null)
  const [payouts, setPayouts] = useState<PayoutRequest[]>([])

  const approved = !!profile?.child_card_parent_approved
  const pending = !!profile?.child_card_link_requested
  const bound = !!profile?.child_payout_bound

  const statusLabel = (status: string) => {
    const key = `child.wallet.status.${status}` as const
    const translated = t(key)
    return translated === key ? status : translated
  }

  const loadPayouts = useCallback(async () => {
    try {
      const res = await api.get<{ payouts?: PayoutRequest[] }>('/v1/wallet/requests')
      setPayouts(res.payouts ?? [])
    } catch {
      /* ignore */
    }
  }, [])

  useEffect(() => {
    void loadPayouts()
  }, [loadPayouts])

  const requestCard = async () => {
    if (!profile?.parent_id) {
      setMsg(t('child.wallet.connectParentFirst'))
      return
    }
    setBusy(true)
    setMsg(null)
    try {
      const res = await api.post<{ message?: string }>('/v1/users/me/child-card-request', {})
      setMsg(res.message ?? t('child.wallet.requestSent'))
      await reload()
    } catch (e) {
      setMsg(e instanceof Error ? e.message : t('child.wallet.error'))
    } finally {
      setBusy(false)
    }
  }

  return (
    <div className="px-container-padding pt-4 pb-8 max-w-2xl mx-auto space-y-lg">
      <h1 className="headline text-h1 font-extrabold text-on-surface text-center">{t('child.wallet.title')}</h1>

      <div className="glass-panel glow-cyan rounded-card p-md text-center space-y-3">
        <p className="text-xs text-on-surface-variant uppercase tracking-widest">{t('child.wallet.yourNadliks')}</p>
        <CoinShowcase
          coinId={profile?.preferred_coin}
          className="mx-auto w-full max-w-[220px] h-[180px]"
        />
        <span className="headline text-3xl font-extrabold text-secondary block">
          {(profile?.nadlik_balance ?? 0).toLocaleString('ru-RU')}
        </span>
        <p className="text-xs text-on-surface-variant">{t('child.wallet.nadliksHint')}</p>
      </div>

      <div className="glass-panel rounded-card p-md text-center space-y-1">
        <p className="text-sm text-on-surface-variant leading-snug">
          Награда за поручение приходит сразу на привязанную карту. Отдельного рублёвого кошелька нет.
        </p>
      </div>

      <section className="glass-panel rounded-card p-md space-y-3">
        <h2 className="headline text-base font-bold text-on-surface flex items-center gap-2">
          <Icon name="credit_card" size={22} />
          {t('child.wallet.payoutCardTitle')}
        </h2>
        <p className="text-sm text-on-surface-variant leading-snug">{t('child.wallet.payoutCardHint')}</p>
        {bound && approved ? (
          <div className="rounded-xl bg-green-500/10 border border-green-500/30 p-3 text-sm text-green-300 font-semibold text-center space-y-1">
            <p>
              {t('child.wallet.parentBound', {
                title: profile?.wallet_card_title || t('child.wallet.cardOrSbp'),
              })}
            </p>
          </div>
        ) : pending ? (
          <div className="rounded-xl bg-amber-500/10 border border-amber-500/30 p-3 text-sm text-amber-200 text-center">
            {t('child.wallet.waitingParentCard')}
          </div>
        ) : (
          <GradientButton variant="cta" fullWidth disabled={busy} onClick={() => void requestCard()}>
            {busy ? t('child.wallet.requestCardSending') : t('child.wallet.requestCard')}
          </GradientButton>
        )}
      </section>

      {payouts.length > 0 && (
        <section className="glass-panel rounded-card p-md space-y-2">
          <h2 className="headline text-base font-bold text-on-surface">{t('child.wallet.payoutsTitle')}</h2>
          {payouts.slice(0, 5).map((p) => (
            <div key={p.id} className="flex justify-between text-sm border-b border-outline-variant/20 py-2">
              <span>{t('child.wallet.payoutRow', { amount: p.amount_rub, destination: p.destination })}</span>
              <span className="text-on-surface-variant">{statusLabel(p.status)}</span>
            </div>
          ))}
        </section>
      )}

      <section className="glass-panel rounded-card p-md space-y-2">
        <h2 className="headline text-base font-bold text-on-surface">{t('child.wallet.howMoneyTitle')}</h2>
        <p className="text-sm text-on-surface-variant leading-snug">{t('child.wallet.howMoneyText')}</p>
      </section>

      {msg && <p className="text-xs text-center text-on-surface-variant">{msg}</p>}

      <Link to="/app/child" className="block text-center text-sm font-bold text-primary">
        {t('child.wallet.backToCabinet')}
      </Link>
    </div>
  )
}
