import { eqUuid } from './taskDealPick'

export type RentalDealLike = {
  id: string
  status: string
  deal_type?: string
  rental_listing_id?: string
  tenant_id?: string
  landlord_id?: string
  started_at?: string
  completed_at?: string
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
  if (eqUuid(meId, ownerId)) {
    const asLandlord = related.filter((d) => eqUuid(d.landlord_id, meId))
    if (asLandlord.length > 0) return asLandlord
    return related.filter((d) => eqUuid(d.landlord_id, ownerId))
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

/** Вкладка «Активные»: сделка в работе или опубликованное объявление без арендатора. */
export function isActiveTabRentalListing(
  t: RentalListingLike,
  meId: string,
  deals: RentalDealLike[],
): boolean {
  if (isCompletedRentalListing(t, meId, deals)) return false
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

export function isCompletedRentalListing(
  t: RentalListingLike,
  meId: string | null,
  deals: RentalDealLike[],
): boolean {
  if (isInactiveRentalListing(t, meId, deals)) return false
  const ownerId = (t.owner_id ?? '').trim()
  const latest = pickLatestRentalDealForListing(deals, t.id, ownerId, meId)
  if (normStatus(latest?.status) === 'completed') return true
  const st = (t.listing_status ?? '').trim().toLowerCase()
  const ar = (t.archived_reason ?? '').trim().toLowerCase()
  return st === 'archived' && ar === 'completed'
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
