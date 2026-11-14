import { useEffect, useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { api } from '../auth'
import { Icon } from '../ui/Icon'
import { Spinner } from '../ui/Spinner'
import { Badge } from '../ui/Badge'

type Deal = {
  id: string
  deal_type: 'rental' | 'task'
  status: string
  rental_listing_id?: string
  task_listing_id?: string
  total_amount?: number
  created_at?: string
}

function statusUi(
  status: string,
  t: (key: string) => string,
): { label: string; tone: 'success' | 'warning' | 'info' | 'neutral' | 'danger' } {
  switch (status) {
    case 'draft':
      return { label: t('deal.statusWaiting'), tone: 'warning' }
    case 'active':
      return { label: t('deal.statusActive'), tone: 'info' }
    case 'return_requested':
      return { label: t('status.return'), tone: 'warning' }
    case 'completed':
      return { label: t('deal.statusCompleted'), tone: 'success' }
    case 'cancelled':
      return { label: t('deal.statusCancelled'), tone: 'danger' }
    default:
      return { label: status, tone: 'neutral' }
  }
}

function formatDate(dateStr?: string): string {
  if (!dateStr) return ''
  return new Date(dateStr).toLocaleDateString('ru-RU', {
    day: '2-digit',
    month: '2-digit',
    year: 'numeric',
  })
}

export default function Deals() {
  const { t } = useTranslation()
  const [deals, setDeals] = useState<Deal[]>([])
  const [loading, setLoading] = useState(true)
  const navigate = useNavigate()

  useEffect(() => {
    api
      .get<Deal[]>('/v1/deals')
      .then((r) => setDeals(Array.isArray(r) ? r : []))
      .catch(() => setDeals([]))
      .finally(() => setLoading(false))
  }, [])

  return (
    <div className="px-container-padding pt-4 pb-6 max-w-md mx-auto space-y-md">
      <h1 className="headline text-2xl font-extrabold text-on-surface tracking-tight">
        {t('deal.myDeals')}
      </h1>

      {loading ? (
        <div className="py-10 flex justify-center"><Spinner /></div>
      ) : deals.length === 0 ? (
        <div className="glass-panel rounded-xl p-lg text-center space-y-3">
          <Icon name="handshake" size={48} className="text-on-surface-variant/40 mx-auto" />
          <div>
            <p className="text-base font-bold text-on-surface mb-1">{t('deal.emptyTitle')}</p>
            <p className="text-sm text-on-surface-variant max-w-[260px] mx-auto">
              {t('deal.emptyHint')}
            </p>
          </div>
          <div className="flex justify-center gap-2 pt-2">
            <Link
              to="/app/tasks"
              className="px-4 py-2 rounded-full bg-secondary/15 text-secondary font-bold text-xs border border-secondary/25 hover:bg-secondary/25"
            >
              {t('deal.tasksArrow')}
            </Link>
            <Link
              to="/app/rentals"
              className="px-4 py-2 rounded-full bg-gradient-cta text-white font-bold text-xs shadow-cta hover:opacity-90"
            >
              {t('deal.rentalsArrow')}
            </Link>
          </div>
        </div>
      ) : (
        <div className="space-y-2">
          {deals.map((d) => {
            const { label, tone } = statusUi(d.status, t)
            const isRental = d.deal_type === 'rental'
            const rentalActiveHref =
              isRental &&
              ['draft', 'active', 'pending_confirmation', 'return_requested'].includes(
                (d.status ?? '').trim().toLowerCase(),
              )
            return (
              <button
                key={d.id}
                type="button"
                onClick={() =>
                  navigate(rentalActiveHref ? `/app/rentals/active/${d.id}` : `/app/deals/${d.id}`)
                }
                className="w-full text-left glass-panel rounded-xl p-md flex items-center gap-3 hover:bg-white/[0.04] transition-colors"
              >
                <div
                  className={`w-11 h-11 rounded-xl flex items-center justify-center shrink-0 border border-white/10 ${
                    isRental ? 'bg-primary/15 text-primary' : 'bg-secondary/15 text-secondary'
                  }`}
                >
                  <Icon name={isRental ? 'vpn_key' : 'task_alt'} size={22} filled />
                </div>
                <div className="flex-1 min-w-0">
                  <p className="text-sm font-bold text-on-surface">
                    {isRental ? t('deal.typeRental') : t('deal.typeTask')}
                  </p>
                  {d.total_amount !== undefined && (
                    <p className="text-xs text-on-surface-variant">
                      {t('deal.amountLabel', { amount: d.total_amount.toLocaleString('ru-RU') })}
                    </p>
                  )}
                  {d.created_at && (
                    <p className="text-[11px] text-on-surface-variant/70">
                      {formatDate(d.created_at)}
                    </p>
                  )}
                </div>
                <div className="flex items-center gap-1.5 shrink-0">
                  <Badge tone={tone}>{label}</Badge>
                  <Icon name="chevron_right" size={18} className="text-on-surface-variant" />
                </div>
              </button>
            )
          })}
        </div>
      )}
    </div>
  )
}
