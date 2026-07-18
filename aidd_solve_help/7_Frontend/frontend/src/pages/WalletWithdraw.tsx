import { useCallback, useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { api } from '../auth'
import { Icon } from '../ui/Icon'
import { GradientButton } from '../ui/GradientButton'

type PayoutRequest = {
  id: string
  amount_rub: string
  destination_type: string
  destination: string
  status: string
  created_at: string
}

type WalletCard = {
  attached?: boolean
  title?: string
  last4?: string
}

const STATUS_LABEL: Record<string, string> = {
  pending: 'В обработке',
  processing: 'Выполняется',
  completed: 'Выполнена',
  rejected: 'Отклонена',
  cancelled: 'Отменена',
}

export default function WalletWithdraw() {
  const [amount, setAmount] = useState('500')
  const [method, setMethod] = useState<'sbp' | 'card'>('card')
  const [destination, setDestination] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const [success, setSuccess] = useState<string | null>(null)
  const [requests, setRequests] = useState<PayoutRequest[]>([])
  const [cancelBusy, setCancelBusy] = useState<string | null>(null)
  const [card, setCard] = useState<WalletCard | null>(null)

  const loadRequests = useCallback(async () => {
    try {
      const res = await api.get<{ payouts?: PayoutRequest[] }>('/v1/wallet/requests')
      setRequests(res.payouts ?? [])
    } catch {
      /* список не критичен */
    }
  }, [])

  const loadCard = useCallback(async () => {
    try {
      const res = await api.get<WalletCard>('/v1/wallet/card')
      setCard(res)
      if (res.attached && res.last4) {
        setDestination((prev) => prev || res.last4 || '')
        setMethod('card')
      }
    } catch {
      setCard(null)
    }
  }, [])

  useEffect(() => {
    void loadRequests()
    void loadCard()
  }, [loadRequests, loadCard])

  useEffect(() => {
    void (async () => {
      try {
        const st = await api.get<{ can_receive_payouts?: boolean }>('/v1/wallet/beneficiary/status')
        if (!st.can_receive_payouts) {
          setError('Сначала заполните реквизиты бенефициара в разделе «Верификация».')
        }
      } catch {
        /* ignore */
      }
    })()
  }, [])

  const submit = async () => {
    const value = Number(amount)
    const dest =
      method === 'card' && card?.attached && !destination.trim()
        ? card.last4 || 'attached'
        : destination.trim()
    if (!Number.isFinite(value) || value <= 0 || !dest) return
    setBusy(true)
    setError(null)
    setSuccess(null)
    try {
      await api.post('/v1/wallet/withdraw', {
        amount_rub: value,
        destination_type: method,
        destination: dest,
      })
      setSuccess('Заявка на вывод создана. Сумма удержана с баланса и будет переведена после обработки.')
      if (!(method === 'card' && card?.attached)) setDestination('')
      await loadRequests()
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Не удалось создать заявку')
    } finally {
      setBusy(false)
    }
  }

  const cancelRequest = async (id: string) => {
    setCancelBusy(id)
    try {
      await api.post(`/v1/wallet/withdraw/${id}/cancel`, {})
      await loadRequests()
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Не удалось отменить заявку')
    } finally {
      setCancelBusy(null)
    }
  }

  const canSubmit =
    Number(amount) > 0 &&
    (method === 'card'
      ? Boolean(card?.attached) || destination.trim().length >= 4
      : destination.trim().length >= 4)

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
        <h1 className="headline text-h2 font-extrabold text-on-surface">Вывод</h1>
      </div>

      <div className="glass-panel rounded-card p-md space-y-2 text-sm text-on-surface-variant">
        <p>
          Для выплат по сделкам заполните{' '}
          <Link to="/app/verification#beneficiary" className="text-primary font-semibold">
            реквизиты бенефициара
          </Link>{' '}
          в верификации. Карта для вывода — та же, что привязана к кошельку при пополнении.
        </p>
      </div>

      <div className="glass-panel rounded-card p-md space-y-3">
        <label className="block text-xs font-bold uppercase tracking-widest text-on-surface-variant">Сумма, ₽</label>
        <input
          type="number"
          value={amount}
          onChange={(e) => setAmount(e.currentTarget.value)}
          className="w-full bg-surface-container-highest text-on-surface border border-outline-variant/40 rounded-card px-3 py-3 text-sm placeholder:text-on-surface-variant/50 focus:outline-none focus:ring-2 focus:ring-primary/40 focus:border-primary"
          min={100}
          step={50}
        />
        <p className="text-xs text-on-surface-variant">Минимальная сумма вывода — 100 ₽.</p>
      </div>

      <div className="glass-panel rounded-card p-md space-y-3">
        <p className="text-sm font-bold text-on-surface">Куда вывести</p>
        <button
          type="button"
          onClick={() => setMethod('card')}
          className={`w-full glass-panel rounded-card p-md flex items-center justify-between border ${
            method === 'card' ? 'border-primary/40 bg-primary/5' : 'border-white/5'
          }`}
        >
          <span className="text-sm font-semibold text-on-surface">Карта кошелька</span>
          <Icon name="credit_card" size={20} className="text-on-surface-variant" />
        </button>
        <button
          type="button"
          onClick={() => setMethod('sbp')}
          className={`w-full glass-panel rounded-card p-md flex items-center justify-between border ${
            method === 'sbp' ? 'border-primary/40 bg-primary/5' : 'border-white/5'
          }`}
        >
          <span className="text-sm font-semibold text-on-surface">СБП (по номеру телефона)</span>
          <Icon name="call" size={20} className="text-on-surface-variant" />
        </button>

        {method === 'card' ? (
          card?.attached ? (
            <p className="text-sm text-on-surface">
              {card.title ?? (card.last4 ? `Карта ···· ${card.last4}` : 'Карта привязана')}
            </p>
          ) : (
            <div className="space-y-2">
              <p className="text-xs text-amber-200">
                Карта ещё не привязана. Сначала пополните кошелёк — карта сохранится автоматически.
              </p>
              <Link to="/app/wallet/topup" className="inline-block text-sm font-bold text-primary">
                Перейти к пополнению →
              </Link>
              <input
                inputMode="numeric"
                value={destination}
                onChange={(e) => setDestination(e.currentTarget.value)}
                placeholder="Или укажите номер карты вручную"
                className="w-full bg-surface-container-highest text-on-surface border border-outline-variant/40 rounded-card px-3 py-3 text-sm"
              />
            </div>
          )
        ) : (
          <input
            inputMode="tel"
            value={destination}
            onChange={(e) => setDestination(e.currentTarget.value)}
            placeholder="Телефон, например +79991234567"
            className="w-full bg-surface-container-highest text-on-surface border border-outline-variant/40 rounded-card px-3 py-3 text-sm"
          />
        )}
      </div>

      {error && (
        <div className="rounded-card bg-red-500/10 border border-red-500/30 p-3 text-sm text-red-300">
          {error}
        </div>
      )}
      {success && (
        <div className="rounded-card bg-green-500/10 border border-green-500/30 p-3 text-sm text-green-300">
          {success}
        </div>
      )}

      <GradientButton
        fullWidth
        variant="cta"
        disabled={busy || !canSubmit}
        onClick={() => void submit()}
      >
        {busy ? 'Отправляем…' : 'Создать заявку на вывод'}
      </GradientButton>

      {requests.length > 0 && (
        <div className="glass-panel rounded-card p-md space-y-3">
          <p className="text-sm font-bold text-on-surface">Мои заявки</p>
          {requests.map((r) => (
            <div key={r.id} className="flex items-center justify-between gap-2 border-b border-outline-variant/20 pb-2 last:border-b-0 last:pb-0">
              <div className="min-w-0">
                <p className="text-sm font-semibold text-on-surface">
                  {Number(r.amount_rub).toLocaleString('ru-RU')} ₽ · {r.destination_type === 'sbp' ? 'СБП' : 'Карта'}{' '}
                  {r.destination}
                </p>
                <p className="text-xs text-on-surface-variant">
                  {STATUS_LABEL[r.status] ?? r.status} · {new Date(r.created_at).toLocaleDateString('ru-RU')}
                </p>
              </div>
              {r.status === 'pending' && (
                <button
                  type="button"
                  disabled={cancelBusy === r.id}
                  onClick={() => void cancelRequest(r.id)}
                  className="shrink-0 text-xs font-bold text-red-300 bg-red-500/15 rounded-lg px-3 py-1.5 disabled:opacity-50"
                >
                  Отменить
                </button>
              )}
            </div>
          ))}
        </div>
      )}
    </div>
  )
}
