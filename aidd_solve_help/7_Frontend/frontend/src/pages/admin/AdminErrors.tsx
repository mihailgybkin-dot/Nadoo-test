import { useCallback, useEffect, useMemo, useState } from 'react'
import { Link } from 'react-router-dom'
import { adminApi } from '../../lib/adminApi'
import { adminPath } from '../../lib/adminPaths'
import { Spinner } from '../../ui/Spinner'

const PAGE_SIZE = 50

type ErrorRow = {
  id: string
  status?: string | null
  source?: string | null
  message?: string | null
  page_url?: string | null
  user_id?: string | null
  occurrence_count?: number | null
  created_at?: string | null
  updated_at?: string | null
}

function statusLabel(status: string | null | undefined): string {
  switch (status) {
    case 'new':
      return 'Новая'
    case 'seen':
      return 'Просмотрена'
    case 'resolved':
      return 'Решена'
    default:
      return status || '—'
  }
}

function statusTone(status: string | null | undefined): string {
  if (status === 'new') return 'text-red-400'
  if (status === 'seen') return 'text-amber-400'
  if (status === 'resolved') return 'text-emerald-400'
  return 'text-on-surface-variant'
}

function isOpen(status: string | null | undefined): boolean {
  return status !== 'resolved'
}

export default function AdminErrors() {
  const [status, setStatus] = useState('open')
  const [page, setPage] = useState(0)
  const [items, setItems] = useState<ErrorRow[]>([])
  const [total, setTotal] = useState(0)
  const [loading, setLoading] = useState(false)
  const [selected, setSelected] = useState<Set<string>>(new Set())
  const [resolving, setResolving] = useState(false)
  const [error, setError] = useState('')

  const load = useCallback(() => {
    setLoading(true)
    adminApi
      .listClientErrors(status, page, PAGE_SIZE)
      .then((res) => {
        setItems((res.items ?? []) as ErrorRow[])
        setTotal(Number(res.total ?? 0))
        setError('')
      })
      .catch((e) => {
        setItems([])
        setTotal(0)
        setError(e instanceof Error && e.message ? e.message : 'Не удалось загрузить журнал ошибок')
      })
      .finally(() => setLoading(false))
  }, [status, page])

  useEffect(() => {
    load()
  }, [load])

  const unresolvedOnPage = useMemo(() => items.filter((row) => isOpen(row.status)), [items])
  const selectedOnPage = useMemo(
    () => unresolvedOnPage.filter((row) => selected.has(row.id)),
    [unresolvedOnPage, selected],
  )
  const allPageSelected = unresolvedOnPage.length > 0 && selectedOnPage.length === unresolvedOnPage.length
  const selectedCount = selected.size

  const toggleOne = (id: string, next: boolean) => {
    setSelected((prev) => {
      const copy = new Set(prev)
      if (next) copy.add(id)
      else copy.delete(id)
      return copy
    })
  }

  const togglePage = (next: boolean) => {
    setSelected((prev) => {
      const copy = new Set(prev)
      for (const row of unresolvedOnPage) {
        if (next) copy.add(row.id)
        else copy.delete(row.id)
      }
      return copy
    })
  }

  const onResolveSelected = async () => {
    const ids = Array.from(selected)
    if (ids.length === 0 || resolving) return
    setResolving(true)
    setError('')
    try {
      for (let i = 0; i < ids.length; i += 100) {
        await adminApi.resolveClientErrorsBatch(ids.slice(i, i + 100))
      }
      setSelected(new Set())
      window.dispatchEvent(new Event('nadoo-admin-badges-refresh'))
      const remaining = total - ids.length
      if (page > 0 && remaining <= page * PAGE_SIZE) {
        setPage((p) => Math.max(0, p - 1))
      } else {
        load()
      }
    } catch {
      setError('Не удалось закрыть выбранные ошибки')
    } finally {
      setResolving(false)
    }
  }

  return (
    <div className="space-y-md">
      <p className="text-sm text-on-surface-variant">
        Журнал ошибок пользователей. Отметьте галочками записи и закройте пачкой — или откройте одну, чтобы скопировать лог.
      </p>
      <div className="flex flex-wrap items-center gap-2">
        <div className="staff-chip-row">
          {(
            [
              ['open', 'Открытые'],
              ['new', 'Новые'],
              ['seen', 'Просмотренные'],
              ['resolved', 'Решённые'],
              ['all', 'Все'],
            ] as const
          ).map(([value, label]) => (
            <button
              key={value}
              type="button"
              className={`staff-chip${status === value ? ' is-active' : ''}`}
              onClick={() => {
                setPage(0)
                setSelected(new Set())
                setStatus(value)
              }}
            >
              {label}
            </button>
          ))}
        </div>
        {unresolvedOnPage.length > 0 && (
          <label className="flex items-center gap-2 text-sm text-on-surface-variant cursor-pointer">
            <input
              type="checkbox"
              checked={allPageSelected}
              onChange={(e) => togglePage(e.target.checked)}
              className="h-4 w-4 rounded border-white/20 accent-primary"
            />
            Выбрать страницу
          </label>
        )}
      </div>

      {loading ? (
        <div className="flex justify-center py-8">
          <Spinner />
        </div>
      ) : items.length === 0 ? (
        error ? null : <p className="text-sm text-on-surface-variant text-center py-8">Нет ошибок</p>
      ) : (
        <div className="glass-panel rounded-xl overflow-hidden divide-y divide-outline-variant/20">
          {items.map((row) => {
            const open = isOpen(row.status)
            return (
              <div key={row.id} className="flex items-start gap-3 px-4 py-3 hover:bg-surface-container-high">
                <label className="shrink-0 pt-1 cursor-pointer">
                  <input
                    type="checkbox"
                    checked={selected.has(row.id)}
                    disabled={!open}
                    onChange={(e) => toggleOne(row.id, e.target.checked)}
                    className="h-4 w-4 rounded border-white/20 accent-primary disabled:opacity-30"
                    aria-label="Выбрать ошибку"
                  />
                </label>
                <Link to={adminPath(`/errors/${row.id}`)} className="min-w-0 flex-1">
                  <div className="flex items-start justify-between gap-2">
                    <div className="min-w-0 flex-1">
                      <p className="font-semibold text-on-surface truncate">{row.message || '—'}</p>
                      <p className="text-xs text-on-surface-variant mt-0.5 truncate">
                        {row.source || '—'}
                        {row.page_url ? ` · ${row.page_url}` : ''}
                      </p>
                      <p className={`text-xs mt-0.5 ${statusTone(row.status)}`}>
                        {statusLabel(row.status)}
                        {row.occurrence_count && row.occurrence_count > 1
                          ? ` · ×${row.occurrence_count}`
                          : ''}
                        {row.updated_at ? ` · ${new Date(row.updated_at).toLocaleString('ru-RU')}` : ''}
                      </p>
                    </div>
                  </div>
                </Link>
              </div>
            )
          })}
        </div>
      )}

      {selectedCount > 0 && (
        <div className="sticky bottom-4 z-10 flex flex-wrap items-center justify-between gap-2 rounded-xl border border-primary/30 bg-surface-container-high px-4 py-3 shadow-lg">
          <p className="text-sm font-semibold text-on-surface">Выбрано: {selectedCount}</p>
          <div className="flex gap-2">
            <button
              type="button"
              onClick={() => setSelected(new Set())}
              className="px-3 py-1.5 rounded-lg text-sm border border-outline-variant/40"
            >
              Снять выбор
            </button>
            <button
              type="button"
              disabled={resolving}
              onClick={() => void onResolveSelected()}
              className="px-4 py-1.5 rounded-lg text-sm font-extrabold bg-primary text-[#003825] disabled:opacity-50"
            >
              {resolving ? 'Закрываю…' : 'Отметить решёнными'}
            </button>
          </div>
        </div>
      )}
      {error && <p className="text-sm text-red-400">{error}</p>}

      {total > PAGE_SIZE && (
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
            {page + 1} / {Math.max(1, Math.ceil(total / PAGE_SIZE))}
          </span>
          <button
            type="button"
            disabled={(page + 1) * PAGE_SIZE >= total}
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
