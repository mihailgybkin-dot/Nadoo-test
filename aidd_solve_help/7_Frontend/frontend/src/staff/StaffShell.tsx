import { useEffect, useState, type FormEvent } from 'react'
import { NavLink, Outlet, useLocation, useNavigate } from 'react-router-dom'
import { adminApi } from '../lib/adminApi'
import { STAFF_SECTIONS, sectionForPath, staffRoleLabel, type StaffSection } from '../lib/staffRoles'
import { useThemeMode } from '../theme/useThemeMode'
import { Icon } from '../ui/Icon'
import { Modal } from '../ui/Modal'
import { useStaffAuth } from './StaffAuthContext'
import { PasswordRequirements, isStaffPasswordValid } from './passwordPolicy'
import './staff.css'

type Badges = Partial<Record<StaffSection, number>>

const BADGE_POLL_MS = 30_000

function useSectionBadges(sections: string[]): Badges {
  const [badges, setBadges] = useState<Badges>({})
  const key = sections.join(',')

  useEffect(() => {
    let cancelled = false
    const has = (s: string) => sections.includes(s)
    const put = (patch: Badges) => {
      if (!cancelled) setBadges((prev) => ({ ...prev, ...patch }))
    }
    const load = () => {
      if (has('dashboard') && (has('listings') || has('verification'))) {
        adminApi
          .getDashboard()
          .then((d) =>
            put({
              listings: has('listings') ? Number(d.listings_pending_count ?? 0) : 0,
              verification: has('verification') ? Number(d.verification_pending_count ?? 0) : 0,
            }),
          )
          .catch(() => {})
      }
      if (has('inbox')) {
        adminApi.getInboxOpenCount().then((r) => put({ inbox: Number(r.open_count ?? 0) })).catch(() => {})
      }
      if (has('errors')) {
        adminApi.getClientErrorsOpenCount().then((r) => put({ errors: Number(r.open_count ?? 0) })).catch(() => {})
      }
      if (has('security')) {
        adminApi
          .getSecurityEventsOpenCount()
          .then((r) => put({ security: Number(r.open_count ?? 0) }))
          .catch(() => {})
      }
    }
    load()
    const id = window.setInterval(load, BADGE_POLL_MS)
    window.addEventListener('nadoo-admin-badges-refresh', load)
    return () => {
      cancelled = true
      window.clearInterval(id)
      window.removeEventListener('nadoo-admin-badges-refresh', load)
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [key])

  return badges
}

function ChangePasswordModal({ open, onClose }: { open: boolean; onClose: () => void }) {
  const { changePassword } = useStaffAuth()
  const [current, setCurrent] = useState('')
  const [next, setNext] = useState('')
  const [confirm, setConfirm] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [done, setDone] = useState(false)

  useEffect(() => {
    if (!open) return
    setCurrent('')
    setNext('')
    setConfirm('')
    setError('')
    setDone(false)
  }, [open])

  const canSubmit = !!current && isStaffPasswordValid(next) && next === confirm && !busy

  const submit = async (e: FormEvent) => {
    e.preventDefault()
    if (!canSubmit) return
    setBusy(true)
    setError('')
    try {
      await changePassword(current, next)
      setDone(true)
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Не удалось сменить пароль')
    } finally {
      setBusy(false)
    }
  }

  return (
    <Modal open={open} onClose={onClose} title="Смена пароля" size="md">
      {done ? (
        <div className="staff-form">
          <p className="staff-ok">Пароль изменён. Другие сессии завершены.</p>
          <button type="button" className="staff-btn staff-btn--primary" onClick={onClose}>
            Готово
          </button>
        </div>
      ) : (
        <form className="staff-form" onSubmit={(e) => void submit(e)}>
          <label className="staff-field">
            <span>Текущий пароль</span>
            <input type="password" autoComplete="current-password" value={current} onChange={(e) => setCurrent(e.target.value)} />
          </label>
          <label className="staff-field">
            <span>Новый пароль</span>
            <input type="password" autoComplete="new-password" maxLength={20} value={next} onChange={(e) => setNext(e.target.value)} />
          </label>
          <label className="staff-field">
            <span>Повторите новый пароль</span>
            <input type="password" autoComplete="new-password" maxLength={20} value={confirm} onChange={(e) => setConfirm(e.target.value)} />
          </label>
          <PasswordRequirements password={next} confirm={confirm} />
          {error && <p className="staff-error">{error}</p>}
          <button type="submit" className="staff-btn staff-btn--primary" disabled={!canSubmit}>
            {busy ? 'Сохраняем…' : 'Сменить пароль'}
          </button>
        </form>
      )}
    </Modal>
  )
}

export default function StaffShell() {
  const { me, logout } = useStaffAuth()
  const { isDark, toggle } = useThemeMode()
  const navigate = useNavigate()
  const location = useLocation()
  const [pwOpen, setPwOpen] = useState(false)

  const sections = me?.sections ?? []
  const badges = useSectionBadges(sections)
  const menu = STAFF_SECTIONS.filter((s) => sections.includes(s.key))
  const current = sectionForPath(location.pathname)

  const onLogout = async () => {
    await logout()
    navigate('/login', { replace: true })
  }

  return (
    <div className="staff-shell">
      <aside className="staff-sidebar">
        <div className="staff-brand">
          <span className="staff-brand__mark">N</span>
          <span className="staff-brand__name">Nadoo · Админ-панель</span>
        </div>
        <nav className="staff-nav">
          {menu.map((s) => {
            const count = badges[s.key] ?? 0
            return (
              <NavLink
                key={s.key}
                to={s.path}
                end={s.path === '/'}
                className={({ isActive }) => `staff-nav__item${isActive ? ' is-active' : ''}`}
              >
                <Icon name={s.icon} size={20} />
                <span className="staff-nav__label">{s.label}</span>
                {count > 0 && <span className="staff-nav__badge">{count > 99 ? '99+' : count}</span>}
              </NavLink>
            )
          })}
        </nav>
      </aside>

      <div className="staff-main">
        <header className="staff-header">
          <h1 className="staff-header__title">{current?.label ?? 'Админ-панель'}</h1>
          <div className="staff-header__right">
            <div className="staff-user">
              <span className="staff-user__name">{me?.display_name || me?.email}</span>
              <span className="staff-user__role">{staffRoleLabel(me?.role)}</span>
            </div>
            <button
              type="button"
              className="staff-icon-btn"
              onClick={toggle}
              aria-label={isDark ? 'Светлая тема' : 'Тёмная тема'}
              title={isDark ? 'Светлая тема' : 'Тёмная тема'}
            >
              <Icon name={isDark ? 'light_mode' : 'dark_mode'} size={20} />
            </button>
            <button
              type="button"
              className="staff-icon-btn"
              onClick={() => setPwOpen(true)}
              aria-label="Сменить пароль"
              title="Сменить пароль"
            >
              <Icon name="key" size={20} />
            </button>
            <button type="button" className="staff-btn staff-btn--ghost" onClick={() => void onLogout()}>
              <Icon name="logout" size={18} />
              Выйти
            </button>
          </div>
        </header>
        <main className="staff-content">
          <Outlet />
        </main>
      </div>

      <ChangePasswordModal open={pwOpen} onClose={() => setPwOpen(false)} />
    </div>
  )
}
