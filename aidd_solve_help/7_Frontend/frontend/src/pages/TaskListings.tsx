import { useCallback, useEffect, useMemo, useState } from 'react'
import { Link, useNavigate, useSearchParams } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { api, useAuth, type ApiRequestError } from '../auth'
import { usePoll } from '../hooks/usePoll'
import { Icon } from '../ui/Icon'
import { Spinner } from '../ui/Spinner'
import { GradientButton } from '../ui/GradientButton'
import { Badge } from '../ui/Badge'
import { ExecutorChoiceTimerStrip } from '../components/ExecutorChoiceTimerStrip'
import { TaskCounterpartySection } from '../components/TaskCounterpartySection'
import { TaskDealPanel, type TaskDeal as TaskDealFull, isTaskDeal } from '../components/TaskDealPanel'
import { DealReviewModal } from '../components/DealReviewModal'
import { formatExecutorSelectionCountdown, shouldShowCustomerExecutorChoice } from '../lib/taskMeta'
import {
  eqUuid,
  pickDealForTaskListing,
  pickHistoricTaskDealForViewer,
  pickLatestTaskDealForListing,
  type DealSummaryLike,
} from '../lib/taskDealPick'
import { completedMs, dealHiddenForUser } from '../lib/rentalDealPick'
import { fetchUserProfiles, type UserProfile } from '../lib/userProfile'
import {
  ProfileRatingInline,
  PublicUserAvatar,
  profileFullName,
} from '../components/PublicUserMini'

type TaskListing = {
  id: string
  description: string
  reward_amount: number
  latitude?: number
  longitude?: number
  primary_image_url?: string
  primaryImageUrl?: string
  due_at?: string | null
  child_friendly?: boolean
  min_age?: number | null
  customer_id?: string
  listing_status?: string
  archived_reason?: string
  executor_selection_deadline_at?: string | null
  /** С бэкенда (`/v1/users/me/task-listings`): заказчик должен выбрать исполнителя. */
  pending_customer_review?: boolean
  /** С бэкенда (`/v1/users/me/responded-task-listings`): исполнитель ждёт выбора. */
  pending_responder_review?: boolean
  task_response_count?: number
  not_selected_executor?: boolean
}

type TaskDeal = DealSummaryLike & {
  task_completion_photo_urls?: string[]
  task_travel_started_at?: string
  task_travel_free_until_at?: string
  task_executor_reported_arrival_at?: string
  task_execution_started_at?: string
  task_travel_extension_requested_at?: string
  task_travel_extension_total_minutes?: number
}

type Tab = 'mine' | 'active' | 'completed' | 'deleted'

const VALID_TABS = new Set<Tab>(['mine', 'active', 'completed', 'deleted'])

/** Старые ссылки ?tab=responses / ?tab=family / ?tab=all */
const LEGACY_TAB_ALIASES: Record<string, Tab> = {
  responses: 'active',
  mine: 'active',
  family: 'active',
  all: 'active',
}

function tabFromSearch(raw: string | null): Tab {
  const v = (raw ?? '').trim().toLowerCase()
  const mapped = LEGACY_TAB_ALIASES[v] ?? ((v || 'active') as Tab)
  if (mapped === 'mine') return 'active'
  return VALID_TABS.has(mapped) ? mapped : 'active'
}

const TAB_KEYS: Record<Tab, string> = {
  mine: 'status.activePlural',
  active: 'status.activePlural',
  completed: 'status.completed',
  deleted: 'status.deleted',
}

/** Сделки с исполнителем в работе — мини-панель TaskDealPanel. */
const EXECUTION_DEAL_STATUSES = ['draft', 'active', 'pending_confirmation', 'pending_payment'] as const
/** Любой «живой» статус сделки по заданию (вкл. холд публикации guaranteed). */
const IN_FLIGHT_DEAL_STATUSES = [
  ...EXECUTION_DEAL_STATUSES,
  'guaranteed',
  'pending_escrow',
] as const

function uniqById(arr: TaskListing[]): TaskListing[] {
  const m = new Map<string, TaskListing>()
  for (const x of arr) m.set(x.id, x)
  return Array.from(m.values())
}

function isInactiveListing(t: TaskListing, meId: string | null, deals: TaskDeal[]): boolean {
  if (t.not_selected_executor === true) return true
  const st = (t.listing_status ?? '').trim().toLowerCase()
  const ar = (t.archived_reason ?? '').trim().toLowerCase()
  if (st === 'archived' && ar === 'cancelled') {
    const cid = (t.customer_id ?? '').trim()
    const latest = pickLatestTaskDealForListing(deals, t.id, cid, meId)
    const dst = (latest?.status ?? '').trim().toLowerCase()
    if (!latest || dst === 'cancelled') return true
  }
  return false
}

function personalListings(
  mine: TaskListing[],
  responded: TaskListing[],
  dealTaskListings: Record<string, TaskListing>,
  meId: string | null,
  deals: TaskDeal[],
): TaskListing[] {
  return uniqById([...mine, ...responded, ...Object.values(dealTaskListings)]).filter(
    (t) => !isInactiveListing(t, meId, deals),
  )
}

function isActiveListing(
  t: TaskListing,
  meId: string,
  deals: TaskDeal[],
  respondedIdSet: Set<string>,
): boolean {
  if (isInactiveListing(t, meId, deals)) return false
  const ls = (t.listing_status ?? '').trim().toLowerCase()
  // Неоплаченная публикация / архив — не «активные» (иначе висят фантомы вроде «выгулять собачку»).
  if (ls === 'archived' || ls === 'pending_payment') return false
  const cid = (t.customer_id ?? '').trim()
  const latest = pickLatestTaskDealForListing(deals, t.id, cid, meId)
  const dst = (latest?.status ?? '').trim().toLowerCase()
  if (dst === 'pending_escrow') return false
  if (IN_FLIGHT_DEAL_STATUSES.includes(dst as (typeof IN_FLIGHT_DEAL_STATUSES)[number])) return true
  if (dst === 'completed') return false
  // Отменённая сделка при живом объявлении — карточка остаётся в «Активных» (reopen / выбор),
  // а сама отмена также видна во «Завершённых».
  if (dst === 'cancelled') {
    return ls === 'open' || ls === 'pending_selection' || ls === 'active' || !ls
  }
  if (respondedIdSet.has(t.id) && (ls === 'open' || ls === 'pending_selection' || ls === 'active')) return true
  if (eqUuid(t.customer_id, meId)) {
    // Открытые объявления заказчика (в т.ч. без откликов) — во «Активных», без отдельной вкладки.
    return ls === 'open' || ls === 'pending_selection' || ls === 'active'
  }
  return false
}

function isFinishedTaskDealStatus(status: string | undefined | null): boolean {
  const st = (status ?? '').trim().toLowerCase()
  return st === 'completed' || st === 'cancelled'
}

function isCompletedListing(t: TaskListing, meId: string | null, deals: TaskDeal[]): boolean {
  if (isInactiveListing(t, meId, deals)) return false
  const cid = (t.customer_id ?? '').trim()
  const visibleFinished = deals.some((d) => {
    if (!eqUuid(d.task_listing_id, t.id)) return false
    if (!isFinishedTaskDealStatus(d.status)) return false
    if (meId && dealHiddenForUser(d, meId)) return false
    return true
  })
  if (visibleFinished) return true
  const latest = pickLatestTaskDealForListing(deals, t.id, cid, meId)
  if (isFinishedTaskDealStatus(latest?.status)) {
    if (meId && latest && dealHiddenForUser(latest, meId)) return false
    return true
  }
  const st = (t.listing_status ?? '').trim().toLowerCase()
  const ar = (t.archived_reason ?? '').trim().toLowerCase()
  if (st === 'archived' && (ar === 'completed' || ar === 'cancelled')) {
    if (meId && deals.some((d) => eqUuid(d.task_listing_id, t.id) && dealHiddenForUser(d, meId))) {
      return false
    }
    return true
  }
  return false
}

function taskTitle(description: string | null | undefined, fallback: string): string {
  const raw = description == null ? '' : String(description)
  return (raw || '').split('\n')[0].replace(/^Название:\s*/i, '').trim() || fallback
}

function listingBadgeWhenNoDeal(tab: Tab, t: TaskListing, tr: (k: string) => string): { label: string; tone: Parameters<typeof Badge>[0]['tone'] } {
  if (tab === 'deleted') {
    const ar = (t.archived_reason ?? '').trim().toLowerCase()
    if (ar === 'completed') return { label: tr('status.completed'), tone: 'success' }
    if (ar === 'cancelled') return { label: tr('status.cancelled'), tone: 'danger' }
    return { label: tr('status.hidden'), tone: 'neutral' }
  }
  return { label: tr('status.open'), tone: 'info' }
}

function dealStatusLabel(status: string, tr: (k: string) => string): { label: string; tone: Parameters<typeof Badge>[0]['tone'] } {
  switch (status) {
    case 'active': return { label: tr('status.active'), tone: 'info' }
    case 'pending_confirmation': return { label: tr('status.confirmation'), tone: 'warning' }
    case 'pending_payment': return { label: tr('status.payment'), tone: 'warning' }
    case 'completed': return { label: tr('status.completed'), tone: 'success' }
    case 'draft': return { label: tr('status.draft'), tone: 'neutral' }
    case 'cancelled': return { label: tr('status.cancelled'), tone: 'danger' }
    default: return { label: status, tone: 'neutral' }
  }
}

export default function TaskListings() {
  const { t: tr } = useTranslation()
  const { token } = useAuth()
  const navigate = useNavigate()
  const [params, setParams] = useSearchParams()
  const initialTab = tabFromSearch(params.get('tab'))
  const [tab, setTab] = useState<Tab>(initialTab)
  const [search, setSearch] = useState(params.get('q') ?? '')
  const tabParam = params.get('tab')
  const [allOpen, setAllOpen] = useState<TaskListing[]>([])
  const [mine, setMine] = useState<TaskListing[]>([])
  const [hiddenMine, setHiddenMine] = useState<TaskListing[]>([])
  const [responded, setResponded] = useState<TaskListing[]>([])
  const [deals, setDeals] = useState<TaskDeal[]>([])
  // Задания, подтянутые по сделкам (важно для исполнителя: объявление может быть вне bbox или не попасть в responded).
  const [dealTaskListings, setDealTaskListings] = useState<Record<string, TaskListing>>({})
  const [meId, setMeId] = useState<string | null>(null)
  const [loading, setLoading] = useState(true)
  const [dataReady, setDataReady] = useState(false)
  const [listingChatsById, setListingChatsById] = useState<Record<string, { chat_id: string; responder_id: string }[]>>({})
  const [responderProfiles, setResponderProfiles] = useState<Record<string, UserProfile>>({})
  const [selectionClock, setSelectionClock] = useState(() => Date.now())
  const [selectingExecutor, setSelectingExecutor] = useState<string | null>(null)
  const [selectionBarError, setSelectionBarError] = useState<string | null>(null)
  const [executorWithdrawBusyId, setExecutorWithdrawBusyId] = useState<string | null>(null)
  const [executorWithdrawErr, setExecutorWithdrawErr] = useState<string | null>(null)
  const [reviewOpen, setReviewOpen] = useState(false)
  const [reviewDealId, setReviewDealId] = useState<string | null>(null)
  const [reviewTargetId, setReviewTargetId] = useState<string | null>(null)
  /** Детальный GET задания — надёжный `executor_selection_deadline_at` для таймера в списке. */
  const [listingSelectionExtras, setListingSelectionExtras] = useState<
    Record<string, Partial<Pick<TaskListing, 'executor_selection_deadline_at' | 'listing_status'>>>
  >({})
  const [cardDeleteBusyId, setCardDeleteBusyId] = useState<string | null>(null)
  const [cardDeleteError, setCardDeleteError] = useState<string | null>(null)

  useEffect(() => {
    const next = tabFromSearch(tabParam)
    setTab((prev) => (prev === next ? prev : next))
  }, [tabParam])

  /** Гость: только подсказка войти (каталог заданий — на карте). */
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
      api.get<TaskListing[]>(`/v1/task-listings${ALL}`).catch(() => []),
      token ? api.get<TaskListing[]>('/v1/users/me/task-listings').catch(() => []) : Promise.resolve([]),
      token ? api.get<TaskListing[]>('/v1/users/me/responded-task-listings').catch(() => []) : Promise.resolve([]),
      token ? api.get<TaskDeal[]>('/v1/deals').catch(() => []) : Promise.resolve([]),
      token ? api.get<{ id: string }>('/v1/users/me').catch(() => null) : Promise.resolve(null),
      token ? api.get<TaskListing[]>('/v1/users/me/task-listings/hidden').catch(() => []) : Promise.resolve([]),
    ]).then(([all, my, resp, ds, me, hidden]) => {
      setAllOpen(all)
      setMine(my)
      setResponded(resp)
      setDeals(Array.isArray(ds) ? ds.filter((d) => isTaskDeal(d as TaskDealFull)) : [])
      setMeId(me?.id?.trim?.() ? String(me.id).trim() : null)
      setHiddenMine(Array.isArray(hidden) ? hidden : [])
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

  const refreshDeals = async () => {
    if (!token) return
    try {
      const ds = await api.get<TaskDeal[]>('/v1/deals')
      setDeals(Array.isArray(ds) ? ds.filter((d) => isTaskDeal(d as TaskDealFull)) : [])
    } catch {
      /* ignore */
    }
  }

  const openExecutorChatWithCustomer = async (listingId: string) => {
    if (!token || !meId) return
    try {
      const chat = await api.post<{ id: string }>('/v1/chats', {
        task_listing_id: listingId,
        responder_id: meId,
      })
      if (chat?.id) navigate(`/app/chats/${chat.id}`)
    } catch {
      /* ignore */
    }
  }

  const withdrawExecutorResponse = async (listingId: string) => {
    if (!token) return
    if (!window.confirm(tr('tasks.withdrawConfirm'))) return
    setExecutorWithdrawBusyId(listingId)
    setExecutorWithdrawErr(null)
    try {
      await api.post('/v1/chats/withdraw-task-response', { task_listing_id: listingId })
      const [my, resp, ds] = await Promise.all([
        api.get<TaskListing[]>('/v1/users/me/task-listings').catch(() => []),
        api.get<TaskListing[]>('/v1/users/me/responded-task-listings').catch(() => []),
        api.get<TaskDeal[]>('/v1/deals').catch(() => []),
      ])
      setMine(Array.isArray(my) ? my : [])
      setResponded(Array.isArray(resp) ? resp : [])
      setDeals(Array.isArray(ds) ? ds.filter((d) => isTaskDeal(d as TaskDealFull)) : [])
    } catch (e) {
      const ae = e as ApiRequestError
      if (ae.status === 409) {
        setExecutorWithdrawErr(tr('tasks.withdrawHasDeal'))
      } else if (ae.status === 404) {
        setExecutorWithdrawErr(tr('tasks.withdrawNotFound'))
      } else {
        setExecutorWithdrawErr(e instanceof Error ? e.message : tr('tasks.withdrawFail'))
      }
    } finally {
      setExecutorWithdrawBusyId(null)
    }
  }

  const respondedIdSet = useMemo(() => new Set(responded.map((t) => t.id)), [responded])

  // Если есть сделки по заданиям, но самих объявлений нет в наших списках (bbox/отклики),
  // подтягиваем карточки по ID. Иначе исполнитель вообще не видит активное задание.
  useEffect(() => {
    if (!token) return
    if (loading) return
    const needed = deals
      .filter((d) =>
        ['draft', 'active', 'pending_confirmation', 'pending_payment', 'completed', 'cancelled'].includes(
          (d.status ?? '').trim().toLowerCase(),
        ),
      )
      .map((d) => (d.task_listing_id || '').trim())
      .filter(Boolean)

    if (needed.length === 0) return

    const known = new Set<string>([
      ...allOpen.map((t) => t.id),
      ...mine.map((t) => t.id),
      ...hiddenMine.map((t) => t.id),
      ...responded.map((t) => t.id),
      ...Object.keys(dealTaskListings),
    ])

    const missing = Array.from(new Set(needed)).filter((id) => !known.has(id))
    if (missing.length === 0) return

    let cancelled = false
    Promise.all(missing.map((id) => api.get<TaskListing>(`/v1/task-listings/${id}`).catch(() => null)))
      .then((rows) => {
        if (cancelled) return
        const next: Record<string, TaskListing> = {}
        for (const t of rows) {
          if (t && t.id) next[t.id] = t
        }
        if (Object.keys(next).length === 0) return
        setDealTaskListings((prev) => ({ ...prev, ...next }))
      })
      .catch(() => {})
    return () => { cancelled = true }
  }, [token, loading, deals, allOpen, mine, hiddenMine, responded, dealTaskListings])

  const filtered = useMemo(() => {
    const q = search.trim().toLowerCase()
    const personal =
      token && meId ? personalListings(mine, responded, dealTaskListings, meId, deals) : []
    const list: TaskListing[] = (() => {
      switch (tab) {
        case 'mine':
        case 'active':
          return meId ? personal.filter((t) => isActiveListing(t, meId, deals, respondedIdSet)) : []
        case 'deleted':
          return hiddenMine
        case 'completed': {
          const completed = personal.filter((t) => isCompletedListing(t, meId, deals))
          const listingTime = (listingId: string) => {
            let best = 0
            for (const d of deals) {
              if (!eqUuid(d.task_listing_id, listingId)) continue
              if (d.status !== 'completed' && d.status !== 'cancelled') continue
              if (meId && dealHiddenForUser(d, meId)) continue
              best = Math.max(best, completedMs(d))
            }
            return best
          }
          completed.sort((a, b) => listingTime(b.id) - listingTime(a.id))
          return completed
        }
        default:
          return meId ? personal.filter((t) => isActiveListing(t, meId, deals, respondedIdSet)) : []
      }
    })()
    if (!q) return list
    return list.filter((t) => {
      const desc = t.description ?? ''
      return taskTitle(desc, tr('task.fallbackTitle')).toLowerCase().includes(q) || desc.toLowerCase().includes(q)
    })
  }, [tab, token, allOpen, mine, hiddenMine, responded, deals, search, dealTaskListings, meId, respondedIdSet])

  /** Заказчик: нужен список откликов для выбора исполнителя. Берём из «Мои», а не из текущей вкладки — иначе на «Активных» карточка пропадает и таймер не показывается. */
  const customerSelectionListingIds = useMemo(() => {
    if (!meId) return [] as string[]
    const ids: string[] = []
    for (const t of mine) {
      const tm: TaskListing = { ...t, ...(listingSelectionExtras[t.id] ?? {}) }
      const cid = tm.customer_id?.trim()
      if (!cid || !eqUuid(cid, meId)) continue
      const pendingReview = tm.pending_customer_review === true
      const chooseParsed = shouldShowCustomerExecutorChoice(tm.description ?? '', tm.listing_status)
      if (!pendingReview && !chooseParsed) continue
      const deal = pickDealForTaskListing(deals, tm.id, cid, meId, { listingStatus: tm.listing_status })
      if (deal) continue
      ids.push(tm.id)
    }
    return ids
  }, [mine, deals, meId, listingSelectionExtras])

  const customerNeedsSelectionIds = useMemo(
    () => new Set(customerSelectionListingIds),
    [customerSelectionListingIds],
  )

  /** Карточки «нужно выбрать исполнителя» из «Мои» — показываем сверху и на других вкладках, иначе таймер не виден. */
  const listingsForDisplay = useMemo(() => {
    const base = filtered
    if (tab === 'deleted') return base
    const q = search.trim().toLowerCase()
    const idSet = new Set(base.map((t) => t.id))
    const prepend: TaskListing[] = []
    for (const t of mine) {
      if (!customerNeedsSelectionIds.has(t.id)) continue
      if (idSet.has(t.id)) continue
      prepend.push(t)
    }
    if (!prepend.length) return base
    if (!q) return [...prepend, ...base]
    const matches = (t: TaskListing) => {
      const desc = t.description ?? ''
      return taskTitle(desc, tr('task.fallbackTitle')).toLowerCase().includes(q) || desc.toLowerCase().includes(q)
    }
    const filteredPrepend = prepend.filter(matches)
    return filteredPrepend.length ? [...filteredPrepend, ...base] : base
  }, [tab, filtered, mine, customerNeedsSelectionIds, search])

  /** Исполнитель ждёт выбора заказчика — смотрим отклики (responded), не только текущую вкладку. */
  const executorWaitingListingIds = useMemo(() => {
    if (!meId || !token) return [] as string[]
    const ids: string[] = []
    for (const t of responded) {
      const tm: TaskListing = { ...t, ...(listingSelectionExtras[t.id] ?? {}) }
      const cid = tm.customer_id?.trim()
      if (!cid || eqUuid(cid, meId)) continue
      const pendingReview = tm.pending_responder_review === true
      const chooseParsed = shouldShowCustomerExecutorChoice(tm.description ?? '', tm.listing_status)
      if (!pendingReview && !chooseParsed) continue
      const taken = deals.some(
        (deal) =>
          eqUuid(deal.task_listing_id, t.id) &&
          eqUuid(deal.executor_id, meId) &&
          deal.status !== 'cancelled',
      )
      if (!taken) ids.push(t.id)
    }
    return ids
  }, [responded, meId, token, deals, listingSelectionExtras])

  /** На «Активных»: срочные карточки сверху. */
  const listingsRows = useMemo(() => {
    if (tab !== 'active' || !token || !meId) return listingsForDisplay
    const execWait = new Set(executorWaitingListingIds)
    const isActiveRow = (t: TaskListing) => {
      if (customerNeedsSelectionIds.has(t.id)) return true
      if (execWait.has(t.id)) return true
      const cid = (t.customer_id ?? '').trim()
      const latest = pickLatestTaskDealForListing(deals, t.id, cid, meId)
      const st = (latest?.status ?? '').trim().toLowerCase()
      return ['draft', 'active', 'pending_confirmation', 'pending_payment'].includes(st)
    }
    const out = [...listingsForDisplay]
    out.sort((a, b) => {
      const da = isActiveRow(a) ? 0 : 1
      const db = isActiveRow(b) ? 0 : 1
      if (da !== db) return da - db
      return (b.reward_amount ?? 0) - (a.reward_amount ?? 0)
    })
    return out
  }, [tab, token, meId, listingsForDisplay, executorWaitingListingIds, customerNeedsSelectionIds, deals])

  const listingIdsForDeadlineFetch = useMemo(() => {
    const s = new Set<string>([...customerSelectionListingIds, ...executorWaitingListingIds])
    return Array.from(s)
  }, [customerSelectionListingIds, executorWaitingListingIds])

  useEffect(() => {
    if (!token || listingIdsForDeadlineFetch.length === 0) return
    let cancelled = false
    void Promise.all(
      listingIdsForDeadlineFetch.map((id) =>
        api.get<TaskListing>(`/v1/task-listings/${id}`).catch(() => null),
      ),
    ).then((rows) => {
      if (cancelled) return
      const next: Record<string, Partial<Pick<TaskListing, 'executor_selection_deadline_at' | 'listing_status'>>> = {}
      for (const row of rows) {
        if (!row?.id) continue
        next[row.id] = {
          executor_selection_deadline_at: row.executor_selection_deadline_at,
          listing_status: row.listing_status,
        }
      }
      setListingSelectionExtras((prev) => ({ ...prev, ...next }))
    })
    return () => {
      cancelled = true
    }
  }, [token, listingIdsForDeadlineFetch.join('|')])

  /** Тик для таймеров выбора исполнителя (заказчик и откликнувшиеся) — без хрупого «есть ли дедлайн в кэше». */
  useEffect(() => {
    if (!token) return
    const id = window.setInterval(() => setSelectionClock(Date.now()), 1000)
    return () => clearInterval(id)
  }, [token])

  useEffect(() => {
    if (!token || !meId || customerSelectionListingIds.length === 0) return
    let cancelled = false
    void (async () => {
      try {
        const rows = await Promise.all(
          customerSelectionListingIds.map(async (id) => {
            const chats = await api
              .get<{ chat_id: string; responder_id: string }[]>(`/v1/task-listings/${id}/chats`)
              .catch(() => [] as { chat_id: string; responder_id: string }[])
            return { id, chats: Array.isArray(chats) ? chats : [] }
          }),
        )
        if (cancelled) return
        const next: Record<string, { chat_id: string; responder_id: string }[]> = {}
        const respIds: string[] = []
        for (const { id, chats } of rows) {
          next[id] = chats
          chats.forEach((c) => respIds.push(c.responder_id))
        }
        setListingChatsById((prev) => ({ ...prev, ...next }))
        const prof = await fetchUserProfiles(respIds)
        if (cancelled) return
        setResponderProfiles((prev) => ({ ...prev, ...prof }))
      } catch {
        /* ignore */
      }
    })()
    return () => {
      cancelled = true
    }
  }, [token, meId, customerSelectionListingIds.join('|')])

  useEffect(() => {
    if (!token || !meId) return
    const needsPoll =
      customerSelectionListingIds.length > 0 || executorWaitingListingIds.length > 0
    if (!needsPoll) return
    const iv = window.setInterval(() => {
      void refreshDeals()
    }, 8000)
    return () => clearInterval(iv)
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [token, meId, customerSelectionListingIds.join('|'), executorWaitingListingIds.join('|')])

  const selectExecutorOnCard = async (listingId: string, executorId: string) => {
    if (!token) return
    setSelectionBarError(null)
    setSelectingExecutor(`${listingId}:${executorId}`)
    try {
      await api.post('/v1/deals/task-selection', { listing_id: listingId, executor_id: executorId })
      const ds = await api.get<TaskDeal[]>('/v1/deals')
      setDeals(Array.isArray(ds) ? ds.filter((d) => isTaskDeal(d as TaskDealFull)) : [])
      setListingChatsById((prev) => {
        const { [listingId]: _, ...rest } = prev
        return rest
      })
    } catch (e) {
      setSelectionBarError(e instanceof Error ? e.message : tr('tasks.selectExecutorFail'))
    } finally {
      setSelectingExecutor(null)
    }
  }

  const pickTab = (next: Tab) => {
    setTab(next)
    const newParams = new URLSearchParams(params)
    if (next === 'active') newParams.delete('tab')
    else newParams.set('tab', next)
    setParams(newParams, { replace: true })
  }

  const visibleTabs: Tab[] = token ? ['active', 'completed', 'deleted'] : []

  const deleteCompletedListing = async (listingId: string, dealId?: string | null) => {
    if (!window.confirm(tr('tasks.deleteConfirm'))) return
    setCardDeleteError(null)
    setCardDeleteBusyId(listingId)
    try {
      const finishedId =
        dealId ||
        deals.find(
          (d) =>
            eqUuid(d.task_listing_id, listingId) &&
            (d.status ?? '').trim().toLowerCase() === 'completed' &&
            !dealHiddenForUser(d, meId),
        )?.id
      if (finishedId) {
        try {
          await api.post(`/v1/deals/${finishedId}/hide-from-list`, {})
        } catch {
          await api.delete(`/v1/task-listings/${listingId}`)
        }
      } else {
        await api.delete(`/v1/task-listings/${listingId}`)
      }
      await loadAll()
    } catch (e) {
      setCardDeleteError(e instanceof Error ? e.message : tr('tasks.deleteFail'))
    } finally {
      setCardDeleteBusyId(null)
    }
  }

  /** Снять активное объявление с публикации и вернуть холд вознаграждения. */
  const unpublishActiveListing = async (listingId: string) => {
    if (!window.confirm(tr('task.unpublishConfirm'))) return
    setCardDeleteError(null)
    setCardDeleteBusyId(listingId)
    try {
      await api.post(`/v1/task-listings/${listingId}/unpublish`, {})
      await loadAll()
    } catch (e) {
      setCardDeleteError(e instanceof Error ? e.message : tr('task.unpublishFail'))
    } finally {
      setCardDeleteBusyId(null)
    }
  }

  const dealForListing = (t: TaskListing) => {
    const tm: TaskListing = { ...t, ...(listingSelectionExtras[t.id] ?? {}) }
    const cid = tm.customer_id?.trim()
    if (!cid) return deals.find((d) => eqUuid(d.task_listing_id, t.id)) ?? null
    const ls = (tm.listing_status ?? '').trim().toLowerCase()
    if (tab === 'completed' || ls === 'archived') {
      return (
        pickHistoricTaskDealForViewer(deals, t.id, cid, meId) ??
        pickLatestTaskDealForListing(deals, t.id, cid, meId)
      )
    }
    return pickDealForTaskListing(deals, t.id, cid, meId, { listingStatus: tm.listing_status })
  }

  return (
    <div className="px-container-padding pt-3 pb-6 max-w-md mx-auto space-y-md">
      {/* Поиск */}
      <div className="relative flex items-center glass-panel rounded-card px-md h-14">
        <Icon name="search" size={20} className="text-on-surface-variant mr-sm" />
        <input
          type="text"
          value={search}
          onChange={(e) => setSearch(e.target.value)}
          placeholder={tr('tasks.searchPlaceholder')}
          className="bg-transparent border-none outline-none focus:ring-0 text-sm w-full text-on-surface placeholder:text-on-surface-variant/50"
        />
        {search && (
          <button
            type="button"
            onClick={() => setSearch('')}
            className="text-on-surface-variant text-xl leading-none ml-1"
            aria-label={tr('common.clear')}
          >×</button>
        )}
      </div>

      {/* Tabs */}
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

      {/* CTA создать (только для зарегистрированных) */}
      {token && (
        <div className="flex items-center justify-end">
          <Link to="/app/listings/task/create">
            <GradientButton
              variant="cta"
              size="sm"
              leftIcon={<Icon name="add" size={16} />}
              type="button"
            >
              {tr('task.newTask')}
            </GradientButton>
          </Link>
        </div>
      )}

      {/* Список */}
      {loading ? (
        <div className="py-10 flex justify-center"><Spinner /></div>
      ) : listingsRows.length === 0 ? (
        <div className="glass-panel rounded-card p-lg text-center space-y-2">
          <Icon name="inbox" size={42} className="text-on-surface-variant/40 mx-auto" />
          <p className="text-sm text-on-surface-variant">
            {!token && tr('tasks.guestHint')}
            {tab === 'active' && tr('tasks.emptyActive')}
            {tab === 'completed' && tr('tasks.emptyCompleted')}
            {tab === 'deleted' && tr('tasks.emptyDeleted')}
          </p>
        </div>
      ) : (
        <section className="space-y-gutter">
          {listingsRows.map((t) => {
            const tMerged: TaskListing = { ...t, ...(listingSelectionExtras[t.id] ?? {}) }
            const d = dealForListing(t)
            const status = d ? dealStatusLabel(d.status ?? '', tr) : null
            const title = taskTitle(t.description, tr('task.fallbackTitle'))
            const preview = t.primary_image_url || t.primaryImageUrl
            const selectionCd = formatExecutorSelectionCountdown(tMerged.executor_selection_deadline_at, selectionClock)
            const noDealBadge = listingBadgeWhenNoDeal(tab, t, tr)
            return (
              <article
                key={t.id}
                className="glass-panel glow-purple rounded-card p-md flex flex-col gap-md"
              >
                <div className="flex justify-between items-start gap-md">
                  <div className="flex gap-md min-w-0 flex-1">
                    <div className="w-16 h-16 rounded-lg overflow-hidden flex-shrink-0 border border-outline-variant/30 bg-surface-container-highest flex items-center justify-center">
                      {preview ? (
                        <img src={preview} alt="" className="w-full h-full object-cover" />
                      ) : (
                        <Icon name="task_alt" size={28} className="text-primary" />
                      )}
                    </div>
                    <div className="min-w-0 flex-1">
                      <h3 className="headline font-bold text-base text-on-surface line-clamp-2">{title}</h3>
                      {t.due_at?.trim() && !Number.isNaN(Date.parse(t.due_at)) && (
                        <p className="text-xs text-on-surface-variant flex items-center gap-1 mt-1">
                          <Icon name="schedule" size={14} />
                          до {new Date(t.due_at).toLocaleDateString('ru-RU')}
                        </p>
                      )}
                      {t.child_friendly && (
                        <p className="text-[11px] text-tertiary font-bold uppercase tracking-wider mt-1">
                          {tr('task.familyLabel')}
                          {t.min_age ? ` ${tr('task.familyMinAge', { age: t.min_age })}` : ''}
                        </p>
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
                    <span className="text-[10px] text-on-surface-variant uppercase tracking-wider">{tr('task.reward')}</span>
                    <span className="headline text-xl font-extrabold text-primary">
                      {Number(t.reward_amount ?? 0).toLocaleString('ru-RU')} ₽
                    </span>
                  </div>
                  <button
                    type="button"
                    onClick={() => navigate(`/app/tasks/${t.id}`)}
                    className="bg-primary/20 text-primary font-bold text-xs px-lg py-sm rounded-lg active:scale-95 transition-all hover:bg-primary/30"
                  >
                    {tr('task.detailsBtn')}
                  </button>
                </div>

                {/* Исполнитель: отклик отправлен, ждём выбора заказчиком → затем карточка попадёт во «Активные» */}
                {token &&
                  tab !== 'deleted' &&
                  meId &&
                  tMerged.customer_id &&
                  !eqUuid(tMerged.customer_id, meId) &&
                  respondedIdSet.has(t.id) &&
                  !deals.some(
                    (deal) =>
                      eqUuid(deal.task_listing_id, t.id) &&
                      eqUuid(deal.executor_id, meId) &&
                      deal.status !== 'cancelled',
                  ) &&
                  (tMerged.pending_responder_review === true ||
                    shouldShowCustomerExecutorChoice(tMerged.description ?? '', tMerged.listing_status)) && (
                    <div className="rounded-inner border border-outline-variant/40 bg-surface-container-high px-3 py-3 space-y-2">
                      <ExecutorChoiceTimerStrip countdownText={selectionCd} />
                      <p className="text-[11px] font-bold uppercase tracking-widest text-on-surface-variant">
                        {tr('task.waitCustomerTitle')}
                      </p>
                      <p className="text-xs text-on-surface leading-snug">
                        {tr('task.waitCustomerHint', { activeTab: tr('task.tabActiveQuoted') })}
                      </p>
                      {executorWithdrawErr ? (
                        <p className="text-xs text-danger font-medium">{executorWithdrawErr}</p>
                      ) : null}
                      <button
                        type="button"
                        onClick={() => void openExecutorChatWithCustomer(t.id)}
                        className="w-full rounded-lg border border-outline-variant/50 bg-surface-container-high py-2.5 text-sm font-bold text-on-surface"
                      >
                        {tr('task.chatWithCustomer')}
                      </button>
                      <button
                        type="button"
                        disabled={executorWithdrawBusyId === t.id}
                        onClick={() => withdrawExecutorResponse(t.id)}
                        className="w-full text-center text-[11px] font-semibold leading-snug text-on-surface-variant border border-outline-variant/50 rounded-lg px-3 py-2 hover:bg-background/40 disabled:opacity-50 whitespace-normal break-words"
                      >
                        {executorWithdrawBusyId === t.id ? tr('tasks.withdrawBusy') : tr('tasks.withdraw')}
                      </button>
                    </div>
                  )}

                {/* Заказчик: отклики и таймер выбора исполнителя */}
                {token &&
                  tab !== 'deleted' &&
                  meId &&
                  tMerged.customer_id &&
                  eqUuid(tMerged.customer_id, meId) &&
                  (tMerged.pending_customer_review === true ||
                    shouldShowCustomerExecutorChoice(tMerged.description ?? '', tMerged.listing_status)) &&
                  !d &&
                  customerNeedsSelectionIds.has(t.id) && (
                    <div className="rounded-inner border border-outline-variant/40 bg-surface-container-high px-3 py-3 space-y-2">
                      {listingChatsById[t.id] === undefined ? (
                        <div className="flex items-center justify-center gap-2 py-4 text-on-surface-variant text-xs">
                          <Spinner />
                          {tr('task.loadingResponses')}
                        </div>
                      ) : (listingChatsById[t.id]?.length ?? 0) === 0 ? (
                        <p className="text-xs text-on-surface-variant py-2">
                          {tr('task.noResponsesYet')}
                        </p>
                      ) : (
                        <>
                          <ExecutorChoiceTimerStrip countdownText={selectionCd} />
                          <p className="text-[11px] text-on-surface-variant leading-snug">
                            {selectionCd
                              ? tr('task.confirmExecutorTimed')
                              : tr('task.confirmExecutorDefault')}
                          </p>
                          {selectionBarError ? (
                            <p className="text-xs text-danger">{selectionBarError}</p>
                          ) : null}
                          <div className="flex flex-col gap-2 max-h-[min(40vh,320px)] overflow-y-auto">
                          {(listingChatsById[t.id] ?? []).map((row) => {
                            const prof: UserProfile | undefined = responderProfiles[row.responder_id]
                            const selKey = `${t.id}:${row.responder_id}`
                            const fallbackProfile: UserProfile = {
                              id: row.responder_id,
                              first_name: '',
                              last_name: '',
                              display_name: tr('task.executor'),
                            }
                            const p = prof ?? fallbackProfile
                            return (
                              <div
                                key={row.chat_id}
                                className="flex items-center justify-between gap-2 rounded-lg border border-outline-variant/30 bg-background/40 px-2 py-2"
                              >
                                <div className="flex items-center gap-2 min-w-0 flex-1">
                                  {prof ? (
                                    <PublicUserAvatar profile={prof} userId={row.responder_id} />
                                  ) : (
                                    <div
                                      className="h-10 w-10 shrink-0 rounded-full bg-on-surface/10 animate-pulse border border-outline-variant/30"
                                      aria-hidden
                                    />
                                  )}
                                  <div className="min-w-0 flex-1">
                                    <p className="text-xs font-semibold text-on-surface truncate leading-tight">
                                      {prof ? profileFullName(prof) : tr('task.loading')}
                                    </p>
                                    <div className="mt-0.5">
                                      <ProfileRatingInline avg={p.rating_avg} count={p.rating_count} />
                                    </div>
                                  </div>
                                </div>
                                <div className="flex flex-wrap items-center justify-end gap-1.5 shrink-0 max-w-[48%] min-w-0">
                                  <button
                                    type="button"
                                    onClick={() => navigate(`/app/chats/${row.chat_id}`)}
                                    className="text-center text-[11px] font-semibold leading-snug text-primary px-2 py-1.5 rounded-lg border border-primary/30 whitespace-normal break-words max-w-full"
                                  >
                                    {tr('task.chatShort')}
                                  </button>
                                  <button
                                    type="button"
                                    disabled={!!selectingExecutor}
                                    onClick={() => void selectExecutorOnCard(t.id, row.responder_id)}
                                    className="text-center text-[11px] font-semibold leading-snug px-2 py-1.5 rounded-lg bg-gradient-to-r from-emerald-500 to-teal-500 text-white disabled:opacity-50 whitespace-normal break-words max-w-full"
                                  >
                                    {selectingExecutor === selKey ? '…' : tr('task.select')}
                                  </button>
                                </div>
                              </div>
                            )
                          })}
                          </div>
                        </>
                      )}
                    </div>
                  )}

                {/* Мини-окно сделки на вкладке «Активные», когда по карточке есть сделка с исполнителем */}
                {tab === 'active' &&
                  d &&
                  EXECUTION_DEAL_STATUSES.includes((d.status ?? '').trim().toLowerCase() as (typeof EXECUTION_DEAL_STATUSES)[number]) && (
                  <div className="flex flex-col gap-3" onClick={(e) => e.stopPropagation()}>
                    <TaskCounterpartySection deal={d} meId={meId} variant="card" />
                    <TaskDealPanel
                      deal={d as unknown as TaskDealFull}
                      meId={meId}
                      onRefresh={refreshDeals}
                      variant="card"
                      onDealClosed={({ dealId, targetUserId }) => {
                        setReviewDealId(dealId)
                        setReviewTargetId(targetUserId)
                        setReviewOpen(true)
                      }}
                    />
                  </div>
                )}

                {/* Заказчик: снять с публикации открытое объявление (холд гарантируется → возврат) */}
                {tab === 'active' &&
                  meId &&
                  eqUuid(tMerged.customer_id, meId) &&
                  (() => {
                    const dst = (d?.status ?? '').trim().toLowerCase()
                    const openListing = ['open', 'pending_selection'].includes(
                      (tMerged.listing_status ?? '').trim().toLowerCase(),
                    )
                    const holdOnly = !d || dst === 'guaranteed' || dst === 'pending_escrow'
                    return openListing && holdOnly
                  })() && (
                  <div className="flex flex-wrap gap-2 pt-1" onClick={(e) => e.stopPropagation()}>
                    <button
                      type="button"
                      disabled={cardDeleteBusyId === t.id}
                      onClick={() => void unpublishActiveListing(t.id)}
                      className="px-3 py-2 rounded-lg bg-warning/15 border border-warning/30 text-warning text-[11px] font-bold uppercase tracking-widest active:scale-[0.98] disabled:opacity-60"
                      aria-label={tr('task.unpublish')}
                    >
                      {cardDeleteBusyId === t.id ? '…' : tr('task.unpublish')}
                    </button>
                  </div>
                )}

                {tab === 'completed' &&
                  meId &&
                  (eqUuid(tMerged.customer_id, meId) || (d && eqUuid(d.executor_id, meId))) && (
                  <div className="flex flex-wrap gap-2 pt-1" onClick={(e) => e.stopPropagation()}>
                    {eqUuid(tMerged.customer_id, meId) && (
                      <button
                        type="button"
                        onClick={() => navigate(`/app/listings/task/create?republish=${encodeURIComponent(t.id)}`)}
                        className="px-3 py-2 rounded-lg bg-primary/20 border border-primary/35 text-primary text-[11px] font-bold uppercase tracking-widest active:scale-[0.98]"
                      >
                        {tr('create.republishBtn')}
                      </button>
                    )}
                    <button
                      type="button"
                      disabled={cardDeleteBusyId === t.id}
                      onClick={() => void deleteCompletedListing(t.id, d?.id)}
                      className="px-3 py-2 rounded-lg bg-danger/15 border border-danger/30 text-danger text-[11px] font-bold uppercase tracking-widest active:scale-[0.98] disabled:opacity-60"
                    >
                      {cardDeleteBusyId === t.id ? '…' : tr('common.delete')}
                    </button>
                  </div>
                )}

                {tab === 'deleted' && meId && eqUuid(tMerged.customer_id, meId) && (
                  <div className="flex flex-wrap gap-2 pt-1 justify-end" onClick={(e) => e.stopPropagation()}>
                    <button
                      type="button"
                      disabled={cardDeleteBusyId === t.id}
                      onClick={() => void deleteCompletedListing(t.id)}
                      className="w-10 h-10 rounded-lg bg-danger/15 border border-danger/30 text-danger flex items-center justify-center active:scale-[0.98] disabled:opacity-60"
                      aria-label={tr('common.delete')}
                      title={tr('common.delete')}
                    >
                      {cardDeleteBusyId === t.id ? '…' : <Icon name="delete" size={20} />}
                    </button>
                  </div>
                )}
              </article>
            )
          })}
        </section>
      )}

      <DealReviewModal
        dealId={reviewDealId}
        targetUserId={reviewTargetId}
        opened={reviewOpen}
        onClose={() => setReviewOpen(false)}
      />

      {cardDeleteError && (
        <div className="glass-panel rounded-card p-md text-sm text-danger border border-danger/30">
          {cardDeleteError}
        </div>
      )}

      {!token && (
        <div className="glass-panel rounded-card p-md text-center text-sm text-on-surface-variant">
          {tr('task.guestActionHint')}
          <Link to="/app/auth/register-request" className="block mt-2 text-primary font-bold">
            {tr('task.guestRegisterLink')}
          </Link>
        </div>
      )}
    </div>
  )
}
