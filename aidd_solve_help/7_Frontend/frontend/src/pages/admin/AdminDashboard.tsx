import { useEffect, useState } from 'react'
import { adminApi, type AdminDashboard } from '../../lib/adminApi'
import { Icon } from '../../ui/Icon'
import { Spinner } from '../../ui/Spinner'

type StatItem = {
  label: string
  value: number
  icon: string
  tone: 'primary' | 'secondary' | 'tertiary'
}

function StatCard({ item }: { item: StatItem }) {
  const toneClass =
    item.tone === 'primary'
      ? 'text-primary bg-primary/10 border-primary/20'
      : item.tone === 'secondary'
        ? 'text-secondary bg-secondary/10 border-secondary/20'
        : 'text-tertiary bg-tertiary/10 border-tertiary/20'

  return (
    <div className="glass-panel rounded-xl p-md flex items-center gap-3">
      <div className={`w-11 h-11 rounded-xl flex items-center justify-center border ${toneClass}`}>
        <Icon name={item.icon} size={22} filled />
      </div>
      <div className="flex-1 min-w-0">
        <p className="text-[11px] text-on-surface-variant uppercase tracking-wide">{item.label}</p>
        <p className="headline text-xl font-extrabold text-on-surface">
          {item.value.toLocaleString('ru-RU')}
        </p>
      </div>
    </div>
  )
}

export default function AdminDashboardPage() {
  const [data, setData] = useState<AdminDashboard | null>(null)
  const [error, setError] = useState('')

  useEffect(() => {
    adminApi
      .getDashboard()
      .then(setData)
      .catch((e: Error) => setError(e.message))
  }, [])

  if (error) {
    return (
      <div className="rounded-xl border border-red-500/30 bg-red-500/10 p-3 text-sm text-red-300">
        {error}
      </div>
    )
  }

  if (!data) {
    return (
      <div className="flex justify-center py-12">
        <Spinner size="lg" />
      </div>
    )
  }

  const items: StatItem[] = [
    { label: 'Пользователей', value: data.users_count ?? 0, icon: 'group', tone: 'primary' },
    { label: 'Регистраций сегодня', value: data.registrations_today ?? 0, icon: 'person_add', tone: 'primary' },
    { label: 'Регистраций за 7 дней', value: data.registrations_7d ?? 0, icon: 'trending_up', tone: 'secondary' },
    { label: 'Объявлений аренды', value: data.rental_listings_count ?? 0, icon: 'vpn_key', tone: 'primary' },
    { label: 'Объявлений заданий', value: data.task_listings_count ?? 0, icon: 'task_alt', tone: 'secondary' },
    { label: 'Активных сделок', value: data.deals_active_count ?? 0, icon: 'handshake', tone: 'secondary' },
    { label: 'Завершённых сделок', value: data.completed_deals_count ?? 0, icon: 'verified', tone: 'tertiary' },
    { label: 'Отменённых сделок', value: data.cancelled_deals_count ?? 0, icon: 'cancel', tone: 'tertiary' },
    { label: 'Верификация (ожидают)', value: data.verification_pending_count ?? 0, icon: 'badge', tone: 'primary' },
    { label: 'Оборот', value: data.total_turnover ?? 0, icon: 'paid', tone: 'tertiary' },
    { label: 'Комиссия платформы', value: data.total_platform_commission ?? 0, icon: 'savings', tone: 'tertiary' },
  ]

  return (
    <div className="grid grid-cols-1 sm:grid-cols-2 gap-gutter">
      {items.map((it) => (
        <StatCard key={it.label} item={it} />
      ))}
    </div>
  )
}
