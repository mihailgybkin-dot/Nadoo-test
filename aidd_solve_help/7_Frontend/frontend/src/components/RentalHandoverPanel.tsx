import { useEffect, useRef, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Box, Text, Alert } from '@mantine/core'
import { DealActionButton } from './DealActionButton'
import { api } from '../auth'
import { reportClientError } from '../lib/clientErrorReporter'
import { mediaSrcForDisplay, MAX_LISTING_MEDIA } from '../lib/rentalPreviewUrl'
import { depositHandoverQuote } from '../lib/paygineEconomics'
import type { PaygineAutoPost } from '../lib/paygineAutoPost'
import { PhotoLightbox } from './PhotoLightbox'
import { DepositClaimPanel, type DepositReturnMode } from './DepositClaimPanel'
import { TaskSupportLinks } from '../lib/taskSupport'
import { useAppTheme } from '../hooks/useAppTheme'
import { usePoll } from '../hooks/usePoll'
import {
  bookingCountdownRemainingMs,
  formatCountdownMs,
  formatHms,
  rentalActiveElapsedMs,
  rentalBookingStartMs,
  rentalFreeCancelRemainingMs,
  rentalFreeCancelStartMs,
  COUNTDOWN_TABULAR_CLASS,
  RENTAL_BOOKING_MS,
} from '../lib/rentalElapsed'

/** Поля сделки аренды для этапов «Подтвердить передачу» / «Получение» / таймера. */
export type RentalHandoverDeal = {
  id: string
  deal_type: string
  status: string
  rental_listing_id?: string
  tenant_id?: string
  landlord_id?: string
  /** Паспортные ФИО после активации аренды (без серии/номера). */
  landlord_legal_fio?: string
  tenant_legal_fio?: string
  completed_at?: string
  tenant_reported_handover_arrival_at?: string
  tenant_receipt_confirmed_at?: string
  landlord_handover_confirmed_at?: string
  first_period_paid_to_landlord?: boolean
  rental_next_charge_at?: string
  rental_period_mode?: string
  started_at?: string
  booking_free_until_at?: string
  booking_extension_requested_at?: string
  booking_extension_total_minutes?: number
  delivery_choice?: string
  delivery_fee_paid_to_landlord?: boolean
  delivery_fee_rub?: string
  handover_inspection_ends_at?: string
  pickup_photo_urls?: string[]
  tenant_handover_photo_urls?: string[]
  inspection_photo_urls?: string[]
  return_photo_urls?: string[]
  landlord_return_photo_urls?: string[]
  return_requested_at?: string
  escrow_deposit_rub?: string
  escrow_first_period_rub?: string
  total_amount?: string | number
  listing_title?: string
  listing_primary_image_url?: string
  listing_price_per_period?: string
  listing_status?: string
  listing_archived_reason?: string
  deposit_method?: string
  deposit_hold_status?: string
  deposit_confirmed_at?: string
  deposit_cash_tenant_acked_at?: string
  deposit_cash_landlord_acked_at?: string
  deposit_step_complete?: boolean | string
  rental_duration_days?: string | number
  guest_fee_rub?: string
  hold_fee_rub?: string
  payment_rail?: string
  paygine_sbp_test?: boolean
  hidden_from_landlord_list?: boolean
  hidden_from_tenant_list?: boolean
  escrow?: { paygine_sbp_test?: boolean; sbp_page_url?: string }
}

function truthyFlag(v: boolean | string | undefined | null): boolean {
  if (v === true || v === 'true' || v === '1') return true
  return false
}

function isHandoverPayoutComplete(d: RentalHandoverDeal): boolean {
  if (!truthyFlag(d.first_period_paid_to_landlord)) return false
  const del = Number(d.delivery_fee_rub ?? 0)
  if (del > 0) return truthyFlag(d.delivery_fee_paid_to_landlord)
  return true
}

function normUuid(s: string | null | undefined): string {
  return (s ?? '').trim().toLowerCase().replace(/-/g, '')
}

function sameUser(a: string | null | undefined, b: string | null | undefined): boolean {
  const x = normUuid(a)
  const y = normUuid(b)
  return x.length >= 32 && y.length >= 32 && x === y
}

function rentalDealInBookingPhase(deal: RentalHandoverDeal): boolean {
  const st = (deal.status ?? '').trim().toLowerCase()
  // pending_escrow после холда тоже окно брони (кнопки «Я на месте» / продление).
  return st === 'active' || st === 'draft' || st === 'pending_confirmation'
    || st === 'pending_escrow' || st === 'pending_payment'
}

function canLandlordCancelDelivery(deal: RentalHandoverDeal, meId: string | null): boolean {
  if (!meId || deal.deal_type !== 'rental' || !rentalDealInBookingPhase(deal)) return false
  if (truthyFlag(deal.first_period_paid_to_landlord) && !!(deal.landlord_handover_confirmed_at?.trim())) return false
  const dc = (deal.delivery_choice || 'pickup').trim()
  if (dc !== 'delivery_city' && dc !== 'delivery_out_of_city') return false
  if (!sameUser(meId, deal.landlord_id)) return false
  return rentalFreeCancelRemainingMs(deal) > 0
}

function canLandlordCancelPickup(deal: RentalHandoverDeal, meId: string | null): boolean {
  if (!meId || deal.deal_type !== 'rental' || !rentalDealInBookingPhase(deal)) return false
  if (truthyFlag(deal.first_period_paid_to_landlord) && !!(deal.landlord_handover_confirmed_at?.trim())) return false
  const dc = (deal.delivery_choice || 'pickup').trim()
  if (dc !== 'pickup') return false
  if (!sameUser(meId, deal.landlord_id)) return false
  return rentalFreeCancelRemainingMs(deal) > 0
}

function landlordCancelPickupFeeHint(tr: (k: string) => string): string {
  return tr('handover.tenantCancel10')
}

function canTenantCancelPickup(deal: RentalHandoverDeal, meId: string | null): boolean {
  if (!meId || deal.deal_type !== 'rental' || !rentalDealInBookingPhase(deal)) return false
  if (truthyFlag(deal.first_period_paid_to_landlord) && !!(deal.landlord_handover_confirmed_at?.trim())) return false
  const dc = (deal.delivery_choice || 'pickup').trim()
  if (dc !== 'pickup' && dc !== 'delivery_city' && dc !== 'delivery_out_of_city') return false
  if (!sameUser(meId, deal.tenant_id)) return false
  const started = rentalBookingStartMs(deal)
  if (!Number.isFinite(started)) return false
  return Date.now() - started <= RENTAL_BOOKING_MS
}

function tenantCancelPickupFeeHint(deal: RentalHandoverDeal, tr: (k: string) => string): string {
  const started = rentalFreeCancelStartMs(deal)
  if (!Number.isFinite(started)) return ''
  const elapsedMin = (Date.now() - started) / 60000
  if (elapsedMin <= 10) return tr('deal.landlordCancelHint10')
  if (elapsedMin <= 60) {
    return tr('deal.landlordCancelHint50')
  }
  return ''
}

async function uploadPhotoFiles(files: File[]): Promise<string[]> {
  const urls: string[] = []
  for (const f of files) {
    const fd = new FormData()
    fd.append('file', f)
    const up = await api.postForm<{ url?: string }>('/v1/upload', fd)
    if (up?.url) urls.push(up.url)
  }
  return urls
}

type Props = {
  deal: RentalHandoverDeal
  meId: string | null
  onRefresh: () => void | Promise<void>
  variant?: 'card' | 'page'
  listingAddress?: string
}

export function RentalHandoverPanel({ deal, meId, onRefresh, variant = 'card', listingAddress }: Props) {
  const { t } = useTranslation()
  const th = useAppTheme()
  const [err, setErr] = useState('')
  const [busy, setBusy] = useState<'transfer' | 'receive' | 'arrival' | 'cancel' | 'photo' | 'return' | 'deposit' | null>(null)
  const [returnFlowStarted, setReturnFlowStarted] = useState(false)
  const [depositReady, setDepositReady] = useState(false)
  const [depositMode, setDepositMode] = useState<DepositReturnMode | null>(null)
  const [, setHandoverDepositMethod] = useState<'platform' | 'cash' | null>(null)
  const [depositCashOffer, setDepositCashOffer] = useState(
    () => (deal.deposit_hold_status ?? '').trim().toLowerCase() === 'card_insufficient',
  )
  useEffect(() => {
    if ((deal.deposit_hold_status ?? '').trim().toLowerCase() === 'card_insufficient') {
      setDepositCashOffer(true)
    }
  }, [deal.deposit_hold_status])
  const [lightbox, setLightbox] = useState<{ urls: string[]; index: number; alt: string } | null>(null)
  const [pendingReturnUrls, setPendingReturnUrls] = useState<string[]>([])
  const [pendingLandlordUrls, setPendingLandlordUrls] = useState<string[]>([])
  const [pendingPickupUrls, setPendingPickupUrls] = useState<string[]>([])
  const [, setTick] = useState(0)
  /** Мгновенный UI после «подписать»: не ждём Paygine/refresh. */
  const [optLandlordAt, setOptLandlordAt] = useState<string | null>(null)
  const [optTenantAt, setOptTenantAt] = useState<string | null>(null)
  const inspectionPhotoRef = useRef<HTMLInputElement | null>(null)
  const returnPhotoRef = useRef<HTMLInputElement | null>(null)
  const landlordReturnPhotoRef = useRef<HTMLInputElement | null>(null)
  const landlordPickupPhotoRef = useRef<HTMLInputElement | null>(null)

  useEffect(() => {
    if (deal.landlord_handover_confirmed_at?.trim()) setOptLandlordAt(null)
  }, [deal.landlord_handover_confirmed_at])
  useEffect(() => {
    if (deal.tenant_receipt_confirmed_at?.trim()) setOptTenantAt(null)
  }, [deal.tenant_receipt_confirmed_at])

  const isRentalDeal = deal.deal_type === 'rental'
  const dealStatus = (deal.status ?? '').trim().toLowerCase()
  const isLiveRental =
    isRentalDeal &&
    (dealStatus === 'active' ||
      dealStatus === 'draft' ||
      dealStatus === 'pending_confirmation' ||
      dealStatus === 'pending_escrow' ||
      dealStatus === 'pending_payment' ||
      dealStatus === 'return_requested')
  const iAmLandlord = sameUser(meId, deal.landlord_id)
  const iAmTenant = sameUser(meId, deal.tenant_id)
  const landlordAt = (deal.landlord_handover_confirmed_at?.trim() || optLandlordAt || '')
  const tenantReceiptAt = (deal.tenant_receipt_confirmed_at?.trim() || optTenantAt || '')
  const landlordOk = !!landlordAt
  const tenantAtLocation = !!(deal.tenant_reported_handover_arrival_at?.trim())
  const tenantReceiptOk = !!tenantReceiptAt
  const handoverDone = isHandoverPayoutComplete(deal)
  /** Платная аренда и возврат — после обоих актов (получение + передача). */
  const rentalFullyStarted = landlordOk && tenantReceiptOk
  const isPickup = !deal.delivery_choice || deal.delivery_choice === 'pickup'
  const isReturnRequested = deal.status === 'return_requested'
  // Если booking_free_until_at потерялся после холда — считаем окно от started_at (+60 мин).
  const bookingUntil = (() => {
    const direct = deal.booking_free_until_at?.trim()
    if (direct) return direct
    const started = deal.started_at?.trim()
    if (started) {
      const t = Date.parse(started)
      if (Number.isFinite(t)) return new Date(t + 60 * 60 * 1000).toISOString()
    }
    if (rentalDealInBookingPhase(deal) && !rentalFullyStarted && !tenantAtLocation && !landlordOk) {
      return new Date(Date.now() + 60 * 60 * 1000).toISOString()
    }
    return ''
  })()
  const handoverStarted = isPickup ? tenantAtLocation : landlordOk
  const inInspectionPhase =
    !tenantReceiptOk &&
    !rentalFullyStarted &&
    !isReturnRequested &&
    (isPickup ? tenantAtLocation : landlordOk)
  const showBookingCountdown =
    !rentalFullyStarted &&
    !!bookingUntil &&
    !handoverStarted &&
    !isReturnRequested &&
    rentalDealInBookingPhase(deal)
  const showInspectionCountdown =
    inInspectionPhase && !!deal.handover_inspection_ends_at?.trim()

  useEffect(() => {
    if (!isLiveRental) return undefined
    if (rentalFullyStarted || showBookingCountdown || deal.handover_inspection_ends_at) {
      const id = window.setInterval(() => setTick((x) => x + 1), 1000)
      return () => window.clearInterval(id)
    }
    return undefined
  }, [isLiveRental, rentalFullyStarted, showBookingCountdown, Boolean(deal.handover_inspection_ends_at)])

  usePoll(() => {
    void onRefresh()
  }, 4000, isLiveRental)

  useEffect(() => {
    if (deal.status === 'return_requested' || !!deal.return_requested_at?.trim()) {
      setReturnFlowStarted(true)
    }
    if (deal.status === 'completed' || deal.status === 'cancelled') setReturnFlowStarted(false)
  }, [deal.status, deal.return_requested_at])

  useEffect(() => {
    // Не сбрасывать UI завершения, если арендатор уже нажал «Завершить» / статус return_requested.
    if (!rentalFullyStarted
        && deal.status !== 'return_requested'
        && !deal.return_requested_at?.trim()) {
      setReturnFlowStarted(false)
    }
  }, [rentalFullyStarted, deal.status, deal.return_requested_at])

  if (!isLiveRental) return null

  const elapsed = rentalActiveElapsedMs({
    ...deal,
    landlord_handover_confirmed_at: landlordAt || undefined,
    tenant_receipt_confirmed_at: tenantReceiptAt || undefined,
  })
  const bookingLeft = bookingCountdownRemainingMs(bookingUntil)
  const inspectionLeft = bookingCountdownRemainingMs(deal.handover_inspection_ends_at)
  const startedMs = rentalBookingStartMs(deal)
  const cancelLeft = rentalFreeCancelRemainingMs(deal)
  const arriveLeft = bookingLeft > 0
    ? bookingLeft
    : (Number.isFinite(startedMs) ? Math.max(0, startedMs + RENTAL_BOOKING_MS - Date.now()) : 0)
  const showCancelWindow = showBookingCountdown && cancelLeft > 0
  const showArriveWindow = showBookingCountdown && isPickup && arriveLeft > 0 && !tenantAtLocation && cancelLeft <= 0
  const showDeliverWindow = showBookingCountdown && !isPickup && arriveLeft > 0 && !landlordOk && cancelLeft <= 0
  const extensionRequested = !!deal.booking_extension_requested_at?.trim()
  const totalExt = Number(deal.booking_extension_total_minutes ?? 0) || 0
  const remainingExt = Math.max(0, 180 - totalExt)
  const canRequestExtension =
    showBookingCountdown && bookingLeft > 0 && (isPickup ? iAmTenant : iAmLandlord)
  const canGrantExtension =
    showBookingCountdown && extensionRequested && (isPickup ? iAmLandlord : iAmTenant)

  const inspectionUrls = (deal.inspection_photo_urls ?? []).filter(Boolean)
  const depositRub = Number(deal.escrow_deposit_rub ?? 0)
  const depositStepDone =
    truthyFlag(deal.deposit_step_complete) ||
    !!deal.deposit_confirmed_at?.trim() ||
    depositRub <= 0 ||
    ['held', 'captured', 'cash_acked', 'none'].includes((deal.deposit_hold_status ?? '').trim().toLowerCase())
  // Залог — на осмотре после «Я на месте» (холд брони уже прошёл при активации сделки).
  const showDepositStep =
    !depositStepDone &&
    depositRub > 0 &&
    !rentalFullyStarted &&
    !isReturnRequested &&
    (inInspectionPhase || tenantAtLocation || tenantReceiptOk || (!isPickup && landlordOk))
  const listingAllowsCash =
    (deal.deposit_method ?? '').trim().toLowerCase() === 'pending' ||
    (deal.deposit_method ?? '').trim().toLowerCase() === 'cash'
  const listingPlatformOnly =
    (deal.deposit_method ?? '').trim().toLowerCase() === 'platform'
  const showTenantInspectionActions = iAmTenant && showInspectionCountdown
  // Акт арендатора отдельно только если залог уже зафиксирован (например после ACS).
  // При незакрытом залоге акт идёт одной кнопкой вместе со списанием/наличными.
  const showTenantConfirmReceipt =
    iAmTenant &&
    !tenantReceiptOk &&
    !rentalFullyStarted &&
    depositStepDone &&
    (isPickup ? inInspectionPhase : landlordOk)
  const showLandlordConfirmHandover =
    iAmLandlord &&
    !landlordOk &&
    !isReturnRequested &&
    (isPickup
      ? tenantReceiptOk && (depositStepDone || ((deal.deposit_method ?? '').toLowerCase() === 'cash' && !!deal.deposit_cash_tenant_acked_at?.trim()))
      : true)
  const returnUrls = (deal.return_photo_urls ?? []).filter(Boolean)
  const landlordReturnUrls = (deal.landlord_return_photo_urls ?? []).filter(Boolean)
  const pickupUrls = (deal.pickup_photo_urls ?? []).filter(Boolean)

  const depositLooksDone = (d: RentalHandoverDeal) => {
    const st = (d.deposit_hold_status ?? '').trim().toLowerCase()
    return (
      truthyFlag(d.deposit_step_complete) ||
      !!d.deposit_confirmed_at?.trim() ||
      ['held', 'captured', 'cash_acked', 'none'].includes(st)
    )
  }

  /** Свежий GET: onRefresh обновляет props только на следующем рендере. */
  const fetchDepositDone = async (): Promise<boolean> => {
    try {
      const d = await api.get<RentalHandoverDeal>(`/v1/deals/${deal.id}`)
      return depositLooksDone(d)
    } catch {
      return false
    }
  }

  const doConfirmDeposit = async (method: 'platform' | 'cash', andSignAct = false) => {
    setErr('')
    setBusy(andSignAct ? (iAmLandlord ? 'transfer' : 'receive') : 'deposit')
    const cashFallback = method === 'cash'
    try {
      let res: {
        confirmation_url?: string
        paygine_auto_post?: PaygineAutoPost
        charged?: boolean
        confirmed?: boolean
        already?: boolean
        already_confirmed?: boolean
        message?: string
        error?: string
        cash_offer?: boolean
        bound_card_acs?: boolean
      } | undefined
      // Параллельный poll: если B2P уже списал, а HTTP confirm ещё висит — не крутим кнопку вечно.
      let pollStop = false
      const pollDone = (async () => {
        if (method !== 'platform') return
        for (let i = 0; i < 45 && !pollStop; i++) {
          await new Promise((r) => setTimeout(r, 2000))
          if (pollStop) return
          void onRefresh()
          if (await fetchDepositDone()) {
            res = { charged: true, confirmed: true }
            pollStop = true
            return
          }
        }
      })()
      try {
        const apiRes = await api.post<typeof res>(`/v1/deals/${deal.id}/deposit/confirm`, {
          method,
          ...(cashFallback ? { insufficient_fallback: true } : {}),
        })
        if (!pollStop) res = apiRes
      } catch (e) {
        // Долгий Paygine/туннель: прокси мог оборвать ответ, а списание уже прошло.
        for (let i = 0; i < 8 && !pollStop; i++) {
          await new Promise((r) => setTimeout(r, 2000))
          void onRefresh()
          if ((await fetchDepositDone()) || method === 'cash') {
            res = { charged: true, confirmed: true }
            pollStop = true
            break
          }
          try {
            const again = await api.post<typeof res>(`/v1/deals/${deal.id}/deposit/confirm`, {
              method,
              ...(cashFallback ? { insufficient_fallback: true } : {}),
            })
            if (again?.charged || again?.confirmed || again?.already || again?.already_confirmed) {
              res = again
              pollStop = true
              break
            }
          } catch {
            /* ещё ждём sync */
          }
        }
        if (!res?.charged && !res?.confirmed && !res?.already && !res?.already_confirmed && method === 'platform') {
          if (await fetchDepositDone()) {
            res = { charged: true, confirmed: true }
          } else {
            throw e instanceof Error ? e : new Error(t('rental.depositAtHandoverTitle'))
          }
        }
      } finally {
        pollStop = true
        await pollDone.catch(() => undefined)
      }
      if (res?.error === 'insufficient_funds' || res?.cash_offer) {
        setDepositCashOffer(true)
        setErr(
          (typeof res?.message === 'string' && res.message.trim()) ||
            t('rental.depositInsufficientHint'),
        )
        return
      }
      // 3DS по уже привязанной карте: банк подтверждает списание и возвращает в бронь.
      if (res?.bound_card_acs && res?.confirmation_url) {
        window.location.assign(res.confirmation_url)
        return
      }
      // Пустую форму карты не открываем.
      if (res?.paygine_auto_post || res?.confirmation_url) {
        setErr(
          (typeof res?.message === 'string' && res.message.trim()) ||
            'Платёжный сервис не подтвердил списание залога. Повторите через минуту — карту заново привязывать не нужно.',
        )
        return
      }
      let depositOk = Boolean(
        res?.charged || res?.confirmed || res?.already || res?.already_confirmed,
      )
      if (!depositOk && method === 'platform') {
        void onRefresh()
        if (await fetchDepositDone()) {
          depositOk = true
        } else {
          setErr(
            (typeof res?.message === 'string' && res.message.trim()) ||
              (typeof res?.error === 'string' && res.error.trim()) ||
              'Не удалось тихо списать залог с привязанной карты. Попробуйте ещё раз.',
          )
          return
        }
      }
      // Карта: акт только после успешного списания. Наличные: после своего ack (арендатор)
      // или после полного cash_acked (арендодатель).
      const canSignNow = depositOk || (method === 'cash' && (iAmTenant || depositOk))
      if (andSignAct && canSignNow) {
        // После оплаты залог мог уже быть в piggy, а акт ещё не принят — повторяем sync + акт.
        for (let attempt = 0; attempt < 3; attempt++) {
          try {
            if (attempt > 0 && method === 'platform') {
              await api.post(`/v1/deals/${deal.id}/deposit/confirm`, { method: 'platform' })
            }
            if (iAmTenant && !tenantReceiptOk) {
              const at = new Date().toISOString()
              if (landlordOk) setOptTenantAt(at)
              await api.post(`/v1/deals/${deal.id}/confirm-handover`, {})
              setOptTenantAt(at)
            } else if (iAmLandlord && !landlordOk) {
              const at = new Date().toISOString()
              if (tenantReceiptOk) setOptLandlordAt(at)
              await api.post(`/v1/deals/${deal.id}/handover/landlord-confirm`, {
                photo_urls: pendingPickupUrls,
              })
              setPendingPickupUrls([])
              setOptLandlordAt(at)
            }
            break
          } catch {
            await new Promise((r) => setTimeout(r, 800))
          }
        }
      }
      await onRefresh()
    } catch (e) {
      await Promise.resolve(onRefresh()).catch(() => undefined)
      if (method === 'platform' && (await fetchDepositDone())) {
        setErr('')
      } else {
        setErr(e instanceof Error ? e.message : t('rental.depositAtHandoverTitle'))
      }
    } finally {
      setBusy(null)
    }
  }

  const doLandlordTransfer = async () => {
    setErr('')
    setBusy('transfer')
    try {
      // Наличные: одной кнопкой — ack + акт (если залог ещё не зафиксирован).
      if (
        (deal.deposit_method ?? '').toLowerCase() === 'cash' &&
        !depositStepDone &&
        !!deal.deposit_cash_tenant_acked_at?.trim() &&
        !deal.deposit_cash_landlord_acked_at?.trim()
      ) {
        await doConfirmDeposit('cash', true)
        return
      }
      const optimisticAt = new Date().toISOString()
      if (tenantReceiptOk) setOptLandlordAt(optimisticAt)
      await api.post(`/v1/deals/${deal.id}/handover/landlord-confirm`, {
        photo_urls: pendingPickupUrls,
      })
      setPendingPickupUrls([])
      setOptLandlordAt(optimisticAt)
      await onRefresh()
    } catch (e) {
      setOptLandlordAt(null)
      setErr(e instanceof Error ? e.message : t('handover.confirmHandoverFail'))
    } finally {
      setBusy(null)
    }
  }

  const doTenantReceive = async () => {
    setErr('')
    setBusy('receive')
    const optimisticAt = new Date().toISOString()
    if (landlordOk) setOptTenantAt(optimisticAt)
    try {
      await api.post(`/v1/deals/${deal.id}/confirm-handover`, {})
      setOptTenantAt(optimisticAt)
      await onRefresh()
    } catch (e) {
      setOptTenantAt(null)
      setErr(e instanceof Error ? e.message : t('handover.confirmReceiveFail'))
    } finally {
      setBusy(null)
    }
  }

  const doReportArrival = async () => {
    if (!iAmTenant) return
    setErr('')
    setBusy('arrival')
    try {
      await api.post(`/v1/deals/${deal.id}/report-handover-arrival`, {})
      await onRefresh()
    } catch (e) {
      setErr(e instanceof Error ? e.message : t('handover.markArrivalFail'))
    } finally {
      setBusy(null)
    }
  }

  const doCancelRental = async () => {
    const landlordDel = canLandlordCancelDelivery(deal, meId)
    const landlordPu = canLandlordCancelPickup(deal, meId)
    const tenantPu = canTenantCancelPickup(deal, meId)
    if (!landlordDel && !landlordPu && !tenantPu) return
    const freeCancelLeft = rentalFreeCancelRemainingMs(deal)
    let msg = t('handover.cancelConfirm')
    if (freeCancelLeft > 0 && (tenantPu || landlordDel || landlordPu)) {
      msg = t('handover.cancelFreeConfirm')
    } else if (landlordDel || landlordPu) {
      const h = landlordCancelPickupFeeHint(t)
      msg = t('handover.cancelBooking', { hint: h })
    } else if (tenantPu) {
      const h = tenantCancelPickupFeeHint(deal, t)
      msg = h ? `${t('handover.cancelConfirm')} ${h}` : t('handover.cancelLandlord')
    }
    if (!window.confirm(msg)) return
    setErr('')
    setBusy('cancel')
    try {
      await api.post(`/v1/deals/${deal.id}/cancel-rental`, {})
      await onRefresh()
    } catch (e) {
      setErr(e instanceof Error ? e.message : t('handover.cancelFail'))
    } finally {
      setBusy(null)
    }
  }

  const doRequestExtension = async () => {
    if (isPickup ? !iAmTenant : !iAmLandlord) return
    setErr('')
    setBusy('receive')
    try {
      await api.post(`/v1/deals/${deal.id}/request-booking-extension`, {})
      await onRefresh()
    } catch (e) {
      setErr(e instanceof Error ? e.message : t('handover.extendFail'))
    } finally {
      setBusy(null)
    }
  }

  const doExtend = async (minutes: 30 | 60 | 90) => {
    if (isPickup ? !iAmLandlord : !iAmTenant) return
    setErr('')
    setBusy('transfer')
    try {
      await api.post(`/v1/deals/${deal.id}/extend-booking-free`, { minutes })
      await onRefresh()
    } catch (e) {
      setErr(e instanceof Error ? e.message : t('handover.extendBookingFail'))
    } finally {
      setBusy(null)
    }
  }

  const doAddInspectionPhotos = async (files: File[]) => {
    if (!iAmTenant || !files.length) return
    setErr('')
    setBusy('photo')
    try {
      const room = Math.max(0, MAX_LISTING_MEDIA - inspectionUrls.length)
      const urls = await uploadPhotoFiles(files.slice(0, room))
      if (urls.length === 0) {
        setErr(t('handover.uploadPhotoFail'))
        return
      }
      await api.post(`/v1/deals/${deal.id}/inspection-photos`, { photo_urls: urls })
      await onRefresh()
    } catch (e) {
      setErr(e instanceof Error ? e.message : t('handover.savePhotoFail'))
    } finally {
      setBusy(null)
    }
  }

  const doRequestReturn = async (files: File[]) => {
    if (!iAmTenant) return
    if (
      !window.confirm(
        t('handover.finishConfirm'),
      )
    ) {
      return
    }
    setErr('')
    setBusy('return')
    try {
      const extra = files.length > 0 ? await uploadPhotoFiles(files) : []
      const urls = [...pendingReturnUrls, ...extra].slice(0, MAX_LISTING_MEDIA)
      await api.post(`/v1/deals/${deal.id}/return`, { photo_urls: urls })
      setPendingReturnUrls([])
      await onRefresh()
    } catch (e) {
      setErr(e instanceof Error ? e.message : t('handover.finishFail'))
    } finally {
      setBusy(null)
    }
  }

  const doAcceptReturn = async (files: File[]) => {
    if (!iAmLandlord) return
    const depositRub = Number(deal.escrow_deposit_rub ?? 0)
    const cash = (deal.deposit_method ?? '').trim().toLowerCase() === 'cash'
      || (deal.deposit_method ?? '').trim().toLowerCase() === 'none'
    if (depositRub > 0 && !cash && !depositReady) {
      setErr(depositMode === 'partial' ? t('handover.depositWaitTenant') : t('handover.depositChooseFirst'))
      return
    }
    if (
      !window.confirm(
        t('handover.acceptReturnConfirm'),
      )
    ) {
      return
    }
    setErr('')
    setBusy('return')
    try {
      const extra = files.length > 0 ? await uploadPhotoFiles(files) : []
      const urls = [...pendingLandlordUrls, ...extra].slice(0, MAX_LISTING_MEDIA)
      await api.post(`/v1/deals/${deal.id}/accept-return`, {
        photo_urls: urls,
        deposit_return: depositRub > 0 && !cash ? (depositMode ?? 'full') : 'full',
      })
      setPendingLandlordUrls([])
      await onRefresh()
    } catch (e) {
      const message = e instanceof Error ? e.message : t('handover.acceptReturnFail')
      setErr(message)
      reportClientError({
        source: 'deal.accept-return',
        message,
        meta: { deal_id: deal.id, deposit_return: depositMode ?? 'full' },
      })
    } finally {
      setBusy(null)
    }
  }

  const photoThumbs = (urls: string[], alt: string) =>
    urls.length > 0 ? (
      <Box mt={6} style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
        {urls.map((u, i) => (
          <button
            key={`${u}-${i}`}
            type="button"
            onClick={(e) => {
              e.stopPropagation()
              setLightbox({ urls, index: i, alt })
            }}
            style={{
              padding: 0,
              border: 'none',
              background: 'transparent',
              cursor: 'pointer',
              borderRadius: 10,
            }}
          >
            <img
              src={mediaSrcForDisplay(u) ?? u}
              alt={`${alt} ${i + 1}`}
              style={{ width: 56, height: 56, objectFit: 'cover', borderRadius: 10, border: '1px solid rgba(255,255,255,0.15)' }}
            />
          </button>
        ))}
      </Box>
    ) : null

  return (
    <>
    <Box
      style={{
        background: th.isDark ? 'rgba(255,255,255,0.04)' : '#ffffff',
        borderRadius: 14,
        padding: '12px 12px',
        border: `1px solid ${th.isDark ? 'rgba(255,255,255,0.08)' : '#e9ecef'}`,
      }}
      onClick={(e) => e.stopPropagation()}
    >
      <input
        ref={inspectionPhotoRef}
        type="file"
        accept="image/*"
        multiple
        className="hidden"
        onChange={(e) => {
          const list = e.currentTarget.files
          if (!list) return
          const files = Array.from(list)
          e.currentTarget.value = ''
          void doAddInspectionPhotos(files)
        }}
      />
      <input
        ref={returnPhotoRef}
        type="file"
        accept="image/*"
        multiple
        className="hidden"
        onChange={(e) => {
          const list = e.currentTarget.files
          if (!list) return
          const files = Array.from(list)
          e.currentTarget.value = ''
          void (async () => {
            setErr('')
            setBusy('photo')
            try {
              const already = [...returnUrls, ...pendingReturnUrls]
              const room = Math.max(0, MAX_LISTING_MEDIA - already.length)
              const urls = await uploadPhotoFiles(files.slice(0, room))
              if (urls.length === 0 && files.length > 0) setErr(t('handover.uploadPhotoFail'))
              setPendingReturnUrls((prev) => [...prev, ...urls].slice(0, MAX_LISTING_MEDIA))
            } catch (err) {
              setErr(err instanceof Error ? err.message : t('handover.uploadPhotoFail'))
            } finally {
              setBusy(null)
            }
          })()
        }}
      />
      <input
        ref={landlordReturnPhotoRef}
        type="file"
        accept="image/*"
        multiple
        className="hidden"
        onChange={(e) => {
          const list = e.currentTarget.files
          if (!list) return
          const files = Array.from(list)
          e.currentTarget.value = ''
          void (async () => {
            setErr('')
            setBusy('photo')
            try {
              const already = [...landlordReturnUrls, ...pendingLandlordUrls]
              const room = Math.max(0, MAX_LISTING_MEDIA - already.length)
              const urls = await uploadPhotoFiles(files.slice(0, room))
              if (urls.length === 0 && files.length > 0) setErr(t('handover.uploadPhotoFail'))
              setPendingLandlordUrls((prev) => [...prev, ...urls].slice(0, MAX_LISTING_MEDIA))
            } catch (err) {
              setErr(err instanceof Error ? err.message : t('handover.uploadPhotoFail'))
            } finally {
              setBusy(null)
            }
          })()
        }}
      />
      <input
        ref={landlordPickupPhotoRef}
        type="file"
        accept="image/*"
        multiple
        className="hidden"
        onChange={(e) => {
          const list = e.currentTarget.files
          if (!list) return
          const files = Array.from(list)
          e.currentTarget.value = ''
          void (async () => {
            setErr('')
            setBusy('photo')
            try {
              const already = [...pickupUrls, ...pendingPickupUrls]
              const room = Math.max(0, MAX_LISTING_MEDIA - already.length)
              const urls = await uploadPhotoFiles(files.slice(0, room))
              if (urls.length === 0 && files.length > 0) setErr(t('handover.uploadPhotoFail'))
              setPendingPickupUrls((prev) => [...prev, ...urls].slice(0, MAX_LISTING_MEDIA))
            } catch (err) {
              setErr(err instanceof Error ? err.message : t('handover.uploadPhotoFail'))
            } finally {
              setBusy(null)
            }
          })()
        }}
      />

      {err ? (
        <Alert color="red" mb="sm" title={t('handover.errorTitle')}>
          {err}
        </Alert>
      ) : null}

      {isReturnRequested && (
        <Alert color="orange" variant="light" mb="sm" title={t('handover.returnTitle')}>
          {iAmTenant
            ? t('handover.returnWaitLandlord')
            : t('handover.returnLandlordHint')}
        </Alert>
      )}

      {showBookingCountdown && (
        <Box
          style={{
            marginBottom: 10,
            background: th.isDark ? 'rgba(250,176,5,0.12)' : '#fff9db',
            borderRadius: 10,
            padding: '8px 12px',
            border: `1px solid ${th.isDark ? 'rgba(250,176,5,0.25)' : '#ffec99'}`,
          }}
        >
          <Text size="xs" style={{ color: th.textMuted }}>{t('handover.bookingActive')}</Text>
          {showCancelWindow ? (
            <Text size="sm" fw={800} style={{ color: '#e67700' }} className={COUNTDOWN_TABULAR_CLASS}>
              {t('handover.cancelNoHold', { time: formatCountdownMs(cancelLeft) })}
            </Text>
          ) : null}
          {/* Время на дорогу всегда видно под бесплатной отменой; после продления — и общий лимит. */}
          {(showCancelWindow || showArriveWindow || showDeliverWindow || bookingLeft > 0) && (
            <Text
              size="sm"
              fw={800}
              style={{ color: bookingLeft > 0 ? '#e67700' : '#c92a2a', marginTop: showCancelWindow ? 4 : 0 }}
              className={COUNTDOWN_TABULAR_CLASS}
            >
              {t('handover.travelTimePending', {
                time: bookingLeft > 0 ? formatCountdownMs(bookingLeft) : '0:00:00',
              })}
            </Text>
          )}
          {totalExt > 0 && (
            <Text size="xs" style={{ color: th.textMuted, marginTop: 2 }}>
              {t('handover.travelTimeTotal', {
                total: formatCountdownMs(RENTAL_BOOKING_MS + totalExt * 60_000),
              })}
            </Text>
          )}
          {listingAddress?.trim() && (
            <Text size="xs" style={{ color: th.textMain, marginTop: 6 }}>
              Адрес места осмотра: {listingAddress.trim()}
            </Text>
          )}
        </Box>
      )}

      {showInspectionCountdown && (
        <Box
          style={{
            marginBottom: 10,
            background: th.isDark ? 'rgba(151,117,250,0.12)' : '#f3f0ff',
            borderRadius: 10,
            padding: '8px 12px',
            border: `1px solid ${th.isDark ? 'rgba(151,117,250,0.3)' : '#d0bfff'}`,
          }}
        >
          <Text size="xs" fw={700} style={{ color: '#5c7cfa' }}>{t('handover.inspection10')}</Text>
          <Text size="sm" fw={800} style={{ color: inspectionLeft > 0 ? '#5c7cfa' : th.textMuted }}>
            {inspectionLeft > 0 ? formatCountdownMs(inspectionLeft) : t('handover.autoConfirm')}
          </Text>
          <Text size="xs" style={{ color: th.textMuted, marginTop: 4 }}>
            {iAmLandlord
              ? (isPickup ? t('handover.inspectionLandlordWait') : t('handover.inspectionLandlordWaitDelivery'))
              : t('handover.inspectionTenantHint')}
          </Text>
        </Box>
      )}

      {showDepositStep && (
        <Box
          style={{
            marginBottom: 10,
            background: th.isDark ? 'rgba(0,236,236,0.08)' : '#e6fcf5',
            borderRadius: 10,
            padding: '10px 12px',
            border: `1px solid ${th.isDark ? 'rgba(0,236,236,0.25)' : '#96f2d7'}`,
          }}
        >
          <Text size="sm" fw={800} style={{ color: th.textMain }}>{t('rental.depositAtHandoverTitle')}</Text>
          {iAmTenant && (
            <Text size="xs" style={{ color: th.textMuted, marginTop: 4, marginBottom: 6 }}>
              Выберите способ залога
            </Text>
          )}
          <div style={{ marginTop: 4, marginBottom: 8, display: 'flex', flexDirection: 'column', gap: 2 }}>
            <Text size="xs" style={{ color: th.textMuted }}>
              Залог: {depositRub.toLocaleString('ru-RU')} ₽
            </Text>
            <Text size="xs" style={{ color: th.textMuted }}>
              Сервисный сбор Nadoo: {depositHandoverQuote(depositRub, true).holdFee.toLocaleString('ru-RU')} ₽
            </Text>
          </div>
          {iAmTenant && (
            <div className="flex flex-col gap-2 w-full">
              <DealActionButton
                tone="cta"
                disabled={busy != null}
                loading={busy === 'deposit' || busy === 'receive'}
                onClick={() => {
                  setHandoverDepositMethod('platform')
                  void doConfirmDeposit('platform', true)
                }}
              >
                {t('rental.depositPayPlatform')}
              </DealActionButton>
              {(depositCashOffer || (listingAllowsCash && !listingPlatformOnly)) && (
                <DealActionButton
                  tone="green"
                  disabled={busy != null || !!deal.deposit_cash_tenant_acked_at?.trim()}
                  loading={busy === 'deposit' || busy === 'receive'}
                  onClick={() => {
                    setHandoverDepositMethod('cash')
                    void doConfirmDeposit('cash', true)
                  }}
                >
                  Подтвердить передачу залога наличными
                </DealActionButton>
              )}
              {depositCashOffer && (
                <p className="text-xs text-on-surface-variant">{t('rental.depositInsufficientHint')}</p>
              )}
              {!!deal.deposit_cash_tenant_acked_at?.trim() && (
                <p className="text-xs text-on-surface-variant">{t('rental.depositCashWaitingLandlord')}</p>
              )}
            </div>
          )}
          {iAmLandlord && (deal.deposit_method ?? '').toLowerCase() !== 'cash' && (
            <Text size="xs" style={{ color: th.textMuted, marginTop: 4 }}>
              {t('rental.depositCashWaitingTenant')}
            </Text>
          )}
          {iAmLandlord && (deal.deposit_method ?? '').toLowerCase() === 'cash' && !deal.deposit_cash_tenant_acked_at?.trim() && (
            <Text size="xs" style={{ color: th.textMuted, marginTop: 6 }}>
              {t('rental.depositCashWaitingOther')}
            </Text>
          )}
          {iAmLandlord && (deal.deposit_method ?? '').toLowerCase() === 'cash' && !!deal.deposit_cash_tenant_acked_at?.trim() && (
            <Text size="xs" style={{ color: th.textMain, marginTop: 6, lineHeight: 1.45 }}>
              Арендатор отметил передачу залога наличными в размере {depositRub.toLocaleString('ru-RU')} ₽, нажимая кнопку «Подтвердить передачу и подписать акт» Вы подтверждаете, что условия сделки соблюдены и Вы готовы передать предмет аренды арендатору
            </Text>
          )}
        </Box>
      )}

      {depositStepDone && depositRub > 0 && inInspectionPhase && !rentalFullyStarted && (
        <Text size="xs" style={{ color: '#2f9e44', marginBottom: 8 }}>{t('rental.depositStepDone')}</Text>
      )}

      {rentalFullyStarted && !isReturnRequested && (
        <Box
          style={{
            marginBottom: 10,
            background: th.isDark ? 'rgba(255,255,255,0.05)' : '#f1f3f5',
            borderRadius: 10,
            padding: '8px 12px',
          }}
        >
          <Text size="xs" style={{ color: th.textMuted }}>{t('handover.paidTime')}</Text>
          <Text size="sm" fw={700} style={{ color: '#2f9e44' }}>{formatHms(elapsed)}</Text>
        </Box>
      )}

      <Box style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
        {/* Бронь: три кнопки в стиле ActiveRental (без дубля сверху). */}
        {showBookingCountdown && !rentalFullyStarted && !isReturnRequested && (
          <div className="flex flex-col gap-2 w-full">
            {iAmTenant && isPickup && !tenantReceiptOk && (
              <DealActionButton
                tone="cta"
                disabled={tenantAtLocation || busy != null}
                loading={busy === 'arrival'}
                onClick={(e) => {
                  e.stopPropagation()
                  void doReportArrival()
                }}
              >
                {tenantAtLocation ? t('handover.atLocationInspecting') : t('handover.atLocationStart')}
              </DealActionButton>
            )}
            {iAmTenant && !isPickup && !landlordOk && !tenantReceiptOk && (
              <p className="text-xs text-on-surface-variant leading-relaxed">
                {t('handover.waitLandlordSend')}
              </p>
            )}
            {canRequestExtension && (
              <DealActionButton
                tone="warn"
                disabled={busy != null || extensionRequested}
                loading={busy === 'receive'}
                onClick={(e) => {
                  e.stopPropagation()
                  void doRequestExtension()
                }}
              >
                {extensionRequested
                  ? t('handover.extendRequested')
                  : isPickup
                    ? t('handover.askExtendArrival')
                    : t('handover.askExtendDelivery')}
              </DealActionButton>
            )}
            {canGrantExtension && (
              <div className="space-y-2">
                <p className="text-xs text-on-surface-variant leading-relaxed">
                  {isPickup ? t('handover.tenantExtendBody') : t('handover.landlordExtendBody')}
                </p>
                <div className="flex flex-col gap-2">
                  {([30, 60, 90] as const).map((mins) => (
                    <DealActionButton
                      key={mins}
                      tone="warn"
                      disabled={busy != null || remainingExt < mins}
                      onClick={(e) => {
                        e.stopPropagation()
                        void doExtend(mins)
                      }}
                    >
                      +{mins} мин
                    </DealActionButton>
                  ))}
                </div>
                <p className="text-[11px] text-on-surface-variant">
                  {t('handover.remainingOfMax', { remaining: remainingExt, max: 180 })}
                </p>
              </div>
            )}
            {(canTenantCancelPickup(deal, meId)
              || canLandlordCancelDelivery(deal, meId)
              || canLandlordCancelPickup(deal, meId)) && (
              <DealActionButton
                tone="danger"
                disabled={busy != null}
                loading={busy === 'cancel'}
                onClick={(e) => {
                  e.stopPropagation()
                  void doCancelRental()
                }}
              >
                {iAmTenant ? t('handover.cancelBookingShort') : t('handover.cancelBookingBtn')}
              </DealActionButton>
            )}
          </div>
        )}

        {!showBookingCountdown
          && !rentalFullyStarted
          && !isReturnRequested
          && !handoverDone
          && (canTenantCancelPickup(deal, meId)
            || canLandlordCancelDelivery(deal, meId)
            || canLandlordCancelPickup(deal, meId)) && (
          <DealActionButton
            tone="danger"
            disabled={busy != null}
            loading={busy === 'cancel'}
            onClick={(e) => {
              e.stopPropagation()
              void doCancelRental()
            }}
          >
            {iAmTenant ? t('handover.cancelBookingShort') : t('handover.cancelBookingBtn')}
          </DealActionButton>
        )}

        {iAmLandlord && !isPickup && landlordOk && !tenantReceiptOk && !isReturnRequested && (
          <Text size="xs" style={{ color: th.textMuted }}>
            {t('handover.waitTenantReceiveDelivery')}
          </Text>
        )}

        {iAmLandlord && !landlordOk && !isReturnRequested && (
          <>
            {isPickup && (inInspectionPhase || (tenantAtLocation && !tenantReceiptOk)) && (
              <Text size="xs" style={{ color: th.textMuted, marginBottom: 4 }}>
                {t('handover.inspectionWaitHandover')}
              </Text>
            )}
            {showLandlordConfirmHandover && (
              <>
                <DealActionButton
                  tone="ghost"
                  loading={busy === 'photo'}
                  onClick={(e) => {
                    e.stopPropagation()
                    landlordPickupPhotoRef.current?.click()
                  }}
                >
                  {t('deal.addHandoverPhotos')}
                </DealActionButton>
                {photoThumbs([...pickupUrls, ...pendingPickupUrls], t('deal.yourHandoverPhotos'))}
                {(pendingPickupUrls.length > 0 || pickupUrls.length > 0) && (
                  <Text size="xs" style={{ color: th.textMuted }}>
                    {t('deal.photosAttachBeforeAct')}
                  </Text>
                )}
                <DealActionButton
                  tone="green"
                  loading={busy === 'transfer'}
                  onClick={(e) => {
                    e.stopPropagation()
                    void doLandlordTransfer()
                  }}
                >
                  {isPickup ? t('handover.confirmHandoverAct') : t('handover.confirmSendAct')}
                </DealActionButton>
              </>
            )}
          </>
        )}

        {/* Самовывоз: акт передачи после «Я на месте» / осмотра — не дублируем бронь. */}
        {showTenantInspectionActions && (
          <>
            <DealActionButton
              tone="ghost"
              loading={busy === 'photo'}
              onClick={(e) => {
                e.stopPropagation()
                inspectionPhotoRef.current?.click()
              }}
            >
              {t('handover.defectPhotosBtn')}
            </DealActionButton>
            {photoThumbs(inspectionUrls, t('handover.photoInspection'))}
          </>
        )}
        {showTenantConfirmReceipt && (
          <DealActionButton
            tone="blue"
            loading={busy === 'receive'}
            onClick={(e) => {
              e.stopPropagation()
              void doTenantReceive()
            }}
          >
            {t('handover.confirmReceiveAct')}
          </DealActionButton>
        )}

        {iAmTenant && tenantReceiptOk && !landlordOk && !isReturnRequested && (
          <Text size="xs" style={{ color: th.textMuted }}>
            {t('handover.receiveConfirmedWait')}
          </Text>
        )}

        {iAmTenant && rentalFullyStarted && deal.status === 'active'
          && !deal.return_requested_at?.trim() && (
          <>
            {!returnFlowStarted ? (
              <DealActionButton
                tone="orange"
                onClick={(e) => {
                  e.stopPropagation()
                  setReturnFlowStarted(true)
                }}
              >
                {t('handover.startFinishRental')}
              </DealActionButton>
            ) : (
              <>
                <DealActionButton
                  tone="ghost"
                  loading={busy === 'return'}
                  onClick={(e) => {
                    e.stopPropagation()
                    returnPhotoRef.current?.click()
                  }}
                >
                  {t('handover.addMorePhotos')}
                </DealActionButton>
                {photoThumbs([...returnUrls, ...pendingReturnUrls], t('handover.photoReturn'))}
                {(pendingReturnUrls.length > 0 || returnUrls.length > 0) && (
                  <Text size="xs" style={{ color: th.textMuted }}>
                    {t('handover.photosAdded', { count: returnUrls.length + pendingReturnUrls.length })}
                  </Text>
                )}
                <DealActionButton
                  tone="orange"
                  loading={busy === 'return'}
                  onClick={(e) => {
                    e.stopPropagation()
                    void doRequestReturn([])
                  }}
                >
                  {t('handover.finishRentalAct')}
                </DealActionButton>
              </>
            )}
          </>
        )}

        {isReturnRequested && (
          <DepositClaimPanel
            dealId={deal.id}
            isLandlord={iAmLandlord}
            isTenant={iAmTenant}
            depositRub={Number(deal.escrow_deposit_rub ?? 0)}
            depositMethod={deal.deposit_method}
            paymentRail={deal.payment_rail}
            rentalListingId={deal.rental_listing_id}
            onReadyChange={(ready, nextMode) => {
              setDepositReady(ready)
              setDepositMode(nextMode)
            }}
          />
        )}

        {iAmLandlord && isReturnRequested && (
          <>
            <DealActionButton
              tone="ghost"
              loading={busy === 'return'}
              onClick={(e) => {
                e.stopPropagation()
                landlordReturnPhotoRef.current?.click()
              }}
            >
              {t('handover.addMorePhotos')}
            </DealActionButton>
            {photoThumbs([...returnUrls, ...landlordReturnUrls, ...pendingLandlordUrls], t('handover.photoGeneric'))}
            {(landlordReturnUrls.length > 0 || pendingLandlordUrls.length > 0) && (
              <Text size="xs" style={{ color: th.textMuted }}>
                {t('handover.photosAdded', { count: landlordReturnUrls.length + pendingLandlordUrls.length })}
              </Text>
            )}
            <DealActionButton
              tone="green"
              loading={busy === 'return'}
              disabled={
                Number(deal.escrow_deposit_rub ?? 0) > 0 &&
                (deal.deposit_method ?? '').trim().toLowerCase() !== 'cash' &&
                (deal.deposit_method ?? '').trim().toLowerCase() !== 'none' &&
                !depositReady
              }
              onClick={(e) => {
                e.stopPropagation()
                void doAcceptReturn([])
              }}
            >
              {t('deal.acceptReturn')}
            </DealActionButton>
          </>
        )}

        {(iAmLandlord || iAmTenant) && (
          <Box
            mt={8}
            onClick={(e) => e.stopPropagation()}
            onPointerDown={(e) => e.stopPropagation()}
          >
            <TaskSupportLinks
              compact={variant === 'card'}
              dealId={deal.id}
              rentalListingId={deal.rental_listing_id}
              hint={t('deposit.supportAlwaysHint')}
            />
          </Box>
        )}
      </Box>
    </Box>
    {lightbox && (
      <PhotoLightbox
        urls={lightbox.urls}
        index={lightbox.index}
        alt={lightbox.alt}
        onClose={() => setLightbox(null)}
        onIndexChange={(index) => setLightbox((prev) => (prev ? { ...prev, index } : null))}
      />
    )}
  </>
  )
}
