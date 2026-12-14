import { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { adminApi, type AdminAuditRow } from '../../lib/adminApi'
import { adminPath } from '../../lib/adminPaths'
import { Spinner } from '../../ui/Spinner'

function actionLabel(action: string, t: (key: string) => string): string {
  const map: Record<string, string> = {
    verification_approve: t('admin.auditVerificationApprove'),
    verification_reject: t('admin.auditVerificationReject'),
    listing_approve: t('admin.auditListingApprove'),
    listing_reject: t('admin.auditListingReject'),
    listing_hide: t('admin.auditListingHide'),
    user_suspend: t('admin.auditUserSuspend'),
    user_reactivate: t('admin.auditUserReactivate'),
    payout_complete: t('admin.auditPayoutComplete'),
    payout_reject: t('admin.auditPayoutReject'),
    deal_complete: t('admin.auditDealComplete'),
    deal_complete_rental: t('admin.auditDealCompleteRental'),
  }
  if (map[action]) return map[action]
  if (action.startsWith('deal_cancel_')) return t('admin.auditDealCancel')
  if (action.startsWith('dispute_')) return t('admin.auditDispute')
  return action
}

export default function AdminAudit() {
  const { t } = useTranslation()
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
        <p className="text-sm text-on-surface-variant">{t('admin.auditEmpty')}</p>
      ) : (
        <div className="glass-panel rounded-xl overflow-hidden divide-y divide-outline-variant/20">
          {items.map((row) => (
            <div key={row.id} className="px-4 py-3 text-sm space-y-1">
              <p className="font-semibold text-on-surface">{actionLabel(row.action, t)}</p>
              <p className="text-xs text-on-surface-variant">
                {row.admin_display_name || row.admin_user_id} · {row.created_at}
              </p>
              {row.reason ? (
                <p className="text-xs text-on-surface-variant">
                  <span className="text-on-surface-variant">{t('admin.labelReason')} </span>
                  {row.reason}
                </p>
              ) : null}
              {row.target_user_id ? (
                <p className="text-xs">
                  {t('admin.labelUser')}{' '}
                  <Link to={adminPath(`/users/${row.target_user_id}`)} className="text-primary">
                    {row.target_user_id}
                  </Link>
                </p>
              ) : null}
              {row.deal_id ? (
                <p className="text-xs">
                  {t('admin.labelDeal')}{' '}
                  <Link to={adminPath(`/deals/${row.deal_id}`)} className="text-primary">
                    {row.deal_id}
                  </Link>
                </p>
              ) : null}
              {row.amount_rub ? (
                <p className="text-xs text-on-surface-variant">{t('admin.labelAmount')} {row.amount_rub} ₽</p>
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
          {t('admin.prev')}
        </button>
        <span className="text-on-surface-variant">{page + 1}</span>
        <button
          type="button"
          disabled={(page + 1) * 50 >= total}
          className="text-primary disabled:opacity-40"
          onClick={() => setPage((p) => p + 1)}
        >
          {t('admin.next')}
        </button>
      </div>
    </div>
  )
}
