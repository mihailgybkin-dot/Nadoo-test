import { useCallback, useEffect, useMemo, useState } from 'react'

import { useNavigate, useParams } from 'react-router-dom'

import { api } from '../auth'

import { usePoll } from '../hooks/usePoll'

import { Spinner } from '../ui/Spinner'

import { Icon } from '../ui/Icon'

import {

  bookingCountdownRemainingMs,

  formatCountdownMs,

  rentalActiveElapsedMs,

  formatHms,

  rentalRemainingToNextChargeMs,

} from '../lib/rentalElapsed'

import { mediaSrcForDisplay, listingPreviewUrl, type ListingPreviewFields } from '../lib/rentalPreviewUrl'

import { RentalCounterpartySection } from '../components/RentalCounterpartySection'
import { RentalHandoverPanel, type RentalHandoverDeal } from '../components/RentalHandoverPanel'
import { DepositClaimPanel } from '../components/DepositClaimPanel'



type Deal = RentalHandoverDeal



type RentalListing = ListingPreviewFields & {

  id: string

  title: string

  description?: string

  price_per_period: number

  address?: string

}



function statusLabel(status: string, inBookingPhase: boolean): string {

  if (inBookingPhase) return 'БРОНЬ'

  switch (status) {

    case 'draft': return 'ОЖИДАЕТ'

    case 'pending_confirmation': return 'ПОДТВЕРЖДЕНИЕ'

    case 'active': return 'АКТИВНО'

    case 'return_requested': return 'ВОЗВРАТ'

    case 'completed': return 'ЗАВЕРШЕНО'

    case 'cancelled': return 'ОТМЕНЕНО'

    default: return status.toUpperCase()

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

  const { dealId } = useParams<{ dealId: string }>()

  const navigate = useNavigate()

  const [deal, setDeal] = useState<Deal | null>(null)

  const [listing, setListing] = useState<RentalListing | null>(null)

  const [err, setErr] = useState('')

  const [, setTick] = useState(0)

  const [meId, setMeId] = useState<string | null>(null)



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

          const l = await api.get<RentalListing>(`/v1/rental-listings/${d.rental_listing_id}`)

          if (!cancelled) setListing(l)

        }

      } catch (e) {

        if (!cancelled) setErr(e instanceof Error ? e.message : 'Не удалось загрузить сделку')

      }

    })()

    return () => { cancelled = true }

  }, [dealId])



  const preview = useMemo(() => (listing ? mediaSrcForDisplay(listingPreviewUrl(listing)) : null), [listing])



  const refreshDeal = useCallback(async () => {

    if (!dealId) return

    try {

      const d = await api.get<Deal>(`/v1/deals/${dealId}`)

      setDeal(d)

    } catch {

      /* ignore */

    }

  }, [dealId])



  usePoll(() => {

    void refreshDeal()

  }, 4000, !!dealId && !!deal)



  const periodPaid = deal?.first_period_paid_to_landlord === true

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



  const startedMs = deal?.started_at ? Date.parse(deal.started_at) : NaN

  const cancelLeft = Number.isFinite(startedMs) ? Math.max(0, startedMs + 10 * 60 * 1000 - Date.now()) : 0

  const arriveLeft = Number.isFinite(startedMs) ? Math.max(0, startedMs + 60 * 60 * 1000 - Date.now()) : 0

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

    deal?.rental_period_mode === 'hourly' ? 'час' : 'сутки'

  const periodRate =

    deal?.rental_period_mode === 'hourly'

      ? parseHourlyRateFromDesc(listing?.description) || listing?.price_per_period || 0

      : listing?.price_per_period ?? 0

  const frozenTotal = Number(deal?.total_amount ?? 0)

  const depositRub = Number(deal?.escrow_deposit_rub ?? 0)

  const firstPeriodRub = Number(deal?.escrow_first_period_rub ?? 0)

  const deliveryRub = Number(deal?.delivery_fee_rub ?? 0)



  useEffect(() => {

    if (!deal) return

    if (inBookingPhase || (periodPaid && deal.rental_next_charge_at)) {

      const id = window.setInterval(() => setTick((x) => x + 1), 1000)

      return () => window.clearInterval(id)

    }

    return undefined

  }, [deal, inBookingPhase, periodPaid, deal?.rental_next_charge_at])



  if (err) {

    return (

      <div className="px-container-padding pt-6 max-w-lg mx-auto">

        <div className="glass-panel rounded-card p-md">

          <p className="text-sm text-on-surface-variant mb-3">Ошибка: {err}</p>

          <button className="bg-gradient-cta text-white rounded-card px-4 py-2 font-bold" onClick={() => navigate(-1)}>

            Назад

          </button>

        </div>

      </div>

    )

  }



  if (!deal || !listing) {

    return (

      <div className="py-12 flex justify-center">

        <Spinner />

      </div>

    )

  }



  const status = deal.status ?? 'loading'



  return (

    <div className="px-container-padding pt-6 pb-10 max-w-lg mx-auto flex flex-col gap-6">

      <div className="flex justify-between items-start">

        <span className="glass-panel rounded-full px-3 py-1 flex items-center gap-1 z-10 glow-cyan font-label-sm text-[11px] text-secondary uppercase tracking-widest">

          {statusLabel(status, inBookingPhase)}

        </span>

      </div>



      <h1 className="font-h1 text-[28px] text-on-surface leading-tight">

        {inBookingPhase ? (

          <>

            Бронь: <br />

            <span className="text-warning text-glow">

              {bookingLeft > 0 ? formatCountdownMs(bookingLeft) : '0:00:00'}

            </span>

          </>

        ) : periodPaid && deal.rental_next_charge_at ? (

          <>

            В аренде: <br />

            <span className="text-secondary text-glow">{formatHms(activeElapsed)}</span>

          </>

        ) : (

          <>

            Сделка: <br />

            <span className="text-secondary text-glow">{statusLabel(status, false)}</span>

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

                    Отмена без удержаний (10 минут)

                  </div>

                  <div className="text-sm text-on-surface mt-1 font-semibold">

                    Осталось: <span className="text-warning">{formatCountdownMs(cancelLeft)}</span>

                  </div>

                </>

              )}

              <div className="text-[11px] uppercase tracking-widest font-bold text-warning mt-3">

                {isPickup ? 'Время на прибытие (60 минут)' : 'Время брони'}

              </div>

              <div className="text-sm text-on-surface mt-1 font-semibold">

                Осталось:{' '}

                <span className="text-warning">

                  {formatCountdownMs(

                    isPickup && arriveLeft > 0 ? arriveLeft : bookingLeft > 0 ? bookingLeft : 0,

                  )}

                </span>

              </div>

              <div className="text-xs text-on-surface-variant mt-1.5 leading-relaxed">

                Платная аренда начнётся только после передачи вещи и подтверждения получения. До этого автосписания

                по таймеру нет.

              </div>

            </div>

          </div>

        </div>

      )}



      {periodPaid && deal.rental_next_charge_at && (

        <div className="glass-panel rounded-card p-md border border-secondary/30 bg-secondary/10">

          <div className="text-[11px] uppercase tracking-widest font-bold text-secondary mb-1">Аренда идёт</div>

          <div className="text-sm text-on-surface font-semibold">

            Текущий период ({periodLabel}): <span className="text-secondary">{formatHms(activeElapsed)}</span>

          </div>

          <div className="text-xs text-on-surface-variant mt-1.5">

            До следующего списания: {formatHms(nextChargeLeft)} · {periodRate.toLocaleString('ru-RU')} ₽ / {periodLabel}

          </div>

        </div>

      )}



      <div className="glass-panel rounded-card p-md flex gap-4 items-center glow-cyan">

        <div className="w-20 h-20 rounded-lg overflow-hidden shrink-0 border border-outline-variant/30 relative bg-surface-container-highest">

          {preview ? <img alt="" className="w-full h-full object-cover" src={preview} /> : null}

          <div className="absolute inset-0 bg-gradient-to-t from-black/50 to-transparent" />

        </div>

        <div className="flex flex-col flex-grow min-w-0">

          <h2 className="font-h2 text-body-lg text-on-surface line-clamp-1">{listing.title}</h2>

          <p className="text-[12px] text-on-surface-variant mt-1 line-clamp-2">

            {(listing.description ?? '').split('\n').find((l) => l.trim() && !l.includes(':'))?.trim() ||

              listing.description?.split('\n')[0] ||

              'Описание отсутствует'}

          </p>

        </div>

      </div>



      <div className="grid grid-cols-2 gap-gutter">

        <div className="glass-panel rounded-card p-md flex flex-col gap-2 glow-cyan col-span-2">

          <div className="flex items-center gap-2 text-secondary">

            <Icon name="payments" size={18} />

            <span className="font-label-sm text-[11px] uppercase tracking-widest text-on-surface-variant">

              Заморожено по сделке

            </span>

          </div>

          <div className="font-h2 text-body-lg text-on-surface font-semibold">

            {frozenTotal > 0 ? `${frozenTotal.toLocaleString('ru-RU')} ₽` : '—'}

          </div>

          {(depositRub > 0 || firstPeriodRub > 0 || deliveryRub > 0) && (

            <p className="text-[11px] text-on-surface-variant leading-relaxed">

              Залог {depositRub.toLocaleString('ru-RU')} ₽ · первый период {firstPeriodRub.toLocaleString('ru-RU')} ₽

              {deliveryRub > 0 ? ` · доставка ${deliveryRub.toLocaleString('ru-RU')} ₽` : ''}

            </p>

          )}

        </div>

        <div className="glass-panel rounded-card p-md flex flex-col gap-2 glow-cyan">

          <div className="flex items-center gap-2 text-secondary">

            <Icon name="sell" size={18} />

            <span className="font-label-sm text-[11px] uppercase tracking-widest text-on-surface-variant">Тариф</span>

          </div>

          <div className="font-h2 text-body-lg text-on-surface font-semibold">

            {periodRate.toLocaleString('ru-RU')} ₽{' '}

            <span className="text-[11px] text-on-surface-variant">/ {periodLabel}</span>

          </div>

        </div>

        <div className="glass-panel rounded-card p-md flex flex-col gap-2 glow-cyan">

          <div className="flex items-center gap-2 text-primary">

            <Icon name="local_shipping" size={18} />

            <span className="font-label-sm text-[11px] uppercase tracking-widest text-on-surface-variant">Получение</span>

          </div>

          <div className="font-body-md text-body-md text-on-surface font-semibold">

            {(deal.delivery_choice || 'pickup') === 'pickup' ? 'Самовывоз' : 'Доставка'}

          </div>

        </div>

      </div>



      {(deal.delivery_choice || 'pickup') === 'pickup' && pickupAddress && (

        <div className="glass-panel rounded-card p-md glow-cyan">

          <div className="flex items-center gap-2 text-primary mb-2">

            <Icon name="location_on" size={18} />

            <span className="font-label-sm text-[11px] uppercase tracking-widest text-on-surface-variant">

              Адрес передачи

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
        <DepositClaimPanel
          dealId={deal.id}
          isLandlord={Boolean(meId && meId === deal.landlord_id)}
          isTenant={Boolean(meId && meId === deal.tenant_id)}
          depositRub={depositRub}
        />
      </div>

    </div>

  )

}


