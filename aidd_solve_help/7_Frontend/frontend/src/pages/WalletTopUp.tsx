import { useCallback, useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { api } from '../auth'
import { Icon } from '../ui/Icon'
import { GradientButton } from '../ui/GradientButton'

type TopUpResponse = {
  top_up_id?: string
  status?: string
  amount_rub?: string
  confirmation_url?: string
}

type WalletCard = {
  attached?: boolean
  title?: string
  last4?: string
}

export default function WalletTopUp() {
  const [amount, setAmount] = useState('500')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const [card, setCard] = useState<WalletCard | null>(null)

  const loadCard = useCallback(async () => {
    try {
      const res = await api.get<WalletCard>('/v1/wallet/card')
      setCard(res)
    } catch {
      setCard(null)
    }
  }, [])

  useEffect(() => {
    void loadCard()
  }, [loadCard])

  const submit = async () => {
    const value = Number(amount)
    if (!Number.isFinite(value) || value <= 0) return
    setBusy(true)
    setError(null)
    try {
      const res = await api.post<TopUpResponse>('/v1/wallet/top-up', { amount_rub: value })
      if (res.confirmation_url) {
        window.location.href = res.confirmation_url
        return
      }
      setError('Не удалось получить ссылку на оплату. Попробуйте позже.')
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Не удалось создать платёж')
    } finally {
      setBusy(false)
    }
  }

  return (
    <div className="px-container-padding pt-4 pb-10 max-w-md mx-auto space-y-md">
      <div className="flex items-center gap-2">
        <Link
          to="/app/wallet"
          className="w-10 h-10 rounded-full flex items-center justify-center text-primary"
          aria-label="Назад"
        >
          <Icon name="arrow_back" size={22} />
        </Link>
        <h1 className="headline text-h2 font-extrabold text-on-surface">Пополнение</h1>
      </div>

      <div className="glass-panel rounded-card p-md space-y-3">
        <label className="block text-xs font-bold uppercase tracking-widest text-on-surface-variant">Сумма, ₽</label>
        <input
          type="number"
          value={amount}
          onChange={(e) => setAmount(e.currentTarget.value)}
          className="w-full bg-surface-container-highest text-on-surface border border-outline-variant/40 rounded-card px-3 py-3 text-sm placeholder:text-on-surface-variant/50 focus:outline-none focus:ring-2 focus:ring-primary/40 focus:border-primary"
          min={50}
          step={50}
        />
        <div className="grid grid-cols-2 gap-2">
          {['500', '1000', '2000', '5000'].map((v) => (
            <button
              key={v}
              type="button"
              onClick={() => setAmount(v)}
              className="glass-panel rounded-card py-2 text-sm font-bold"
            >
              {v}
            </button>
          ))}
        </div>
        <p className="text-xs text-on-surface-variant">От 50 до 300 000 ₽ за одно пополнение.</p>
      </div>

      <div className="glass-panel rounded-card p-md space-y-2">
        <p className="text-sm font-bold text-on-surface">Карта кошелька</p>
        {card?.attached ? (
          <p className="text-sm text-on-surface">
            {card.title ?? (card.last4 ? `Карта ···· ${card.last4}` : 'Карта привязана')}
          </p>
        ) : (
          <p className="text-xs text-on-surface-variant">
            Карта ещё не привязана. При первом пополнении через ЮKassa карта сохранится в кошельке
            и будет использоваться для следующих операций.
          </p>
        )}
        <p className="text-xs text-on-surface-variant">
          Оплата на защищённой странице ЮKassa. После оплаты вы вернётесь в кошелёк.
        </p>
      </div>

      {error && (
        <div className="rounded-card bg-red-500/10 border border-red-500/30 p-3 text-sm text-red-300">
          {error}
        </div>
      )}

      <GradientButton
        fullWidth
        variant="cta"
        disabled={busy || !amount.trim() || Number(amount) <= 0}
        onClick={() => void submit()}
      >
        {busy ? 'Создаём платёж…' : card?.attached ? 'Оплатить с карты кошелька' : 'Привязать карту и пополнить'}
      </GradientButton>
    </div>
  )
}
