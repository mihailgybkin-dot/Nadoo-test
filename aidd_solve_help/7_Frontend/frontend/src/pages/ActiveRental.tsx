import { lazy, Suspense, useCallback, useEffect, useMemo, useState } from 'react'

import { useNavigate, useParams, useSearchParams } from 'react-router-dom'

import { useTranslation } from 'react-i18next'

import { api } from '../auth'

import { usePoll } from '../hooks/usePoll'

import { Spinner } from '../ui/Spinner'

import { Icon } from '../ui/Icon'

import {

  bookingCountdownRemainingMs,

  formatCountdownMs,

  rentalActiveElapsedMs,

  formatHms,

  rentalBookingStartMs,

  rentalRemainingToNextChargeMs,

  RENTAL_BOOKING_MS,

  RENTAL_FREE_CANCEL_MS,

} from '../lib/rentalElapsed'

import { mediaSrcForDisplay, listingPreviewUrl, listingPublicBlurb, type ListingPreviewFields } from '../lib/rentalPreviewUrl'

import { RentalCounterpartySection } from '../components/RentalCounterpartySection'
import { RentalHandoverPanel, type RentalHandoverDeal } from '../components/RentalHandoverPanel'
import { submitPaygineAutoPost, type PaygineAutoPost } from '../lib/paygineAutoPost'
import { TaskSupportLinks } from '../lib/taskSupport'

const PaygineSbpTestPanel = lazy(() =>
  import('../components/PaygineSbpTestPanel').then((m) => ({ default: m.PaygineSbpTestPanel })),
)



type Deal = RentalHandoverDeal



type RentalListing = ListingPreviewFields & {

  id: string

  title: string

  description?: string

  price_per_period: number

  address?: string

}



function statusLabel(status: string, inBookingPhase: boolean, t: (k: string) => string): string {

  if (inBookingPhase) return t('rental.bookingBadge')

  switch (status) {

    case 'draft': return t('rental.waitingBadge')

    case 'pending_confirmation': return t('rental.confirmBadge')

    case 'active': return t('rental.activeBadge')

    case 'return_requested': return t('rental.returnBadge')

    case 'completed': return t('rental.completedBadge')

    case 'pending_escrow': return t('deal.statusPendingEscrow')
    case 'pending_payment': return t('deal.statusDraft')
    case 'cancelled': return t('rental.cancelledBadge')

    default: return t('deal.statusWaiting')

  }

}



function parseHourlyRateFromDesc(description?: string): number {

  if (!description) return 0

  const m = description.match(/\nЦенаЧас:\s*(\d+)/)

  if (m?.[1]) return parseInt(m[1], 10) || 0

  const m2 = description.match(/\nПочасовая:\s*([^\n]+)/)

  if (m2?.[1]) {

    const n = parseInt(m2[1].replace(/\D/g, ''), 10)

    return Number.isFinite(n) && n > 0 ? n : 0

  }

  return 0

}



export default function ActiveRental() {

  const { t } = useTranslation()

  const { dealId } = useParams<{ dealId: string }>()

  const navigate = useNavigate()

  const [searchParams] = useSearchParams()

  const [deal, setDeal] = useState<Deal | null>(null)

  const [listing, setListing] = useState<RentalListing | null>(null)

  const [err, setErr] = useState('')

  const [, setTick] = useState(0)

  const [meId, setMeId] = useState<string | null>(null)
  const [abandonBusy, setAbandonBusy] = useState(false)
  const [payCheckMsg, setPayCheckMsg] = useState('')
  const [payFailed, setPayFailed] = useState(false)
  const [payAgainBusy, setPayAgainBusy] = useState(false)



  useEffect(() => {

    if (!dealId) return

    let cancelled = false

    setErr('')

    setDeal(null)

    setListing(null)

    void (async () => {

      try {

        const me = await api.get<{ id: string }>('/v1/users/me').catch(() => null)

        if (!cancelled) setMeId(me?.id?.trim?.() ? String(me.id).trim() : null)

        const d = await api.get<Deal>(`/v1/deals/${dealId}`)

        if (cancelled) return

        setDeal(d)

        if (d?.deal_type === 'rental' && d.rental_listing_id) {
          try {
          const l = await api.get<RentalListing>(`/v1/rental-listings/${d.rental_listing_id}`)
          if (!cancelled) setListing(l)
          } catch {
            /* название возьмём из сделки */
          }
        }

      } catch (e) {

        if (!cancelled) setErr(e instanceof Error ? e.message : t('rental.loadDealFail'))

      }

    })()

    return () => { cancelled = true }

  }, [dealId])



  useEffect(() => {
    if (searchParams.get('escrow') === 'fail') setPayFailed(true)
  }, [searchParams])

  useEffect(() => {
    if (!dealId) return
    const escrowDone = searchParams.get('escrow') === 'done'
    if (!escrowDone) return
    let cancelled = false
    void (async () => {
      for (let i = 0; i < 8; i++) {
        try {
          await api.post(`/v1/deals/${dealId}/deposit`, {})
        } catch { /* webhook may have already confirmed */ }
        if (cancelled) return
        try {
          const d = await api.get<Deal>(`/v1/deals/${dealId}`)
          setDeal(d)
          const st = (d.status ?? '').trim().toLowerCase()
          if (st !== 'pending_escrow' && st !== 'pending_payment' && st !== 'draft') {
            return
          }
        } catch { /* ignore */ }
        await new Promise((r) => setTimeout(r, 1500))
      }
    })()
    return () => { cancelled = true }
  }, [dealId, searchParams])



  const preview = useMemo(() => {
    if (listing) return mediaSrcForDisplay(listingPreviewUrl(listing)) ?? null
    return mediaSrcForDisplay(deal?.listing_primary_image_url) ?? null
  }, [listing, deal?.listing_primary_image_url])



  const refreshDeal = useCallback(async () => {

    if (!dealId) return

    try {

      const current = deal?.status?.trim().toLowerCase()
      if (current === 'pending_escrow' || current === 'pending_payment') {
        try {
          await api.post(`/v1/deals/${dealId}/deposit`, {})
        } catch { /* webhook may have already confirmed */ }
      }

      const d = await api.get<Deal>(`/v1/deals/${dealId}`)

      setDeal(d)

    } catch {

      /* ignore */

    }

  }, [dealId, deal?.status])



  usePoll(() => {

    void refreshDeal()

  }, 4000, !!dealId && !!deal)



  const periodPaid =
    deal?.first_period_paid_to_landlord === true ||
    (!!(deal?.landlord_handover_confirmed_at?.trim()) && !!(deal?.tenant_receipt_confirmed_at?.trim()))

  const landlordHandoverConfirmed = !!(deal?.landlord_handover_confirmed_at?.trim())

  const tenantAtHandover = !!(deal?.tenant_reported_handover_arrival_at?.trim())

  const bookingUntil = deal?.booking_free_until_at?.trim()

  const inBookingPhase =

    !!deal &&

    !periodPaid &&

    !landlordHandoverConfirmed &&

    !tenantAtHandover &&

    !!bookingUntil &&

    (deal.status === 'active' || deal.status === 'draft' || deal.status === 'pending_confirmation')



  const bookingLeft = bookingCountdownRemainingMs(bookingUntil)

  const activeElapsed = deal && periodPaid ? rentalActiveElapsedMs(deal) : 0

  const nextChargeLeft = deal?.rental_next_charge_at

    ? rentalRemainingToNextChargeMs(deal.rental_next_charge_at)

    : 0



  const startedMs = deal ? rentalBookingStartMs(deal) : NaN

  const cancelLeft = Number.isFinite(startedMs) ? Math.max(0, startedMs + RENTAL_FREE_CANCEL_MS - Date.now()) : 0

  const arriveLeft = Number.isFinite(startedMs) ? Math.max(0, startedMs + RENTAL_BOOKING_MS - Date.now()) : 0

  const isPickup = !deal?.delivery_choice || deal.delivery_choice === 'pickup'



  const pickupAddress = useMemo(() => {

    const direct = listing?.address

    if (typeof direct === 'string' && direct.trim()) return direct.trim()

    const d = (listing?.description ?? '').replace(/\r\n/g, '\n').replace(/\r/g, '\n')

    const m = d.match(/(^|\n)Адрес:\s*([^\n]+)/i)

    const t = m?.[2]?.trim()

    return t || ''

  }, [listing])



  const periodLabel =

    deal?.rental_period_mode === 'hourly' ? t('rental.hourUnit') : t('rental.dayUnit')

  const periodRate =

    deal?.rental_period_mode === 'hourly'

      ? parseHourlyRateFromDesc(listing?.description) || listing?.price_per_period || 0

      : listing?.price_per_period ?? 0

  const depositRub = Number(deal?.escrow_deposit_rub ?? 0)

  const firstPeriodRub = Number(deal?.escrow_first_period_rub ?? 0)

  const deliveryRub = Number(deal?.delivery_fee_rub ?? 0)

  const guestFeeRub = Number(deal?.guest_fee_rub ?? 0)

  const rentPaymentRub = firstPeriodRub + deliveryRub



  useEffect(() => {

    if (!deal) return

    if (inBookingPhase || periodPaid) {

      const id = window.setInterval(() => setTick((x) => x + 1), 1000)

      return () => window.clearInterval(id)

    }

    return undefined

  }, [deal, inBookingPhase, periodPaid, deal?.rental_next_charge_at])



  if (err) {

    return (

      <div className="px-container-padding pt-6 max-w-lg mx-auto">

        <div className="glass-panel rounded-card p-md">

          <p className="text-sm text-on-surface-variant mb-3">{t('common.error')}: {err}</p>

          <button className="bg-gradient-cta text-white rounded-card px-4 py-2 font-bold" onClick={() => navigate(-1)}>

            {t('rental.back')}

          </button>

        </div>

      </div>

    )

  }



  if (!deal) {

    return (

      <div className="py-12 flex justify-center">

        <Spinner />

      </div>

    )

  }



  const status = deal.status ?? 'loading'
  const awaitingPay = ['pending_escrow', 'pending_payment'].includes(status.trim().toLowerCase())
  const isTenant = !!meId && !!deal.tenant_id && meId === deal.tenant_id
  const listingTitle = (listing?.title ?? '').trim() || (deal.listing_title ?? '').trim()



  return (

    <div className="px-container-padding pt-6 pb-10 max-w-lg mx-auto flex flex-col gap-6">

      <div className="flex justify-between items-start">

        <span className="glass-panel rounded-full px-3 py-1 flex items-center gap-1 z-10 glow-cyan font-label-sm text-[11px] text-secondary uppercase tracking-widest">

          {statusLabel(status, inBookingPhase, t)}

        </span>

      </div>

      {awaitingPay && isTenant && (
        <div className="glass-panel rounded-card p-md border border-warning/30">
          <p className="text-sm font-bold text-on-surface mb-1">{t('deal.payBooking')}</p>
          <p className="text-xs text-on-surface-variant leading-relaxed">
            {payFailed ? t('deal.payFailedRetry') : t('deal.escrowPayHint')}
          </p>
          <p className="text-xs text-on-surface-variant leading-relaxed mt-2">{t('deal.cancelUnpaidHint')}</p>
          <div className="mt-3 flex flex-wrap gap-2">
            <button
              type="button"
              disabled={payAgainBusy}
              className="bg-gradient-emerald text-background rounded-card px-4 py-2 font-bold text-sm disabled:opacity-60"
              onClick={() => {
                if (!dealId) return
                setPayAgainBusy(true)
                setPayFailed(false)
                setPayCheckMsg('')
                void api.post<{
                  confirmation_url?: string
                  charged?: boolean
                  paygine_sbp_test?: boolean
                  paygine_auto_post?: PaygineAutoPost
                }>(`/v1/deals/${dealId}/escrow/pay`, {})
                  .then(async (res) => {
                    if (res.charged) {
                      await refreshDeal()
                      return
                    }
                    if (submitPaygineAutoPost(res.paygine_auto_post)) return
                    if (res.paygine_sbp_test) {
                      await refreshDeal()
                      return
                    }
                    if (res.confirmation_url) {
                      window.location.href = res.confirmation_url
                      return
                    }
                    await refreshDeal()
                  })
                  .catch((e) => setPayCheckMsg(e instanceof Error ? e.message : t('deal.paymentInitFail')))
                  .finally(() => setPayAgainBusy(false))
              }}
            >
              {payAgainBusy ? '...' : t('deal.payAgain')}
            </button>
            <button
              type="button"
              className="bg-gradient-cta text-white rounded-card px-4 py-2 font-bold text-sm"
              onClick={() => {
                if (!dealId) return
                setPayCheckMsg('')
                void (async () => {
                  try {
                    await api.post(`/v1/deals/${dealId}/deposit`, {})
                    setPayCheckMsg('')
                  } catch (e) {
                    setPayCheckMsg(e instanceof Error ? e.message : t('deal.paymentNotConfirmed'))
                  }
                  await refreshDeal()
                })()
              }}
            >
              {t('deal.iPaidCheck')}
            </button>
            <button
              type="button"
              disabled={abandonBusy}
              className="rounded-card px-4 py-2 font-bold text-sm border border-red-400/40 text-red-300"
              onClick={() => {
                if (!dealId) return
                setAbandonBusy(true)
                void api.post<{ listing_id?: string; rental_listing_id?: string }>(
                  `/v1/deals/${dealId}/escrow/abandon`,
                  {},
                )
                  .then((res) => {
                    const listingId = res.listing_id || res.rental_listing_id || deal.rental_listing_id
                    if (listingId) navigate(`/app/rentals/${listingId}`, { replace: true })
                    else void refreshDeal()
                  })
                  .catch((e) => setErr(e instanceof Error ? e.message : t('deal.cancelFail')))
                  .finally(() => setAbandonBusy(false))
              }}
            >
              {t('deal.cancelUnpaidBooking')}
            </button>
          </div>
          {payCheckMsg && (
            <p className="mt-2 text-xs text-red-300 leading-relaxed">{payCheckMsg}</p>
          )}
          <Suspense fallback={null}>
            <PaygineSbpTestPanel dealId={dealId!} deal={deal} onRefresh={refreshDeal} />
          </Suspense>
        </div>
      )}

      <div className="glass-panel rounded-card p-md">
        <TaskSupportLinks
          dealId={deal.id}
          rentalListingId={deal.rental_listing_id}
        />
      </div>

      <h1 className="font-h1 text-[28px] text-on-surface leading-tight">

        {listingTitle ? <span className="block mb-2">{listingTitle}</span> : null}

        {inBookingPhase ? (

          <>

            {t('rental.bookingHeading')} <br />

            <span className="text-warning text-glow">

              {bookingLeft > 0 ? formatCountdownMs(bookingLeft) : '0:00:00'}

            </span>

          </>

        ) : periodPaid ? (

          <>

            {t('rental.inRentalHeading')} <br />

            <span className="text-secondary text-glow">{formatHms(activeElapsed)}</span>

          </>

        ) : (

          <>

            {t('rental.dealHeading')} <br />

            <span className="text-secondary text-glow">{statusLabel(status, false, t)}</span>

          </>

        )}

      </h1>



      {inBookingPhase && (

        <div className="glass-panel rounded-card p-md border border-warning/30 bg-warning/10">

          <div className="flex items-start gap-3">

            <div className="text-warning mt-0.5">

              <Icon name="timer" size={20} />

            </div>

            <div className="flex-1 min-w-0">

              {isPickup && cancelLeft > 0 && (

                <>

                  <div className="text-[11px] uppercase tracking-widest font-bold text-warning">

                    {t('rental.freeCancel10Title')}

                  </div>

                  <div className="text-sm text-on-surface mt-1 font-semibold">

                    {t('deal.inspectionLeft')}{' '}<span className="text-warning">{formatCountdownMs(cancelLeft)}</span>

                  </div>

                </>

              )}

              <div className="text-[11px] uppercase tracking-widest font-bold text-warning mt-3">

                {isPickup ? t('rental.arrivalTimer') : t('rental.bookingTimer')}

              </div>

              <div className="text-sm text-on-surface mt-1 font-semibold">

                {t('deal.inspectionLeft')}{' '}

                <span className="text-warning">

                  {formatCountdownMs(

                    isPickup && arriveLeft > 0 ? arriveLeft : bookingLeft > 0 ? bookingLeft : 0,

                  )}

                </span>

              </div>

              <div className="text-xs text-on-surface-variant mt-1.5 leading-relaxed">

                {t('rental.bookingBeforePaidHint')}

              </div>

            </div>

          </div>

        </div>

      )}



      {periodPaid && (

        <div className="glass-panel rounded-card p-md border border-secondary/30 bg-secondary/10">

          <div className="text-[11px] uppercase tracking-widest font-bold text-secondary mb-1">{t('deal.rentalRunning')}</div>

          <div className="text-sm text-on-surface font-semibold">

            {t('rental.currentPeriodElapsed', { label: periodLabel })} <span className="text-secondary">{formatHms(activeElapsed)}</span>

          </div>

          <div className="text-xs text-on-surface-variant mt-1.5">

            {t('rental.nextChargeLine', {
              rem: formatHms(nextChargeLeft),
              rate: periodRate.toLocaleString('ru-RU'),
              label: periodLabel,
            })}

          </div>

        </div>

      )}



      <div className="glass-panel rounded-card p-md flex gap-4 items-center glow-cyan">

        <div className="w-20 h-20 rounded-lg overflow-hidden shrink-0 border border-outline-variant/30 relative bg-surface-container-highest">

          {preview ? <img alt="" className="w-full h-full object-cover" src={preview} /> : null}

          <div className="absolute inset-0 bg-gradient-to-t from-black/50 to-transparent" />

        </div>

        <div className="flex flex-col flex-grow min-w-0">

          <h2 className="font-h2 text-body-lg text-on-surface line-clamp-1">{listingTitle || t('rental.dealTitle')}</h2>

          <p className="text-[12px] text-on-surface-variant mt-1 line-clamp-2">

            {listingPublicBlurb(listing?.description) || t('rental.noDescription')}

          </p>

        </div>

      </div>



      <div className="grid grid-cols-2 gap-gutter">

        <div className="glass-panel rounded-card p-md flex flex-col gap-2 glow-cyan col-span-2">

          <div className="flex items-center gap-2 text-secondary">

            <Icon name="payments" size={18} />

            <span className="font-label-sm text-[11px] uppercase tracking-widest text-on-surface-variant">

              {t('rental.frozenOnDeal')}

            </span>

          </div>

          <div className="font-h2 text-body-lg text-on-surface font-semibold">

            {rentPaymentRub > 0 ? `${rentPaymentRub.toLocaleString('ru-RU')} ₽` : '—'}

          </div>

          {(depositRub > 0 || firstPeriodRub > 0 || deliveryRub > 0) && (

            <p className="text-[11px] text-on-surface-variant leading-relaxed">

              {t('rental.frozenBreakdown', {
                deposit: depositRub.toLocaleString('ru-RU'),
                firstPeriod: firstPeriodRub.toLocaleString('ru-RU'),
              })}
              {deliveryRub > 0
                ? t('rental.frozenDeliveryPart', { amount: deliveryRub.toLocaleString('ru-RU') })
                : ''}

            </p>

          )}
          {guestFeeRub > 0 && (
            <p className="text-[11px] text-on-surface-variant leading-relaxed">
              {t('rental.frozenGuestFeePart', { amount: guestFeeRub.toLocaleString('ru-RU') })}
            </p>
          )}

        </div>

        <div className="glass-panel rounded-card p-md flex flex-col gap-2 glow-cyan">

          <div className="flex items-center gap-2 text-secondary">

            <Icon name="sell" size={18} />

            <span className="font-label-sm text-[11px] uppercase tracking-widest text-on-surface-variant">{t('deal.tariff')}</span>

          </div>

          <div className="font-h2 text-body-lg text-on-surface font-semibold">

            {periodRate.toLocaleString('ru-RU')} ₽{' '}

            <span className="text-[11px] text-on-surface-variant">/ {periodLabel}</span>

          </div>

        </div>

        <div className="glass-panel rounded-card p-md flex flex-col gap-2 glow-cyan">

          <div className="flex items-center gap-2 text-primary">

            <Icon name="local_shipping" size={18} />

            <span className="font-label-sm text-[11px] uppercase tracking-widest text-on-surface-variant">{t('deal.receiving')}</span>

          </div>

          <div className="font-body-md text-body-md text-on-surface font-semibold">

            {(deal.delivery_choice || 'pickup') === 'pickup' ? t('deal.pickup') : t('deal.delivery')}

          </div>

        </div>

      </div>



      {(deal.delivery_choice || 'pickup') === 'pickup' && pickupAddress && (

        <div className="glass-panel rounded-card p-md glow-cyan">

          <div className="flex items-center gap-2 text-primary mb-2">

            <Icon name="location_on" size={18} />

            <span className="font-label-sm text-[11px] uppercase tracking-widest text-on-surface-variant">

              {t('rental.handoverAddress')}

            </span>

          </div>

          <div className="text-on-surface font-semibold text-sm leading-snug">{pickupAddress}</div>

        </div>

      )}



      <div className="space-y-3">
        <RentalCounterpartySection
          deal={deal}
          meId={meId}
          listingId={deal.rental_listing_id}
          variant="page"
        />
        <div className="glass-panel rounded-card p-md glow-cyan">
          <RentalHandoverPanel deal={deal} meId={meId} onRefresh={refreshDeal} variant="page" />
        </div>
      </div>

    </div>

  )

}


