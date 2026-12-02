import { useCallback, useEffect, useMemo, useRef, useState } from 'react'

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
import { isPaygineSbpTestDeal } from '../lib/paygineSbpTest'
import {
  clearPaygineDebitOpened,
  openPaygineDebitOnce,
  wasPaygineDebitOpened,
} from '../lib/paygineDebitOnce'
import { stripLeadingCityRepeats } from '../lib/addressFormat'
import { TaskSupportLinks } from '../lib/taskSupport'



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
  const [bookingBusy, setBookingBusy] = useState<'arrival' | 'extend' | null>(null)
  const autoPayStarted = useRef(false)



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
    if (searchParams.get('escrow') === 'fail' || searchParams.get('deposit') === 'fail') {
      setPayFailed(true)
    }
  }, [searchParams])

  const sameUuid = (a?: string | null, b?: string | null) => {
    const x = (a ?? '').replace(/-/g, '').trim().toLowerCase()
    const y = (b ?? '').replace(/-/g, '').trim().toLowerCase()
    return x.length >= 32 && y.length >= 32 && x === y
  }

  // Тихо дожимаем оплату. Не открываем CVV-форму по кругу после возврата с B2P.
  // Тестовый СБП: бэкенд сам Register→SDPayInSBP→SBPTestCase; UI банков не открываем.
  useEffect(() => {
    if (!dealId || !deal || !meId) return
    const st = (deal.status ?? '').trim().toLowerCase()
    if (st !== 'pending_escrow' && st !== 'pending_payment') return
    if (!sameUuid(meId, deal.tenant_id)) return
    if (autoPayStarted.current) return
    const escrowQ = searchParams.get('escrow')
    if (escrowQ === 'done' || searchParams.get('deposit') === 'done') return
    if (isPaygineSbpTestDeal(deal)) {
      autoPayStarted.current = true
      void api.post<{ charged?: boolean }>(`/v1/deals/${dealId}/escrow/pay`, {})
        .then(async (res) => {
          if (res.charged) clearPaygineDebitOpened(dealId)
          try {
            const d = await api.get<Deal>(`/v1/deals/${dealId}`)
            setDeal(d)
          } catch { /* poll */ }
        })
        .catch((e) => setPayCheckMsg(e instanceof Error ? e.message : t('deal.paymentInitFail')))
      return
    }
    // После fail — сбросить one-shot и дать CVV снова; иначе только poll уже открытой формы.
    if (escrowQ === 'fail') {
      clearPaygineDebitOpened(dealId)
      setPayFailed(true)
      setPayCheckMsg('Оплата на стороне банка не завершена. Откроем форму ещё раз или отмените бронь.')
    }
    if (escrowQ === 'fail' || wasPaygineDebitOpened(dealId)) {
      autoPayStarted.current = true
      void (async () => {
        for (let i = 0; i < 12; i++) {
          try {
            const res = await api.post<{
              charged?: boolean
              confirmation_url?: string
              paygine_auto_post?: PaygineAutoPost
            }>(`/v1/deals/${dealId}/escrow/pay`, {})
            if (res.charged) {
              clearPaygineDebitOpened(dealId)
              const d = await api.get<Deal>(`/v1/deals/${dealId}`)
              setDeal(d)
              return
            }
            if (escrowQ === 'fail' && i === 0) {
              if (submitPaygineAutoPost(res.paygine_auto_post)) return
              if (res.confirmation_url && openPaygineDebitOnce(dealId, res.confirmation_url)) return
            }
            await api.post(`/v1/deals/${dealId}/deposit`, {}).catch(() => undefined)
            const d = await api.get<Deal>(`/v1/deals/${dealId}`)
            setDeal(d)
            const ns = (d.status ?? '').trim().toLowerCase()
            if (ns !== 'pending_escrow' && ns !== 'pending_payment') {
              clearPaygineDebitOpened(dealId)
              return
            }
          } catch { /* ignore */ }
          await new Promise((r) => setTimeout(r, 2500))
        }
      })()
      return
    }
    autoPayStarted.current = true
    void api.post<{
      confirmation_url?: string
      charged?: boolean
      awaiting_browser?: boolean
      paygine_auto_post?: PaygineAutoPost
    }>(`/v1/deals/${dealId}/escrow/pay`, {})
      .then(async (res) => {
        if (res.charged) {
          clearPaygineDebitOpened(dealId)
          try {
            const d = await api.get<Deal>(`/v1/deals/${dealId}`)
            setDeal(d)
          } catch { /* poll подхватит */ }
          return
        }
        if (submitPaygineAutoPost(res.paygine_auto_post)) return
        if (res.confirmation_url && openPaygineDebitOnce(dealId, res.confirmation_url)) return
        try {
          const d = await api.get<Deal>(`/v1/deals/${dealId}`)
          setDeal(d)
        } catch { /* ignore */ }
      })
      .catch((e) => setPayCheckMsg(e instanceof Error ? e.message : t('deal.paymentInitFail')))
  }, [dealId, deal, meId, searchParams, t])

  useEffect(() => {
    if (!dealId) return
    const depositFail = searchParams.get('deposit') === 'fail'
    if (!depositFail) return
    void api.post(`/v1/deals/${dealId}/deposit/confirm`, { method: 'platform', abort_pending: true })
      .catch(() => { /* best-effort clear pending order */ })
  }, [dealId, searchParams])

  useEffect(() => {
    if (!dealId) return
    const escrowDone = searchParams.get('escrow') === 'done'
    const depositDone = searchParams.get('deposit') === 'done'
    if (!escrowDone && !depositDone) return
    let cancelled = false
    void (async () => {
      for (let i = 0; i < 12; i++) {
        try {
          if (depositDone) {
            // После ACS PayIn на осмотре: зафиксировать залог + материализацию холда в Кубышке.
            await api.post(`/v1/deals/${dealId}/deposit/confirm`, { method: 'platform' })
          } else {
            await api.post(`/v1/deals/${dealId}/deposit`, {})
          }
        } catch { /* webhook may have already confirmed */ }
        if (cancelled) return
        try {
          const d = await api.get<Deal>(`/v1/deals/${dealId}`)
          setDeal(d)
          if (depositDone) {
            const dep = (d.deposit_hold_status ?? '').trim().toLowerCase()
            if (dep === 'held' || dep === 'captured' || dep === 'cash_acked' || d.deposit_confirmed_at) {
              // Одной цепочкой: после залога сразу акт получения, если ещё не подписан.
              if (
                meId &&
                d.tenant_id &&
                meId.replace(/-/g, '').toLowerCase() === String(d.tenant_id).replace(/-/g, '').toLowerCase() &&
                !d.tenant_receipt_confirmed_at?.trim()
              ) {
                try {
                  await api.post(`/v1/deals/${dealId}/confirm-handover`, {})
                  const d2 = await api.get<Deal>(`/v1/deals/${dealId}`)
                  if (!cancelled) setDeal(d2)
                } catch { /* акт может быть ещё недоступен */ }
              }
              return
            }
          } else {
            const st = (d.status ?? '').trim().toLowerCase()
            if (st !== 'pending_escrow' && st !== 'pending_payment' && st !== 'draft') {
              return
            }
          }
        } catch { /* ignore */ }
        await new Promise((r) => setTimeout(r, 1500))
      }
    })()
    return () => { cancelled = true }
  }, [dealId, searchParams, meId])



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

  // После завершения / отмены не держим «активную аренду» — уводим в список.
  useEffect(() => {
    const st = (deal?.status ?? '').trim().toLowerCase()
    if (!dealId || !st) return
    if (st === 'completed' || st === 'cancelled' || st === 'disputed') {
      navigate('/app/rentals', { replace: true })
    }
  }, [deal?.status, dealId, navigate])



  const periodPaid =
    deal?.first_period_paid_to_landlord === true ||
    (!!(deal?.landlord_handover_confirmed_at?.trim()) && !!(deal?.tenant_receipt_confirmed_at?.trim()))

  const landlordHandoverConfirmed = !!(deal?.landlord_handover_confirmed_at?.trim())

  const tenantAtHandover = !!(deal?.tenant_reported_handover_arrival_at?.trim())

  const bookingUntil = (() => {
    const direct = deal?.booking_free_until_at?.trim()
    if (direct) return direct
    const started = deal?.started_at?.trim()
    if (started) {
      const t = Date.parse(started)
      if (Number.isFinite(t)) return new Date(t + 60 * 60 * 1000).toISOString()
    }
    const st = (deal?.status ?? '').trim().toLowerCase()
    if (['active', 'draft', 'pending_confirmation', 'pending_escrow', 'pending_payment'].includes(st)
      && !periodPaid && !landlordHandoverConfirmed && !tenantAtHandover) {
      return new Date(Date.now() + 60 * 60 * 1000).toISOString()
    }
    return ''
  })()

  const inBookingPhase =

    !!deal &&

    !periodPaid &&

    !landlordHandoverConfirmed &&

    !tenantAtHandover &&

    !!bookingUntil &&

    ['active', 'draft', 'pending_confirmation', 'pending_escrow', 'pending_payment']
      .includes((deal.status ?? '').trim().toLowerCase())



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
    const d = (listing?.description ?? '').replace(/\r\n/g, '\n').replace(/\r/g, '\n')
    const city = d.match(/(^|\n)Город:\s*([^\n]+)/i)?.[2]?.trim() || ''
    const direct = listing?.address
    const fromDesc = d.match(/(^|\n)Адрес:\s*([^\n]+)/i)?.[2]?.trim() || ''
    const raw = (typeof direct === 'string' && direct.trim()) ? direct.trim() : fromDesc
    const cleaned = stripLeadingCityRepeats(raw, city)
    if (!cleaned) return ''
    if (city && !cleaned.toLowerCase().startsWith(city.toLowerCase())) return `${city}, ${cleaned}`
    return cleaned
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
  // Не прячем бронь за «оплата обрабатывается», если окно брони уже есть.
  const awaitingPay =
    ['pending_escrow', 'pending_payment'].includes(status.trim().toLowerCase()) && !inBookingPhase
  const isTenant = sameUuid(meId, deal.tenant_id)
  const isLandlord = sameUuid(meId, deal.landlord_id)
  // Пока /me не подтянулся — не прячем действия участника (сделку уже открыли).
  const showTenantActions = isTenant || (!meId && !isLandlord)
  const showLandlordActions = isLandlord || (!meId && !isTenant)
  const listingTitle = (listing?.title ?? '').trim() || (deal.listing_title ?? '').trim()
  const extensionRequested = !!deal.booking_extension_requested_at?.trim()



  return (

    <div className="px-container-padding pt-6 pb-10 max-w-lg mx-auto flex flex-col gap-6">

      <div className="flex justify-between items-start">

        <span className="glass-panel rounded-full px-3 py-1 flex items-center gap-1 z-10 glow-cyan font-label-sm text-[11px] text-secondary uppercase tracking-widest">

          {statusLabel(status, inBookingPhase, t)}

        </span>

      </div>

      {awaitingPay && isTenant && (
        <div className="glass-panel rounded-card p-md border border-warning/30">
          <p className="text-sm font-bold text-on-surface mb-1">
            {payFailed ? t('deal.payFailedRetry') : t('deal.payBooking')}
          </p>
          <p className="text-xs text-on-surface-variant leading-relaxed">
            Оплата обрабатывается автоматически. Не закрывайте страницу.
          </p>
          {payCheckMsg && (
            <p className="mt-2 text-xs text-red-300 leading-relaxed">{payCheckMsg}</p>
          )}
          <button
            type="button"
            disabled={abandonBusy}
            className="mt-3 rounded-card px-4 py-2 font-bold text-sm border border-red-400/40 text-red-300"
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

              <div className="mt-3 flex flex-col gap-2">
                {showTenantActions && isPickup && !tenantAtHandover && (
                  <button
                    type="button"
                    disabled={bookingBusy != null}
                    className="bg-gradient-cta text-white rounded-card px-4 py-2.5 font-bold text-sm disabled:opacity-50"
                    onClick={() => {
                      if (!dealId) return
                      setBookingBusy('arrival')
                      void api.post(`/v1/deals/${dealId}/report-handover-arrival`, {})
                        .then(() => refreshDeal())
                        .catch((e) => setErr(e instanceof Error ? e.message : t('handover.markArrivalFail')))
                        .finally(() => setBookingBusy(null))
                    }}
                  >
                    {bookingBusy === 'arrival' ? '...' : t('handover.atLocationStart')}
                  </button>
                )}
                {showTenantActions && !isPickup && !landlordHandoverConfirmed && (
                  <p className="text-xs text-on-surface-variant leading-relaxed">
                    {t('handover.waitLandlordSend')}
                  </p>
                )}
                {showLandlordActions && !isPickup && !landlordHandoverConfirmed && (
                  <button
                    type="button"
                    disabled={bookingBusy != null}
                    className="bg-gradient-cta text-white rounded-card px-4 py-2.5 font-bold text-sm disabled:opacity-50"
                    onClick={() => {
                      if (!dealId) return
                      setBookingBusy('arrival')
                      void api.post(`/v1/deals/${dealId}/handover/landlord-confirm`, { photo_urls: [] })
                        .then(() => refreshDeal())
                        .catch((e) => setErr(e instanceof Error ? e.message : t('handover.confirmHandoverFail')))
                        .finally(() => setBookingBusy(null))
                    }}
                  >
                    {bookingBusy === 'arrival' ? '...' : t('handover.confirmSendAct')}
                  </button>
                )}
                {bookingLeft > 0 && (
                  (isPickup ? showTenantActions : showLandlordActions) ? (
                    <button
                      type="button"
                      disabled={bookingBusy != null || extensionRequested}
                      className="rounded-card px-4 py-2.5 font-bold text-sm border border-warning/40 text-warning disabled:opacity-50"
                      onClick={() => {
                        if (!dealId) return
                        setBookingBusy('extend')
                        void api.post(`/v1/deals/${dealId}/request-booking-extension`, {})
                          .then(() => refreshDeal())
                          .catch((e) => setErr(e instanceof Error ? e.message : t('handover.extendFail')))
                          .finally(() => setBookingBusy(null))
                      }}
                    >
                      {extensionRequested
                        ? t('handover.extendRequested')
                        : isPickup
                          ? t('handover.askExtendArrival')
                          : t('handover.askExtendDelivery')}
                    </button>
                  ) : null
                )}
                {extensionRequested && (isPickup ? showLandlordActions : showTenantActions) && (
                  <div className="flex flex-wrap gap-2">
                    {[30, 60, 90].map((mins) => (
                      <button
                        key={mins}
                        type="button"
                        disabled={bookingBusy != null}
                        className="rounded-card px-3 py-2 font-bold text-sm border border-warning/40 text-warning disabled:opacity-50"
                        onClick={() => {
                          if (!dealId) return
                          setBookingBusy('extend')
                          void api.post(`/v1/deals/${dealId}/extend-booking-free`, { minutes: mins })
                            .then(() => refreshDeal())
                            .catch((e) => setErr(e instanceof Error ? e.message : t('handover.extendBookingFail')))
                            .finally(() => setBookingBusy(null))
                        }}
                      >
                        +{mins} мин
                      </button>
                    ))}
                  </div>
                )}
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


