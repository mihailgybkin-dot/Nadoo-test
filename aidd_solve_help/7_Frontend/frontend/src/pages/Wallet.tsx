import { useState, useEffect, useCallback } from 'react'
import { Link, useSearchParams } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { api, useAuth } from '../auth'
import { Icon } from '../ui/Icon'
import { Spinner } from '../ui/Spinner'
import { GradientButton } from '../ui/GradientButton'
import { WalletMethodIcon, walletMethodTitle, type WalletPayoutRow } from '../components/PayoutMethodPicker'
import { isSbpWalletRow } from '../lib/sbpBanks'

type CardRow = WalletPayoutRow

type Earnings = {
  earned_today_rub?: string
  earned_week_rub?: string
  earned_month_rub?: string
  earned_all_time_rub?: string
  payout_destination_ok?: boolean
  hint?: string
}

function fmt(n: number): string {
  return Math.abs(n).toLocaleString('ru-RU')
}

function parseRub(s?: string): number {
  const n = parseFloat(String(s ?? '0').replace(',', '.'))
  return Number.isFinite(n) ? n : 0
}

export default function Wallet() {
  const { t } = useTranslation()
  const { token, sessionReady } = useAuth()
  const [searchParams, setSearchParams] = useSearchParams()
  const [earnings, setEarnings] = useState<Earnings | null>(null)
  const [cards, setCards] = useState<CardRow[]>([])
  const [demoCards, setDemoCards] = useState<CardRow[]>([])
  const [loading, setLoading] = useState(true)
  const [bindLoading, setBindLoading] = useState(false)
  const [sbpBindLoading, setSbpBindLoading] = useState(false)
  const [bindError, setBindError] = useState('')
  const [error, setError] = useState('')
  const [info, setInfo] = useState('')
  const [sbpOpen, setSbpOpen] = useState(false)
  const [sbpPhone, setSbpPhone] = useState('')
  const [sbpBankId, setSbpBankId] = useState('')
  const [sbpBanks, setSbpBanks] = useState<Array<{ id: string; name: string }>>([])

  const DEMO_CARD: CardRow = {
    id: 'demo-card',
    attached: true,
    last4: '4444',
    title: t('wallet.cardTitle', { last4: '4444' }),
    is_primary: true,
  }

  const demoMode = searchParams.get('demo_card') === '1'
  const visibleCards = cards.length > 0 ? cards : demoCards

  const load = useCallback(() => {
    if (!token) {
      setLoading(false)
      return
    }
    setLoading(true)
    Promise.all([
      api.get<Earnings>('/v1/wallet/earnings').catch(() => null),
      api.get<{ cards?: CardRow[] }>('/v1/wallet/cards').catch(() => ({ cards: [] })),
      api.get<{ banks?: Array<{ id: string; name: string }> }>('/v1/wallet/sbp-banks').catch(() => ({ banks: [] })),
    ])
      .then(([earn, cardsRes, banksRes]) => {
        setEarnings(earn)
        setCards(Array.isArray(cardsRes?.cards) ? cardsRes.cards : [])
        const banks = Array.isArray(banksRes?.banks) ? banksRes.banks : []
        setSbpBanks(banks)
        if (banks[0]?.id) setSbpBankId((prev) => prev || banks[0].id)
      })
      .finally(() => setLoading(false))
  }, [token])

  useEffect(() => {
    load()
  }, [load])

  useEffect(() => {
    if (demoMode && cards.length === 0) {
      setDemoCards([DEMO_CARD])
    }
  }, [demoMode, cards.length])

  useEffect(() => {
    const cardBind = searchParams.get('card_bind')
    const sbpBind = searchParams.get('sbp_bind')
    const isSbp = sbpBind === 'done' || sbpBind === 'fail'
    const bind = isSbp ? sbpBind : cardBind
    if (bind !== 'done' && bind !== 'fail') {
      return
    }
    if (!sessionReady || !token) {
      return
    }
    const storageKey = isSbp ? 'nadoo_pending_sbp_bind_order' : 'nadoo_pending_card_bind_order'
    let storedOrderId = ''
    try {
      storedOrderId = sessionStorage.getItem(storageKey) || ''
      sessionStorage.removeItem(storageKey)
    } catch {
      /* ignore */
    }
    const orderId = searchParams.get('paygine_order') || searchParams.get('id') || storedOrderId
    const next = new URLSearchParams(searchParams)
    next.delete('card_bind')
    next.delete('sbp_bind')
    next.delete('paygine_order')
    next.delete('id')
    setSearchParams(next, { replace: true })

    if (bind === 'fail') {
      setError(t('wallet.bindFail'))
      return
    }

    const finish = async () => {
      if (orderId) {
        try {
          const res = await api.post<{ attached?: boolean; pending?: boolean; message?: string; id?: string }>(
            isSbp ? '/v1/wallet/sbp/bind/complete' : '/v1/wallet/card/bind/complete',
            { order_id: orderId },
          )
          if (res?.attached || res?.id) {
            setInfo(isSbp ? t('wallet.sbpSaved') : t('wallet.cardBound'))
          } else if (res?.pending) {
            setInfo(res.message || (isSbp ? t('wallet.sbpSaved') : t('wallet.cardBound')))
          }
        } catch (e) {
          setError(e instanceof Error ? e.message : t('wallet.bindFail'))
        }
      } else {
        setInfo(isSbp ? t('wallet.sbpSaved') : t('wallet.cardBound'))
      }
      load()
    }
    void finish()
  }, [searchParams, setSearchParams, load, t, sessionReady, token])

  const saveSbp = async () => {
    setError('')
    let digits = sbpPhone.replace(/\D/g, '')
    if (digits.length === 10) digits = '7' + digits
    if (digits.startsWith('8') && digits.length === 11) digits = '7' + digits.slice(1)
    digits = digits.slice(0, 11)
    if (digits.length < 11 || !sbpBankId) {
      setError(t('wallet.sbpInvalid'))
      return
    }
    try {
      await api.post('/v1/wallet/sbp', { phone: digits, bank_id: sbpBankId, make_primary: true })
      setInfo(t('wallet.sbpSaved'))
      setSbpOpen(false)
      setSbpPhone('')
      load()
    } catch (e) {
      setError(e instanceof Error ? e.message : t('wallet.sbpSaveFail'))
    }
  }

  const bindSbp = async () => {
    setError('')
    setBindError('')
    setSbpBindLoading(true)
    try {
      const res = await api.post<{ confirmation_url?: string; payment_id?: string; message?: string }>(
        '/v1/wallet/sbp/bind',
        {},
      )
      const url = res?.confirmation_url?.trim()
      if (url) {
        if (res?.payment_id) {
          try {
            sessionStorage.setItem('nadoo_pending_sbp_bind_order', String(res.payment_id))
          } catch {
            /* ignore */
          }
        }
        window.location.assign(url)
        return
      }
      const fail = res?.message?.trim() || t('wallet.bindFail')
      setBindError(fail)
      setError(fail)
    } catch (e) {
      const msg = e instanceof Error ? e.message : t('wallet.bindError')
      setBindError(msg)
      setError(msg)
    } finally {
      setSbpBindLoading(false)
    }
  }

  const bindCard = async () => {
    setError('')
    setBindError('')
    setBindLoading(true)
    try {
      const res = await api.post<{ confirmation_url?: string; payment_id?: string; attached?: boolean; message?: string }>(
        '/v1/wallet/card/bind',
        {},
      )
      const url = res?.confirmation_url?.trim()
      if (url) {
        if (res?.payment_id) {
          try {
            sessionStorage.setItem('nadoo_pending_card_bind_order', String(res.payment_id))
          } catch {
            /* ignore */
          }
        }
        window.location.assign(url)
        return
      }
      if (res?.attached) {
        setInfo(t('wallet.cardBound'))
        load()
        return
      }
      const fail = res?.message?.trim() || t('wallet.bindFail')
      setBindError(fail)
      setError(fail)
    } catch (e) {
      const msg = e instanceof Error ? e.message : t('wallet.bindError')
      const fail =
        msg.includes('автоплатеж') || msg.includes('forbidden') || msg.includes('permission')
          ? msg
          : t('wallet.bindErrorSuffix', { msg })
      setBindError(fail)
      setError(fail)
    } finally {
      setBindLoading(false)
    }
  }

  const setPrimary = async (id: string) => {
    if (id === DEMO_CARD.id) return
    setError('')
    try {
      await api.post(`/v1/wallet/cards/${id}/primary`, {})
      setInfo(t('wallet.cardPrimaryUpdated'))
      load()
    } catch (e) {
      setError(e instanceof Error ? e.message : t('wallet.selectFail'))
    }
  }

  const detach = async (id: string) => {
    setError('')
    if (id === DEMO_CARD.id) {
      setDemoCards([])
      setInfo(t('wallet.cardRemoved'))
      return
    }
    try {
      await api.delete(`/v1/wallet/cards/${id}`)
      setInfo(t('wallet.cardRemoved'))
      load()
    } catch (e) {
      setError(e instanceof Error ? e.message : t('wallet.removeFail'))
    }
  }

  if (!token) {
    return (
      <div className="px-5 py-10 text-center">
        <Icon name="account_circle" size={64} className="text-on-surface-variant/40 mx-auto block mb-3" />
        <p className="text-on-surface font-bold mb-2">{t('wallet.title')}</p>
        <p className="text-sm text-on-surface-variant mb-4">{t('wallet.loginToContinue')}</p>
        <Link to="/app/login" className="text-secondary font-bold text-sm">
          {t('wallet.loginArrow')}
        </Link>
      </div>
    )
  }

  if (loading) {
    return (
      <div className="flex justify-center py-16">
        <Spinner />
      </div>
    )
  }

  const today = parseRub(earnings?.earned_today_rub)
  const week = parseRub(earnings?.earned_week_rub)
  const month = parseRub(earnings?.earned_month_rub)
  const allTime = parseRub(earnings?.earned_all_time_rub)

  return (
    <div className="px-container-padding py-lg space-y-lg pb-28">
      <header>
        <h1 className="headline text-2xl font-extrabold text-on-surface uppercase tracking-tight">
          {t('wallet.title')}
        </h1>
        <p className="text-xs text-on-surface-variant mt-1">{t('wallet.earningsHint')}</p>
      </header>

      {info && (
        <div className="glass-panel rounded-card p-md text-sm text-secondary border border-secondary/30">{info}</div>
      )}
      {error && (
        <div className="glass-panel rounded-card p-md text-sm text-red-300 border border-red-500/30">{error}</div>
      )}

      <section className="glass-panel rounded-card p-md glow-cyan space-y-3">
        <p className="text-[10px] font-bold uppercase tracking-widest text-on-surface-variant">
          {t('wallet.earned')}
        </p>
        <div className="flex items-baseline gap-1">
          <span className="text-2xl font-black headline text-secondary">{fmt(allTime)}</span>
          <span className="text-xs font-bold text-secondary/70">₽ · {t('wallet.periodAll')}</span>
        </div>
        <div className="grid grid-cols-3 gap-2">
          <div className="rounded-xl bg-surface-container-highest/60 p-3 text-center">
            <p className="text-[10px] uppercase text-on-surface-variant mb-1">{t('wallet.periodDay')}</p>
            <p className="text-lg font-black text-secondary">{fmt(today)} ₽</p>
          </div>
          <div className="rounded-xl bg-surface-container-highest/60 p-3 text-center">
            <p className="text-[10px] uppercase text-on-surface-variant mb-1">{t('wallet.periodWeek')}</p>
            <p className="text-lg font-black text-secondary">{fmt(week)} ₽</p>
          </div>
          <div className="rounded-xl bg-surface-container-highest/60 p-3 text-center">
            <p className="text-[10px] uppercase text-on-surface-variant mb-1">{t('wallet.periodMonth')}</p>
            <p className="text-lg font-black text-secondary">{fmt(month)} ₽</p>
          </div>
        </div>
        {earnings?.hint ? (
          <p className="text-xs text-on-surface-variant leading-relaxed">
            {earnings.hint}
          </p>
        ) : null}
        {!earnings?.payout_destination_ok && (
          <Link
            to="/app/wallet/beneficiary"
            className="block text-center py-3 rounded-card border border-amber-500/40 text-amber-200 font-bold text-sm"
          >
            {t('wallet.fillPayoutRequisites')}
          </Link>
        )}
        <Link
          to="/app/profile"
          className="block text-center py-3 rounded-card border border-white/10 text-on-surface font-bold text-sm"
        >
          {t('wallet.profile')}
        </Link>
      </section>

      <section className="space-y-sm">
        <div className="flex items-center justify-between px-1">
          <label className="text-[10px] font-black uppercase tracking-widest text-on-surface-variant/60">
            {t('wallet.myMethods')}
          </label>
        </div>
        {bindError && (
          <p className="px-1 text-sm text-red-300">{bindError}</p>
        )}

        {visibleCards.length === 0 ? (
          <div className="glass-panel rounded-card p-md space-y-2.5">
            <p className="text-sm text-on-surface-variant">{t('wallet.noCard')}</p>
            <GradientButton variant="cta" size="sm" fullWidth disabled={bindLoading} onClick={() => void bindCard()}>
              {bindLoading ? t('wallet.loading') : t('wallet.addCard')}
            </GradientButton>
            <button
              type="button"
              disabled={sbpBindLoading}
              onClick={() => void bindSbp()}
              className="w-full glass-panel rounded-card p-md text-sm font-bold text-secondary border border-dashed border-secondary/30 disabled:opacity-50"
            >
              {sbpBindLoading ? t('wallet.loading') : t('wallet.addSbp')}
            </button>
          </div>
        ) : (
          <div className="space-y-2">
            {visibleCards.map((c) => (
              <div
                key={c.id}
                onClick={() => {
                  if (!c.is_primary) void setPrimary(c.id)
                }}
                className={`glass-panel rounded-card p-md flex items-center gap-3 border transition-colors ${
                  c.is_primary ? 'border-secondary/50' : 'border-transparent cursor-pointer hover:border-white/15'
                }`}
              >
                <span
                  aria-label={c.is_primary ? t('wallet.primary') : t('wallet.makePrimary')}
                  className={`w-4 h-4 rounded-full border-2 flex items-center justify-center shrink-0 ${
                    c.is_primary ? 'border-secondary' : 'border-on-surface-variant/40'
                  }`}
                >
                  {c.is_primary && <span className="w-2 h-2 rounded-full bg-secondary" />}
                </span>
                <WalletMethodIcon row={c} />
                <div className="flex-1 min-w-0">
                  <p className="font-bold text-on-surface truncate">{walletMethodTitle(c, t)}</p>
                  {c.is_primary && (
                    <p className="text-[11px] text-on-surface-variant">{t('wallet.primary')}</p>
                  )}
                </div>
                <div
                  className="flex flex-col gap-1.5 items-end shrink-0"
                  onClick={(e) => e.stopPropagation()}
                >
                  {!c.is_primary && (
                    <button
                      type="button"
                      onClick={() => void setPrimary(c.id)}
                      className="text-[11px] font-bold text-secondary"
                    >
                      {t('wallet.makePrimary')}
                    </button>
                  )}
                  <button
                    type="button"
                    onClick={() => {
                      if (window.confirm(isSbpWalletRow(c) ? t('wallet.unbindSbpConfirm') : t('wallet.unbindConfirm'))) {
                        void detach(c.id)
                      }
                    }}
                    className="px-2.5 py-1 rounded-lg text-[11px] font-bold text-red-300 border border-red-400/40 bg-red-500/10"
                  >
                    {t('wallet.unbind')}
                  </button>
                </div>
              </div>
            ))}
            <button
              type="button"
              disabled={bindLoading}
              onClick={() => void bindCard()}
              className="w-full glass-panel rounded-card p-md text-sm font-bold text-secondary border border-dashed border-secondary/30 disabled:opacity-50"
            >
              {bindLoading ? t('wallet.loading') : t('wallet.addCard')}
            </button>
            <button
              type="button"
              disabled={sbpBindLoading}
              onClick={() => void bindSbp()}
              className="w-full glass-panel rounded-card p-md text-sm font-bold text-secondary border border-dashed border-secondary/30 disabled:opacity-50"
            >
              {sbpBindLoading ? t('wallet.loading') : t('wallet.addSbp')}
            </button>
          </div>
        )}

        {sbpOpen && (
          <div className="glass-panel rounded-card p-md space-y-2.5 border border-secondary/30">
            <input
              value={sbpPhone}
              onChange={(e) => setSbpPhone(e.target.value)}
              placeholder="+7 (999) 123-45-67"
              inputMode="tel"
              className="w-full bg-surface-container-highest text-on-surface border border-outline-variant/40 rounded-card px-3 py-3 text-sm"
            />
            <select
              value={sbpBankId}
              onChange={(e) => setSbpBankId(e.target.value)}
              className="w-full bg-surface-container-highest text-on-surface border border-outline-variant/40 rounded-card px-3 py-3 text-sm"
            >
              {sbpBanks.map((b) => (
                <option key={b.id} value={b.id}>
                  {b.name}
                </option>
              ))}
            </select>
            <button
              type="button"
              onClick={() => void saveSbp()}
              className="w-full py-2.5 rounded-card bg-gradient-cta text-white text-xs font-bold uppercase tracking-wider"
            >
              {t('wallet.saveSbpPrimary')}
            </button>
          </div>
        )}
      </section>
    </div>
  )
}
