import { useEffect, useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { adminApi } from '../../lib/adminApi'
import { adminPath } from '../../lib/adminPaths'
import { mediaSrcForDisplay } from '../../lib/rentalPreviewUrl'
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
  | 'force_period'
  | 'force_delivery'
  | 'force_due'
  | 'force_tenant'
  | 'force_tenant_full'
  | null

const FORCE_TARGETS: Record<
  'force_period' | 'force_delivery' | 'force_due' | 'force_tenant' | 'force_tenant_full',
  'landlord_period' | 'landlord_delivery' | 'landlord_due' | 'tenant_leftover' | 'tenant_full'
> = {
  force_period: 'landlord_period',
  force_delivery: 'landlord_delivery',
  force_due: 'landlord_due',
  force_tenant: 'tenant_leftover',
  force_tenant_full: 'tenant_full',
}

type DepositClaim = {
  id: string
  status: string
  claimed_amount_rub: string
  approved_amount_rub?: string
  reason: string
  offer_side?: string
  offer_comment?: string
  evidence_urls?: string[]
  awaiting?: string | null
  resolution_comment?: string
}

function asString(v: unknown): string {
  if (v == null) return ''
  if (typeof v === 'string') return v
  if (typeof v === 'number' || typeof v === 'boolean') return String(v)
  return ''
}

function asStringList(v: unknown): string[] {
  if (!Array.isArray(v)) return []
  return v.map((x) => String(x)).filter(Boolean)
}

function PhotoGrid({ title, urls }: { title: string; urls: string[] }) {
  if (urls.length === 0) return null
  return (
    <div className="space-y-2">
      <p className="text-xs font-bold uppercase tracking-wider text-on-surface-variant">{title}</p>
      <div className="grid grid-cols-2 sm:grid-cols-3 gap-2">
        {urls.map((u) => {
          const src = mediaSrcForDisplay(u) ?? u
          return (
            <a key={u} href={src} target="_blank" rel="noreferrer" className="block aspect-square overflow-hidden rounded-lg border border-white/10 bg-surface-container-highest">
              <img src={src} alt="" className="w-full h-full object-cover" />
            </a>
          )
        })}
      </div>
    </div>
  )
}

function claimStatusLabel(status: string, t: (key: string) => string): string {
  if (status === 'open') return t('admin.claimStatusOpen')
  if (status === 'countered') return t('admin.claimStatusCountered')
  if (status === 'accepted') return t('admin.claimStatusAccepted')
  if (status === 'resolved') return t('admin.claimStatusResolved')
  if (status === 'rejected') return t('admin.claimStatusRejected')
  return status
}

function dealStatusLabel(status: string, t: (key: string) => string): string {
  switch (status) {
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
      return status
  }
}

function railLabel(rail: string, t: (key: string) => string): string {
  switch (rail) {
    case 'paygine':
      return t('admin.railPaygine')
    case 'paygine_sbp':
      return t('admin.railPaygineSbp')
    case 'card_hold':
      return t('admin.railCardHold')
    case 'sber_safe':
      return t('admin.railSber')
    default:
      return rail || t('admin.railWallet')
  }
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

function PartyLine({
  label,
  name,
  phone,
  id,
}: {
  label: string
  name: string
  phone: string
  id: string
}) {
  if (!id && !name) return null
  return (
    <p>
      <span className="text-on-surface-variant">{label} </span>
      {id ? (
        <Link to={adminPath(`/users/${id}`)} className="text-primary">
          {name || id.slice(0, 8)}
        </Link>
      ) : (
        name
      )}
      {phone ? <span className="text-on-surface-variant"> · {phone}</span> : null}
    </p>
  )
}

export default function AdminDealDetail() {
  const { t } = useTranslation()
  const { dealId } = useParams<{ dealId: string }>()
  const [data, setData] = useState<Record<string, unknown> | null>(null)
  const [confirm, setConfirm] = useState<ConfirmAction>(null)
  const [reason, setReason] = useState('')
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState('')
  const [claimAmount, setClaimAmount] = useState('')
  const [claimComment, setClaimComment] = useState('')
  const [activeClaimId, setActiveClaimId] = useState<string | null>(null)

  const reload = () => {
    if (!dealId) return
    adminApi
      .getDeal(dealId)
      .then((d) => {
        setData(d)
        const claims = (d.deposit_claims as DepositClaim[] | undefined) ?? []
        const open = claims.find((c) => c.status === 'open' || c.status === 'countered')
        if (open) {
          setActiveClaimId(open.id)
          setClaimAmount(open.claimed_amount_rub || '')
        }
      })
      .catch(() => setData(null))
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
        const res = await adminApi.completeDeal(dealId, reason.trim())
        setMessage(asString(res.message) || t('admin.dealCompleted'))
      } else if (confirm in FORCE_TARGETS) {
        const res = await adminApi.forcePayout(
          dealId,
          FORCE_TARGETS[confirm as keyof typeof FORCE_TARGETS],
          reason.trim(),
        )
        setMessage(asString(res.message) || t('admin.forcePayoutOk'))
      } else if (confirm === 'dispute_refund' || confirm === 'dispute_payout' || confirm === 'dispute_reject') {
        const resolution =
          confirm === 'dispute_refund'
            ? 'refund_initiator'
            : confirm === 'dispute_payout'
              ? 'payout_respondent'
              : 'rejected'
        await adminApi.resolveDispute(dealId, resolution, reason.trim())
        setMessage(t('admin.disputeResolved'))
      } else {
        const refund =
          confirm === 'cancel_full' ? 'full' : confirm === 'cancel_deposit' ? 'deposit_only' : 'none'
        const res = await adminApi.cancelDeal(dealId, refund, reason.trim())
        setMessage(asString(res.message) || t('admin.dealCancelled'))
      }
      setConfirm(null)
      setReason('')
      reload()
    } catch (e) {
      setMessage(e instanceof Error ? e.message : t('admin.error'))
    } finally {
      setBusy(false)
    }
  }

  const approveClaim = async (claimId: string, amountRub: string) => {
    if (!amountRub.trim()) {
      setMessage(t('admin.claimAmountRequired'))
      return
    }
    setBusy(true)
    setMessage('')
    try {
      await adminApi.resolveDepositClaim(claimId, {
        approved_amount_rub: amountRub.replace(',', '.'),
        comment: claimComment.trim() || t('admin.claimApproveDefault'),
      })
      setMessage(t('admin.claimApproved'))
      setClaimComment('')
      reload()
    } catch (e) {
      setMessage(e instanceof Error ? e.message : t('admin.claimApproveError'))
    } finally {
      setBusy(false)
    }
  }

  const rejectClaim = async (claimId: string) => {
    setBusy(true)
    setMessage('')
    try {
      await adminApi.resolveDepositClaim(claimId, {
        reject: true,
        comment: claimComment.trim() || t('admin.claimRejectDefault'),
      })
      setMessage(t('admin.claimRejected'))
      setClaimComment('')
      reload()
    } catch (e) {
      setMessage(e instanceof Error ? e.message : t('admin.claimRejectError'))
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

  const status = asString(data.status)
  const dealType = asString(data.deal_type)
  const claims = (data.deposit_claims as DepositClaim[] | undefined) ?? []
  const openClaims = claims.filter((c) => c.status === 'open' || c.status === 'countered')

  return (
    <div className="space-y-md pb-10">
      <Link to={adminPath('/deals')} className="text-sm text-primary">
        ← {t('admin.tabDeals')}
      </Link>
      {message && <p className="text-sm text-secondary">{message}</p>}

      <div className="glass-panel rounded-xl p-md space-y-2 text-sm">
        <p className="text-lg font-bold text-on-surface">
          {asString(data.listing_title) || (dealType === 'task' ? t('admin.typeTaskSingular') : t('admin.typeRental'))}
        </p>
        <p>
          <span className="text-on-surface-variant">{t('admin.labelType')} </span>
          {dealType === 'task' ? t('admin.typeTaskSingular') : t('admin.typeRental')}
        </p>
        <p>
          <span className="text-on-surface-variant">{t('admin.labelStatus')} </span>
          {dealStatusLabel(status, t)}
        </p>
        <p>
          <span className="text-on-surface-variant">{t('admin.labelAmount')} </span>
          {asString(data.total_amount)} ₽
        </p>
        <p>
          <span className="text-on-surface-variant">{t('admin.labelDeposit')} </span>
          {asString(data.escrow_deposit_rub)} ₽
        </p>
        <p>
          <span className="text-on-surface-variant">{t('admin.labelFirstPeriod')} </span>
          {asString(data.escrow_first_period_rub)} ₽
        </p>
        <p>
          <span className="text-on-surface-variant">{t('admin.labelDelivery')} </span>
          {asString(data.delivery_choice)} ({asString(data.delivery_fee_rub)} ₽)
        </p>
        <p>
          <span className="text-on-surface-variant">{t('admin.labelPaymentRail')} </span>
          {railLabel(asString(data.payment_rail), t)}
        </p>
        <p>
          <span className="text-on-surface-variant">{t('admin.labelFirstPeriodPaid')} </span>
          {data.first_period_paid_to_landlord ? t('admin.yes') : t('admin.no')}
        </p>
        <p>
          <span className="text-on-surface-variant">{t('admin.labelActs')} </span>
          {data.acts_signed ? t('admin.yes') : t('admin.no')}
        </p>
        <PartyLine
          label={t('admin.labelTenant')}
          name={asString(data.tenant_name)}
          phone={asString(data.tenant_phone)}
          id={asString(data.tenant_id)}
        />
        <PartyLine
          label={t('admin.labelLandlord')}
          name={asString(data.landlord_name)}
          phone={asString(data.landlord_phone)}
          id={asString(data.landlord_id)}
        />
        {dealType === 'rental' && (
          <div className="rounded-lg border border-white/10 bg-black/20 p-3 space-y-1 mt-2">
            <p className="text-sm font-bold text-on-surface">{t('admin.boundCardsTitle')}</p>
            <p className="text-sm">
              <span className="text-on-surface-variant">{t('admin.landlordPayoutCard')} </span>
              {asString(data.landlord_card_last4)
                ? t('admin.cardLast4', { last4: asString(data.landlord_card_last4) })
                : t('admin.cardNotBound')}
            </p>
            <p className="text-sm">
              <span className="text-on-surface-variant">{t('admin.tenantRefundCard')} </span>
              {asString(data.tenant_card_last4)
                ? t('admin.cardLast4', { last4: asString(data.tenant_card_last4) })
                : t('admin.cardNotBound')}
            </p>
            <p className="text-xs text-on-surface-variant">{t('admin.boundCardsHint')}</p>
          </div>
        )}
        {dealType === 'task' && (
          <>
            <PartyLine
              label={t('admin.labelCustomer')}
              name={asString(data.customer_name)}
              phone={asString(data.customer_phone)}
              id={asString(data.customer_id)}
            />
            <PartyLine
              label={t('admin.labelExecutor')}
              name={asString(data.executor_name)}
              phone={asString(data.executor_phone)}
              id={asString(data.executor_id)}
            />
          </>
        )}
      </div>

      {dealType === 'rental' && asString(data.outcome) && asString(data.outcome) !== 'none' && (
        <div className="glass-panel rounded-xl p-md space-y-2 border border-amber-500/30">
          <p className="text-sm font-bold text-on-surface">{t('admin.depositOutcomeTitle')}</p>
          <p className="text-sm font-semibold text-amber-200">
            {asString(data.outcome) === 'partial_return'
              ? t('admin.depositOutcomePartial')
              : asString(data.outcome) === 'full_return'
                ? t('admin.depositOutcomeFull')
                : asString(data.outcome) === 'full_keep'
                  ? t('admin.depositOutcomeKept')
                  : asString(data.outcome) === 'pending'
                    ? t('admin.depositOutcomePending')
                    : t('admin.depositOutcomeNone')}
          </p>
          <p className="text-sm">
            <span className="text-on-surface-variant">{t('admin.depositWithheld')} </span>
            {asString(data.withheld_rub) || '0'} ₽
          </p>
          <p className="text-sm">
            <span className="text-on-surface-variant">{t('admin.depositRefunded')} </span>
            {asString(data.refunded_rub) || '0'} ₽
          </p>
        </div>
      )}

      {dealType === 'rental' && (
        <div className="glass-panel rounded-xl p-md space-y-3 border border-primary/40">
          <p className="text-sm font-bold text-on-surface">{t('admin.forcePayoutTitle')}</p>
          <p className="text-xs text-on-surface-variant">{t('admin.forcePayoutHint')}</p>
          <div className="grid grid-cols-2 gap-2 text-sm">
            <p>
              <span className="text-on-surface-variant">{t('admin.piggyLive')} </span>
              {asString(data.piggy_live_rub) || asString(data.escrow_remaining_rub) || '—'} ₽
            </p>
            <p>
              <span className="text-on-surface-variant">{t('admin.piggyReserved')} </span>
              {asString(data.reserved_deposit_rub) || '0'} ₽
            </p>
            <p>
              <span className="text-on-surface-variant">{t('admin.rentAvailable')} </span>
              {asString(data.rent_available_rub) || '0'} ₽
        </p>
        <p>
              <span className="text-on-surface-variant">{t('admin.periodDue')} </span>
              {asString(data.period_due_rub) || '0'} ₽
        </p>
        <p>
              <span className="text-on-surface-variant">{t('admin.deliveryDue')} </span>
              {asString(data.delivery_due_rub) || '0'} ₽
        </p>
      </div>
          {asString(data.last_paygine_error) && (
            <p className="text-xs text-red-300">{asString(data.last_paygine_error)}</p>
          )}
          <div className="flex flex-wrap gap-2 pt-1">
            {status !== 'cancelled' && status !== 'completed' && (
              <>
                <button
                  type="button"
                  className="px-3 py-2 rounded-xl border border-primary/40 text-primary text-sm"
                  onClick={() => setConfirm('force_due')}
                >
                  {t('admin.forcePayoutDue')}
                </button>
                <button
                  type="button"
                  className="px-3 py-2 rounded-xl border border-primary/40 text-primary text-sm"
                  onClick={() => setConfirm('force_period')}
                >
                  {t('admin.forcePayoutPeriod')}
                </button>
                <button
                  type="button"
                  className="px-3 py-2 rounded-xl border border-outline-variant/40 text-sm"
                  onClick={() => setConfirm('force_delivery')}
                >
                  {t('admin.forcePayoutDelivery')}
                </button>
                <button
                  type="button"
                  className="px-3 py-2 rounded-xl border border-amber-500/40 text-amber-200 text-sm"
                  onClick={() => setConfirm('force_tenant')}
                >
                  {t('admin.forceRefundTenant')}
                </button>
              </>
            )}
            <button
              type="button"
              className="px-3 py-2 rounded-xl border border-red-500/50 text-red-200 text-sm font-semibold"
              onClick={() => setConfirm('force_tenant_full')}
            >
              {t('admin.forceRefundTenantFull')}
            </button>
          </div>
        </div>
      )}

      {dealType === 'rental' && (
        <div className="glass-panel rounded-xl p-md space-y-4">
          <p className="text-sm font-bold text-on-surface">{t('admin.dealPhotos')}</p>
          <p className="text-xs text-on-surface-variant">
            {t('admin.comparePhotosHint')}
          </p>
          <PhotoGrid title={t('admin.photoPickupLandlord')} urls={asStringList(data.pickup_photo_urls)} />
          <PhotoGrid title={t('admin.photoHandoverTenant')} urls={asStringList(data.tenant_handover_photo_urls)} />
          <PhotoGrid title={t('admin.photoInspection')} urls={asStringList(data.inspection_photo_urls)} />
          <PhotoGrid title={t('admin.photoReturnTenant')} urls={asStringList(data.return_photo_urls)} />
          <PhotoGrid title={t('admin.photoReturnLandlord')} urls={asStringList(data.landlord_return_photo_urls)} />
          {!asStringList(data.pickup_photo_urls).length &&
            !asStringList(data.tenant_handover_photo_urls).length &&
            !asStringList(data.inspection_photo_urls).length &&
            !asStringList(data.return_photo_urls).length &&
            !asStringList(data.landlord_return_photo_urls).length && (
              <p className="text-xs text-on-surface-variant">{t('admin.photosEmpty')}</p>
            )}
        </div>
      )}

      {dealType === 'rental' && (
        <div className="glass-panel rounded-xl p-md space-y-3 border border-secondary/30">
          <p className="text-sm font-bold text-on-surface">{t('admin.depositClaimTitle')}</p>
          {claims.length === 0 ? (
            <p className="text-xs text-on-surface-variant">{t('admin.depositClaimsEmpty')}</p>
          ) : (
            <ul className="space-y-3">
              {claims.map((c) => (
                <li key={c.id} className="rounded-lg border border-white/10 p-3 space-y-2 text-sm">
                  <p className="font-semibold">
                    {Number(c.claimed_amount_rub).toLocaleString('ru-RU')} ₽ · {claimStatusLabel(c.status, t)}
                  </p>
                  <p className="text-xs text-on-surface-variant">{c.reason}</p>
                  {c.offer_comment && (
                    <p className="text-xs text-on-surface-variant/80">
                      {t('admin.partiesComment', { comment: c.offer_comment })}
                    </p>
                  )}
                  {c.approved_amount_rub && (
                    <p className="text-xs text-secondary">
                      {t('admin.approvedAmount', {
                        amount: Number(c.approved_amount_rub).toLocaleString('ru-RU'),
                      })}
                    </p>
                  )}
                  {c.resolution_comment && (
                    <p className="text-xs text-on-surface-variant">
                      {t('admin.decisionLabel', { comment: c.resolution_comment })}
                    </p>
                  )}
                  <PhotoGrid title={t('admin.claimEvidence')} urls={c.evidence_urls ?? []} />

                  {(c.status === 'open' || c.status === 'countered') && (
                    <div className="space-y-2 pt-2 border-t border-white/10">
                      <p className="text-xs text-on-surface-variant">{t('admin.approveHoldHint')}</p>
                      <input
                        value={activeClaimId === c.id ? claimAmount : c.claimed_amount_rub}
                        onChange={(e) => {
                          setActiveClaimId(c.id)
                          setClaimAmount(e.target.value)
                        }}
                        onFocus={() => {
                          setActiveClaimId(c.id)
                          setClaimAmount(c.claimed_amount_rub)
                        }}
                        inputMode="decimal"
                        className="w-full rounded-lg bg-surface-container-high border border-outline-variant/40 px-3 py-2 text-sm"
                        placeholder={t('admin.amountPlaceholder')}
                      />
                      <textarea
                        value={activeClaimId === c.id ? claimComment : ''}
                        onChange={(e) => {
                          setActiveClaimId(c.id)
                          setClaimComment(e.target.value)
                        }}
                        onFocus={() => setActiveClaimId(c.id)}
                        rows={2}
                        className="w-full rounded-lg bg-surface-container-high border border-outline-variant/40 px-3 py-2 text-sm"
                        placeholder={t('admin.decisionCommentPlaceholder')}
                      />
                      <div className="flex flex-wrap gap-2">
                        <GradientButton
                          type="button"
                          disabled={busy}
                          onClick={() => {
                            const amt = activeClaimId === c.id ? claimAmount : c.claimed_amount_rub
                            void approveClaim(c.id, amt)
                          }}
                        >
                          {t('admin.approveAmountBtn')}
                        </GradientButton>
                        <button
                          type="button"
                          disabled={busy}
                          onClick={() => {
                            setActiveClaimId(c.id)
                            void rejectClaim(c.id)
                          }}
                          className="px-3 py-2 rounded-xl border border-red-500/40 text-red-300 text-sm"
                        >
                          {t('admin.rejectReturnFullDeposit')}
                        </button>
                      </div>
                    </div>
                  )}
                </li>
              ))}
            </ul>
          )}
          {openClaims.length > 0 && (
            <p className="text-xs text-amber-300/90">{t('admin.openClaimsHint')}</p>
          )}
        </div>
      )}

      {status === 'dispute' && (
        <div className="glass-panel rounded-xl p-md space-y-2 text-sm border border-red-500/40">
          <p className="font-semibold text-red-300">{t('admin.disputeOpen')}</p>
          <p>
            <span className="text-on-surface-variant">{t('admin.labelInitiator')} </span>
            {asString(data.dispute_opened_by) || '—'}
          </p>
          <p>
            <span className="text-on-surface-variant">{t('admin.labelReason')} </span>
            {asString(data.dispute_reason) || '—'}
          </p>
          <p>
            <span className="text-on-surface-variant">{t('admin.labelOpened')} </span>
            {fmtAt(asString(data.dispute_opened_at)) || '—'}
          </p>
          <div className="flex flex-wrap gap-2 pt-2">
            <button
              type="button"
              className="px-3 py-2 rounded-xl border border-red-500/40 text-red-300 text-sm"
              onClick={() => setConfirm('dispute_refund')}
            >
              {t('admin.actionDisputeRefund')}
            </button>
            <button
              type="button"
              className="px-3 py-2 rounded-xl border border-primary/40 text-primary text-sm"
              onClick={() => setConfirm('dispute_payout')}
            >
              {t('admin.actionDisputePay')}
            </button>
            <button
              type="button"
              className="px-3 py-2 rounded-xl border border-outline-variant/40 text-sm"
              onClick={() => setConfirm('dispute_reject')}
            >
              {t('admin.actionDisputeReject')}
            </button>
          </div>
        </div>
      )}

      {status !== 'completed' && status !== 'cancelled' && (
        <div className="flex flex-wrap gap-2">
          <button
            type="button"
            className="px-3 py-2 rounded-xl border border-red-500/40 text-red-300 text-sm"
            onClick={() => setConfirm('cancel_full')}
          >
            {t('admin.cancelFullRefund')}
          </button>
          {dealType === 'rental' && (
            <button
              type="button"
              className="px-3 py-2 rounded-xl border border-outline-variant/40 text-sm"
              onClick={() => setConfirm('cancel_deposit')}
            >
              {t('admin.actionReturnDeposit')}
            </button>
          )}
          <button
            type="button"
            className="px-3 py-2 rounded-xl border border-outline-variant/40 text-sm"
            onClick={() => setConfirm('cancel_none')}
          >
            {t('admin.cancelNoRefund')}
          </button>
          <button
            type="button"
            className="px-3 py-2 rounded-xl border border-primary/40 text-primary text-sm"
            onClick={() => setConfirm('complete')}
          >
            {t('admin.forceComplete')}
          </button>
        </div>
      )}

      <Modal
        open={confirm !== null}
        onClose={() => setConfirm(null)}
        title={
          confirm === 'complete'
            ? t('admin.actionComplete')
            : confirm === 'cancel_deposit'
              ? t('admin.actionReturnDeposit')
              : confirm === 'dispute_refund'
                ? t('admin.actionDisputeRefund')
                : confirm === 'dispute_payout'
                  ? t('admin.actionDisputePay')
                  : confirm === 'dispute_reject'
                    ? t('admin.actionDisputeReject')
                    : confirm === 'force_due'
                      ? t('admin.forcePayoutDue')
                      : confirm === 'force_period'
                        ? t('admin.forcePayoutPeriod')
                        : confirm === 'force_delivery'
                          ? t('admin.forcePayoutDelivery')
                          : confirm === 'force_tenant'
                            ? t('admin.forceRefundTenant')
                            : confirm === 'force_tenant_full'
                              ? t('admin.forceRefundTenantFull')
                    : t('admin.actionCancel')
        }
        size="md"
      >
        <p className="text-sm text-on-surface-variant mb-2">{t('admin.reasonRequired')}</p>
        <textarea
          className="w-full rounded-lg bg-surface-container-high border border-outline-variant/40 p-3 text-sm min-h-[80px]"
          value={reason}
          onChange={(e) => setReason(e.target.value)}
        />
        <div className="mt-3">
          <GradientButton type="button" disabled={busy || !reason.trim()} onClick={() => void runAction()}>
            {t('admin.confirm')}
          </GradientButton>
        </div>
      </Modal>
    </div>
  )
}
