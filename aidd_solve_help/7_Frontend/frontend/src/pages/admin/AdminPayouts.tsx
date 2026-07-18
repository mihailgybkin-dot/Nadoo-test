import { useCallback, useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { adminApi, type AdminPayoutRow } from '../../lib/adminApi'
import { GradientButton } from '../../ui/GradientButton'
import { Modal } from '../../ui/Modal'
import { Spinner } from '../../ui/Spinner'

export default function AdminPayouts() {
  const [items, setItems] = useState<AdminPayoutRow[]>([])
  const [loading, setLoading] = useState(true)
  const [message, setMessage] = useState('')
  const [busyId, setBusyId] = useState('')
  const [rejectId, setRejectId] = useState<string | null>(null)
  const [comment, setComment] = useState('')

  const load = useCallback(() => {
    setLoading(true)
    adminApi
      .listPendingPayouts()
      .then(setItems)
      .catch((e: Error) => setMessage(e.message))
      .finally(() => setLoading(false))
  }, [])

  useEffect(() => {
    load()
  }, [load])

  const complete = async (id: string) => {
    setBusyId(id)
    setMessage('')
    try {
      await adminApi.completePayout(id)
      setMessage('Выплата отмечена выполненной')
      load()
    } catch (e) {
      setMessage(e instanceof Error ? e.message : 'Ошибка')
    } finally {
      setBusyId('')
    }
  }

  const reject = async () => {
    if (!rejectId) return
    setBusyId(rejectId)
    setMessage('')
    try {
      await adminApi.rejectPayout(rejectId, comment.trim())
      setRejectId(null)
      setComment('')
      setMessage('Заявка отклонена, средства возвращены')
      load()
    } catch (e) {
      setMessage(e instanceof Error ? e.message : 'Ошибка')
    } finally {
      setBusyId('')
    }
  }

  return (
    <div className="space-y-md">
      <p className="text-sm text-on-surface-variant">
        После фактического перевода средств пользователю нажмите «Выполнено».
      </p>

      {message && (
        <p className="text-sm text-on-surface-variant rounded-lg bg-surface-container-high px-3 py-2">{message}</p>
      )}

      {loading ? (
        <div className="flex justify-center py-8">
          <Spinner />
        </div>
      ) : items.length === 0 ? (
        <p className="text-sm text-on-surface-variant">Нет ожидающих выплат</p>
      ) : (
        <div className="glass-panel rounded-xl overflow-hidden divide-y divide-outline-variant/20">
          {items.map((p) => (
            <div key={p.id} className="px-4 py-3 space-y-2">
              <p className="font-semibold text-on-surface">{p.amount_rub} ₽</p>
              <p className="text-xs text-on-surface-variant">
                {p.destination_type}: {p.destination}
              </p>
              <p className="text-xs text-on-surface-variant">
                Пользователь:{' '}
                <Link to={`/app/admin/users/${p.user_id}`} className="text-primary">
                  {p.user_id}
                </Link>
              </p>
              <p className="text-xs text-on-surface-variant">{p.created_at}</p>
              <div className="flex flex-wrap gap-2">
                <GradientButton
                  type="button"
                  disabled={busyId === p.id}
                  onClick={() => void complete(p.id)}
                >
                  Выполнено
                </GradientButton>
                <button
                  type="button"
                  className="px-4 py-2 rounded-xl border border-red-500/40 text-red-300 text-sm font-semibold"
                  onClick={() => setRejectId(p.id)}
                >
                  Отклонить
                </button>
              </div>
            </div>
          ))}
        </div>
      )}

      <Modal open={!!rejectId} onClose={() => setRejectId(null)} title="Отклонение выплаты">
        <textarea
          className="w-full rounded-lg bg-surface-container-high border border-outline-variant/40 p-3 text-sm text-on-surface min-h-[80px]"
          value={comment}
          onChange={(e) => setComment(e.target.value)}
          placeholder="Комментарий (необязательно)"
        />
        <div className="mt-3 flex justify-end">
          <GradientButton type="button" disabled={!!busyId} onClick={() => void reject()}>
            Отклонить
          </GradientButton>
        </div>
      </Modal>
    </div>
  )
}
