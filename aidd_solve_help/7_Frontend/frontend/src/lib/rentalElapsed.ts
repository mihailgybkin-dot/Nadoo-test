/** Длина периода аренды в мс (почасовая / посуточная). */
export function rentalPeriodMs(rentalPeriodMode: string | undefined): number {
  return rentalPeriodMode === 'hourly' ? 3600000 : 86400000
}

/** Прошедшее время в текущем оплаченном периоде (от начала периода до now), если известен следующий платёж. */
export function rentalElapsedInCurrentPeriodMs(
  rentalNextChargeAt: string | undefined,
  rentalPeriodMode: string | undefined,
): number {
  if (!rentalNextChargeAt) return 0
  const end = new Date(rentalNextChargeAt).getTime()
  if (!Number.isFinite(end)) return 0
  const periodMs = rentalPeriodMs(rentalPeriodMode)
  const start = end - periodMs
  return Math.max(0, Date.now() - start)
}

/** Формат Ч:ММ:СС для нарастающего таймера аренды. */
export function formatHms(ms: number): string {
  if (ms <= 0) return '0:00:00'
  const s = Math.floor(ms / 1000)
  const h = Math.floor(s / 3600)
  const m = Math.floor((s % 3600) / 60)
  const sec = s % 60
  return `${h}:${String(m).padStart(2, '0')}:${String(sec).padStart(2, '0')}`
}

export type RentalTimingDeal = {
  rental_next_charge_at?: string
  rental_period_mode?: string
  /** Аренда «идёт» по времени только после обоих актов (получение + передача). */
  first_period_paid_to_landlord?: boolean
  landlord_handover_confirmed_at?: string
  tenant_receipt_confirmed_at?: string
  started_at?: string
}

export function rentalHasStarted(deal: RentalTimingDeal): boolean {
  if (deal.first_period_paid_to_landlord === true) return true
  const a = (deal.landlord_handover_confirmed_at ?? '').trim()
  const b = (deal.tenant_receipt_confirmed_at ?? '').trim()
  return a.length > 0 && b.length > 0
}

/**
 * Время активной аренды считается после обоих актов передачи. До этого — 0.
 * Якорь — время актов: rental_next_charge_at сдвигается при ретраях выплаты
 * (например «через минуту») и давал ложные «23:59…» сразу после старта.
 */
export function rentalActiveElapsedMs(deal: RentalTimingDeal): number {
  if (!rentalHasStarted(deal)) return 0
  const t1 = Date.parse(deal.landlord_handover_confirmed_at ?? '')
  const t2 = Date.parse(deal.tenant_receipt_confirmed_at ?? '')
  const start = Math.max(
    Number.isFinite(t1) ? t1 : 0,
    Number.isFinite(t2) ? t2 : 0,
  )
  if (start > 0) return Math.max(0, Date.now() - start)
  if (deal.rental_next_charge_at) {
    return rentalElapsedInCurrentPeriodMs(deal.rental_next_charge_at, deal.rental_period_mode)
  }
  return 0
}

/** Оставшееся время до следующего автосписания (для подсказки). */
export function rentalRemainingToNextChargeMs(rentalNextChargeAt: string | undefined): number {
  if (!rentalNextChargeAt) return 0
  const end = new Date(rentalNextChargeAt).getTime()
  if (!Number.isFinite(end)) return 0
  return Math.max(0, end - Date.now())
}

/** Оставшееся время бесплатной брони (обратный отсчёт до booking_free_until_at). */
export function bookingCountdownRemainingMs(bookingFreeUntilAt: string | undefined): number {
  if (!bookingFreeUntilAt) return 0
  const end = new Date(bookingFreeUntilAt).getTime()
  if (!Number.isFinite(end)) return 0
  return Math.max(0, end - Date.now())
}

/** Формат оставшегося времени (часы:мин:сек), для обратного отсчёта брони. */
export function formatCountdownMs(ms: number): string {
  return formatHms(ms)
}

/** Окно бесплатной брони / прибытия: 60 минут. */
export const RENTAL_BOOKING_MS = 60 * 60 * 1000
/** Бесплатная отмена: строго 10 минут от старта оплаты, не сдвигается при продлении брони. */
export const RENTAL_FREE_CANCEL_MS = 10 * 60 * 1000

/** Старт часов брони: оплата (booking_free_until − 60 мин) или started_at. */
export function rentalBookingStartMs(deal: {
  started_at?: string
  booking_free_until_at?: string
}): number {
  const until = deal.booking_free_until_at ? Date.parse(deal.booking_free_until_at) : NaN
  if (Number.isFinite(until)) return until - RENTAL_BOOKING_MS
  const started = deal.started_at ? Date.parse(deal.started_at) : NaN
  return Number.isFinite(started) ? started : NaN
}

/**
 * Старт окна бесплатной отмены (10 мин) — только момент оплаты/старта сделки.
 * Нельзя брать booking_free_until − 60: при продлении времени на дорогу «бесплатная отмена» снова оживает.
 */
export function rentalFreeCancelStartMs(deal: {
  started_at?: string
  booking_free_until_at?: string
}): number {
  const started = deal.started_at ? Date.parse(deal.started_at) : NaN
  if (Number.isFinite(started)) return started
  return rentalBookingStartMs(deal)
}

export function rentalFreeCancelRemainingMs(deal: {
  started_at?: string
  booking_free_until_at?: string
}): number {
  const start = rentalFreeCancelStartMs(deal)
  if (!Number.isFinite(start)) return 0
  return Math.max(0, start + RENTAL_FREE_CANCEL_MS - Date.now())
}

/** Стабильный слот под Ч:ММ:СС, чтобы блок не прыгал при смене цифр. */
export const COUNTDOWN_TABULAR_CLASS =
  'tabular-nums font-mono inline-block min-w-[8ch] text-left'
