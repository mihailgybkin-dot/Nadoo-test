import { useCallback, useEffect, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { api } from '../auth'
import { Icon } from '../ui/Icon'
import { isSbpWalletRow } from '../lib/sbpBanks'

export type WalletPayoutRow = {
  id: string
  attached?: boolean
  payment_method_id?: string
  last4?: string
  card_type?: string
  kind?: string
  title?: string
  is_primary?: boolean
  phone?: string
  bank_id?: string
  bank_name?: string
  bank_color?: string
}

type SbpBank = { id: string; name: string; slug?: string; color?: string }

type Props = {
  required?: boolean
  onError?: (msg: string | null) => void
}

function phoneDigits(raw: string): string {
  let d = raw.replace(/\D/g, '')
  if (d.length === 10) d = '7' + d
  if (d.startsWith('8') && d.length === 11) d = '7' + d.slice(1)
  return d.slice(0, 11)
}

export function usePayoutMethodPicker({ required = true, onError }: Props = {}) {
  const { t } = useTranslation()
  const [methods, setMethods] = useState<WalletPayoutRow[]>([])
  const [banks, setBanks] = useState<SbpBank[]>([])
  const [loading, setLoading] = useState(true)
  const [busy, setBusy] = useState(false)
  const [mode, setMode] = useState<'existing' | 'sbp' | 'card'>('existing')
  const [phone, setPhone] = useState('')
  const [bankId, setBankId] = useState('')
  const [bindLoading, setBindLoading] = useState(false)

  const load = useCallback(async () => {
    setLoading(true)
    try {
      const [cardsRes, banksRes] = await Promise.all([
        api.get<{ cards?: WalletPayoutRow[] }>('/v1/wallet/cards').catch(() => ({ cards: [] })),
        api.get<{ banks?: SbpBank[] }>('/v1/wallet/sbp-banks').catch(() => ({ banks: [] })),
      ])
      const rows = Array.isArray(cardsRes?.cards) ? cardsRes.cards : []
      setMethods(rows)
      const list = Array.isArray(banksRes?.banks) ? banksRes.banks : []
      setBanks(list)
      setBankId((prev) => prev || list[0]?.id || '')
      if (rows.some((r) => r.is_primary)) setMode('existing')
    } finally {
      setLoading(false)
    }
  }, [])

  useEffect(() => {
    void load()
  }, [load])

  const hasPrimary = methods.some((m) => m.is_primary)
  const canPublish = !required || hasPrimary || mode === 'sbp' || mode === 'card'

  const saveSbp = async (): Promise<boolean> => {
    const digits = phoneDigits(phone)
    if (digits.length < 11 || !bankId) {
      onError?.(t('wallet.sbpInvalid'))
      return false
    }
    setBusy(true)
    onError?.(null)
    try {
      await api.post('/v1/wallet/sbp', { phone: digits, bank_id: bankId, make_primary: true })
      await load()
      setMode('existing')
      return true
    } catch (e) {
      onError?.(e instanceof Error ? e.message : t('wallet.sbpSaveFail'))
      return false
    } finally {
      setBusy(false)
    }
  }

  const setPrimary = async (id: string) => {
    setBusy(true)
    onError?.(null)
    try {
      await api.post(`/v1/wallet/cards/${id}/primary`, {})
      await load()
    } catch (e) {
      onError?.(e instanceof Error ? e.message : t('wallet.selectFail'))
    } finally {
      setBusy(false)
    }
  }

  const bindCard = async () => {
    setBindLoading(true)
    onError?.(null)
    try {
      const res = await api.post<{ confirmation_url?: string; attached?: boolean }>('/v1/wallet/card/bind', {})
      if (res?.confirmation_url) {
        window.location.href = res.confirmation_url
        return
      }
      if (res?.attached) {
        await load()
        setMode('existing')
        return
      }
      onError?.(t('wallet.bindFail'))
    } catch (e) {
      onError?.(e instanceof Error ? e.message : t('wallet.bindError'))
    } finally {
      setBindLoading(false)
    }
  }

  return {
    ui: (
      <section className="space-y-sm">
        <p className="text-[10px] font-black uppercase tracking-widest text-on-surface-variant/60">
          {t('create.payoutMethod')}
        </p>
        <p className="text-xs text-on-surface-variant">{t('create.payoutMethodHint')}</p>
        {loading ? (
          <p className="text-xs text-on-surface-variant">{t('wallet.loading')}</p>
        ) : (
          <div className="space-y-2">
            {methods.map((m) => (
              <button
                key={m.id}
                type="button"
                disabled={busy}
                onClick={() => void setPrimary(m.id)}
                className={`w-full glass-panel rounded-card p-md flex items-center gap-3 text-left border ${
                  m.is_primary ? 'border-secondary/50' : 'border-transparent'
                }`}
              >
                <WalletMethodIcon row={m} />
                <div className="min-w-0 flex-1">
                  <p className="font-bold text-on-surface truncate">{walletMethodTitle(m, t)}</p>
                  {m.is_primary ? (
                    <p className="text-[11px] text-on-surface-variant">{t('wallet.primary')}</p>
                  ) : (
                    <p className="text-[11px] text-secondary">{t('wallet.makePrimary')}</p>
                  )}
                </div>
              </button>
            ))}
            <div className="flex gap-2">
              <button
                type="button"
                onClick={() => setMode('sbp')}
                className={`flex-1 rounded-card py-2 text-xs font-bold border ${
                  mode === 'sbp' ? 'border-secondary text-secondary' : 'border-white/10 text-on-surface'
                }`}
              >
                {t('wallet.addSbp')}
              </button>
              <button
                type="button"
                onClick={() => {
                  setMode('card')
                  void bindCard()
                }}
                disabled={bindLoading}
                className="flex-1 rounded-card py-2 text-xs font-bold border border-white/10 text-on-surface disabled:opacity-50"
              >
                {bindLoading ? '…' : t('wallet.addCard')}
              </button>
            </div>
            {mode === 'sbp' && (
              <div className="glass-panel rounded-card p-md space-y-2">
                <input
                  value={phone}
                  onChange={(e) => setPhone(e.target.value)}
                  placeholder={t('wallet.sbpPhone')}
                  inputMode="tel"
                  className="w-full bg-surface-container-highest text-on-surface border border-outline-variant/40 rounded-card px-3 py-3 text-sm"
                />
                <select
                  value={bankId}
                  onChange={(e) => setBankId(e.target.value)}
                  className="w-full bg-surface-container-highest text-on-surface border border-outline-variant/40 rounded-card px-3 py-3 text-sm"
                >
                  {banks.map((b) => (
                    <option key={b.id} value={b.id}>
                      {b.name}
                    </option>
                  ))}
                </select>
                <button
                  type="button"
                  disabled={busy}
                  onClick={() => void saveSbp()}
                  className="w-full py-2 rounded-card bg-secondary/20 text-secondary text-xs font-bold disabled:opacity-50"
                >
                  {t('wallet.saveSbpPrimary')}
                </button>
              </div>
            )}
          </div>
        )}
      </section>
    ),
    ensurePrimary: async (): Promise<boolean> => {
      if (hasPrimary && mode !== 'sbp') return true
      if (mode === 'sbp') return saveSbp()
      if (!required) return true
      onError?.(t('create.payoutMethodRequired'))
      return false
    },
    canPublish,
  }
}

export function WalletMethodIcon({ row }: { row: WalletPayoutRow }) {
  if (isSbpWalletRow(row)) {
    const color = row.bank_color || '#5B8DEF'
    const letter = (row.bank_name || 'СБП').trim().charAt(0).toUpperCase()
    return (
      <span
        className="w-12 h-12 rounded-xl flex items-center justify-center text-white font-black shrink-0"
        style={{ background: color }}
      >
        {letter}
      </span>
    )
  }
  return (
    <span className="w-12 h-12 rounded-xl bg-surface-container-highest flex items-center justify-center text-secondary shrink-0">
      <Icon name="credit_card" size={24} />
    </span>
  )
}

export function walletMethodTitle(
  row: WalletPayoutRow,
  t: (k: string, opts?: Record<string, string>) => string,
): string {
  if (isSbpWalletRow(row)) {
    const bank = (row.bank_name || row.title || '').trim()
    return bank ? `СБП ${bank}` : t('wallet.sbpTitle')
  }
  return row.title || (row.last4 ? t('wallet.cardTitle', { last4: row.last4 }) : t('wallet.cardTitleFallback'))
}
