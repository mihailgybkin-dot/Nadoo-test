import { useEffect, useState, type FormEvent } from 'react'
import { useNavigate } from 'react-router-dom'
import { adminPath } from '../../lib/adminPaths'
import { staffAdminApi, type StaffCard } from '../../lib/adminApi'
import {
  STAFF_ROLES,
  STAFF_STATUSES,
  formatStaffDate,
  staffRoleLabel,
  staffStatusLabel,
  staffStatusTone,
} from '../../lib/staffRoles'
import { useStaffAuth } from '../../staff/StaffAuthContext'
import { Icon } from '../../ui/Icon'
import { Modal } from '../../ui/Modal'
import { Spinner } from '../../ui/Spinner'

function CreateStaffModal({
  open,
  roles,
  onClose,
  onCreated,
}: {
  open: boolean
  roles: string[]
  onClose: () => void
  onCreated: (card: StaffCard) => void
}) {
  const [name, setName] = useState('')
  const [email, setEmail] = useState('')
  const [role, setRole] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')

  useEffect(() => {
    if (!open) return
    setName('')
    setEmail('')
    setRole(roles[0] ?? '')
    setError('')
  }, [open, roles])

  const submit = async (e: FormEvent) => {
    e.preventDefault()
    if (!name.trim() || !email.trim() || !role) return
    setBusy(true)
    setError('')
    try {
      const card = await staffAdminApi.create({ display_name: name.trim(), email: email.trim(), role })
      onCreated(card)
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Не удалось создать доступ')
    } finally {
      setBusy(false)
    }
  }

  return (
    <Modal open={open} onClose={onClose} title="Создать доступ" size="md">
      <form className="staff-form" onSubmit={(e) => void submit(e)}>
        <label className="staff-field">
          <span>Имя</span>
          <input value={name} onChange={(e) => setName(e.target.value)} maxLength={120} autoFocus />
        </label>
        <label className="staff-field">
          <span>Email</span>
          <input type="email" value={email} onChange={(e) => setEmail(e.target.value)} />
        </label>
        <label className="staff-field">
          <span>Роль</span>
          <select value={role} onChange={(e) => setRole(e.target.value)}>
            {roles.map((r) => (
              <option key={r} value={r}>
                {staffRoleLabel(r)}
              </option>
            ))}
          </select>
        </label>
        <p className="staff-hint" style={{ textAlign: 'left' }}>
          На email сразу уйдёт письмо с одноразовым паролем. При первом входе сотрудник задаст свой пароль.
        </p>
        {error && <p className="staff-error">{error}</p>}
        <button
          type="submit"
          className="staff-btn staff-btn--primary"
          disabled={busy || !name.trim() || !email.trim() || !role}
        >
          {busy ? 'Создаём…' : 'Создать и отправить приглашение'}
        </button>
      </form>
    </Modal>
  )
}

export default function AdminStaff() {
  const { me } = useStaffAuth()
  const navigate = useNavigate()
  const [items, setItems] = useState<StaffCard[] | null>(null)
  const [assignable, setAssignable] = useState<string[]>(me?.assignable_roles ?? [])
  const [query, setQuery] = useState('')
  const [role, setRole] = useState('')
  const [status, setStatus] = useState('')
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const [createOpen, setCreateOpen] = useState(false)
  const [reloadKey, setReloadKey] = useState(0)

  useEffect(() => {
    let cancelled = false
    const t = window.setTimeout(() => {
      staffAdminApi
        .list({ role, status, query })
        .then((r) => {
          if (cancelled) return
          setItems(r.items)
          if (r.assignable_roles) setAssignable(r.assignable_roles)
          setError('')
        })
        .catch((e) => {
          if (!cancelled) setError(e instanceof Error ? e.message : 'Не удалось загрузить сотрудников')
        })
    }, query ? 300 : 0)
    return () => {
      cancelled = true
      window.clearTimeout(t)
    }
  }, [role, status, query, reloadKey])

  const onCreated = (card: StaffCard) => {
    setCreateOpen(false)
    setNotice(
      card.status === 'EMAIL_FAILED'
        ? `Доступ для ${card.email} создан, но письмо не отправлено. Откройте карточку и повторите отправку.`
        : `Приглашение отправлено на ${card.email}.`,
    )
    setReloadKey((k) => k + 1)
  }

  return (
    <div>
      <div className="staff-toolbar">
        <input
          className="staff-input staff-toolbar__search"
          placeholder="Поиск по имени или email"
          value={query}
          onChange={(e) => setQuery(e.target.value)}
        />
        <select className="staff-input" value={role} onChange={(e) => setRole(e.target.value)}>
          <option value="">Все роли</option>
          {STAFF_ROLES.map((r) => (
            <option key={r} value={r}>
              {staffRoleLabel(r)}
            </option>
          ))}
        </select>
        <select className="staff-input" value={status} onChange={(e) => setStatus(e.target.value)}>
          <option value="">Все статусы</option>
          {STAFF_STATUSES.map((s) => (
            <option key={s} value={s}>
              {staffStatusLabel(s)}
            </option>
          ))}
        </select>
        {assignable.length > 0 && (
          <button type="button" className="staff-btn staff-btn--primary" onClick={() => setCreateOpen(true)}>
            <Icon name="person_add" size={18} />
            Создать доступ
          </button>
        )}
      </div>

      {notice && (
        <p className="staff-ok" style={{ marginBottom: 16 }}>
          {notice}
        </p>
      )}
      {error && (
        <p className="staff-error" style={{ marginBottom: 16 }}>
          {error}
        </p>
      )}

      <div className="staff-card" style={{ overflowX: 'auto' }}>
        {items === null ? (
          <div className="staff-center">
            <Spinner />
          </div>
        ) : items.length === 0 ? (
          <p className="staff-empty">Никого не нашли</p>
        ) : (
          <table className="staff-table">
            <thead>
              <tr>
                <th>Сотрудник</th>
                <th>Роль</th>
                <th>Статус</th>
                <th>Последний вход</th>
                <th>Пригласил</th>
              </tr>
            </thead>
            <tbody>
              {items.map((s) => (
                <tr key={s.id} onClick={() => navigate(adminPath(`/staff/${s.id}`))}>
                  <td>
                    <div style={{ fontWeight: 700 }}>
                      {s.display_name || '—'}
                      {s.is_self && <span className="staff-table__muted"> · это вы</span>}
                    </div>
                    <div className="staff-table__muted">{s.email}</div>
                  </td>
                  <td>{staffRoleLabel(s.role)}</td>
                  <td>
                    <span className={staffStatusTone(s.status)}>{staffStatusLabel(s.status)}</span>
                  </td>
                  <td className="staff-table__muted">{formatStaffDate(s.last_login_at)}</td>
                  <td className="staff-table__muted">{s.invited_by_name || '—'}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>

      <CreateStaffModal open={createOpen} roles={assignable} onClose={() => setCreateOpen(false)} onCreated={onCreated} />
    </div>
  )
}
