import { useState } from 'react'
import { Link } from 'react-router-dom'
import { api } from '../auth'
import { useMeProfile } from '../hooks/useMeProfile'
import { Coin3DIcon } from '../components/coin3d/Coin3DIcon'
import { GradientButton } from '../ui/GradientButton'
import { Icon } from '../ui/Icon'

export default function ChildWallet() {
  const { profile, reload } = useMeProfile()
  const [busy, setBusy] = useState(false)
  const [msg, setMsg] = useState<string | null>(null)

  const approved = !!profile?.child_card_parent_approved
  const pending = !!profile?.child_card_link_requested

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

  return (
    <div className="px-container-padding pt-4 pb-8 max-w-md mx-auto space-y-lg">
      <h1 className="headline text-h1 font-extrabold text-on-surface text-center">Кошелёк</h1>

      <div className="glass-panel glow-cyan rounded-card p-md text-center space-y-2">
        <p className="text-xs text-on-surface-variant uppercase tracking-widest">Твои надлики</p>
        <div className="flex items-center justify-center gap-2">
          <Coin3DIcon coinId={profile?.preferred_coin} sizeClassName="w-10 h-10" />
          <span className="headline text-3xl font-extrabold text-secondary">
            {(profile?.nadlik_balance ?? 0).toLocaleString('ru-RU')}
          </span>
        </div>
      </div>

      <section className="glass-panel rounded-card p-md space-y-3">
        <h2 className="headline text-base font-bold text-on-surface flex items-center gap-2">
          <Icon name="credit_card" size={22} />
          Детская карта
        </h2>
        <p className="text-sm text-on-surface-variant leading-snug">
          Привязать банковскую карту можно только с разрешения родителя. Родитель увидит запрос в семейном кабинете.
        </p>
        {approved ? (
          <div className="rounded-xl bg-green-500/10 border border-green-500/30 p-3 text-sm text-green-300 font-semibold text-center">
            Карта привязана родителем: {profile?.child_demo_card_number || 'демо-карта'}.
          </div>
        ) : pending ? (
          <div className="rounded-xl bg-amber-500/10 border border-amber-500/30 p-3 text-sm text-amber-200 text-center">
            Ждём ответа родителя…
          </div>
        ) : (
          <GradientButton variant="cta" fullWidth disabled={busy} onClick={() => void requestCard()}>
            {busy ? 'Отправляем…' : 'Попросить родителя разрешить карту'}
          </GradientButton>
        )}
        {msg && <p className="text-xs text-center text-on-surface-variant">{msg}</p>}
      </section>

      <section className="glass-panel rounded-card p-md space-y-2">
        <h2 className="headline text-base font-bold text-on-surface">Как начисляются деньги</h2>
        <p className="text-sm text-on-surface-variant leading-snug">
          В демо-логике родитель создаёт задание в рублях. После подтверждения выполнения ребёнок получает рубли
          за вычетом комиссии сервиса и игровые деньги: 1 настоящий рубль задания = 1 игровая монета.
        </p>
      </section>

      <Link to="/app/child" className="block text-center text-sm font-bold text-primary">
        ← В кабинет
      </Link>
    </div>
  )
}
