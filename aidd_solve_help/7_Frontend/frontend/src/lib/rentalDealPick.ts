import { eqUuid } from './taskDealPick'

export type RentalDealLike = {
  id: string
  status: string
  deal_type?: string
  rental_listing_id?: string
  tenant_id?: string
  landlord_id?: string
  customer_id?: string
  executor_id?: string
  started_at?: string
  completed_at?: string
  hidden_from_landlord_list?: boolean | string
  hidden_from_tenant_list?: boolean | string
}

const IN_FLIGHT = new Set(['draft', 'active', 'pending_confirmation', 'return_requested'])

function normStatus(s: string | undefined | null): string {
  return (s ?? '').trim().toLowerCase()
}

function startedMs(d: RentalDealLike): number {
  const s = d.started_at?.trim()
  if (!s) return 0
  const t = Date.parse(s)
  return Number.isFinite(t) ? t : 0
}

function flagOn(v: boolean | string | undefined | null): boolean {
  return v === true || v === 'true' || v === '1'
}

export function completedMs(d: RentalDealLike): number {
  const s = d.completed_at?.trim()
  if (s) {
    const t = Date.parse(s)
    if (Number.isFinite(t)) return t
  }
  return startedMs(d)
}

/** Завершённая сделка скрыта текущим пользователем из своих списков. */
export function dealHiddenForUser(d: RentalDealLike, meId: string | null): boolean {
  if (!meId) return false
  if (
    (eqUuid(d.landlord_id, meId) || eqUuid(d.customer_id, meId)) &&
    flagOn(d.hidden_from_landlord_list)
  ) {
    return true
  }
  if (
    (eqUuid(d.tenant_id, meId) || eqUuid(d.executor_id, meId)) &&
    flagOn(d.hidden_from_tenant_list)
  ) {
    return true
  }
  return false
}

function isFinishedRentalDeal(d: RentalDealLike): boolean {
  const st = normStatus(d.status)
  return st === 'completed' || st === 'cancelled' || !!(d.completed_at ?? '').trim()
}

/** Завершённая сделка по объявлению для текущей вкладки (видимая или уже скрытая). */
export function pickFinishedRentalDealForListing(
  deals: RentalDealLike[],
  listingId: string,
  ownerId: string,
  meId: string | null,
  opts?: { hidden?: boolean },
): RentalDealLike | null {
  const related = relatedRentalDeals(deals, listingId, ownerId, meId)
  const wantHidden = opts?.hidden === true
  const pool = related.filter((d) => {
    if (!isFinishedRentalDeal(d)) return false
    if (!meId) return !wantHidden
    const hid = dealHiddenForUser(d, meId)
    return wantHidden ? hid : !hid
  })
  if (pool.length === 0) return null
  const completedOnly = pool.filter((d) => normStatus(d.status) === 'completed')
  const use = completedOnly.length > 0 ? completedOnly : pool
  return use.reduce<RentalDealLike | null>(
    (best, d) => (!best || completedMs(d) >= completedMs(best) ? d : best),
    null,
  )
}

export function isRentalDealRow(d: Pick<RentalDealLike, 'deal_type' | 'rental_listing_id'>): boolean {
  return (d.deal_type ?? '').trim().toLowerCase() === 'rental' && !!(d.rental_listing_id?.trim())
}

function relatedRentalDeals(
  deals: RentalDealLike[],
  listingId: string,
  ownerId: string,
  meId: string | null,
): RentalDealLike[] {
  let related = deals.filter((d) => eqUuid(d.rental_listing_id, listingId) && isRentalDealRow(d))
  if (related.length === 0 || !meId) return related
  const effectiveOwner =
    (ownerId ?? '').trim() ||
    related.map((d) => (d.landlord_id ?? '').trim()).find((id) => id.length > 0) ||
    ''
  if (eqUuid(meId, effectiveOwner)) {
    const asLandlord = related.filter((d) => eqUuid(d.landlord_id, meId))
    if (asLandlord.length > 0) return asLandlord
    return related.filter((d) => eqUuid(d.landlord_id, effectiveOwner))
  }
  const asTenant = related.filter((d) => eqUuid(d.tenant_id, meId))
  if (asTenant.length > 0) return asTenant
  return related
}

export function pickLatestRentalDealForListing(
  deals: RentalDealLike[],
  listingId: string,
  ownerId: string,
  meId: string | null,
): RentalDealLike | null {
  const related = relatedRentalDeals(deals, listingId, ownerId, meId)
  if (related.length === 0) return null
  return related.reduce<RentalDealLike | null>(
    (best, d) => (!best ? d : startedMs(d) >= startedMs(best) ? d : best),
    null,
  )
}

export function pickActiveRentalDealForListing(
  deals: RentalDealLike[],
  listingId: string,
  ownerId: string,
  meId: string | null,
): RentalDealLike | null {
  const related = relatedRentalDeals(deals, listingId, ownerId, meId)
  const inFlight = related.filter((d) => IN_FLIGHT.has(normStatus(d.status)))
  if (inFlight.length === 0) return null
  return inFlight.reduce<RentalDealLike | null>(
    (best, d) => (!best ? d : startedMs(d) >= startedMs(best) ? d : best),
    null,
  )
}

export type RentalListingLike = {
  id: string
  owner_id?: string
  listing_status?: string
  archived_reason?: string
}

export function isInactiveRentalListing(
  t: RentalListingLike,
  meId: string | null,
  deals: RentalDealLike[],
): boolean {
  const st = (t.listing_status ?? '').trim().toLowerCase()
  const ar = (t.archived_reason ?? '').trim().toLowerCase()
  const ownerId = (t.owner_id ?? '').trim()
  if (st === 'archived' && ar === 'cancelled') {
    const latest = pickLatestRentalDealForListing(deals, t.id, ownerId, meId)
    const dst = normStatus(latest?.status)
    if (!latest || dst === 'cancelled') return true
  }
  return false
}

/** Объявление арендодателя без активной сделки — ждёт арендатора. */
export function isWaitingForTenant(
  t: RentalListingLike,
  meId: string,
  deals: RentalDealLike[],
): boolean {
  if (!eqUuid(t.owner_id, meId)) return false
  if (isInactiveRentalListing(t, meId, deals)) return false
  const st = (t.listing_status ?? '').trim().toLowerCase()
  if (st === 'archived') return false
  const ownerId = (t.owner_id ?? '').trim()
  const latest = pickLatestRentalDealForListing(deals, t.id, ownerId, meId)
  if (normStatus(latest?.status) === 'completed') return false
  const active = pickActiveRentalDealForListing(deals, t.id, ownerId, meId)
  return !active
}

/** Вкладка «Активные»: сделка в работе или опубликованное объявление без арендатора.
 * Не режем по «есть cancelled/completed в истории» — иначе после отмены и reopen карточка пропадает из Активных. */
export function isActiveTabRentalListing(
  t: RentalListingLike,
  meId: string,
  deals: RentalDealLike[],
): boolean {
  return isActiveRentalParticipation(t, meId, deals) || isWaitingForTenant(t, meId, deals)
}

export function isActiveRentalParticipation(
  t: RentalListingLike,
  meId: string,
  deals: RentalDealLike[],
): boolean {
  if (isInactiveRentalListing(t, meId, deals)) return false
  const ownerId = (t.owner_id ?? '').trim()
  const active = pickActiveRentalDealForListing(deals, t.id, ownerId, meId)
  return !!(active && userParticipatesInRentalDeal(active, meId))
}

function isFinishedVisibleStatus(status: string | undefined | null): boolean {
  const st = normStatus(status)
  return st === 'completed' || st === 'cancelled'
}

export function isCompletedRentalListing(
  t: RentalListingLike,
  meId: string | null,
  deals: RentalDealLike[],
): boolean {
  if (isInactiveRentalListing(t, meId, deals)) return false
  const ownerId = (t.owner_id ?? '').trim()
  if (meId) {
    const related = deals.filter(
      (d) =>
        isRentalDealRow(d) &&
        eqUuid(d.rental_listing_id, t.id) &&
        userParticipatesInRentalDeal(d, meId) &&
        isFinishedVisibleStatus(d.status),
    )
    if (related.some((d) => !dealHiddenForUser(d, meId))) return true
    if (related.length > 0) return false
  } else {
    const latest = pickLatestRentalDealForListing(deals, t.id, ownerId, meId)
    if (latest && isFinishedVisibleStatus(latest.status)) return true
  }
  const st = (t.listing_status ?? '').trim().toLowerCase()
  const ar = (t.archived_reason ?? '').trim().toLowerCase()
  return st === 'archived' && (ar === 'completed' || ar === 'cancelled')
}

export function userParticipatesInRentalDeal(d: RentalDealLike, meId: string): boolean {
  return eqUuid(d.landlord_id, meId) || eqUuid(d.tenant_id, meId)
}

export function userHasInFlightRentalDeal(deals: RentalDealLike[], meId: string): boolean {
  return deals.some(
    (d) =>
      isRentalDealRow(d) &&
      userParticipatesInRentalDeal(d, meId) &&
      IN_FLIGHT.has(normStatus(d.status)),
  )
}
