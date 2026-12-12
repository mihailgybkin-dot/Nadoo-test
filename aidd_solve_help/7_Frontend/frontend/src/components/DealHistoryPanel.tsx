import { useCallback, useEffect, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { api, resolveApiBaseUrl } from '../auth'
import { getTokenSync } from '../lib/authStorage'

type Settlement = {
  rent_rub?: string
  delivery_rub?: string
  guest_fee_rub?: string
  host_fee_rub?: string
  hold_fee_rub?: string
  deposit_rub?: string
  deposit_method?: string
  deposit_withheld_rub?: string
  deposit_refunded_rub?: string
  deposit_outcome?: string
  charged_total_rub?: string
  tenant_paid_total_rub?: string
  landlord_payout_rub?: string
  landlord_received_total_rub?: string
}
type TimelineEvent = { at?: string; code?: string }
type LedgerRow = { at?: string; direction?: string; category?: string; title?: string; amount_rub?: string }
type History = {
  listing_title?: string
  duration?: { start?: string; end?: string; hours?: number; minutes?: number; total_minutes?: number }
  settlement?: Settlement
  timeline?: TimelineEvent[]
  ledger?: LedgerRow[]
  acts?: { handover_pdf?: boolean; return_pdf?: boolean }
  role?: string
}

type Props = {
  dealId: string
  variant?: 'card' | 'page'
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

function rub(v?: string): string {
  const n = Number(v ?? 0)
  if (!Number.isFinite(n)) return '0'
  return n.toLocaleString('ru-RU', { minimumFractionDigits: 0, maximumFractionDigits: 2 })
}

function eventLabel(code: string | undefined, t: (k: string) => string): string {
  switch (code) {
    case 'booked':
      return t('deal.historyEventBooked')
    case 'paid':
      return t('deal.historyEventPaid')
    case 'tenant_receipt':
      return t('deal.historyEventReceipt')
    case 'landlord_handover':
      return t('deal.historyEventHandover')
    case 'rental_started':
      return t('deal.historyEventStarted')
    case 'return_requested':
      return t('deal.historyEventReturn')
    case 'completed':
      return t('deal.historyEventCompleted')
    case 'cancelled':
      return t('deal.historyEventCancelled')
    case 'dispute':
      return t('deal.historyEventDispute')
    case 'deposit_claim':
      return t('deal.historyEventDepositClaim')
    case 'deposit_partial':
      return t('deal.historyEventDepositPartial')
    case 'deposit_returned':
      return t('deal.historyEventDepositReturned')
    case 'deposit_kept':
      return t('deal.historyEventDepositKept')
    default:
      return code || ''
  }
}

function ledgerLabel(row: LedgerRow, t: (k: string) => string): string {
  const cat = row.category ?? ''
  if (cat === 'RENTAL_DEPOSIT_CLAIM' || cat.startsWith('RENTAL_DEPOSIT_COMPENSATION')) {
    return t('deal.historyLedgerDepositKeep')
  }
  if (cat === 'RENTAL_DEPOSIT_WITHHELD') return t('deal.historyLedgerDepositWithheld')
  if (cat === 'RENTAL_DEPOSIT_RELEASE') return t('deal.historyLedgerDepositBack')
  return row.title || cat
}

async function openDealPdf(dealId: string, kind: 'handover-act' | 'return-act'): Promise<void> {
  const base = resolveApiBaseUrl().replace(/\/$/, '')
  const token = getTokenSync()
  const res = await fetch(`${base}/v1/deals/${dealId}/${kind}.pdf`, {
    headers: token ? { Authorization: `Bearer ${token}` } : {},
  })
  if (!res.ok) {
    throw new Error(String(res.status))
  }
  const blob = await res.blob()
  const url = URL.createObjectURL(blob)
  window.open(url, '_blank', 'noopener,noreferrer')
}

export function DealHistoryPanel({ dealId, variant = 'page' }: Props) {
  const { t } = useTranslation()
  const [data, setData] = useState<History | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [pdfBusy, setPdfBusy] = useState<string | null>(null)

  const load = useCallback(async () => {
    try {
      const res = await api.get<History>(`/v1/deals/${dealId}/history`)
      setData(res)
      setError(null)
    } catch {
      setError(t('deal.historyLoadFail'))
    }
  }, [dealId, t])

  useEffect(() => {
    void load()
  }, [load])

  const download = async (kind: 'handover-act' | 'return-act') => {
    setPdfBusy(kind)
    setError(null)
    try {
      await openDealPdf(dealId, kind)
    } catch {
      setError(t('deal.historyPdfFail'))
    } finally {
      setPdfBusy(null)
    }
  }

  if (!data && !error) {
    return null
  }

  const s = data?.settlement
  const role = data?.role
  const outcome = s?.deposit_outcome
  const depositMethod = (s?.deposit_method ?? '').trim().toLowerCase()
  // Залог не держали на платформе (наличные / вне Nadoo) — без «возвращён» и без сумм возврата.
  const offPlatformDeposit = depositMethod === 'cash' || depositMethod === 'none'
  const wrap =
    variant === 'card'
      ? 'rounded-card border border-white/10 p-md space-y-3'
      : 'glass-panel rounded-card p-md space-y-3'

  const row = (label: string, value?: string, hideZero?: boolean, emphasize?: boolean) => {
    const n = Number(value ?? 0)
    if (hideZero && n <= 0) return null
    return (
      <div
        className={`flex justify-between gap-3 text-xs ${
          emphasize ? 'pt-1.5 mt-1 border-t border-white/10' : ''
        }`}
      >
        <span className={emphasize ? 'font-bold text-on-surface' : 'text-on-surface-variant'}>
          {label}
        </span>
        <span
          className={`tabular-nums ${
            emphasize ? 'font-extrabold text-on-surface text-sm' : 'font-semibold text-on-surface'
          }`}
        >
          {rub(value)} ₽
        </span>
      </div>
    )
  }

  const outcomeText = offPlatformDeposit
    ? null
    : outcome === 'partial_return'
      ? t('deal.historyDepositOutcomePartial')
      : outcome === 'full_return'
        ? t('deal.historyDepositOutcomeFull')
        : outcome === 'full_keep'
          ? t('deal.historyDepositOutcomeKept')
          : outcome === 'pending'
            ? t('deal.historyDepositOutcomePending')
            : null

  return (
    <div className={wrap}>
      <p className="text-sm font-bold text-on-surface">{t('deal.historyTitle')}</p>
      {data?.listing_title ? (
        <p className="text-xs text-on-surface-variant truncate">{data.listing_title}</p>
      ) : null}

      {outcomeText && (
        <p
          className={`text-xs font-semibold ${
            outcome === 'partial_return' || outcome === 'full_keep' ? 'text-amber-200' : 'text-secondary'
          }`}
        >
          {outcomeText}
        </p>
      )}

      {s && (
        <div className="space-y-1.5">
          {row(t('deal.historyRent'), s.rent_rub)}
          {row(t('deal.historyDelivery'), s.delivery_rub, true)}
          {role !== 'landlord' && row(t('deal.historyGuestFee'), s.guest_fee_rub, true)}
          {role !== 'landlord' && row(t('deal.historyHoldFee'), s.hold_fee_rub, true)}
          {role !== 'tenant' && row(t('deal.historyHostFee'), s.host_fee_rub, true)}
          {row(
            offPlatformDeposit ? t('deal.historyDepositOffPlatform') : t('deal.historyDeposit'),
            s.deposit_rub,
            true,
          )}
          {!offPlatformDeposit &&
            (outcome === 'partial_return' || outcome === 'full_keep' || outcome === 'full_return') && (
            <>
              {row(t('deal.historyDepositWithheld'), s.deposit_withheld_rub)}
              {row(t('deal.historyDepositRefunded'), s.deposit_refunded_rub)}
            </>
          )}
          {role !== 'tenant' && row(t('deal.historyLandlordPayout'), s.landlord_payout_rub, true)}
          {role !== 'landlord' &&
            row(
              t('deal.historyTenantPaidTotal'),
              s.tenant_paid_total_rub || s.charged_total_rub,
              false,
              true,
            )}
          {role !== 'tenant' &&
            row(
              t('deal.historyLandlordReceivedTotal'),
              s.landlord_received_total_rub || s.landlord_payout_rub,
              false,
              true,
            )}
        </div>
      )}

      {data?.timeline && data.timeline.length > 0 && (
        <ul className="space-y-1 pt-1 border-t border-white/10">
          {data.timeline
            .filter((ev) => ev.code === 'rental_started' || ev.code === 'completed')
            .map((ev, i) => (
            <li key={`${ev.code}-${ev.at}-${i}`} className="flex justify-between gap-3 text-[11px]">
              <span className="text-on-surface">{eventLabel(ev.code, t)}</span>
              <span className="text-on-surface-variant shrink-0">{fmtAt(ev.at)}</span>
            </li>
          ))}
        </ul>
      )}

      {data?.ledger && data.ledger.length > 0 && (
        <div className="space-y-1 pt-1 border-t border-white/10">
          <p className="text-[11px] font-bold uppercase tracking-wider text-on-surface-variant">
            {t('deal.historyLedger')}
          </p>
          {data.ledger.map((rowItem, i) => (
            <div key={`${rowItem.category}-${rowItem.at}-${i}`} className="flex justify-between gap-3 text-xs">
              <span className="text-on-surface-variant">{ledgerLabel(rowItem, t)}</span>
              <span className="font-semibold tabular-nums text-on-surface">
                {rowItem.direction === 'DEBIT' ? '−' : '+'}
                {rub(rowItem.amount_rub)} ₽
              </span>
            </div>
          ))}
        </div>
      )}

      {(data?.acts?.handover_pdf || data?.acts?.return_pdf) && (
        <div className="flex flex-wrap gap-2 pt-1">
          {data.acts?.handover_pdf && (
            <button
              type="button"
              disabled={pdfBusy === 'handover-act'}
              onClick={() => void download('handover-act')}
              className="px-3 py-2 rounded-lg bg-primary/15 text-primary text-[11px] font-bold uppercase tracking-widest disabled:opacity-60"
            >
              {pdfBusy === 'handover-act' ? '…' : t('deal.historyActHandover')}
            </button>
          )}
          {data.acts?.return_pdf && (
            <button
              type="button"
              disabled={pdfBusy === 'return-act'}
              onClick={() => void download('return-act')}
              className="px-3 py-2 rounded-lg bg-primary/15 text-primary text-[11px] font-bold uppercase tracking-widest disabled:opacity-60"
            >
              {pdfBusy === 'return-act' ? '…' : t('deal.historyActReturn')}
            </button>
          )}
        </div>
      )}

      {error && <p className="text-xs text-red-300">{error}</p>}
    </div>
  )
}
