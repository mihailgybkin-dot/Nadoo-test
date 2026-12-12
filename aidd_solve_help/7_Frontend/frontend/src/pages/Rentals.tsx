import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { Link, useNavigate, useSearchParams } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import i18n from '../i18n'
import { api, useAuth } from '../auth'
import { usePoll } from '../hooks/usePoll'
import { Icon } from '../ui/Icon'
import { Spinner } from '../ui/Spinner'
import { GradientButton } from '../ui/GradientButton'
import { Badge } from '../ui/Badge'
import { RentalCounterpartySection } from '../components/RentalCounterpartySection'
import { RentalHandoverPanel, type RentalHandoverDeal } from '../components/RentalHandoverPanel'
import { DealHistoryPanel } from '../components/DealHistoryPanel'
import { listingPreviewUrl, mediaSrcForDisplay, listingPublicBlurb } from '../lib/rentalPreviewUrl'
import {
  completedMs,
  dealHiddenForUser,
  isActiveRentalParticipation,
  isActiveTabRentalListing,
  isCompletedRentalListing,
  isInactiveRentalListing,
  isRentalDealRow,
  isWaitingForTenant,
  pickActiveRentalDealForListing,
  pickFinishedRentalDealForListing,
  pickLatestRentalDealForListing,
  userParticipatesInRentalDeal,
  userHasInFlightRentalDeal,
  type RentalListingLike,
} from '../lib/rentalDealPick'
import { eqUuid } from '../lib/taskDealPick'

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

type RentalListing = RentalListingLike & {
  title: string
  description?: string
  address?: string
  price_per_period: number
  primary_image_url?: string
  primaryImageUrl?: string
  latitude?: number
  longitude?: number
  completed_at?: string
}

type Deal = RentalHandoverDeal

type Tab = 'active' | 'completed' | 'deleted'

const VALID_TABS = new Set<Tab>(['active', 'completed', 'deleted'])

const LEGACY_TAB_ALIASES: Record<string, Tab> = {
  history: 'completed',
  mine: 'active',
  all: 'active',
}

const IN_FLIGHT_STATUSES = new Set([
  'draft',
  'active',
  'pending_confirmation',
  'return_requested',
])

function tabFromSearch(raw: string | null): Tab {
  const v = (raw ?? '').trim().toLowerCase()
  const mapped = LEGACY_TAB_ALIASES[v] ?? ((v || 'active') as Tab)
  return VALID_TABS.has(mapped) ? mapped : 'active'
}

const TAB_KEYS: Record<Tab, string> = {
  active: 'status.activePlural',
  completed: 'status.completed',
  deleted: 'status.deleted',
}

function uniqListingsById(arr: RentalListing[]): RentalListing[] {
  const m = new Map<string, RentalListing>()
  for (const r of arr) {
    const id = (r.id ?? '').trim().toLowerCase()
    if (!id || m.has(id)) continue
    m.set(id, r)
  }
  return Array.from(m.values())
}

function dealStatusLabel(d: Deal, tr: (k: string) => string): { label: string; tone: Parameters<typeof Badge>[0]['tone'] } {
  const status = (d.status ?? '').trim().toLowerCase()
  if (status === 'active' && !d.first_period_paid_to_landlord) {
    return { label: tr('status.booking'), tone: 'warning' }
  }
  switch (status) {
    case 'active':
      return { label: tr('status.active'), tone: 'info' }
    case 'pending_confirmation':
      return { label: tr('status.confirmation'), tone: 'warning' }
    case 'pending_escrow':
    case 'pending_payment':
      return { label: tr('status.payment'), tone: 'warning' }
    case 'return_requested':
      return { label: tr('status.return'), tone: 'warning' }
    case 'completed':
      return { label: tr('status.completed'), tone: 'success' }
    case 'draft':
      return { label: tr('status.booking'), tone: 'neutral' }
    case 'cancelled':
      return { label: tr('status.cancelled'), tone: 'danger' }
    default:
      return { label: status, tone: 'neutral' }
  }
}

function listingBadgeWhenNoDeal(tab: Tab, t: RentalListing, tr: (k: string) => string): { label: string; tone: Parameters<typeof Badge>[0]['tone'] } {
  if (tab === 'deleted') {
    const ar = (t.archived_reason ?? '').trim().toLowerCase()
    if (ar === 'completed') return { label: tr('status.completed'), tone: 'success' }
    if (ar === 'cancelled') return { label: tr('status.cancelled'), tone: 'danger' }
    return { label: tr('status.hidden'), tone: 'neutral' }
  }
  return { label: tr('status.open'), tone: 'info' }
}

/** Карточка объявления из сделки, пока GET listing ещё не подтянулся (важно для арендатора: mine пустой). */
function listingFromRentalDeal(d: Deal, dealListings: Record<string, RentalListing>, dealTitle: string): RentalListing {
  const lid = (d.rental_listing_id ?? '').trim() || (d.id ?? '').trim()
  const cached = dealListings[lid] ?? dealListings[lid.toLowerCase()]
  const fromDeal = (d.listing_title ?? '').trim()
  const dealStatus = (d.status ?? '').trim().toLowerCase()
  const dealFinished = dealStatus === 'completed' || dealStatus === 'cancelled'
  const finishedReason = dealStatus === 'cancelled' ? 'cancelled' : 'completed'
  const fromDealStatus = (d.listing_status ?? '').trim()
  const fromDealArchived = (d.listing_archived_reason ?? '').trim()
  if (cached?.id && (cached.title ?? '').trim() && cached.title !== dealTitle) {
    // Сделка finished, а кэш ещё «open» (лента до архивации / reopen) — не теряем вкладку «Завершённые».
    if (dealFinished && (cached.listing_status ?? '').trim().toLowerCase() !== 'archived') {
      return {
        ...cached,
        listing_status: fromDealStatus || 'archived',
        archived_reason: fromDealArchived || finishedReason,
        owner_id: cached.owner_id || d.landlord_id,
      }
    }
    return cached
  }
  const price = Number(d.listing_price_per_period ?? 0)
  return {
    id: lid,
    title: fromDeal || cached?.title || dealTitle,
    // Не подставляем total_amount (эскроу с комиссией) вместо тарифа объявления.
    price_per_period: cached?.price_per_period || (price > 0 ? price : 0),
    owner_id: d.landlord_id,
    listing_status:
      cached?.listing_status ||
      fromDealStatus ||
      (dealFinished ? 'archived' : 'open'),
    archived_reason:
      cached?.archived_reason ||
      fromDealArchived ||
      (dealFinished ? finishedReason : undefined),
    primary_image_url: cached?.primary_image_url || d.listing_primary_image_url,
    description: cached?.description,
    completed_at: d.completed_at || cached?.completed_at,
  }
}

function personalRentalPool(
  mine: RentalListing[],
  deals: Deal[],
  dealListings: Record<string, RentalListing>,
  meId: string | null,
  hiddenIds: Set<string>,
): RentalListing[] {
  const out: RentalListing[] = []
  const ids = new Set<string>()
  const push = (r: RentalListing | undefined) => {
    if (!r?.id) return
    const id = r.id.trim().toLowerCase()
    if (ids.has(id)) return
    if (hiddenIds.has(id)) return
    ids.add(id)
    out.push(r)
  }
  for (const r of uniqListingsById(mine)) push(r)
  if (meId) {
    for (const d of deals) {
      if (!isRentalDealRow(d) || !userParticipatesInRentalDeal(d, meId)) continue
      const lid = (d.rental_listing_id ?? '').trim()
      if (!lid) continue
      if (hiddenIds.has(lid.toLowerCase())) continue
      if (dealHiddenForUser(d, meId)) continue
      push(listingFromRentalDeal(d, dealListings, i18n.t('rental.dealTitle')))
    }
  }
  return out.filter((r) => !isInactiveRentalListing(r, meId, deals))
}

function rentalListingHref(r: RentalListing, d: Deal | null, _meId: string | null): string {
  const st = (d?.status ?? '').trim().toLowerCase()
  if (d && ['active', 'draft', 'pending_confirmation', 'return_requested'].includes(st)) {
    return `/app/rentals/active/${d.id}`
  }
  if (d && (st === 'pending_escrow' || st === 'pending_payment')) {
    return `/app/rentals/active/${d.id}`
  }
  return `/app/rentals/${r.id}`
}

export default function Rentals() {
  const { t: tr } = useTranslation()
  const { token } = useAuth()
  const navigate = useNavigate()
  const [params, setParams] = useSearchParams()
  const tabParam = params.get('tab')
  const [tab, setTab] = useState<Tab>(() => tabFromSearch(tabParam))
  const [search, setSearch] = useState(params.get('q') ?? '')

  const [allOpen, setAllOpen] = useState<RentalListing[]>([])
  const [mine, setMine] = useState<RentalListing[]>([])
  const [hiddenMine, setHiddenMine] = useState<RentalListing[]>([])
  const [deals, setDeals] = useState<Deal[]>([])
  const [dealListings, setDealListings] = useState<Record<string, RentalListing>>({})
  const [loading, setLoading] = useState(true)
  const [dataReady, setDataReady] = useState(false)
  const [meId, setMeId] = useState<string | null>(null)
  const [cardDeleteBusyId, setCardDeleteBusyId] = useState<string | null>(null)
  const [cardDeleteError, setCardDeleteError] = useState<string | null>(null)

  useEffect(() => {
    const next = tabFromSearch(tabParam)
    setTab((prev) => (prev === next ? prev : next))
  }, [tabParam])

  /** Возврат с ЮKassa: синхронизация аренды и резерва залога. */
  useEffect(() => {
    if (!token) return
    const dealId = params.get('deal')
    const pay = params.get('pay')
    if (!dealId || (pay !== 'rent' && pay !== 'deposit' && pay !== 'hold_fee' && params.get('stub_payment') !== 'success')) return
    let cancelled = false
    ;(async () => {
      try {
        await api.post(`/v1/deals/${dealId}/card-payment/sync`, {})
        if (pay === 'rent' || pay === 'hold_fee' || !pay) {
          const cont = await api.post<{
            deposit_confirmation_url?: string
            hold_fee_confirmation_url?: string
            activated?: boolean
          }>(`/v1/deals/${dealId}/card-payment/continue`, {})
          if (!cancelled && cont?.hold_fee_confirmation_url) {
            window.location.href = cont.hold_fee_confirmation_url
            return
          }
          if (!cancelled && cont?.deposit_confirmation_url) {
            window.location.href = cont.deposit_confirmation_url
            return
          }
        }
      } catch {
        /* ignore — пользователь увидит статус сделки */
      } finally {
        if (!cancelled) {
          const next = new URLSearchParams(params)
          next.delete('deal')
          next.delete('pay')
          next.delete('stub_payment')
          next.delete('stub_payment_id')
          setParams(next, { replace: true })
        }
      }
    })()
    return () => {
      cancelled = true
    }
  }, [token, params, setParams])

  /** У гостя только лента «Все»; чужие ?tab= из закладок сбрасываем. */
  useEffect(() => {
    if (token) return
    if (tab === 'active' && (tabParam == null || tabParam === '')) return
    setTab('active')
    const p = new URLSearchParams(params)
    if (!p.has('tab')) return
    p.delete('tab')
    setParams(p, { replace: true })
  }, [token, tab, tabParam, params, setParams])

  const loadAll = useCallback(() => {
    const ALL = '?lat_min=35&lat_max=82&lon_min=19&lon_max=180'
    return Promise.all([
      api.get<RentalListing[]>(`/v1/rental-listings${ALL}`).catch(() => []),
      token ? api.get<RentalListing[]>('/v1/users/me/rental-listings').catch(() => []) : Promise.resolve([]),
      token ? api.get<RentalListing[]>('/v1/users/me/rental-listings/hidden').catch(() => []) : Promise.resolve([]),
      token ? api.get<Deal[]>('/v1/deals').catch(() => []) : Promise.resolve([]),
      token ? api.get<{ id: string }>('/v1/users/me').catch(() => null) : Promise.resolve(null),
    ]).then(([openFeed, my, hidden, ds, me]) => {
      setAllOpen(uniqListingsById(Array.isArray(openFeed) ? openFeed : []))
      setMine(uniqListingsById(Array.isArray(my) ? my : []))
      setHiddenMine(uniqListingsById(Array.isArray(hidden) ? hidden : []))
      setDeals(Array.isArray(ds) ? ds.filter((d) => (d.deal_type ?? '').trim().toLowerCase() === 'rental') : [])
      setMeId(me?.id?.trim?.() ? String(me.id).trim() : null)
    })
  }, [token])

  useEffect(() => {
    setLoading(true)
    setDataReady(false)
    loadAll().finally(() => {
      setLoading(false)
      setDataReady(true)
    })
  }, [loadAll])

  usePoll(() => {
    if (!token) return
    void loadAll()
  }, 5000, !!token && dataReady)

  const pendingBookingIds = deals
    .filter((d) => {
      const st = (d.status ?? '').trim().toLowerCase()
      return (st === 'pending_escrow' || st === 'pending_payment')
        && !!meId
        && (d.tenant_id ?? '').replace(/-/g, '').toLowerCase() === meId.replace(/-/g, '').toLowerCase()
    })
    .map((d) => d.id)
    .join(',')
  const sawPendingBooking = useRef(new Set<string>())
  useEffect(() => {
    if (!token || !pendingBookingIds) return
    const ids = pendingBookingIds.split(',').filter(Boolean)
    ids.forEach((id) => sawPendingBooking.current.add(id))
    let stop = false
    const pull = async () => {
      for (const id of ids) {
        try {
          await api.post(`/v1/deals/${id}/deposit`, {})
        } catch {
          /* ещё не оплачено */
        }
      }
      if (!stop) void loadAll()
    }
    void pull()
    const timer = window.setInterval(() => void pull(), 4000)
    return () => {
      stop = true
      window.clearInterval(timer)
    }
  }, [token, pendingBookingIds, loadAll])

  useEffect(() => {
    if (!meId) return
    const me = meId.replace(/-/g, '').toLowerCase()
    for (const d of deals) {
      const tenant = (d.tenant_id ?? '').replace(/-/g, '').toLowerCase()
      if (!tenant || tenant !== me) continue
      if ((d.status ?? '').trim().toLowerCase() === 'active' && sawPendingBooking.current.has(d.id)) {
        sawPendingBooking.current.delete(d.id)
        setTab('active')
        return
      }
    }
  }, [deals, meId, navigate])

  const listingById = useMemo(() => {
    const m = new Map<string, RentalListing>()
    for (const r of [...mine, ...allOpen, ...hiddenMine, ...Object.values(dealListings)]) {
      if (!r?.id) continue
      const id = r.id.trim()
      m.set(id, r)
      m.set(id.toLowerCase(), r)
    }
    return m
  }, [mine, allOpen, hiddenMine, dealListings])

  useEffect(() => {
    if (!token || loading) return
    const needed = deals
      .filter((d) => isRentalDealRow(d))
      .filter((d) =>
        ['draft', 'active', 'pending_confirmation', 'completed', 'cancelled', 'return_requested', 'pending_escrow', 'pending_payment'].includes(
          d.status,
        ),
      )
      .map((d) => (d.rental_listing_id || '').trim())
      .filter(Boolean)
    const known = new Set([...listingById.keys()].map((k) => k.toLowerCase()))
    const missing = Array.from(new Set(needed)).filter((id) => !known.has(id.toLowerCase()))
    if (missing.length === 0) return
    let cancelled = false
    Promise.all(missing.map((id) => api.get<RentalListing>(`/v1/rental-listings/${id}`).catch(() => null)))
      .then((rows) => {
        if (cancelled) return
        const next: Record<string, RentalListing> = {}
        for (const r of rows) {
          if (!r?.id) continue
          const id = r.id.trim()
          next[id] = r
          next[id.toLowerCase()] = r
        }
        if (Object.keys(next).length) setDealListings((prev) => ({ ...prev, ...next }))
      })
      .catch(() => {})
    return () => {
      cancelled = true
    }
  }, [token, loading, deals, listingById])

  const personal = useMemo(() => {
    if (!meId) return []
    const hiddenIds = new Set(hiddenMine.map((r) => (r.id ?? '').trim().toLowerCase()).filter(Boolean))
    const known: Record<string, RentalListing> = { ...dealListings }
    for (const r of [...mine, ...allOpen, ...hiddenMine]) {
      if (!r?.id) continue
      known[r.id.trim()] = r
      known[r.id.trim().toLowerCase()] = r
    }
    return personalRentalPool(mine, deals, known, meId, hiddenIds)
  }, [mine, deals, dealListings, meId, hiddenMine, allOpen])

  const filteredListings = useMemo(() => {
    const q = search.trim().toLowerCase()
    let list: RentalListing[] = []
    if (!token || !meId) {
      list = []
    } else {
      switch (tab) {
        case 'deleted': {
          const known: Record<string, RentalListing> = { ...dealListings }
          for (const r of [...mine, ...allOpen, ...hiddenMine]) {
            if (!r?.id) continue
            known[r.id.trim()] = r
            known[r.id.trim().toLowerCase()] = r
          }
          const hiddenFromDeals = meId
            ? deals
                .filter(
                  (d) =>
                    userParticipatesInRentalDeal(d, meId) &&
                    dealHiddenForUser(d, meId) &&
                    ((d.status ?? '').trim().toLowerCase() === 'completed'
                      || (d.status ?? '').trim().toLowerCase() === 'cancelled'
                      || !!(d.completed_at ?? '').trim()),
                )
                .sort((a, b) => completedMs(b) - completedMs(a))
                .map((d) => listingFromRentalDeal(d, known, i18n.t('rental.dealTitle')))
            : []
          list = uniqListingsById([...hiddenMine, ...hiddenFromDeals])
          break
        }
        case 'completed': {
          const known: Record<string, RentalListing> = { ...dealListings }
          for (const r of [...mine, ...allOpen, ...hiddenMine]) {
            if (!r?.id) continue
            known[r.id.trim()] = r
            known[r.id.trim().toLowerCase()] = r
          }
          const hiddenIds = new Set(
            hiddenMine.map((r) => (r.id ?? '').trim().toLowerCase()).filter(Boolean),
          )
          const fromDeals = deals
            .filter((d) => {
              if (!userParticipatesInRentalDeal(d, meId) || dealHiddenForUser(d, meId)) return false
              const st = (d.status ?? '').trim().toLowerCase()
              return st === 'completed' || st === 'cancelled'
            })
            .filter((d) => {
              const lid = (d.rental_listing_id ?? '').trim().toLowerCase()
              return !lid || !hiddenIds.has(lid)
            })
            .sort((a, b) => completedMs(b) - completedMs(a))
            .map((d) => listingFromRentalDeal(d, known, i18n.t('rental.dealTitle')))
          const fromPersonal = personal.filter((r) => isCompletedRentalListing(r, meId, deals))
          list = uniqListingsById([...fromDeals, ...fromPersonal])
          break
        }
        case 'active':
        default:
          list = personal.filter((r) => isActiveTabRentalListing(r, meId, deals))
          break
      }
    }
    if (!q) return uniqListingsById(list)
    return uniqListingsById(
      list.filter((r) => {
        const title = (r.title ?? '').toLowerCase()
        const desc = (r.description ?? '').toLowerCase()
        return title.includes(q) || desc.includes(q)
      }),
    )
  }, [tab, token, meId, personal, hiddenMine, deals, search, allOpen, dealListings])

  const listingsRows = useMemo(() => {
    if (!meId) return filteredListings
    if (tab === 'completed' || tab === 'deleted') {
      const listingTime = (r: RentalListing) => {
        const mine = deals.filter((d) => {
          if (!eqUuid(d.rental_listing_id, r.id) || !userParticipatesInRentalDeal(d, meId)) return false
          const hidden = dealHiddenForUser(d, meId)
          if (tab === 'deleted' ? !hidden : hidden) return false
          const st = (d.status ?? '').trim().toLowerCase()
          if (tab === 'deleted') {
            return st === 'completed' || st === 'cancelled' || !!(d.completed_at ?? '').trim()
          }
          return st === 'completed' || st === 'cancelled'
        })
        if (mine.length > 0) {
          return Math.max(...mine.map((d) => completedMs(d)))
        }
        const t = Date.parse(r.completed_at ?? '')
        return Number.isFinite(t) ? t : 0
      }
      const out = [...filteredListings]
      out.sort((a, b) => listingTime(b) - listingTime(a))
      return out
    }
    if (tab !== 'active') return filteredListings
    const out = [...filteredListings]
    out.sort((a, b) => {
      const rank = (r: RentalListing) => {
        if (isActiveRentalParticipation(r, meId, deals)) return 0
        if (isWaitingForTenant(r, meId, deals)) return 1
        return 2
      }
      const ra = rank(a)
      const rb = rank(b)
      if (ra !== rb) return ra - rb
      return (b.price_per_period ?? 0) - (a.price_per_period ?? 0)
    })
    return out
  }, [tab, meId, filteredListings, deals])

  const pickTab = (next: Tab) => {
    setTab(next)
    const newParams = new URLSearchParams(params)
    if (next === 'active') newParams.delete('tab')
    else newParams.set('tab', next)
    setParams(newParams, { replace: true })
  }

  const deleteCompletedListing = async (listingId: string, dealId?: string | null) => {
    if (!window.confirm(tr('rentals.deleteConfirm'))) return
    setCardDeleteError(null)
    setCardDeleteBusyId(listingId)
    try {
      const finishedId =
        dealId ||
        pickFinishedRentalDealForListing(deals, listingId, '', meId)?.id ||
        null
      if (finishedId) {
        try {
          await api.post(`/v1/deals/${finishedId}/hide-from-list`, {})
        } catch {
          await api.delete(`/v1/rental-listings/${listingId}`)
        }
      } else {
      await api.delete(`/v1/rental-listings/${listingId}`)
      }
      await loadAll()
    } catch (e) {
      setCardDeleteError(e instanceof Error ? e.message : tr('rentals.deleteFail'))
    } finally {
      setCardDeleteBusyId(null)
    }
  }

  const unpublishActiveListing = async (listingId: string) => {
    if (!window.confirm(tr('rental.unpublishConfirm'))) return
    setCardDeleteError(null)
    setCardDeleteBusyId(listingId)
    try {
      await api.post(`/v1/rental-listings/${listingId}/unpublish`, {})
      await loadAll()
    } catch (e) {
      setCardDeleteError(e instanceof Error ? e.message : tr('rental.unpublishFail'))
    } finally {
      setCardDeleteBusyId(null)
    }
  }

  /** После брони арендатору удобнее сразу вкладка «Активные». */
  useEffect(() => {
    if (!token || !meId || tabParam || loading) return
    if (userHasInFlightRentalDeal(deals, meId) && tab !== 'active') {
      pickTab('active')
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [token, meId, tabParam, loading, deals, tab])

  const visibleTabs: Tab[] = token ? ['active', 'completed', 'deleted'] : []

  const dealForListing = (r: RentalListing): Deal | null => {
    const ownerId = (r.owner_id ?? '').trim()
    const picked =
      tab === 'completed'
        ? pickFinishedRentalDealForListing(deals, r.id, ownerId, meId)
        : tab === 'deleted'
          ? pickFinishedRentalDealForListing(deals, r.id, ownerId, meId, { hidden: true }) ??
          pickLatestRentalDealForListing(deals, r.id, ownerId, meId)
        : pickActiveRentalDealForListing(deals, r.id, ownerId, meId)
    if (!picked) return null
    const full = deals.find((x) => x.id === picked.id)
    return full ? { ...full } : null
  }

  return (
    <div className="px-container-padding pt-3 pb-6 max-w-md mx-auto space-y-md">
      <div className="relative flex items-center glass-panel rounded-card px-md h-14">
        <Icon name="search" size={20} className="text-on-surface-variant mr-sm" />
        <input
          type="text"
          value={search}
          onChange={(e) => setSearch(e.target.value)}
          placeholder={tr('rentals.searchPlaceholder')}
          className="bg-transparent border-none outline-none focus:ring-0 text-sm w-full text-on-surface placeholder:text-on-surface-variant/50"
        />
        {search && (
          <button
            type="button"
            onClick={() => setSearch('')}
            className="text-on-surface-variant text-xl leading-none ml-1"
            aria-label={tr('common.clear')}
          >
            ×
          </button>
        )}
      </div>

      <div className="flex no-scrollbar gap-lg border-b border-outline-variant/30 overflow-x-auto -mx-container-padding px-container-padding">
        {visibleTabs.map((t) => (
          <button
            key={t}
            type="button"
            onClick={() => pickTab(t)}
            className={`pb-md whitespace-nowrap text-xs font-bold uppercase tracking-widest transition-colors ${
              tab === t ? 'text-on-surface neon-border-active' : 'text-on-surface-variant hover:text-on-surface'
            }`}
          >
            {tr(TAB_KEYS[t])}
          </button>
        ))}
      </div>

      {token && (
        <div className="flex items-center justify-end">
          <Link to="/app/listings/rental/create">
            <GradientButton variant="cta" size="sm" leftIcon={<Icon name="add" size={16} />} type="button">
              {tr('rental.newListing')}
            </GradientButton>
          </Link>
        </div>
      )}

      {loading ? (
        <div className="py-10 flex justify-center">
          <Spinner />
        </div>
      ) : listingsRows.length === 0 ? (
        <div className="glass-panel rounded-card p-lg text-center space-y-2">
          <Icon name="vpn_key" size={42} className="text-on-surface-variant/40 mx-auto" />
          <p className="text-sm text-on-surface-variant">
            {!token && tr('rentals.guestHint')}
            {tab === 'active' && tr('rentals.emptyActive')}
            {tab === 'completed' && tr('rentals.emptyCompleted')}
            {tab === 'deleted' && tr('rentals.emptyDeleted')}
          </p>
        </div>
      ) : (
        <section className="space-y-gutter">
          {listingsRows.map((r) => {
            const d = dealForListing(r)
            const status = d ? dealStatusLabel(d, tr) : null
            const noDealBadge = listingBadgeWhenNoDeal(tab, r, tr)
            const preview = mediaSrcForDisplay(listingPreviewUrl(r))
            const href = rentalListingHref(r, d, meId)
            const showHandover =
              tab !== 'deleted' &&
              d &&
              meId &&
              userParticipatesInRentalDeal(d, meId) &&
              IN_FLIGHT_STATUSES.has((d.status ?? '').trim().toLowerCase())
            const showDealHistory =
              tab === 'completed' &&
              d &&
              meId &&
              userParticipatesInRentalDeal(d, meId) &&
              ((d.status ?? '').trim().toLowerCase() === 'completed' || !!(d.completed_at ?? '').trim())

            const canUnpublish =
              tab === 'active' &&
              Boolean(meId && eqUuid(r.owner_id, meId) && isWaitingForTenant(r, meId, deals))
            const dailyRate = Number(r.price_per_period ?? 0)
            const hourlyRate = parseHourlyRateFromDesc(r.description)

            return (
              <article key={r.id} className="glass-panel glow-cyan rounded-card p-3 flex flex-col gap-2.5">
                <div className="flex justify-between items-start gap-2.5">
                  <div className="flex gap-2.5 min-w-0 flex-1">
                    <div className="w-14 h-14 rounded-lg overflow-hidden shrink-0 border border-outline-variant/30 bg-surface-container-highest flex items-center justify-center">
                      {preview ? (
                        <img src={preview} alt="" className="w-full h-full object-cover" />
                      ) : (
                        <Icon name="vpn_key" size={24} className="text-secondary" />
                      )}
                    </div>
                    <div className="min-w-0 flex-1">
                      <h3 className="headline font-bold text-sm leading-snug text-on-surface line-clamp-2">{r.title}</h3>
                      {listingPublicBlurb(r.description) ? (
                        <p className="text-xs text-on-surface-variant line-clamp-1 mt-0.5">{listingPublicBlurb(r.description)}</p>
                      ) : null}
                    </div>
                  </div>
                  {canUnpublish ? (
                    <button
                      type="button"
                      onClick={() => navigate(href)}
                      className="bg-primary/20 text-primary font-bold text-xs px-3 py-1.5 rounded-lg shrink-0 active:scale-95 transition-all hover:bg-primary/30"
                    >
                      Подробнее
                    </button>
                  ) : status ? (
                    <Badge tone={status.tone}>{status.label}</Badge>
                  ) : (
                    <Badge tone={noDealBadge.tone}>{noDealBadge.label}</Badge>
                  )}
                </div>
                <div className="flex justify-between items-center gap-2 pt-0.5">
                  <div className="flex flex-col min-w-0">
                    <span className="text-[10px] text-on-surface-variant uppercase tracking-wider">
                      {tr('rental.price')}
                    </span>
                    <div className="flex flex-wrap items-baseline gap-x-2.5 gap-y-0.5">
                      <span className="headline text-lg font-extrabold text-secondary leading-tight">
                        {dailyRate.toLocaleString('ru-RU')} ₽
                        <span className="text-on-surface-variant text-[10px] font-normal uppercase ml-1">
                          /{tr('rental.dayUnit')}
                        </span>
                      </span>
                      {hourlyRate > 0 && (
                        <span className="headline text-sm font-bold text-secondary/85 leading-tight">
                          {hourlyRate.toLocaleString('ru-RU')} ₽
                          <span className="text-on-surface-variant text-[10px] font-normal uppercase ml-1">
                            /{tr('rental.hourUnit')}
                          </span>
                        </span>
                      )}
                    </div>
                  </div>
                  {canUnpublish ? (
                    <button
                      type="button"
                      disabled={cardDeleteBusyId === r.id}
                      onClick={(e) => {
                        e.stopPropagation()
                        void unpublishActiveListing(r.id)
                      }}
                      className="px-3 py-1.5 rounded-lg bg-warning/15 border border-warning/30 text-warning text-[11px] font-bold uppercase tracking-wider shrink-0 active:scale-[0.98] disabled:opacity-60"
                      aria-label={tr('rental.unpublish')}
                    >
                      {cardDeleteBusyId === r.id ? '…' : tr('rental.unpublish')}
                    </button>
                  ) : (
                    <button
                      type="button"
                      onClick={() => navigate(href)}
                      className="bg-primary/20 text-primary font-bold text-xs px-3 py-1.5 rounded-lg shrink-0 active:scale-95 transition-all hover:bg-primary/30"
                    >
                      Подробнее
                    </button>
                  )}
                </div>

                {(showHandover || showDealHistory) && d && (
                  <div className="flex flex-col gap-3" onClick={(e) => e.stopPropagation()}>
                    {showHandover && (
                      <>
                    <RentalCounterpartySection deal={d} meId={meId} listingId={r.id} variant="card" />
                    <RentalHandoverPanel deal={d} meId={meId} onRefresh={loadAll} variant="card" listingAddress={r.address} />
                      </>
                    )}
                    {showDealHistory && <DealHistoryPanel dealId={d.id} variant="card" />}
                  </div>
                )}

                {tab === 'completed' &&
                  meId &&
                  (eqUuid(r.owner_id, meId) || (d && userParticipatesInRentalDeal(d, meId))) && (
                  <div className="flex flex-wrap gap-2 pt-1" onClick={(e) => e.stopPropagation()}>
                    {eqUuid(r.owner_id, meId) && (
                    <button
                      type="button"
                      onClick={() => navigate(`/app/listings/rental/create?republish=${encodeURIComponent(r.id)}`)}
                      className="px-3 py-2 rounded-lg bg-primary/20 border border-primary/35 text-primary text-[11px] font-bold uppercase tracking-widest active:scale-[0.98]"
                    >
                      Опубликовать повторно
                    </button>
                    )}
                    <button
                      type="button"
                      disabled={cardDeleteBusyId === r.id}
                      onClick={() => void deleteCompletedListing(r.id, d?.id)}
                      className="px-3 py-2 rounded-lg bg-danger/15 border border-danger/30 text-danger text-[11px] font-bold uppercase tracking-widest active:scale-[0.98] disabled:opacity-60"
                    >
                      {cardDeleteBusyId === r.id ? '…' : tr('common.delete')}
                    </button>
                  </div>
                )}

                {tab === 'deleted' && meId && eqUuid(r.owner_id, meId) && (
                  <div className="flex flex-wrap gap-2 pt-1 justify-end" onClick={(e) => e.stopPropagation()}>
                    <button
                      type="button"
                      disabled={cardDeleteBusyId === r.id}
                      onClick={() => void deleteCompletedListing(r.id)}
                      className="w-10 h-10 rounded-lg bg-danger/15 border border-danger/30 text-danger flex items-center justify-center active:scale-[0.98] disabled:opacity-60"
                      aria-label={tr('common.delete')}
                      title={tr('common.delete')}
                    >
                      {cardDeleteBusyId === r.id ? '…' : <Icon name="delete" size={20} />}
                    </button>
                  </div>
                )}
              </article>
            )
          })}
        </section>
      )}

      {cardDeleteError && (
        <div className="glass-panel rounded-card p-md text-sm text-danger border border-danger/30">
          {cardDeleteError}
        </div>
      )}

      {!token && (
        <div className="glass-panel rounded-card p-md text-center text-sm text-on-surface-variant">
          Войдите, чтобы арендовать или сдавать вещи.
          <Link to="/app/auth/register-request" className="block mt-2 text-primary font-bold">
            Зарегистрироваться →
          </Link>
        </div>
      )}
    </div>
  )
}
