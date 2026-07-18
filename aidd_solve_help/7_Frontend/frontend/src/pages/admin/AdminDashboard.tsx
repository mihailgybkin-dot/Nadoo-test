import { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { adminApi, type AdminDashboard } from '../../lib/adminApi'
import { Icon } from '../../ui/Icon'
import { Spinner } from '../../ui/Spinner'

type StatItem = {
  label: string
  value: number
  icon: string
  tone: 'primary' | 'secondary' | 'tertiary' | 'warning'
  href?: string
}

function StatCard({ item }: { item: StatItem }) {
  const toneClass =
    item.tone === 'primary'
      ? 'text-primary bg-primary/10 border-primary/20'
      : item.tone === 'secondary'
        ? 'text-secondary bg-secondary/10 border-secondary/20'
        : item.tone === 'warning'
          ? 'text-amber-400 bg-amber-400/10 border-amber-400/20'
          : 'text-tertiary bg-tertiary/10 border-tertiary/20'

  const inner = (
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

  if (item.href) {
    return (
      <Link to={item.href} className="block hover:opacity-90 transition-opacity">
        {inner}
      </Link>
    )
  }
  return inner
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
    {
      label: 'Объявлений на модерации',
      value: data.listings_pending_count ?? 0,
      icon: 'fact_check',
      tone: 'warning',
      href: '/app/admin/listings?status=pending',
    },
    {
      label: 'Верификация (ожидают)',
      value: data.verification_pending_count ?? 0,
      icon: 'badge',
      tone: 'warning',
      href: '/app/admin/verification',
    },
    {
      label: 'Выплаты (ожидают)',
      value: data.payouts_pending_count ?? 0,
      icon: 'account_balance',
      tone: 'warning',
      href: '/app/admin/payouts',
    },
    { label: 'Объявлений аренды', value: data.rental_listings_count ?? 0, icon: 'vpn_key', tone: 'primary' },
    { label: 'Объявлений заданий', value: data.task_listings_count ?? 0, icon: 'task_alt', tone: 'secondary' },
    { label: 'Активных сделок', value: data.deals_active_count ?? 0, icon: 'handshake', tone: 'secondary', href: '/app/admin/deals?status=active' },
    { label: 'Завершённых сделок', value: data.completed_deals_count ?? 0, icon: 'verified', tone: 'tertiary' },
    { label: 'Отменённых сделок', value: data.cancelled_deals_count ?? 0, icon: 'cancel', tone: 'tertiary' },
    { label: 'Заблокированных', value: data.users_suspended_count ?? 0, icon: 'block', tone: 'tertiary' },
    { label: 'Оборот', value: data.total_turnover ?? 0, icon: 'paid', tone: 'tertiary' },
    { label: 'Комиссия платформы', value: data.total_platform_commission ?? 0, icon: 'savings', tone: 'tertiary' },
  ]

  return (
    <div className="space-y-md">
      <p className="text-sm text-on-surface-variant">
        Быстрые разделы:{' '}
        <Link to="/app/admin/listings" className="text-primary">объявления</Link>
        {' · '}
        <Link to="/app/admin/verification" className="text-primary">верификация</Link>
        {' · '}
        <Link to="/app/admin/payouts" className="text-primary">выплаты</Link>
        {' · '}
        <Link to="/app/admin/audit" className="text-primary">журнал действий</Link>
      </p>
      <div className="grid grid-cols-1 sm:grid-cols-2 gap-gutter">
        {items.map((it) => (
          <StatCard key={it.label} item={it} />
        ))}
      </div>
    </div>
  )
}
