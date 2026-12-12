/** Выбор релевантной сделки по заданию (совпадает с логикой карточки задания). */

export function normUuid(s: string | undefined | null): string {
  return (s ?? '').trim().toLowerCase().replace(/-/g, '')
}

export function eqUuid(a: string | undefined | null, b: string | undefined | null): boolean {
  const x = normUuid(a)
  const y = normUuid(b)
  return x.length > 0 && x === y
}

export type DealSummaryLike = {
  id: string
  status: string
  deal_type?: string
  task_listing_id?: string
  customer_id?: string
  executor_id?: string
  started_at?: string
  completed_at?: string
  review_pending?: boolean
  review_target_user_id?: string
  hidden_from_landlord_list?: boolean | string
  hidden_from_tenant_list?: boolean | string
}

function normDealType(dt: string | undefined | null): string {
  return (dt ?? '').trim().toLowerCase()
}

/** Сделка по заданию: тип в API всегда lowercase, но нормализуем на всякий случай. */
export function isTaskDealRow(d: Pick<DealSummaryLike, 'deal_type' | 'task_listing_id'>): boolean {
  const dt = normDealType(d.deal_type)
  if (dt === 'task') return true
  if (!dt && !!(d.task_listing_id && String(d.task_listing_id).trim())) return true
  return false
}

function normStatus(status: string | undefined | null): string {
  return (status ?? '').trim().toLowerCase()
}

function taskDealStatusPriority(status: string): number {
  switch (normStatus(status)) {
    case 'completed':
      return 50
    case 'pending_payment':
      return 45
    case 'pending_confirmation':
      return 40
    case 'active':
      return 30
    case 'guaranteed':
      return 25
    case 'draft':
      return 20
    case 'pending_escrow':
      return 15
    case 'cancelled':
      return 5
    default:
      return 10
  }
}

function startedMs(d: DealSummaryLike): number {
  const s = d.started_at?.trim()
  if (!s) return 0
  const t = Date.parse(s)
  return Number.isFinite(t) ? t : 0
}

/** Сделки по объявлению с учётом роли текущего пользователя (как в карточке задания). */
function relatedTaskDealsForViewer(
  deals: DealSummaryLike[],
  taskListingId: string,
  taskCustomerId: string,
  meId: string | null,
): DealSummaryLike[] {
  let related = deals.filter((d) => eqUuid(d.task_listing_id, taskListingId) && isTaskDealRow(d))
  if (related.length === 0) return []
  if (meId) {
    if (eqUuid(meId, taskCustomerId)) {
      const asCustomer = related.filter((d) => eqUuid(d.customer_id, meId))
      if (asCustomer.length > 0) related = asCustomer
      else {
        const matchListingCustomer = related.filter((d) => eqUuid(d.customer_id, taskCustomerId))
        if (matchListingCustomer.length > 0) related = matchListingCustomer
      }
    } else {
      const asExecutor = related.filter((d) => eqUuid(d.executor_id, meId))
      if (asExecutor.length > 0) related = asExecutor
    }
  }
  return related
}

/** В т.ч. guaranteed — холд публикации без исполнителя (иначе pick возвращает null и в UI только «Удалить»). */
const IN_FLIGHT_DEAL_STATUSES = new Set([
  'draft',
  'active',
  'guaranteed',
  'pending_confirmation',
  'pending_payment',
  'pending_escrow',
])

export function listingHasCompletedTaskDeal(
  deals: DealSummaryLike[],
  taskListingId: string | undefined | null,
): boolean {
  if (!taskListingId?.trim()) return false
  return (deals ?? []).some(
    (d) => eqUuid(d.task_listing_id, taskListingId) && isTaskDealRow(d) && normStatus(d.status) === 'completed',
  )
}

/**
 * Самая поздняя сделка по заданию (по started_at), включая отменённые — для вкладок «Активные» / «Завершено».
 */
export function pickLatestTaskDealForListing(
  deals: DealSummaryLike[],
  taskListingId: string,
  taskCustomerId: string,
  meId: string | null,
): DealSummaryLike | null {
  const related = relatedTaskDealsForViewer(deals, taskListingId, taskCustomerId, meId)
  if (related.length === 0) return null
  return related.reduce<DealSummaryLike | null>((best, d) => (!best ? d : startedMs(d) >= startedMs(best) ? d : best), null)
}

export function pickDealForTaskListing(
  deals: DealSummaryLike[],
  taskListingId: string,
  taskCustomerId: string,
  meId: string | null,
  opts?: { listingStatus?: string | null },
): DealSummaryLike | null {
  const related = relatedTaskDealsForViewer(deals, taskListingId, taskCustomerId, meId)
  if (related.length === 0) return null
  const nonCancelled = related.filter((d) => normStatus(d.status) !== 'cancelled')
  let pool = nonCancelled
  if (pool.length === 0) {
    // Не подставляем старую cancelled-сделку: объявление снова в выборе / открыто — иначе «Отменено» и скрывается выбор.
    return null
  }
  const ls = (opts?.listingStatus ?? '').trim().toLowerCase()
  if (ls === 'open' || ls === 'pending_selection' || ls === 'active') {
    const inFlight = pool.filter((d) => IN_FLIGHT_DEAL_STATUSES.has(normStatus(d.status)))
    if (inFlight.length === 0) return null
    pool = inFlight
  }
  const better = (a: DealSummaryLike, b: DealSummaryLike) => {
    const pa = taskDealStatusPriority(a.status)
    const pb = taskDealStatusPriority(b.status)
    if (pa !== pb) return pa > pb ? a : b
    return startedMs(a) >= startedMs(b) ? a : b
  }
  return pool.reduce<DealSummaryLike | null>((acc, curr) => (!acc ? curr : better(acc, curr)), null)
}

/**
 * Для архивной карточки: последняя сделка по заданию для текущего пользователя (включая cancelled/completed).
 */
export function pickHistoricTaskDealForViewer(
  deals: DealSummaryLike[],
  taskListingId: string,
  taskCustomerId: string,
  meId: string | null,
): DealSummaryLike | null {
  const related = relatedTaskDealsForViewer(deals, taskListingId, taskCustomerId, meId)
  if (related.length === 0) return null
  return related.reduce<DealSummaryLike | null>((best, d) => (!best ? d : startedMs(d) >= startedMs(best) ? d : best), null)
}
