/** Тариф Paygine и маржа Nadoo (синхрон с PaygineFeeMath). СБП на входе без минимума. */

const CARD_IN = 0.026
const SBP_IN = 0.01
const CARD_OUT = 0.01
const SBP_OUT = 0.01
const UL_OUT = 0.005
const CARD_OUT_MIN = 30
const GUEST = 0.05
const HOST = 0.1
const USN_TAX = 0.06
const MIN_AFTER_TAX = 1

function roundMoney(x: number): number {
  return Math.round(x * 100) / 100
}

function sbpOutCost(amount: number): number {
  return roundMoney(Math.max(0, amount) * SBP_OUT)
}

function ulOutCost(amount: number): number {
  return roundMoney(Math.max(0, amount) * UL_OUT)
}

function usnTax(amount: number): number {
  return roundMoney(Math.max(0, amount) * USN_TAX)
}

export type DepositSplitQuote = {
  landlord: number
  tenant: number
  fee: number
  viaSbp: boolean
}

/** Синхрон с PaygineFeeMath.depositSplitCost. */
export function depositSplitQuote(deposit: number, penalty: number, card: boolean): DepositSplitQuote {
  const dep = roundMoney(Math.max(0, deposit))
  const keep = roundMoney(Math.min(dep, Math.max(0, penalty)))
  const remainder = roundMoney(Math.max(0, dep - keep))
  if (!card || keep <= 0 || remainder <= 0) {
    return { landlord: keep, tenant: remainder, fee: 0, viaSbp: !card && remainder > 0 }
  }
  const reserved = cardOutCost(dep)
  const byCard = coverDepositSplit(keep, remainder, reserved, true)
  if (byCard.tenant > 0) return byCard
  return coverDepositSplit(keep, remainder, reserved, false)
}

function coverDepositSplit(penalty: number, remainder: number, reserved: number, cardRemainder: boolean): DepositSplitQuote {
  let fee = 0
  for (let i = 0; i < 12; i++) {
    const tenant = roundMoney(Math.max(0, remainder - fee))
    const second = tenant <= 0 ? 0 : cardRemainder ? cardOutCost(tenant) : sbpOutCost(tenant)
    const extra = roundMoney(Math.max(0, cardOutCost(penalty) + second - reserved))
    const need = roundMoney(extra + ulOutCost(fee) + usnTax(fee))
    if (cardRemainder && need > remainder) {
      return { landlord: penalty, tenant: 0, fee: remainder, viaSbp: false }
    }
    if (fee + 0.001 >= need && tenant > 0) {
      return { landlord: penalty, tenant, fee, viaSbp: !cardRemainder }
    }
    fee = roundMoney(Math.min(need, remainder))
  }
  const tenant = roundMoney(Math.max(0, remainder - fee))
  if (cardRemainder && tenant <= 0) {
    return { landlord: penalty, tenant: 0, fee: remainder, viaSbp: false }
  }
  return { landlord: penalty, tenant, fee, viaSbp: !cardRemainder }
}

export function cardOutCost(amount: number): number {
  return Math.max(CARD_OUT_MIN, roundMoney(Math.max(0, amount) * CARD_OUT))
}

export function rentalMargin(opts: {
  service: number
  depositInPiggy?: number
  holdFee?: number
  cardIn: boolean
  cardOutToLandlord?: boolean
  cardOutDepositRefund?: boolean
}): number {
  const s = roundMoney(Math.max(0, opts.service))
  const d = roundMoney(Math.max(0, opts.depositInPiggy ?? 0))
  const h = roundMoney(Math.max(0, opts.holdFee ?? 0))
  const guest = roundMoney(s * GUEST)
  const host = roundMoney(s * HOST)
  const payer = roundMoney(s + guest + d + h)
  const revenue = roundMoney(guest + host + h)
  const fl = Math.max(0, roundMoney(s - host))
  const inCost = roundMoney(payer * (opts.cardIn ? CARD_IN : SBP_IN))
  const outFl = fl <= 0 ? 0 : opts.cardOutToLandlord ? cardOutCost(fl) : roundMoney(fl * SBP_OUT)
  const outDep = d <= 0 ? 0 : opts.cardOutDepositRefund ? cardOutCost(d) : roundMoney(d * SBP_OUT)
  const outIp = roundMoney(revenue * UL_OUT)
  return roundMoney(revenue - inCost - outFl - outDep - outIp)
}

/** Доплата, чтобы после банка и налога 6% осталось не меньше 1 ₽. card=true — вход и выход картой. */
export function lossCover(opts: {
  productRevenue: number
  payerBase: number
  payouts: number[]
  card: boolean
}): number {
  let surcharge = 0
  for (let i = 0; i < 24; i++) {
    const payer = roundMoney(opts.payerBase + surcharge)
    const revenue = roundMoney(opts.productRevenue + surcharge)
    const inn = roundMoney(payer * (opts.card ? CARD_IN : SBP_IN))
    let outs = 0
    for (const raw of opts.payouts) {
      const amount = roundMoney(Math.max(0, raw))
      if (amount <= 0) continue
      outs += opts.card ? cardOutCost(amount) : roundMoney(amount * SBP_OUT)
    }
    const tax = roundMoney(revenue * USN_TAX)
    const need = roundMoney(inn + roundMoney(outs) + roundMoney(revenue * UL_OUT) + tax + MIN_AFTER_TAX)
    if (revenue + 0.001 >= need) return roundMoney(surcharge)
    surcharge = roundMoney(surcharge + (need - revenue))
  }
  return roundMoney(surcharge)
}

export function rentalPayQuote(service: number, deposit = 0, holdFee = 0, card = false): number {
  const guest = roundMoney(Math.max(0, service) * GUEST)
  const host = roundMoney(Math.max(0, service) * HOST)
  const payerBase = roundMoney(service + guest + deposit + holdFee)
  const cover = lossCover({
    productRevenue: roundMoney(guest + host + holdFee),
    payerBase,
    payouts: deposit > 0 ? [Math.max(0, roundMoney(service - host)), deposit] : [Math.max(0, roundMoney(service - host))],
    card,
  })
  return roundMoney(payerBase + cover)
}

/** Доплата сверх аренды+сервисного сбора: комиссия банка-партнёра (lossCover). Не меняет формулу списания. */
export function rentalBankPartnerFee(service: number, deposit = 0, holdFee = 0, card = false): number {
  const guest = roundMoney(Math.max(0, service) * GUEST)
  const payerBase = roundMoney(service + guest + deposit + holdFee)
  return roundMoney(Math.max(0, rentalPayQuote(service, deposit, holdFee, card) - payerBase))
}

/** Сумма списания залога + сбор на шаге акта (отдельно от брони периода). */
export function depositHandoverQuote(deposit: number, card = false): { holdFee: number; charge: number } {
  const dep = roundMoney(Math.max(0, deposit))
  const holdFee = dep > 0 ? Math.max(49, roundMoney(dep * 0.045)) : 0
  const payerBase = roundMoney(dep + holdFee)
  const cover = lossCover({
    productRevenue: holdFee,
    payerBase,
    payouts: dep > 0 ? [dep] : [],
    card,
  })
  return { holdFee: roundMoney(holdFee + cover), charge: roundMoney(payerBase + cover) }
}

export function taskPayQuote(reward: number, card = false): number {
  const guest = roundMoney(Math.max(0, reward) * GUEST)
  const host = roundMoney(Math.max(0, reward) * HOST)
  const payerBase = roundMoney(reward + guest)
  const cover = lossCover({
    productRevenue: roundMoney(guest + host),
    payerBase,
    payouts: [Math.max(0, roundMoney(reward - host))],
    card,
  })
  return roundMoney(payerBase + cover)
}

export function familyPayQuote(reward: number, card = false): number {
  const fee = roundMoney(Math.max(0, reward) * 0.06)
  const payerBase = roundMoney(reward + fee)
  const cover = lossCover({
    productRevenue: fee,
    payerBase,
    payouts: [roundMoney(Math.max(0, reward))],
    card,
  })
  return roundMoney(payerBase + cover)
}

/** Автопродление часа/суток: та же надбавка, что у аренды без залога. */
export function rentalRenewalQuote(period: number, card = false): number {
  return taskPayQuote(period, card)
}

/** Карта на входе, если маржа при выплатах ФЛ по СБП ≥ 0. СБП всегда можно. */
export function cardPayInAllowed(service: number, depositInPiggy = 0, holdFee = 0): boolean {
  return rentalMargin({
    service,
    depositInPiggy,
    holdFee,
    cardIn: true,
    cardOutToLandlord: false,
    cardOutDepositRefund: false,
  }) >= 0
}

export const CARD_PAYOUT_MIN_RUB = 3000
