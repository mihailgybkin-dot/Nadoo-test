import { useEffect, useState } from 'react'
import { NavLink, Outlet } from 'react-router-dom'
import { fetchCurrentRole, isFullAdmin } from '../../lib/adminApi'

const ALL_TABS = [
  { to: '/app/admin', end: true, label: 'Обзор', fullAdminOnly: false },
  { to: '/app/admin/verification', label: 'Верификация', fullAdminOnly: true },
  { to: '/app/admin/users', label: 'Пользователи', fullAdminOnly: true },
  { to: '/app/admin/deals', label: 'Сделки', fullAdminOnly: true },
] as const

export default function AdminLayout() {
  const [role, setRole] = useState('')

  useEffect(() => {
    fetchCurrentRole().then(setRole).catch(() => setRole('USER'))
  }, [])

  const tabs = ALL_TABS.filter((t) => !t.fullAdminOnly || isFullAdmin(role))

  return (
    <div className="px-5 pt-4 pb-6 max-w-3xl mx-auto space-y-md">
      <h1 className="headline text-2xl font-extrabold text-on-surface">Админ-панель</h1>
      <nav className="flex flex-wrap gap-2">
        {tabs.map((tab) => (
          <NavLink
            key={tab.to}
            to={tab.to}
            end={'end' in tab ? tab.end : false}
            className={({ isActive }) =>
              `px-3 py-1.5 rounded-lg text-sm font-semibold border transition-colors ${
                isActive
                  ? 'bg-primary/20 border-primary/40 text-primary'
                  : 'border-outline-variant/40 text-on-surface-variant hover:bg-surface-container-high'
              }`
            }
          >
            {tab.label}
          </NavLink>
        ))}
      </nav>
      <Outlet />
    </div>
  )
}
