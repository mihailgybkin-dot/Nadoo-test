import { useEffect, useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { adminApi } from '../../lib/adminApi'
import { adminPath } from '../../lib/adminPaths'
import { Spinner } from '../../ui/Spinner'

export default function AdminSecurityDetail() {
  const { eventId } = useParams<{ eventId: string }>()
  const [data, setData] = useState<Record<string, unknown> | null>(null)
  const [loading, setLoading] = useState(true)
  const [copied, setCopied] = useState(false)
  const [resolving, setResolving] = useState(false)
  const [note, setNote] = useState('')
  const [error, setError] = useState('')

  useEffect(() => {
    if (!eventId) return
    setLoading(true)
    adminApi
      .getSecurityEvent(eventId)
      .then((d) => {
        setData(d)
        if (d.status === 'new') {
          void adminApi.markSecurityEventSeen(eventId).catch(() => {})
        }
      })
      .catch(() => setData(null))
      .finally(() => setLoading(false))
  }, [eventId])

  const copyText = typeof data?.copy_text === 'string' ? data.copy_text : ''

  const onCopy = async () => {
    if (!copyText) return
    try {
      await navigator.clipboard.writeText(copyText)
      setCopied(true)
      window.setTimeout(() => setCopied(false), 2000)
    } catch {
      setError('Не удалось скопировать')
    }
  }

  const onResolve = async () => {
    if (!eventId) return
    setResolving(true)
    setError('')
    try {
      await adminApi.resolveSecurityEvent(eventId, note.trim() || undefined)
      const d = await adminApi.getSecurityEvent(eventId)
      setData(d)
    } catch {
      setError('Не удалось закрыть событие')
    } finally {
      setResolving(false)
    }
  }

  if (loading) {
    return (
      <div className="flex justify-center py-10">
        <Spinner />
      </div>
    )
  }

  if (!data) {
    return (
      <div className="space-y-2">
        <Link to={adminPath('/security')} className="text-sm text-primary">
          ← К безопасности
        </Link>
        <p className="text-on-surface-variant">Событие не найдено</p>
      </div>
    )
  }

  return (
    <div className="space-y-md">
      <Link to={adminPath('/security')} className="text-sm text-primary">
        ← К безопасности
      </Link>

      <div className="glass-panel rounded-xl p-4 space-y-3">
        <h2 className="text-lg font-extrabold text-on-surface break-words">
          {String(data.title ?? 'Событие безопасности')}
        </h2>
        <p className="text-sm text-on-surface-variant break-words">{String(data.message ?? '')}</p>
        <p className="text-xs text-on-surface-variant">
          {String(data.severity ?? '—')} · {String(data.event_type ?? '—')} · статус{' '}
          {String(data.status ?? '—')}
          {Number(data.occurrence_count) > 1 ? ` · ×${data.occurrence_count}` : ''}
        </p>
        {typeof data.ip_address === 'string' && data.ip_address && (
          <p className="text-xs text-on-surface-variant">IP: {data.ip_address}</p>
        )}
        {typeof data.source_path === 'string' && data.source_path && (
          <p className="text-xs text-on-surface-variant break-all">Путь: {data.source_path}</p>
        )}
        {typeof data.target_login === 'string' && data.target_login && (
          <p className="text-xs text-on-surface-variant">Цель: {data.target_login}</p>
        )}

        <div className="flex flex-wrap gap-2">
          <button
            type="button"
            onClick={() => void onCopy()}
            className="px-4 py-2 rounded-lg bg-primary text-[#003825] font-extrabold text-sm"
          >
            {copied ? 'Скопировано' : 'Скопировать лог'}
          </button>
          {data.status !== 'resolved' && (
            <button
              type="button"
              disabled={resolving}
              onClick={() => void onResolve()}
              className="px-4 py-2 rounded-lg border border-outline-variant/40 text-sm font-semibold disabled:opacity-50"
            >
              Закрыть событие
            </button>
          )}
        </div>

        {data.status !== 'resolved' && (
          <textarea
            value={note}
            onChange={(e) => setNote(e.target.value)}
            placeholder="Заметка при закрытии (необязательно)"
            rows={2}
            className="w-full rounded-lg border border-outline-variant/40 bg-surface-container-high px-3 py-2 text-sm"
          />
        )}
        {error && <p className="text-sm text-red-400">{error}</p>}
      </div>

      <div className="glass-panel rounded-xl p-4 space-y-2">
        <h3 className="text-sm font-bold text-on-surface">Лог</h3>
        <pre className="text-xs whitespace-pre-wrap break-words bg-black/30 rounded-lg p-3 max-h-[50vh] overflow-auto">
          {copyText || '—'}
        </pre>
      </div>
    </div>
  )
}
