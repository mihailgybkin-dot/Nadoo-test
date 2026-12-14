import { useEffect, useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { adminApi } from '../../lib/adminApi'
import { adminPath } from '../../lib/adminPaths'
import { Spinner } from '../../ui/Spinner'

export default function AdminErrorDetail() {
  const { reportId } = useParams<{ reportId: string }>()
  const [data, setData] = useState<Record<string, unknown> | null>(null)
  const [loading, setLoading] = useState(true)
  const [copied, setCopied] = useState(false)
  const [resolving, setResolving] = useState(false)
  const [note, setNote] = useState('')
  const [error, setError] = useState('')

  useEffect(() => {
    if (!reportId) return
    setLoading(true)
    adminApi
      .getClientError(reportId)
      .then((d) => {
        setData(d)
        if (d.status === 'new') {
          void adminApi.markClientErrorSeen(reportId).catch(() => {})
        }
      })
      .catch(() => setData(null))
      .finally(() => setLoading(false))
  }, [reportId])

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
    if (!reportId) return
    setResolving(true)
    setError('')
    try {
      await adminApi.resolveClientError(reportId, note.trim() || undefined)
      const d = await adminApi.getClientError(reportId)
      setData(d)
    } catch {
      setError('Не удалось закрыть ошибку')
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
        <Link to={adminPath('/errors')} className="text-sm text-primary">
          ← К журналу
        </Link>
        <p className="text-on-surface-variant">Ошибка не найдена</p>
      </div>
    )
  }

  const userId = typeof data.user_id === 'string' ? data.user_id : null

  return (
    <div className="space-y-md">
      <Link to={adminPath('/errors')} className="text-sm text-primary">
        ← К журналу
      </Link>

      <div className="glass-panel rounded-xl p-4 space-y-3">
        <h2 className="text-lg font-extrabold text-on-surface break-words">
          {String(data.message ?? 'Ошибка')}
        </h2>
        <p className="text-xs text-on-surface-variant">
          {String(data.source ?? '—')} · статус {String(data.status ?? '—')}
          {Number(data.occurrence_count) > 1 ? ` · ×${data.occurrence_count}` : ''}
        </p>
        {typeof data.page_url === 'string' && data.page_url && (
          <p className="text-xs text-on-surface-variant break-all">URL: {data.page_url}</p>
        )}
        {userId && (
          <p className="text-sm">
            Пользователь:{' '}
            <Link to={adminPath(`/users/${userId}`)} className="text-primary">
              {String(data.user_display_name ?? userId)}
            </Link>
            {typeof data.user_phone === 'string' && data.user_phone ? ` · ${data.user_phone}` : ''}
          </p>
        )}

        <div className="flex flex-wrap gap-2">
          <button
            type="button"
            onClick={() => void onCopy()}
            className="px-4 py-2 rounded-lg bg-primary text-[#003825] font-extrabold text-sm"
          >
            {copied ? 'Скопировано' : 'Скопировать лог для AI'}
          </button>
          {data.status !== 'resolved' && (
            <button
              type="button"
              disabled={resolving}
              onClick={() => void onResolve()}
              className="px-4 py-2 rounded-lg border border-outline-variant/40 text-sm font-semibold disabled:opacity-50"
            >
              Отметить решённой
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
        <h3 className="text-sm font-bold text-on-surface">Лог (для вставки в чат)</h3>
        <pre className="text-xs whitespace-pre-wrap break-words bg-black/30 rounded-lg p-3 max-h-[50vh] overflow-auto">
          {copyText || '—'}
        </pre>
      </div>
    </div>
  )
}
