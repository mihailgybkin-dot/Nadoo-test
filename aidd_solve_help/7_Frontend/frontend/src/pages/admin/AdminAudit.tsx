import { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { adminApi, type AdminAuditRow } from '../../lib/adminApi'
import { Spinner } from '../../ui/Spinner'

function actionLabel(action: string): string {
  const map: Record<string, string> = {
    verification_approve: 'Верификация одобрена',
    verification_reject: 'Верификация отклонена',
    listing_approve: 'Объявление одобрено',
    listing_reject: 'Объявление отклонено',
    listing_hide: 'Объявление скрыто',
    user_suspend: 'Пользователь заблокирован',
    user_reactivate: 'Пользователь разблокирован',
    payout_complete: 'Выплата выполнена',
    payout_reject: 'Выплата отклонена',
    deal_complete: 'Сделка завершена',
    deal_complete_rental: 'Аренда завершена',
  }
  if (map[action]) return map[action]
  if (action.startsWith('deal_cancel_')) return 'Сделка отменена'
  if (action.startsWith('dispute_')) return 'Спор разрешён'
  return action
}

export default function AdminAudit() {
  const [page, setPage] = useState(0)
  const [items, setItems] = useState<AdminAuditRow[]>([])
  const [total, setTotal] = useState(0)
  const [loading, setLoading] = useState(false)

  useEffect(() => {
    setLoading(true)
    adminApi
      .listAudit(page)
      .then((res) => {
        setItems(res.items)
        setTotal(res.total)
      })
      .finally(() => setLoading(false))
  }, [page])

  return (
    <div className="space-y-md">
      {loading ? (
        <div className="flex justify-center py-8">
          <Spinner />
        </div>
      ) : items.length === 0 ? (
        <p className="text-sm text-on-surface-variant">Записей пока нет</p>
      ) : (
        <div className="glass-panel rounded-xl overflow-hidden divide-y divide-outline-variant/20">
          {items.map((row) => (
            <div key={row.id} className="px-4 py-3 text-sm space-y-1">
              <p className="font-semibold text-on-surface">{actionLabel(row.action)}</p>
              <p className="text-xs text-on-surface-variant">
                {row.admin_display_name || row.admin_user_id} · {row.created_at}
              </p>
              {row.reason ? (
                <p className="text-xs text-on-surface-variant">Причина: {row.reason}</p>
              ) : null}
              {row.target_user_id ? (
                <p className="text-xs">
                  Пользователь:{' '}
                  <Link to={`/app/admin/users/${row.target_user_id}`} className="text-primary">
                    {row.target_user_id}
                  </Link>
                </p>
              ) : null}
              {row.deal_id ? (
                <p className="text-xs">
                  Сделка:{' '}
                  <Link to={`/app/admin/deals/${row.deal_id}`} className="text-primary">
                    {row.deal_id}
                  </Link>
                </p>
              ) : null}
              {row.amount_rub ? (
                <p className="text-xs text-on-surface-variant">Сумма: {row.amount_rub} ₽</p>
              ) : null}
            </div>
          ))}
        </div>
      )}

      <div className="flex items-center justify-between text-sm">
        <button
          type="button"
          disabled={page <= 0}
          className="text-primary disabled:opacity-40"
          onClick={() => setPage((p) => p - 1)}
        >
          Назад
        </button>
        <span className="text-on-surface-variant">{page + 1}</span>
        <button
          type="button"
          disabled={(page + 1) * 50 >= total}
          className="text-primary disabled:opacity-40"
          onClick={() => setPage((p) => p + 1)}
        >
          Далее
        </button>
      </div>
    </div>
  )
}
