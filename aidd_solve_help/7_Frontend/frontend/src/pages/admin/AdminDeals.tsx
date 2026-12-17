import { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { adminApi } from '../../lib/adminApi'
import { adminPath } from '../../lib/adminPaths'
import { Spinner } from '../../ui/Spinner'

type DealRow = {
  id: string
  deal_type?: string
  status?: string
  total_amount?: string
  started_at?: string
  listing_title?: string
  tenant_name?: string
  landlord_name?: string
  deposit_outcome?: string
  deposit_withheld_rub?: string
  deposit_refunded_rub?: string
  escrow_deposit_rub?: string
}

function fmtAt(iso?: string): string {
  if (!iso) return ''
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return iso
  return d.toLocaleString('ru-RU', {
    timeZone: 'Europe/Moscow',
    day: '2-digit',
    month: '2-digit',
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  })
}

function statusLabel(status: string | undefined, t: (k: string) => string): string {
  switch ((status ?? '').trim().toLowerCase()) {
    case 'active':
      return t('admin.statusActive')
    case 'draft':
      return t('admin.statusDraft')
    case 'pending_payment':
      return t('admin.statusPendingPayment')
    case 'pending_escrow':
      return t('admin.statusPendingEscrow')
    case 'pending_confirmation':
      return t('admin.statusPendingConfirm')
    case 'return_requested':
      return t('admin.statusReturnRequested')
    case 'dispute':
      return t('admin.statusDispute')
    case 'completed':
      return t('admin.statusCompleted')
    case 'cancelled':
      return t('admin.statusCancelled')
    default:
      return status || ''
  }
}

function depositLine(d: DealRow, t: (k: string) => string): string | null {
  const outcome = d.deposit_outcome
  if (outcome === 'partial_return') {
    return `${t('admin.depositOutcomePartial')}: −${d.deposit_withheld_rub ?? '0'} ₽ / +${d.deposit_refunded_rub ?? '0'} ₽`
  }
  if (outcome === 'full_return') return t('admin.depositOutcomeFull')
  if (outcome === 'full_keep') return t('admin.depositOutcomeKept')
  if (outcome === 'pending') return t('admin.depositOutcomePending')
  return null
}

export default function AdminDeals() {
  const { t } = useTranslation()
  const [status, setStatus] = useState('')
  const [dealType, setDealType] = useState('')
  const [query, setQuery] = useState('')
  const [page, setPage] = useState(0)
  const [items, setItems] = useState<DealRow[]>([])
  const [total, setTotal] = useState(0)
  const [loading, setLoading] = useState(false)

  useEffect(() => {
    setLoading(true)
    adminApi
      .listDeals(status, dealType, page, query)
      .then((res) => {
        setItems(res.items as unknown as DealRow[])
        setTotal(res.total)
      })
      .finally(() => setLoading(false))
  }, [status, dealType, page, query])

  return (
    <div className="space-y-md">
      <div className="flex flex-wrap gap-2">
        <input
          type="search"
          value={query}
          onChange={(e) => {
            setPage(0)
            setQuery(e.target.value)
          }}
          placeholder={t('admin.searchDealsPlaceholder')}
          className="min-w-[16rem] flex-1 rounded-lg border border-outline-variant/40 bg-surface-container-high px-3 py-2 text-sm"
        />
      </div>
      <div className="staff-chip-row">
        <span className="staff-chip-row__label">Статус</span>
        {(
          [
            ['', t('admin.allStatuses')],
            ['active', t('admin.statusActive')],
            ['draft', t('admin.statusDraft')],
            ['pending_payment', t('admin.statusPendingPayment')],
            ['pending_escrow', t('admin.statusPendingEscrow')],
            ['return_requested', t('admin.statusReturnRequested')],
            ['dispute', t('admin.statusDispute')],
            ['completed', t('admin.statusCompleted')],
            ['cancelled', t('admin.statusCancelled')],
          ] as const
        ).map(([value, label]) => (
          <button
            key={value || 'all'}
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
      <div className="staff-chip-row">
        <span className="staff-chip-row__label">Тип</span>
        {(
          [
            ['', t('admin.allTypes')],
            ['rental', t('admin.typeRental')],
            ['task', t('admin.typeTask')],
          ] as const
        ).map(([value, label]) => (
          <button
            key={value || 'all'}
            type="button"
            className={`staff-chip${dealType === value ? ' is-active' : ''}`}
            onClick={() => {
              setPage(0)
              setDealType(value)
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
        <p className="text-sm text-on-surface-variant">{t('admin.dealsEmpty')}</p>
      ) : (
        <div className="glass-panel rounded-xl overflow-hidden divide-y divide-outline-variant/20">
          {items.map((d) => {
            const deposit = depositLine(d, t)
            const typeLabel = d.deal_type === 'task' ? t('admin.typeTaskSingular') : t('admin.typeRental')
            return (
              <Link
                key={d.id}
                to={adminPath(`/deals/${d.id}`)}
                className="block px-4 py-3 hover:bg-surface-container-high"
              >
                <p className="font-semibold text-on-surface">
                  {d.listing_title?.trim() || typeLabel}
                </p>
                <p className="text-xs text-on-surface-variant">
                  {typeLabel} · {statusLabel(d.status, t)} · {d.total_amount} ₽ · {fmtAt(d.started_at)}
                </p>
                {(d.landlord_name || d.tenant_name) && (
                  <p className="text-xs text-on-surface-variant">
                    {d.landlord_name ? `${t('admin.labelLandlord')} ${d.landlord_name}` : ''}
                    {d.landlord_name && d.tenant_name ? ' · ' : ''}
                    {d.tenant_name ? `${t('admin.labelTenant')} ${d.tenant_name}` : ''}
                  </p>
                )}
                {deposit && <p className="text-xs text-amber-200/90 pt-0.5">{deposit}</p>}
              </Link>
            )
          })}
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
          disabled={(page + 1) * 20 >= total}
          className="text-primary disabled:opacity-40"
          onClick={() => setPage((p) => p + 1)}
        >
          {t('admin.next')}
        </button>
      </div>
    </div>
  )
}
