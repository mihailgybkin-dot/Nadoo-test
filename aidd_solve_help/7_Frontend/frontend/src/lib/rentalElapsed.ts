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
  started_at?: string
}

/**
 * Время активной аренды считается только после обоих актов передачи
 * (первый период ушёл арендодателю). До этого — 0.
 */
export function rentalActiveElapsedMs(deal: RentalTimingDeal): number {
  if (!deal.first_period_paid_to_landlord) return 0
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
