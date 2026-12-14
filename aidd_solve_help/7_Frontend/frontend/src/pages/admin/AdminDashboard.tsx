import { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { adminApi, type AdminDashboard } from '../../lib/adminApi'
import { adminPath } from '../../lib/adminPaths'
import { useStaffAuthOptional } from '../../staff/StaffAuthContext'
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
  const { t } = useTranslation()
  const staff = useStaffAuthOptional()
  const [data, setData] = useState<AdminDashboard | null>(null)
  const [error, setError] = useState('')

  const canOpen = (section: string) => (staff ? staff.hasSection(section) : true)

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

  const linkIf = (section: string, path: string) => (canOpen(section) ? adminPath(path) : undefined)

  // Бэк не отдаёт метрики, закрытые для роли (финансы/очереди) — такие карточки не показываем.
  const raw: Array<Omit<StatItem, 'value'> & { value: number | undefined }> = [
    { label: t('admin.usersCount'), value: data.users_count, icon: 'group', tone: 'primary' },
    { label: t('admin.registrationsToday'), value: data.registrations_today, icon: 'person_add', tone: 'primary' },
    { label: t('admin.registrations7d'), value: data.registrations_7d, icon: 'trending_up', tone: 'secondary' },
    {
      label: t('admin.listingsPending'),
      value: data.listings_pending_count,
      icon: 'fact_check',
      tone: 'warning',
      href: linkIf('listings', '/listings?status=pending'),
    },
    {
      label: t('admin.verificationPending'),
      value: data.verification_pending_count,
      icon: 'badge',
      tone: 'warning',
      href: linkIf('verification', '/verification'),
    },
    {
      label: t('admin.payoutsPending'),
      value: data.payouts_pending_count,
      icon: 'account_balance',
      tone: 'warning',
      href: linkIf('payouts', '/payouts'),
    },
    { label: t('admin.rentalListings'), value: data.rental_listings_count, icon: 'vpn_key', tone: 'primary' },
    { label: t('admin.taskListings'), value: data.task_listings_count, icon: 'task_alt', tone: 'secondary' },
    {
      label: t('admin.dealsActive'),
      value: data.deals_active_count,
      icon: 'handshake',
      tone: 'secondary',
      href: linkIf('deals', '/deals?status=active'),
    },
    { label: t('admin.dealsCompleted'), value: data.completed_deals_count, icon: 'verified', tone: 'tertiary' },
    { label: t('admin.dealsCancelled'), value: data.cancelled_deals_count, icon: 'cancel', tone: 'tertiary' },
    { label: t('admin.usersSuspended'), value: data.users_suspended_count, icon: 'block', tone: 'tertiary' },
    { label: t('admin.turnover'), value: data.total_turnover, icon: 'paid', tone: 'tertiary' },
    { label: t('admin.platformCommission'), value: data.total_platform_commission, icon: 'savings', tone: 'tertiary' },
  ]
  const items: StatItem[] = raw
    .filter((it) => it.value != null)
    .map((it) => ({ ...it, value: Number(it.value) }))

  const quickLinks = [
    { section: 'listings', path: '/listings', label: t('admin.linkListings') },
    { section: 'verification', path: '/verification', label: t('admin.linkVerification') },
    { section: 'payouts', path: '/payouts', label: t('admin.linkPayouts') },
    { section: 'audit', path: '/audit', label: t('admin.linkAudit') },
  ].filter((l) => canOpen(l.section))

  return (
    <div className="space-y-md">
      {quickLinks.length > 0 && (
        <p className="text-sm text-on-surface-variant">
          {t('admin.quickLinks')}{' '}
          {quickLinks.map((l, i) => (
            <span key={l.path}>
              {i > 0 && ' · '}
              <Link to={adminPath(l.path)} className="text-primary">{l.label}</Link>
            </span>
          ))}
        </p>
      )}
      <div className="grid grid-cols-1 sm:grid-cols-2 xl:grid-cols-3 gap-gutter">
        {items.map((it) => (
          <StatCard key={it.label} item={it} />
        ))}
      </div>
    </div>
  )
}
