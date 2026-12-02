/** Ответ GET /v1/wallet/card (основной способ из ЛК). */
export type WalletPrimaryCardDto = {
  attached?: boolean
  last4?: string
  kind?: string
  is_primary?: boolean
}

export type WalletPayRail = 'card' | 'sbp'

function normalizeLast4(raw: string | undefined | null): string {
  if (!raw) return ''
  const d = String(raw).replace(/\D/g, '')
  return d.length >= 4 ? d.slice(-4) : ''
}

/**
 * Дефолт оплаты брони/задания = основной способ в кошельке.
 * СБП как primary → sbp; иначе карта (если есть last4) или sbp.
 * @param cardLast4Fallback — last4 любой привязанной карты (если primary = СБП, для переключения на карту).
 */
export function payMethodFromPrimaryWallet(
  c: WalletPrimaryCardDto | null | undefined,
  cardLast4Fallback?: string | null,
): {
  payMethod: WalletPayRail
  cardLast4: string | null
} {
  const fallback = normalizeLast4(cardLast4Fallback) || null
  if (!c?.attached) {
    return { payMethod: 'sbp', cardLast4: fallback }
  }
  const kind = (c.kind ?? '').trim().toLowerCase()
  const last4 = normalizeLast4(c.last4) || null
  if (kind === 'sbp') {
    return { payMethod: 'sbp', cardLast4: last4 || fallback }
  }
  if (last4) {
    return { payMethod: 'card', cardLast4: last4 }
  }
  return { payMethod: 'sbp', cardLast4: fallback }
}
