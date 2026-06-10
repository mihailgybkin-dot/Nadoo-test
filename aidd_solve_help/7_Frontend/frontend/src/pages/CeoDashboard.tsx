import { useEffect, useState } from 'react'
import { api } from '../auth'
import { Icon } from '../ui/Icon'
import { Spinner } from '../ui/Spinner'

type Dashboard = {
  users_count?: number
  rental_listings_count?: number
  task_listings_count?: number
  completed_deals_count?: number
  total_turnover?: number
  total_platform_commission?: number
}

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

export default function CeoDashboard() {
  const [data, setData] = useState<Dashboard | null>(null)
  const [error, setError] = useState('')

  useEffect(() => {
    api.get<Dashboard>('/v1/ceo/dashboard').then(setData).catch((e: Error) => setError(e.message))
  }, [])

  if (error) {
    return (
      <div className="px-5 pt-4 pb-6 max-w-md mx-auto">
        <div className="rounded-xl border border-red-500/30 bg-red-500/10 p-3 text-sm text-red-300">
          {error}
        </div>
      </div>
    )
  }

  if (!data) {
    return <div className="flex justify-center py-16"><Spinner size="lg" /></div>
  }

  const items: StatItem[] = [
    { label: 'Пользователей', value: data.users_count ?? 0, icon: 'group', tone: 'primary' },
    { label: 'Объявлений аренды', value: data.rental_listings_count ?? 0, icon: 'vpn_key', tone: 'primary' },
    { label: 'Объявлений заданий', value: data.task_listings_count ?? 0, icon: 'task_alt', tone: 'secondary' },
    { label: 'Завершённых сделок', value: data.completed_deals_count ?? 0, icon: 'verified', tone: 'secondary' },
    { label: 'Оборот', value: data.total_turnover ?? 0, icon: 'paid', tone: 'tertiary' },
    { label: 'Комиссия платформы', value: data.total_platform_commission ?? 0, icon: 'savings', tone: 'tertiary' },
  ]

  return (
    <div className="px-5 pt-4 pb-6 max-w-md mx-auto space-y-md">
      <h1 className="headline text-2xl font-extrabold text-on-surface">Дашборд CEO</h1>
      <div className="grid grid-cols-1 sm:grid-cols-2 gap-gutter">
        {items.map((it) => (
          <StatCard key={it.label} item={it} />
        ))}
      </div>
    </div>
  )
}
