import { useEffect, useState } from 'react'
import { NavLink, Outlet } from 'react-router-dom'
import { adminApi, fetchCurrentRole, isFullAdmin } from '../../lib/adminApi'

const ALL_TABS = [
  { to: '/app/admin', end: true, label: 'Обзор', fullAdminOnly: false, badgeKey: null },
  { to: '/app/admin/listings', label: 'Объявления', fullAdminOnly: true, badgeKey: 'listings' as const },
  { to: '/app/admin/verification', label: 'Верификация', fullAdminOnly: true, badgeKey: 'verification' as const },
  { to: '/app/admin/users', label: 'Пользователи', fullAdminOnly: true, badgeKey: null },
  { to: '/app/admin/deals', label: 'Сделки', fullAdminOnly: true, badgeKey: null },
  { to: '/app/admin/payouts', label: 'Выплаты', fullAdminOnly: true, badgeKey: null },
  { to: '/app/admin/audit', label: 'Журнал', fullAdminOnly: true, badgeKey: null },
] as const

export default function AdminLayout() {
  const [role, setRole] = useState('')
  const [verificationPending, setVerificationPending] = useState(0)
  const [listingsPending, setListingsPending] = useState(0)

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
    }
    load()
    const id = window.setInterval(load, 30000)
    return () => {
      cancelled = true
      window.clearInterval(id)
    }
  }, [role])

  const tabs = ALL_TABS.filter((t) => !t.fullAdminOnly || isFullAdmin(role))

  const badgeFor = (key: 'verification' | 'listings' | null) => {
    if (key === 'verification') return verificationPending
    if (key === 'listings') return listingsPending
    return 0
  }

  return (
    <div className="px-5 pt-4 pb-6 max-w-3xl mx-auto space-y-md">
      <h1 className="headline text-2xl font-extrabold text-on-surface">Админ-панель</h1>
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
