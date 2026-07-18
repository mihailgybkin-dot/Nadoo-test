import { useCallback, useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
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

const STATUS_LABEL: Record<string, string> = {
  pending: 'В обработке',
  processing: 'Выполняется',
  completed: 'Выполнена',
  rejected: 'Отклонена',
  cancelled: 'Отменена',
}

export default function ChildWallet() {
  const { profile, reload } = useMeProfile()
  const [busy, setBusy] = useState(false)
  const [withdrawBusy, setWithdrawBusy] = useState(false)
  const [msg, setMsg] = useState<string | null>(null)
  const [amount, setAmount] = useState('100')
  const [payouts, setPayouts] = useState<PayoutRequest[]>([])

  const approved = !!profile?.child_card_parent_approved
  const pending = !!profile?.child_card_link_requested
  const bound = !!profile?.child_payout_bound
  const balanceRub = Number(profile?.balance_rub ?? 0)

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
      setMsg('Сначала подключи родителя в кабинете')
      return
    }
    setBusy(true)
    setMsg(null)
    try {
      const res = await api.post<{ message?: string }>('/v1/users/me/child-card-request', {})
      setMsg(res.message ?? 'Запрос отправлен родителю')
      await reload()
    } catch (e) {
      setMsg(e instanceof Error ? e.message : 'Ошибка')
    } finally {
      setBusy(false)
    }
  }

  const withdraw = async () => {
    setWithdrawBusy(true)
    setMsg(null)
    try {
      await api.post('/v1/wallet/child-withdraw', { amount_rub: Number(amount.replace(',', '.')) })
      setMsg('Заявка на вывод отправлена')
      await reload()
      await loadPayouts()
    } catch (e) {
      setMsg(e instanceof Error ? e.message : 'Не удалось вывести')
    } finally {
      setWithdrawBusy(false)
    }
  }

  return (
    <div className="px-container-padding pt-4 pb-8 max-w-2xl mx-auto space-y-lg">
      <h1 className="headline text-h1 font-extrabold text-on-surface text-center">Кошелёк</h1>

      <div className="glass-panel glow-cyan rounded-card p-md text-center space-y-3">
        <p className="text-xs text-on-surface-variant uppercase tracking-widest">Твои надлики</p>
        <CoinShowcase
          coinId={profile?.preferred_coin}
          className="mx-auto w-full max-w-[220px] h-[180px]"
        />
        <span className="headline text-3xl font-extrabold text-secondary block">
          {(profile?.nadlik_balance ?? 0).toLocaleString('ru-RU')}
        </span>
        <p className="text-xs text-on-surface-variant">
          Надлики — игровые. Их нельзя вывести на карту.
        </p>
      </div>

      <div className="glass-panel rounded-card p-md text-center space-y-1">
        <p className="text-xs text-on-surface-variant uppercase tracking-widest">Рубли с семейных заданий</p>
        <span className="headline text-2xl font-extrabold text-on-surface block">
          {balanceRub.toLocaleString('ru-RU', { minimumFractionDigits: 0, maximumFractionDigits: 2 })} ₽
        </span>
      </div>

      <section className="glass-panel rounded-card p-md space-y-3">
        <h2 className="headline text-base font-bold text-on-surface flex items-center gap-2">
          <Icon name="credit_card" size={22} />
          Карта для вывода
        </h2>
        <p className="text-sm text-on-surface-variant leading-snug">
          Карту или СБП указывает только родитель в семейном кабинете. Ты можешь вывести рубли, заработанные
          на семейных заданиях, только на эту карту.
        </p>
        {bound && approved ? (
          <div className="rounded-xl bg-green-500/10 border border-green-500/30 p-3 text-sm text-green-300 font-semibold text-center space-y-1">
            <p>Родитель привязал: {profile?.wallet_card_title || 'карта/СБП'}</p>
          </div>
        ) : pending ? (
          <div className="rounded-xl bg-amber-500/10 border border-amber-500/30 p-3 text-sm text-amber-200 text-center">
            Ждём, пока родитель укажет карту…
          </div>
        ) : (
          <GradientButton variant="cta" fullWidth disabled={busy} onClick={() => void requestCard()}>
            {busy ? 'Отправляем…' : 'Попросить родителя привязать карту'}
          </GradientButton>
        )}
      </section>

      {bound && approved && (
        <section className="glass-panel rounded-card p-md space-y-3">
          <h2 className="headline text-base font-bold text-on-surface">Вывести рубли</h2>
          <p className="text-xs text-on-surface-variant">
            Минимум 100 ₽. Вывод только на карту родителя. Это не обмен надликов.
          </p>
          <input
            type="number"
            min={100}
            step={1}
            value={amount}
            onChange={(e) => setAmount(e.target.value)}
            className="w-full rounded-xl bg-surface-container-high border border-outline-variant/40 px-3 py-2 text-on-surface"
            placeholder="Сумма, ₽"
          />
          <GradientButton
            variant="cta"
            fullWidth
            disabled={withdrawBusy || balanceRub < 100}
            onClick={() => void withdraw()}
          >
            {withdrawBusy ? 'Отправляем…' : 'Вывести на карту родителя'}
          </GradientButton>
        </section>
      )}

      {payouts.length > 0 && (
        <section className="glass-panel rounded-card p-md space-y-2">
          <h2 className="headline text-base font-bold text-on-surface">Заявки на вывод</h2>
          {payouts.slice(0, 5).map((p) => (
            <div key={p.id} className="flex justify-between text-sm border-b border-outline-variant/20 py-2">
              <span>{p.amount_rub} ₽ → {p.destination}</span>
              <span className="text-on-surface-variant">{STATUS_LABEL[p.status] ?? p.status}</span>
            </div>
          ))}
        </section>
      )}

      <section className="glass-panel rounded-card p-md space-y-2">
        <h2 className="headline text-base font-bold text-on-surface">Как начисляются деньги</h2>
        <p className="text-sm text-on-surface-variant leading-snug">
          Родитель создаёт задание в рублях. После подтверждения выполнения ты получаешь рубли
          (за вычетом комиссии сервиса) и игровые надлики: 1 ₽ задания = 1 надлик. Надлики тратятся
          в Надо маркете; рубли можно вывести на карту, которую указал родитель.
        </p>
      </section>

      {msg && <p className="text-xs text-center text-on-surface-variant">{msg}</p>}

      <Link to="/app/child" className="block text-center text-sm font-bold text-primary">
        ← В кабинет
      </Link>
    </div>
  )
}
