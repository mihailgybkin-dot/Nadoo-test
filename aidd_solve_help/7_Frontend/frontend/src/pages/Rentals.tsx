import { useCallback, useEffect, useMemo, useState } from 'react'
import { Link, useNavigate, useSearchParams } from 'react-router-dom'
import { api, useAuth } from '../auth'
import { usePoll } from '../hooks/usePoll'
import { Icon } from '../ui/Icon'
import { Spinner } from '../ui/Spinner'
import { GradientButton } from '../ui/GradientButton'
import { Badge } from '../ui/Badge'
import { RentalCounterpartySection } from '../components/RentalCounterpartySection'
import { RentalHandoverPanel, type RentalHandoverDeal } from '../components/RentalHandoverPanel'
import { listingPreviewUrl, mediaSrcForDisplay } from '../lib/rentalPreviewUrl'
import {
  isActiveRentalParticipation,
  isActiveTabRentalListing,
  isCompletedRentalListing,
  isInactiveRentalListing,
  isRentalDealRow,
  isWaitingForTenant,
  pickActiveRentalDealForListing,
  pickLatestRentalDealForListing,
  userParticipatesInRentalDeal,
  userHasInFlightRentalDeal,
  type RentalListingLike,
} from '../lib/rentalDealPick'
import { eqUuid } from '../lib/taskDealPick'

type RentalListing = RentalListingLike & {
  title: string
  description?: string
  price_per_period: number
  primary_image_url?: string
  primaryImageUrl?: string
  latitude?: number
  longitude?: number
}

type Deal = RentalHandoverDeal

type Tab = 'active' | 'completed' | 'deleted'

const VALID_TABS = new Set<Tab>(['active', 'completed', 'deleted'])

const LEGACY_TAB_ALIASES: Record<string, Tab> = {
  history: 'completed',
  mine: 'active',
  all: 'active',
}

const IN_FLIGHT_STATUSES = new Set(['draft', 'active', 'pending_confirmation', 'return_requested'])

function tabFromSearch(raw: string | null): Tab {
  const v = (raw ?? '').trim().toLowerCase()
  const mapped = LEGACY_TAB_ALIASES[v] ?? ((v || 'active') as Tab)
  return VALID_TABS.has(mapped) ? mapped : 'active'
}

const TAB_LABELS: Record<Tab, string> = {
  active: 'Активные',
  completed: 'Завершено',
  deleted: 'Удаленные',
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

function dealStatusLabel(d: Deal): { label: string; tone: Parameters<typeof Badge>[0]['tone'] } {
  const status = (d.status ?? '').trim().toLowerCase()
  if (status === 'active' && !d.first_period_paid_to_landlord) {
    return { label: 'Бронь', tone: 'warning' }
  }
  switch (status) {
    case 'active':
      return { label: 'Активно', tone: 'info' }
    case 'pending_confirmation':
      return { label: 'Подтверждение', tone: 'warning' }
    case 'return_requested':
      return { label: 'Возврат', tone: 'warning' }
    case 'completed':
      return { label: 'Завершено', tone: 'success' }
    case 'draft':
      return { label: 'Бронь', tone: 'neutral' }
    case 'cancelled':
      return { label: 'Отменено', tone: 'danger' }
    default:
      return { label: status, tone: 'neutral' }
  }
}

function listingBadgeWhenNoDeal(tab: Tab, t: RentalListing): { label: string; tone: Parameters<typeof Badge>[0]['tone'] } {
  if (tab === 'deleted') {
    const ar = (t.archived_reason ?? '').trim().toLowerCase()
    if (ar === 'completed') return { label: 'Завершено', tone: 'success' }
    if (ar === 'cancelled') return { label: 'Отменено', tone: 'danger' }
    return { label: 'Скрыто', tone: 'neutral' }
  }
  return { label: 'Открыто', tone: 'info' }
}

/** Карточка объявления из сделки, пока GET listing ещё не подтянулся (важно для арендатора: mine пустой). */
function listingFromRentalDeal(d: Deal, dealListings: Record<string, RentalListing>): RentalListing {
  const lid = (d.rental_listing_id ?? '').trim()
  const cached = dealListings[lid] ?? dealListings[lid.toLowerCase()]
  if (cached?.id) return cached
  const frozen = Number(d.total_amount ?? 0)
  return {
    id: lid,
    title: 'Аренда по сделке',
    price_per_period: frozen > 0 ? frozen : 0,
    owner_id: d.landlord_id,
    listing_status: 'active',
  }
}

function personalRentalPool(
  mine: RentalListing[],
  deals: Deal[],
  dealListings: Record<string, RentalListing>,
  meId: string | null,
): RentalListing[] {
  const out: RentalListing[] = []
  const ids = new Set<string>()
  const push = (r: RentalListing | undefined) => {
    if (!r?.id) return
    const id = r.id.trim().toLowerCase()
    if (ids.has(id)) return
    ids.add(id)
    out.push(r)
  }
  for (const r of uniqListingsById(mine)) push(r)
  if (meId) {
    for (const d of deals) {
      if (!isRentalDealRow(d) || !userParticipatesInRentalDeal(d, meId)) continue
      const lid = (d.rental_listing_id ?? '').trim()
      if (!lid) continue
      push(listingFromRentalDeal(d, dealListings))
    }
  }
  return out.filter((r) => !isInactiveRentalListing(r, meId, deals))
}

function rentalListingHref(r: RentalListing, _d: Deal | null, _meId: string | null): string {
  return `/app/rentals/${r.id}`
}

export default function Rentals() {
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
      setDeals(Array.isArray(ds) ? ds.filter((d) => d.deal_type === 'rental') : [])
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
        ['draft', 'active', 'pending_confirmation', 'completed', 'cancelled', 'return_requested'].includes(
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

  const personal = useMemo(
    () => (meId ? personalRentalPool(mine, deals, dealListings, meId) : []),
    [mine, deals, dealListings, meId],
  )

  const filteredListings = useMemo(() => {
    const q = search.trim().toLowerCase()
    let list: RentalListing[] = []
    if (!token || !meId) {
      list = []
    } else {
      switch (tab) {
        case 'deleted':
          list = hiddenMine
          break
        case 'completed':
          list = personal.filter((r) => isCompletedRentalListing(r, meId, deals))
          break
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
  }, [tab, token, meId, personal, hiddenMine, deals, search, allOpen])

  const listingsRows = useMemo(() => {
    if (tab !== 'active' || !meId) return filteredListings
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

  const deleteCompletedListing = async (listingId: string) => {
    if (!window.confirm('Удалить объявление? Оно переместится во вкладку «Удаленные».')) return
    setCardDeleteError(null)
    setCardDeleteBusyId(listingId)
    try {
      await api.delete(`/v1/rental-listings/${listingId}`)
      await loadAll()
      pickTab('deleted')
    } catch (e) {
      setCardDeleteError(e instanceof Error ? e.message : 'Не удалось удалить объявление')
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
      tab === 'active'
        ? pickActiveRentalDealForListing(deals, r.id, ownerId, meId)
        : pickActiveRentalDealForListing(deals, r.id, ownerId, meId) ??
          pickLatestRentalDealForListing(deals, r.id, ownerId, meId)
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
          placeholder="Поиск аренды..."
          className="bg-transparent border-none outline-none focus:ring-0 text-sm w-full text-on-surface placeholder:text-on-surface-variant/50"
        />
        {search && (
          <button
            type="button"
            onClick={() => setSearch('')}
            className="text-on-surface-variant text-xl leading-none ml-1"
            aria-label="Очистить"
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
            {TAB_LABELS[t]}
          </button>
        ))}
      </div>

      {token && (
        <div className="flex items-center justify-end">
          <Link to="/app/listings/rental/create">
            <GradientButton variant="cta" size="sm" leftIcon={<Icon name="add" size={16} />} type="button">
              Разместить объявление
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
            {!token && 'Войдите, чтобы видеть свои аренды. Каталог на карте доступен без регистрации.'}
            {tab === 'active' && 'Нет активных аренд, сделок в работе и опубликованных объявлений.'}
            {tab === 'completed' && 'Нет завершённых сделок и архивных объявлений с исходом «завершено».'}
            {tab === 'deleted' && 'Нет удалённых объявлений.'}
          </p>
        </div>
      ) : (
        <section className="space-y-gutter">
          {listingsRows.map((r) => {
            const d = dealForListing(r)
            const status = d ? dealStatusLabel(d) : null
            const noDealBadge = listingBadgeWhenNoDeal(tab, r)
            const preview = mediaSrcForDisplay(listingPreviewUrl(r))
            const href = rentalListingHref(r, d, meId)
            const showHandover =
              tab !== 'deleted' &&
              d &&
              meId &&
              userParticipatesInRentalDeal(d, meId) &&
              IN_FLIGHT_STATUSES.has((d.status ?? '').trim().toLowerCase())

            return (
              <article key={r.id} className="glass-panel glow-cyan rounded-card p-md flex flex-col gap-md">
                <div className="flex justify-between items-start gap-md">
                  <div className="flex gap-md min-w-0 flex-1">
                    <div className="w-16 h-16 rounded-lg overflow-hidden shrink-0 border border-outline-variant/30 bg-surface-container-highest flex items-center justify-center">
                      {preview ? (
                        <img src={preview} alt="" className="w-full h-full object-cover" />
                      ) : (
                        <Icon name="vpn_key" size={28} className="text-secondary" />
                      )}
                    </div>
                    <div className="min-w-0 flex-1">
                      <h3 className="headline font-bold text-base text-on-surface line-clamp-2">{r.title}</h3>
                      {r.description?.trim() && (
                        <p className="text-xs text-on-surface-variant line-clamp-2 mt-1">{r.description.split('\n')[0]}</p>
                      )}
                    </div>
                  </div>
                  {status ? (
                    <Badge tone={status.tone}>{status.label}</Badge>
                  ) : (
                    <Badge tone={noDealBadge.tone}>{noDealBadge.label}</Badge>
                  )}
                </div>
                <div className="flex justify-between items-center pt-xs">
                  <div className="flex flex-col">
                    <span className="text-[10px] text-on-surface-variant uppercase tracking-wider">
                      {d && !d.first_period_paid_to_landlord && d.status === 'active' ? 'Заморожено' : 'Цена'}
                    </span>
                    <span className="headline text-xl font-extrabold text-secondary">
                      {d && Number(d.total_amount ?? 0) > 0 && !d.first_period_paid_to_landlord
                        ? Number(d.total_amount).toLocaleString('ru-RU')
                        : Number(r.price_per_period ?? 0).toLocaleString('ru-RU')}{' '}
                      ₽
                      <span className="text-on-surface-variant text-[10px] font-normal uppercase ml-1">
                        {d && Number(d.total_amount ?? 0) > 0 && !d.first_period_paid_to_landlord
                          ? 'эскроу'
                          : '/день'}
                      </span>
                    </span>
                  </div>
                  <button
                    type="button"
                    onClick={() => navigate(href)}
                    className="bg-primary/20 text-primary font-bold text-xs px-lg py-sm rounded-lg active:scale-95 transition-all hover:bg-primary/30"
                  >
                    Подробнее
                  </button>
                </div>

                {showHandover && d && (
                  <div className="flex flex-col gap-3" onClick={(e) => e.stopPropagation()}>
                    <RentalCounterpartySection deal={d} meId={meId} listingId={r.id} variant="card" />
                    <RentalHandoverPanel deal={d} meId={meId} onRefresh={loadAll} variant="card" />
                  </div>
                )}

                {tab === 'active' &&
                  meId &&
                  eqUuid(r.owner_id, meId) &&
                  isWaitingForTenant(r, meId, deals) && (
                  <div className="flex flex-wrap gap-2 pt-1" onClick={(e) => e.stopPropagation()}>
                    <button
                      type="button"
                      disabled={cardDeleteBusyId === r.id}
                      onClick={() => void deleteCompletedListing(r.id)}
                      className="px-3 py-2 rounded-lg bg-danger/15 border border-danger/30 text-danger text-[11px] font-bold uppercase tracking-widest active:scale-[0.98] disabled:opacity-60"
                    >
                      {cardDeleteBusyId === r.id ? '…' : 'Удалить'}
                    </button>
                  </div>
                )}

                {tab === 'completed' &&
                  meId &&
                  eqUuid(r.owner_id, meId) &&
                  isCompletedRentalListing(r, meId, deals) && (
                  <div className="flex flex-wrap gap-2 pt-1" onClick={(e) => e.stopPropagation()}>
                    <button
                      type="button"
                      onClick={() => navigate(`/app/listings/rental/create?republish=${encodeURIComponent(r.id)}`)}
                      className="px-3 py-2 rounded-lg bg-primary/20 border border-primary/35 text-primary text-[11px] font-bold uppercase tracking-widest active:scale-[0.98]"
                    >
                      Опубликовать повторно
                    </button>
                    <button
                      type="button"
                      disabled={cardDeleteBusyId === r.id}
                      onClick={() => void deleteCompletedListing(r.id)}
                      className="px-3 py-2 rounded-lg bg-danger/15 border border-danger/30 text-danger text-[11px] font-bold uppercase tracking-widest active:scale-[0.98] disabled:opacity-60"
                    >
                      {cardDeleteBusyId === r.id ? '…' : 'Удалить'}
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
