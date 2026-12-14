import { useCallback, useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { adminApi, type AdminPayoutRow } from '../../lib/adminApi'
import { adminPath } from '../../lib/adminPaths'
import { GradientButton } from '../../ui/GradientButton'
import { Modal } from '../../ui/Modal'
import { Spinner } from '../../ui/Spinner'

export default function AdminPayouts() {
  const { t } = useTranslation()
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
      setMessage(t('admin.payoutCompleted'))
      load()
    } catch (e) {
      setMessage(e instanceof Error ? e.message : t('admin.error'))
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
      setMessage(t('admin.payoutRejected'))
      load()
    } catch (e) {
      setMessage(e instanceof Error ? e.message : t('admin.error'))
    } finally {
      setBusyId('')
    }
  }

  return (
    <div className="space-y-md">
      <p className="text-sm text-on-surface-variant">
        {t('admin.payoutHint')}
      </p>

      {message && (
        <p className="text-sm text-on-surface-variant rounded-lg bg-surface-container-high px-3 py-2">{message}</p>
      )}

      {loading ? (
        <div className="flex justify-center py-8">
          <Spinner />
        </div>
      ) : items.length === 0 ? (
        <p className="text-sm text-on-surface-variant">{t('admin.payoutsEmpty')}</p>
      ) : (
        <div className="glass-panel rounded-xl overflow-hidden divide-y divide-outline-variant/20">
          {items.map((p) => (
            <div key={p.id} className="px-4 py-3 space-y-2">
              <p className="font-semibold text-on-surface">{p.amount_rub} ₽</p>
              <p className="text-xs text-on-surface-variant">
                {p.destination_type}: {p.destination}
              </p>
              <p className="text-xs text-on-surface-variant">
                {t('admin.labelUser')}{' '}
                <Link to={adminPath(`/users/${p.user_id}`)} className="text-primary">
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
                  {t('admin.done')}
                </GradientButton>
                <button
                  type="button"
                  className="px-4 py-2 rounded-xl border border-red-500/40 text-red-300 text-sm font-semibold"
                  onClick={() => setRejectId(p.id)}
                >
                  {t('admin.reject')}
                </button>
              </div>
            </div>
          ))}
        </div>
      )}

      <Modal open={!!rejectId} onClose={() => setRejectId(null)} title={t('admin.payoutRejectTitle')}>
        <textarea
          className="w-full rounded-lg bg-surface-container-high border border-outline-variant/40 p-3 text-sm text-on-surface min-h-[80px]"
          value={comment}
          onChange={(e) => setComment(e.target.value)}
          placeholder={t('admin.payoutRejectComment')}
        />
        <div className="mt-3 flex justify-end">
          <GradientButton type="button" disabled={!!busyId} onClick={() => void reject()}>
            {t('admin.reject')}
          </GradientButton>
        </div>
      </Modal>
    </div>
  )
}
