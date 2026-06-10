import { useEffect, useRef, useState } from 'react'
import { Box, Text, Button, Alert } from '@mantine/core'
import { api } from '../auth'
import { mediaSrcForDisplay } from '../lib/rentalPreviewUrl'
import { PhotoLightbox } from './PhotoLightbox'
import { useAppTheme } from '../hooks/useAppTheme'
import { usePoll } from '../hooks/usePoll'
import {
  bookingCountdownRemainingMs,
  formatCountdownMs,
  formatHms,
  rentalActiveElapsedMs,
} from '../lib/rentalElapsed'

/** Поля сделки аренды для этапов «Подтвердить передачу» / «Получение» / таймера. */
export type RentalHandoverDeal = {
  id: string
  deal_type: string
  status: string
  rental_listing_id?: string
  tenant_id?: string
  landlord_id?: string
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
  return st === 'active' || st === 'draft' || st === 'pending_confirmation'
}

function canLandlordCancelDelivery(deal: RentalHandoverDeal, meId: string | null): boolean {
  if (!meId || deal.deal_type !== 'rental' || !rentalDealInBookingPhase(deal)) return false
  if (truthyFlag(deal.first_period_paid_to_landlord) && !!(deal.landlord_handover_confirmed_at?.trim())) return false
  const dc = (deal.delivery_choice || 'pickup').trim()
  if (dc !== 'delivery_city' && dc !== 'delivery_out_of_city') return false
  return sameUser(meId, deal.landlord_id)
}

function canLandlordCancelPickup(deal: RentalHandoverDeal, meId: string | null): boolean {
  if (!meId || deal.deal_type !== 'rental' || !rentalDealInBookingPhase(deal)) return false
  if (truthyFlag(deal.first_period_paid_to_landlord) && !!(deal.landlord_handover_confirmed_at?.trim())) return false
  const dc = (deal.delivery_choice || 'pickup').trim()
  if (dc !== 'pickup') return false
  if (!sameUser(meId, deal.landlord_id)) return false
  const started = deal.started_at ? Date.parse(deal.started_at) : NaN
  if (!Number.isFinite(started)) return false
  return Date.now() - started <= 10 * 60 * 1000
}

function landlordCancelPickupFeeHint(): string {
  return 'Первые 10 минут — отмена без удержаний, заморозка вернётся арендатору.'
}

function canTenantCancelPickup(deal: RentalHandoverDeal, meId: string | null): boolean {
  if (!meId || deal.deal_type !== 'rental' || !rentalDealInBookingPhase(deal)) return false
  if (truthyFlag(deal.first_period_paid_to_landlord) && !!(deal.landlord_handover_confirmed_at?.trim())) return false
  const dc = (deal.delivery_choice || 'pickup').trim()
  if (dc !== 'pickup') return false
  if (!sameUser(meId, deal.tenant_id)) return false
  const started = deal.started_at ? Date.parse(deal.started_at) : NaN
  if (!Number.isFinite(started)) return false
  return Date.now() - started <= 60 * 60 * 1000
}

function tenantCancelPickupFeeHint(deal: RentalHandoverDeal): string {
  const started = deal.started_at ? Date.parse(deal.started_at) : NaN
  if (!Number.isFinite(started)) return ''
  const elapsedMin = (Date.now() - started) / 60000
  if (elapsedMin <= 10) return 'Первые 10 минут — отмена без удержаний с арендодателя.'
  if (elapsedMin <= 60) {
    return 'С 11-й по 60-ю минуту с баланса арендодателя удерживается до 50% стоимости периода.'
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
  onRefresh: () => void
  variant?: 'card' | 'page'
}

export function RentalHandoverPanel({ deal, meId, onRefresh, variant = 'card' }: Props) {
  const th = useAppTheme()
  const [err, setErr] = useState('')
  const [busy, setBusy] = useState<'transfer' | 'receive' | 'arrival' | 'cancel' | 'photo' | 'return' | null>(null)
  const [returnFlowStarted, setReturnFlowStarted] = useState(false)
  const [lightbox, setLightbox] = useState<{ urls: string[]; index: number; alt: string } | null>(null)
  const [, setTick] = useState(0)
  const inspectionPhotoRef = useRef<HTMLInputElement | null>(null)
  const returnPhotoRef = useRef<HTMLInputElement | null>(null)
  const landlordReturnPhotoRef = useRef<HTMLInputElement | null>(null)

  const isRentalDeal = deal.deal_type === 'rental'
  const dealStatus = (deal.status ?? '').trim().toLowerCase()
  const isLiveRental =
    isRentalDeal &&
    (dealStatus === 'active' ||
      dealStatus === 'draft' ||
      dealStatus === 'pending_confirmation' ||
      dealStatus === 'return_requested')
  const iAmLandlord = sameUser(meId, deal.landlord_id)
  const iAmTenant = sameUser(meId, deal.tenant_id)
  const landlordOk = !!(deal.landlord_handover_confirmed_at?.trim())
  const tenantAtLocation = !!(deal.tenant_reported_handover_arrival_at?.trim())
  const tenantReceiptOk = !!(deal.tenant_receipt_confirmed_at?.trim())
  const handoverDone = isHandoverPayoutComplete(deal)
  /** Платная аренда и возврат — после обоих актов (получение + передача). */
  const rentalFullyStarted = landlordOk && tenantReceiptOk
  const isPickup = !deal.delivery_choice || deal.delivery_choice === 'pickup'
  const isReturnRequested = deal.status === 'return_requested'
  const bookingUntil = deal.booking_free_until_at?.trim()
  const inInspectionPhase =
    tenantAtLocation && !tenantReceiptOk && !rentalFullyStarted && !isReturnRequested
  const showBookingCountdown =
    !rentalFullyStarted &&
    !!bookingUntil &&
    !tenantAtLocation &&
    !isReturnRequested &&
    rentalDealInBookingPhase(deal)
  const showInspectionCountdown =
    inInspectionPhase && !!deal.handover_inspection_ends_at?.trim()

  const isCard = variant === 'card'
  const cardBtnStyles = {
    root: { height: 'auto' as const, minHeight: 36 },
    label: {
      whiteSpace: 'normal' as const,
      textAlign: 'center' as const,
      lineHeight: 1.25,
      fontSize: isCard ? 11 : 12,
      fontWeight: 700,
    },
  }
  const btnSize = isCard ? 'sm' : 'sm'
  const btnStyle = { width: isCard ? '100%' : undefined, flex: isCard ? undefined : 1 }

  useEffect(() => {
    if (!isLiveRental) return undefined
    if (rentalFullyStarted || showBookingCountdown || deal.handover_inspection_ends_at) {
      const id = window.setInterval(() => setTick((x) => x + 1), 1000)
      return () => window.clearInterval(id)
    }
    return undefined
  }, [isLiveRental, rentalFullyStarted, showBookingCountdown, deal.handover_inspection_ends_at])

  usePoll(() => {
    void onRefresh()
  }, 4000, isLiveRental)

  useEffect(() => {
    if (deal.status === 'return_requested') setReturnFlowStarted(true)
    if (deal.status === 'completed' || deal.status === 'cancelled') setReturnFlowStarted(false)
  }, [deal.status])

  useEffect(() => {
    if (!rentalFullyStarted) setReturnFlowStarted(false)
  }, [rentalFullyStarted])

  if (!isLiveRental) return null

  const elapsed = rentalActiveElapsedMs(deal)
  const bookingLeft = bookingCountdownRemainingMs(bookingUntil)
  const inspectionLeft = bookingCountdownRemainingMs(deal.handover_inspection_ends_at)
  const startedMs = deal.started_at ? Date.parse(deal.started_at) : NaN
  const cancelLeft = Number.isFinite(startedMs) ? Math.max(0, startedMs + 10 * 60 * 1000 - Date.now()) : 0
  const arriveLeft = Number.isFinite(startedMs) ? Math.max(0, startedMs + 60 * 60 * 1000 - Date.now()) : 0
  const showCancelWindow = showBookingCountdown && isPickup && cancelLeft > 0
  const showArriveWindow = showBookingCountdown && isPickup && arriveLeft > 0 && !tenantAtLocation
  const extensionRequested = !!deal.booking_extension_requested_at?.trim()
  const totalExt = Number(deal.booking_extension_total_minutes ?? 0) || 0
  const remainingExt = Math.max(0, 180 - totalExt)

  const inspectionUrls = (deal.inspection_photo_urls ?? []).filter(Boolean)
  const showTenantInspectionActions = iAmTenant && showInspectionCountdown
  const showTenantConfirmReceipt =
    iAmTenant && (inInspectionPhase || (!isPickup && !tenantReceiptOk && !rentalFullyStarted)) && !tenantReceiptOk
  const returnUrls = (deal.return_photo_urls ?? []).filter(Boolean)
  const landlordReturnUrls = (deal.landlord_return_photo_urls ?? []).filter(Boolean)

  const doLandlordTransfer = async () => {
    setErr('')
    setBusy('transfer')
    try {
      await api.post(`/v1/deals/${deal.id}/handover/landlord-confirm`, {})
      await onRefresh()
    } catch (e) {
      setErr(e instanceof Error ? e.message : 'Не удалось подтвердить передачу')
    } finally {
      setBusy(null)
    }
  }

  const doTenantReceive = async () => {
    setErr('')
    setBusy('receive')
    try {
      await api.post(`/v1/deals/${deal.id}/confirm-handover`, {})
      await onRefresh()
    } catch (e) {
      setErr(e instanceof Error ? e.message : 'Не удалось подтвердить получение')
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
      setErr(e instanceof Error ? e.message : 'Не удалось отметить прибытие')
    } finally {
      setBusy(null)
    }
  }

  const doCancelRental = async () => {
    const landlordDel = canLandlordCancelDelivery(deal, meId)
    const landlordPu = canLandlordCancelPickup(deal, meId)
    const tenantPu = canTenantCancelPickup(deal, meId)
    if (!landlordDel && !landlordPu && !tenantPu) return
    let msg = 'Отменить сделку?'
    if (landlordDel) {
      msg = 'Отменить сделку? Замороженные средства арендатора вернутся на его баланс.'
    } else if (landlordPu) {
      const h = landlordCancelPickupFeeHint()
      msg = `Отменить бронирование? ${h}`
    } else if (tenantPu) {
      const h = tenantCancelPickupFeeHint(deal)
      msg = h ? `Отменить сделку? ${h}` : 'Отменить сделку? Заморозка вернётся на ваш баланс.'
    }
    if (!window.confirm(msg)) return
    setErr('')
    setBusy('cancel')
    try {
      await api.post(`/v1/deals/${deal.id}/cancel-rental`, {})
      await onRefresh()
    } catch (e) {
      setErr(e instanceof Error ? e.message : 'Не удалось отменить сделку')
    } finally {
      setBusy(null)
    }
  }

  const doRequestExtension = async () => {
    if (!iAmTenant) return
    setErr('')
    setBusy('receive')
    try {
      await api.post(`/v1/deals/${deal.id}/request-booking-extension`, {})
      await onRefresh()
    } catch (e) {
      setErr(e instanceof Error ? e.message : 'Не удалось запросить продление')
    } finally {
      setBusy(null)
    }
  }

  const doExtend = async (minutes: 30 | 60 | 90) => {
    if (!iAmLandlord) return
    setErr('')
    setBusy('transfer')
    try {
      await api.post(`/v1/deals/${deal.id}/extend-booking-free`, { minutes })
      await onRefresh()
    } catch (e) {
      setErr(e instanceof Error ? e.message : 'Не удалось продлить бронь')
    } finally {
      setBusy(null)
    }
  }

  const doAddInspectionPhotos = async (files: File[]) => {
    if (!iAmTenant || !files.length) return
    setErr('')
    setBusy('photo')
    try {
      const urls = await uploadPhotoFiles(files)
      if (urls.length === 0) {
        setErr('Не удалось загрузить фото')
        return
      }
      await api.post(`/v1/deals/${deal.id}/inspection-photos`, { photo_urls: urls })
      await onRefresh()
    } catch (e) {
      setErr(e instanceof Error ? e.message : 'Не удалось сохранить фото')
    } finally {
      setBusy(null)
    }
  }

  const doRequestReturn = async (files: File[]) => {
    if (!iAmTenant) return
    if (
      !window.confirm(
        'Завершить аренду и подписать акт возврата? Арендодатель должен осмотреть вещь и подтвердить приём — только после этого аренда будет полностью завершена.',
      )
    ) {
      return
    }
    setErr('')
    setBusy('return')
    try {
      const urls = files.length > 0 ? await uploadPhotoFiles(files) : []
      await api.post(`/v1/deals/${deal.id}/return`, { photo_urls: urls })
      await onRefresh()
    } catch (e) {
      setErr(e instanceof Error ? e.message : 'Не удалось завершить аренду')
    } finally {
      setBusy(null)
    }
  }

  const doAcceptReturn = async (files: File[]) => {
    if (!iAmLandlord) return
    if (
      !window.confirm(
        'Подтвердить передачу вещи и подписать акт? После этого аренда будет полностью завершена, залог вернётся арендатору.',
      )
    ) {
      return
    }
    setErr('')
    setBusy('return')
    try {
      const urls = files.length > 0 ? await uploadPhotoFiles(files) : []
      await api.post(`/v1/deals/${deal.id}/accept-return`, { photo_urls: urls })
      await onRefresh()
    } catch (e) {
      setErr(e instanceof Error ? e.message : 'Не удалось подтвердить возврат')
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
          void doRequestReturn(files)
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
          void doAcceptReturn(files)
        }}
      />

      {err ? (
        <Alert color="red" mb="sm" title="Ошибка">
          {err}
        </Alert>
      ) : null}

      {isReturnRequested && (
        <Alert color="orange" variant="light" mb="sm" title="Возврат вещи">
          {iAmTenant
            ? 'Вы подписали акт возврата. Ожидайте, пока арендодатель осмотрит вещь и подтвердит приём — только он может полностью завершить аренду.'
            : 'Арендатор подписал акт возврата. Осмотрите вещь, при необходимости прикрепите фото повреждений и подтвердите передачу.'}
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
          <Text size="xs" style={{ color: th.textMuted }}>Бронь активна</Text>
          {showCancelWindow ? (
            <Text size="sm" fw={800} style={{ color: '#e67700' }}>
              Отмена без удержаний: {formatCountdownMs(cancelLeft)}
            </Text>
          ) : null}
          {showArriveWindow ? (
            <Text size="sm" fw={800} style={{ color: bookingLeft > 0 ? '#e67700' : '#c92a2a' }}>
              Время на прибытие: {bookingLeft > 0 ? formatCountdownMs(bookingLeft) : '0:00:00'}
            </Text>
          ) : !isPickup ? (
            <Text size="sm" fw={800} style={{ color: bookingLeft > 0 ? '#e67700' : '#c92a2a' }}>
              Осталось: {bookingLeft > 0 ? formatCountdownMs(bookingLeft) : '0:00:00'}
            </Text>
          ) : null}
          {isPickup && iAmTenant && !rentalFullyStarted && bookingLeft > 0 && (
            <Button
              mt={8}
              size="xs"
              variant="light"
              styles={cardBtnStyles}
              fullWidth
              disabled={busy != null || extensionRequested}
              onClick={() => void doRequestExtension()}
            >
              {extensionRequested ? 'Запрос отправлен' : 'Попросить увеличить время на прибытие'}
            </Button>
          )}
          {isPickup && iAmLandlord && !rentalFullyStarted && !tenantAtLocation && extensionRequested && (
            <Box mt={8}>
              <Alert color="yellow" variant="light" mb={8} title="Запрос от арендатора">
                Арендатор просит увеличить время на дорогу до места передачи. Выберите минуты (суммарно до 180 минут).
              </Alert>
              <Box style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
                <Button size="xs" variant="light" styles={cardBtnStyles} disabled={busy != null || remainingExt < 30} onClick={() => void doExtend(30)}>
                  +30 мин
                </Button>
                <Button size="xs" variant="light" styles={cardBtnStyles} disabled={busy != null || remainingExt < 60} onClick={() => void doExtend(60)}>
                  +60 мин
                </Button>
                <Button size="xs" variant="light" styles={cardBtnStyles} disabled={busy != null || remainingExt < 90} onClick={() => void doExtend(90)}>
                  +90 мин
                </Button>
              </Box>
              <Text size="xs" style={{ color: th.textMuted, marginTop: 4 }}>
                Осталось {remainingExt} мин из 180
              </Text>
            </Box>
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
          <Text size="xs" fw={700} style={{ color: '#5c7cfa' }}>Осмотр (10 мин)</Text>
          <Text size="sm" fw={800} style={{ color: inspectionLeft > 0 ? '#5c7cfa' : th.textMuted }}>
            {inspectionLeft > 0 ? formatCountdownMs(inspectionLeft) : '0:00:00 — авто-подтверждение'}
          </Text>
          <Text size="xs" style={{ color: th.textMuted, marginTop: 4 }}>
            {iAmLandlord
              ? 'Арендатор осматривает вещь. Подтверждение передачи станет доступно после его подтверждения получения.'
              : 'При повреждениях прикрепите фото. Затем подтвердите получение — или дождитесь автоподтверждения, если бронь не отменена.'}
          </Text>
        </Box>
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
          <Text size="xs" style={{ color: th.textMuted }}>Аренда (платное время)</Text>
          <Text size="sm" fw={700} style={{ color: '#2f9e44' }}>{formatHms(elapsed)}</Text>
        </Box>
      )}

      <Box style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
        {iAmTenant && isPickup && !rentalFullyStarted && !tenantReceiptOk && !isReturnRequested && (
          <Button
            color="teal"
            size={btnSize}
            styles={cardBtnStyles}
            style={btnStyle}
            loading={busy === 'arrival'}
            disabled={tenantAtLocation || busy != null}
            onClick={(e) => {
              e.stopPropagation()
              void doReportArrival()
            }}
          >
            {tenantAtLocation ? 'Вы на месте — идёт осмотр' : 'Я на месте, начать осмотр'}
          </Button>
        )}

        {iAmLandlord && !landlordOk && !isReturnRequested && (
          <>
            {(inInspectionPhase || (tenantAtLocation && !tenantReceiptOk)) && (
              <Text size="xs" style={{ color: th.textMuted, marginBottom: 4 }}>
                Идёт осмотр (10 мин). «Подтвердить передачу и подписать акт» станет доступна после подтверждения получения арендатором.
              </Text>
            )}
            {tenantReceiptOk && (
              <Button
                color="green"
                size={btnSize}
                styles={cardBtnStyles}
                style={btnStyle}
                loading={busy === 'transfer'}
                onClick={(e) => {
                  e.stopPropagation()
                  void doLandlordTransfer()
                }}
              >
                Подтвердить передачу и подписать акт
              </Button>
            )}
            {(canLandlordCancelDelivery(deal, meId) || canLandlordCancelPickup(deal, meId)) && (
              <Button
                variant="outline"
                color="red"
                size={btnSize}
                styles={cardBtnStyles}
                style={btnStyle}
                loading={busy === 'cancel'}
                onClick={(e) => {
                  e.stopPropagation()
                  void doCancelRental()
                }}
              >
                {canLandlordCancelPickup(deal, meId) ? 'Отменить бронирование' : 'Отменить сделку'}
              </Button>
            )}
          </>
        )}

        {showTenantInspectionActions && (
          <>
            <Button
              variant="light"
              color="blue"
              size={btnSize}
              styles={cardBtnStyles}
              style={btnStyle}
              loading={busy === 'photo'}
              onClick={(e) => {
                e.stopPropagation()
                inspectionPhotoRef.current?.click()
              }}
            >
              Фото повреждений
            </Button>
            {photoThumbs(inspectionUrls, 'фото осмотра')}
          </>
        )}
        {showTenantConfirmReceipt && (
          <Button
            color="blue"
            size={btnSize}
            styles={cardBtnStyles}
            style={btnStyle}
            loading={busy === 'receive'}
            onClick={(e) => {
              e.stopPropagation()
              void doTenantReceive()
            }}
          >
            Подтвердить получение и подписать акт
          </Button>
        )}

        {iAmTenant && tenantReceiptOk && !landlordOk && !isReturnRequested && (
          <Text size="xs" style={{ color: th.textMuted }}>
            Получение подтверждено. Ожидайте подтверждение передачи от арендодателя.
          </Text>
        )}

        {iAmTenant && canTenantCancelPickup(deal, meId) && !handoverDone && !isReturnRequested && (
          <Button
            variant="outline"
            color="red"
            size={btnSize}
            styles={cardBtnStyles}
            style={btnStyle}
            loading={busy === 'cancel'}
            onClick={(e) => {
              e.stopPropagation()
              void doCancelRental()
            }}
          >
            Отменить бронь
          </Button>
        )}

        {iAmTenant && rentalFullyStarted && deal.status === 'active' && (
          <>
            {!returnFlowStarted ? (
              <Button
                color="orange"
                variant="light"
                size={btnSize}
                styles={cardBtnStyles}
                style={btnStyle}
                onClick={(e) => {
                  e.stopPropagation()
                  setReturnFlowStarted(true)
                }}
              >
                Начать завершение аренды
              </Button>
            ) : (
              <>
                <Button
                  variant="light"
                  color="blue"
                  size={btnSize}
                  styles={cardBtnStyles}
                  style={btnStyle}
                  loading={busy === 'return'}
                  onClick={(e) => {
                    e.stopPropagation()
                    returnPhotoRef.current?.click()
                  }}
                >
                  Прикрепить фото
                </Button>
                {photoThumbs(returnUrls, 'фото возврата')}
                <Button
                  color="orange"
                  size={btnSize}
                  styles={cardBtnStyles}
                  style={btnStyle}
                  loading={busy === 'return'}
                  onClick={(e) => {
                    e.stopPropagation()
                    void doRequestReturn([])
                  }}
                >
                  Завершить аренду и подписать акт
                </Button>
              </>
            )}
          </>
        )}

        {iAmLandlord && isReturnRequested && (
          <>
            <Button
              variant="light"
              color="blue"
              size={btnSize}
              styles={cardBtnStyles}
              style={btnStyle}
              loading={busy === 'return'}
              onClick={(e) => {
                e.stopPropagation()
                landlordReturnPhotoRef.current?.click()
              }}
            >
              Прикрепить фото
            </Button>
            {photoThumbs([...returnUrls, ...landlordReturnUrls], 'фото')}
            <Button
              color="green"
              size={btnSize}
              styles={cardBtnStyles}
              style={btnStyle}
              loading={busy === 'return'}
              onClick={(e) => {
                e.stopPropagation()
                void doAcceptReturn([])
              }}
            >
              Подтвердить передачу и подписать акт
            </Button>
          </>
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
