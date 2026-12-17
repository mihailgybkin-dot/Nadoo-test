import { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { adminApi } from '../../lib/adminApi'
import { adminPath } from '../../lib/adminPaths'
import { Spinner } from '../../ui/Spinner'

type SecurityRow = {
  id: string
  status?: string | null
  severity?: string | null
  event_type?: string | null
  title?: string | null
  message?: string | null
  source_path?: string | null
  ip_address?: string | null
  occurrence_count?: number | null
  updated_at?: string | null
}

function severityLabel(s: string | null | undefined): string {
  if (s === 'critical') return 'Критично'
  if (s === 'warn') return 'Предупреждение'
  if (s === 'info') return 'Инфо'
  return s || '—'
}

function severityTone(s: string | null | undefined): string {
  if (s === 'critical') return 'text-red-400'
  if (s === 'warn') return 'text-amber-400'
  return 'text-on-surface-variant'
}

function statusLabel(status: string | null | undefined): string {
  switch (status) {
    case 'new':
      return 'Новое'
    case 'seen':
      return 'Просмотрено'
    case 'resolved':
      return 'Закрыто'
    default:
      return status || '—'
  }
}

function typeLabel(t: string | null | undefined): string {
  switch (t) {
    case 'auth_failure':
      return 'Неудачный вход'
    case 'auth_lockout':
      return 'Блокировка входа'
    case 'rate_limit':
      return 'Rate limit'
    case 'admin_probe':
      return 'Зонд админки'
    case 'admin_action':
      return 'Админ-действие'
    default:
      return t || '—'
  }
}

export default function AdminSecurity() {
  const [status, setStatus] = useState('open')
  const [page, setPage] = useState(0)
  const [items, setItems] = useState<SecurityRow[]>([])
  const [total, setTotal] = useState(0)
  const [loading, setLoading] = useState(false)

  useEffect(() => {
    setLoading(true)
    adminApi
      .listSecurityEvents(status, page)
      .then((res) => {
        setItems((res.items ?? []) as SecurityRow[])
        setTotal(Number(res.total ?? 0))
      })
      .catch(() => {
        setItems([])
        setTotal(0)
      })
      .finally(() => setLoading(false))
  }, [status, page])

  return (
    <div className="space-y-md">
      <p className="text-sm text-on-surface-variant">
        Попытки взлома, брутфорс, rate limit и подозрительный доступ к админке. При критичных событиях
        приходит уведомление в колокольчик.
      </p>
      <div className="staff-chip-row">
        {(
          [
            ['open', 'Открытые'],
            ['new', 'Новые'],
            ['seen', 'Просмотренные'],
            ['resolved', 'Закрытые'],
            ['all', 'Все'],
          ] as const
        ).map(([value, label]) => (
          <button
            key={value}
            type="button"
            className={`staff-chip${status === value ? ' is-active' : ''}`}
            onClick={() => {
              setPage(0)
              setStatus(value)
            }}
          >
            {label}
          </button>
        ))}
      </div>

      {loading ? (
        <div className="flex justify-center py-8">
          <Spinner />
        </div>
      ) : items.length === 0 ? (
        <p className="text-sm text-on-surface-variant text-center py-8">Нет событий</p>
      ) : (
        <div className="glass-panel rounded-xl overflow-hidden divide-y divide-outline-variant/20">
          {items.map((row) => (
            <Link
              key={row.id}
              to={adminPath(`/security/${row.id}`)}
              className="block px-4 py-3 hover:bg-surface-container-high"
            >
              <p className="font-semibold text-on-surface truncate">{row.title || typeLabel(row.event_type)}</p>
              <p className="text-xs text-on-surface-variant mt-0.5 truncate">{row.message || '—'}</p>
              <p className={`text-xs mt-0.5 ${severityTone(row.severity)}`}>
                {severityLabel(row.severity)} · {statusLabel(row.status)}
                {row.ip_address ? ` · ${row.ip_address}` : ''}
                {row.occurrence_count && row.occurrence_count > 1 ? ` · ×${row.occurrence_count}` : ''}
                {row.updated_at ? ` · ${new Date(row.updated_at).toLocaleString('ru-RU')}` : ''}
              </p>
            </Link>
          ))}
        </div>
      )}

      {total > 20 && (
        <div className="flex justify-center gap-2">
          <button
            type="button"
            disabled={page <= 0}
            onClick={() => setPage((p) => Math.max(0, p - 1))}
            className="px-3 py-1.5 rounded-lg text-sm border border-outline-variant/40 disabled:opacity-40"
          >
            Назад
          </button>
          <span className="text-sm text-on-surface-variant self-center">
            {page + 1} / {Math.max(1, Math.ceil(total / 20))}
          </span>
          <button
            type="button"
            disabled={(page + 1) * 20 >= total}
            onClick={() => setPage((p) => p + 1)}
            className="px-3 py-1.5 rounded-lg text-sm border border-outline-variant/40 disabled:opacity-40"
          >
            Далее
          </button>
        </div>
      )}
    </div>
  )
}
