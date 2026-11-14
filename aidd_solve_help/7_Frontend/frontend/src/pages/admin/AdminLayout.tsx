import { useEffect, useState } from 'react'
import { NavLink, Outlet } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { adminApi, fetchCurrentRole, isFullAdmin } from '../../lib/adminApi'

type BadgeKey = 'verification' | 'listings' | 'inbox' | 'errors' | 'security' | null

export default function AdminLayout() {
  const { t } = useTranslation()
  const [role, setRole] = useState('')
  const [verificationPending, setVerificationPending] = useState(0)
  const [listingsPending, setListingsPending] = useState(0)
  const [inboxOpen, setInboxOpen] = useState(0)
  const [errorsOpen, setErrorsOpen] = useState(0)
  const [securityOpen, setSecurityOpen] = useState(0)

  const ALL_TABS: Array<{
    to: string
    end?: boolean
    label: string
    fullAdminOnly: boolean
    badgeKey: BadgeKey
  }> = [
    { to: '/app/admin', end: true, label: t('admin.tabOverview'), fullAdminOnly: false, badgeKey: null },
    { to: '/app/admin/listings', label: t('admin.tabListings'), fullAdminOnly: true, badgeKey: 'listings' },
    { to: '/app/admin/verification', label: t('admin.tabVerification'), fullAdminOnly: true, badgeKey: 'verification' },
    { to: '/app/admin/users', label: t('admin.tabUsers'), fullAdminOnly: true, badgeKey: null },
    { to: '/app/admin/deals', label: t('admin.tabDeals'), fullAdminOnly: true, badgeKey: null },
    { to: '/app/admin/inbox', label: 'Обращения в поддержку', fullAdminOnly: true, badgeKey: 'inbox' },
    { to: '/app/admin/errors', label: 'Ошибки', fullAdminOnly: true, badgeKey: 'errors' },
    { to: '/app/admin/security', label: 'Безопасность', fullAdminOnly: true, badgeKey: 'security' },
    { to: '/app/admin/payouts', label: t('admin.tabPayouts'), fullAdminOnly: true, badgeKey: null },
    { to: '/app/admin/audit', label: t('admin.tabAudit'), fullAdminOnly: true, badgeKey: null },
  ]

  useEffect(() => {
    fetchCurrentRole().then(setRole).catch(() => setRole('USER'))
  }, [])

  useEffect(() => {
    if (!isFullAdmin(role)) return
    let cancelled = false
    const load = () => {
      adminApi
        .getDashboard()
        .then((d) => {
          if (cancelled) return
          setVerificationPending(Number(d.verification_pending_count ?? 0))
          setListingsPending(Number(d.listings_pending_count ?? 0))
        })
        .catch(() => {
          /* ignore */
        })
      adminApi
        .getInboxOpenCount()
        .then((r) => {
          if (cancelled) return
          setInboxOpen(Number(r.open_count ?? 0))
        })
        .catch(() => {
          /* ignore */
        })
      adminApi
        .getClientErrorsOpenCount()
        .then((r) => {
          if (cancelled) return
          setErrorsOpen(Number(r.open_count ?? 0))
        })
        .catch(() => {
          /* ignore */
        })
      adminApi
        .getSecurityEventsOpenCount()
        .then((r) => {
          if (cancelled) return
          setSecurityOpen(Number(r.open_count ?? 0))
        })
        .catch(() => {
          /* ignore */
        })
    }
    load()
    const id = window.setInterval(load, 30000)
    const onRefresh = () => load()
    window.addEventListener('nadoo-admin-badges-refresh', onRefresh)
    return () => {
      cancelled = true
      window.clearInterval(id)
      window.removeEventListener('nadoo-admin-badges-refresh', onRefresh)
    }
  }, [role])

  const tabs = ALL_TABS.filter((tab) => !tab.fullAdminOnly || isFullAdmin(role))

  const badgeFor = (key: BadgeKey) => {
    if (key === 'verification') return verificationPending
    if (key === 'listings') return listingsPending
    if (key === 'inbox') return inboxOpen
    if (key === 'errors') return errorsOpen
    if (key === 'security') return securityOpen
    return 0
  }

  return (
    <div className="px-5 pt-4 pb-6 max-w-3xl mx-auto space-y-md">
      <h1 className="headline text-2xl font-extrabold text-on-surface">{t('admin.title')}</h1>
      <nav className="flex flex-wrap gap-2">
        {tabs.map((tab) => {
          const count = badgeFor(tab.badgeKey)
          return (
            <NavLink
              key={tab.to}
              to={tab.to}
              end={'end' in tab ? tab.end : false}
              className={({ isActive }) =>
                `relative px-3 py-1.5 rounded-lg text-sm font-semibold border transition-colors ${
                  isActive
                    ? 'bg-primary/20 border-primary/40 text-primary'
                    : 'border-outline-variant/40 text-on-surface-variant hover:bg-surface-container-high'
                }`
              }
            >
              {tab.label}
              {count > 0 && (
                <span className="absolute -top-1.5 -right-1.5 min-w-[18px] h-[18px] px-1 rounded-full bg-red-500 text-white text-[10px] font-bold flex items-center justify-center">
                  {count > 99 ? '99+' : count}
                </span>
              )}
            </NavLink>
          )
        })}
      </nav>
      <Outlet />
    </div>
  )
}
