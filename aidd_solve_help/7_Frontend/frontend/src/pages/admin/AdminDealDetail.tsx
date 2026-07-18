import { useEffect, useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { adminApi } from '../../lib/adminApi'
import { GradientButton } from '../../ui/GradientButton'
import { Spinner } from '../../ui/Spinner'
import { Modal } from '../../ui/Modal'

type ConfirmAction =
  | 'cancel_full'
  | 'cancel_deposit'
  | 'cancel_none'
  | 'complete'
  | 'dispute_refund'
  | 'dispute_payout'
  | 'dispute_reject'
  | null

export default function AdminDealDetail() {
  const { dealId } = useParams<{ dealId: string }>()
  const [data, setData] = useState<Record<string, string> | null>(null)
  const [confirm, setConfirm] = useState<ConfirmAction>(null)
  const [reason, setReason] = useState('')
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState('')

  const reload = () => {
    if (!dealId) return
    adminApi.getDeal(dealId).then(setData).catch(() => setData(null))
  }

  useEffect(() => {
    reload()
  }, [dealId])

  const runAction = async () => {
    if (!dealId || !confirm || !reason.trim()) return
    setBusy(true)
    setMessage('')
    try {
      if (confirm === 'complete') {
        await adminApi.completeDeal(dealId, reason.trim())
        setMessage('Сделка завершена')
      } else if (confirm === 'dispute_refund' || confirm === 'dispute_payout' || confirm === 'dispute_reject') {
        const resolution =
          confirm === 'dispute_refund'
            ? 'refund_initiator'
            : confirm === 'dispute_payout'
              ? 'payout_respondent'
              : 'rejected'
        await adminApi.resolveDispute(dealId, resolution, reason.trim())
        setMessage('Решение по спору применено')
      } else {
        const refund =
          confirm === 'cancel_full' ? 'full' : confirm === 'cancel_deposit' ? 'deposit_only' : 'none'
        await adminApi.cancelDeal(dealId, refund, reason.trim())
        setMessage('Сделка отменена')
      }
      setConfirm(null)
      setReason('')
      reload()
    } catch (e) {
      setMessage(e instanceof Error ? e.message : 'Ошибка')
    } finally {
      setBusy(false)
    }
  }

  if (!data) {
    return (
      <div className="flex justify-center py-8">
        <Spinner />
      </div>
    )
  }

  return (
    <div className="space-y-md">
      <Link to="/app/admin/deals" className="text-sm text-primary">
        ← Сделки
      </Link>
      {message && <p className="text-sm text-on-surface-variant">{message}</p>}
      <div className="glass-panel rounded-xl p-md space-y-2 text-sm">
        <p>
          <span className="text-on-surface-variant">Тип: </span>
          {data.deal_type} · {data.status}
        </p>
        <p>
          <span className="text-on-surface-variant">Сумма: </span>
          {data.total_amount} ₽
        </p>
        <p>
          <span className="text-on-surface-variant">Залог: </span>
          {data.escrow_deposit_rub} ₽
        </p>
        <p>
          <span className="text-on-surface-variant">Первый период: </span>
          {data.escrow_first_period_rub} ₽
        </p>
        <p>
          <span className="text-on-surface-variant">Доставка: </span>
          {data.delivery_choice} ({data.delivery_fee_rub} ₽)
        </p>
        <p>
          <span className="text-on-surface-variant">Арендатор: </span>
          {data.tenant_id || '—'}
        </p>
        <p>
          <span className="text-on-surface-variant">Арендодатель: </span>
          {data.landlord_id || '—'}
        </p>
        <p>
          <span className="text-on-surface-variant">Заказчик: </span>
          {data.customer_id || '—'}
        </p>
        <p>
          <span className="text-on-surface-variant">Исполнитель: </span>
          {data.executor_id || '—'}
        </p>
      </div>

      {data.status === 'dispute' && (
        <div className="glass-panel rounded-xl p-md space-y-2 text-sm border border-red-500/40">
          <p className="font-semibold text-red-300">Открыт спор</p>
          <p>
            <span className="text-on-surface-variant">Инициатор: </span>
            {data.dispute_opened_by || '—'}
          </p>
          <p>
            <span className="text-on-surface-variant">Причина: </span>
            {data.dispute_reason || '—'}
          </p>
          <p>
            <span className="text-on-surface-variant">Открыт: </span>
            {data.dispute_opened_at || '—'}
          </p>
          <div className="flex flex-wrap gap-2 pt-2">
            <button
              type="button"
              className="px-3 py-2 rounded-xl border border-red-500/40 text-red-300 text-sm"
              onClick={() => setConfirm('dispute_refund')}
            >
              Вернуть плательщику
            </button>
            <button
              type="button"
              className="px-3 py-2 rounded-xl border border-primary/40 text-primary text-sm"
              onClick={() => setConfirm('dispute_payout')}
            >
              Выплатить получателю
            </button>
            <button
              type="button"
              className="px-3 py-2 rounded-xl border border-outline-variant/40 text-sm"
              onClick={() => setConfirm('dispute_reject')}
            >
              Отклонить спор
            </button>
          </div>
        </div>
      )}

      {data.status !== 'completed' && data.status !== 'cancelled' && (
        <div className="flex flex-wrap gap-2">
          <button
            type="button"
            className="px-3 py-2 rounded-xl border border-red-500/40 text-red-300 text-sm"
            onClick={() => setConfirm('cancel_full')}
          >
            Отменить (полный возврат)
          </button>
          {data.deal_type === 'rental' && (
            <button
              type="button"
              className="px-3 py-2 rounded-xl border border-outline-variant/40 text-sm"
              onClick={() => setConfirm('cancel_deposit')}
            >
              Вернуть залог
            </button>
          )}
          <button
            type="button"
            className="px-3 py-2 rounded-xl border border-outline-variant/40 text-sm"
            onClick={() => setConfirm('cancel_none')}
          >
            Отменить без возврата
          </button>
          <button
            type="button"
            className="px-3 py-2 rounded-xl border border-primary/40 text-primary text-sm"
            onClick={() => setConfirm('complete')}
          >
            Завершить принудительно
          </button>
        </div>
      )}

      <Modal
        open={confirm !== null}
        onClose={() => setConfirm(null)}
        title={
          confirm === 'complete'
            ? 'Завершить сделку'
            : confirm === 'cancel_deposit'
              ? 'Вернуть залог'
              : confirm === 'dispute_refund'
                ? 'Спор: возврат плательщику'
                : confirm === 'dispute_payout'
                  ? 'Спор: выплата получателю'
                  : confirm === 'dispute_reject'
                    ? 'Спор: отклонить'
                    : 'Отменить сделку'
        }
        size="md"
      >
        <p className="text-sm text-on-surface-variant mb-2">Укажите причину (обязательно):</p>
        <textarea
          className="w-full rounded-lg bg-surface-container-high border border-outline-variant/40 p-3 text-sm min-h-[80px]"
          value={reason}
          onChange={(e) => setReason(e.target.value)}
        />
        <div className="mt-3">
          <GradientButton type="button" disabled={busy || !reason.trim()} onClick={() => void runAction()}>
            Подтвердить
          </GradientButton>
        </div>
      </Modal>
    </div>
  )
}
