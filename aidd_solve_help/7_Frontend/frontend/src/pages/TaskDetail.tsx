import { useParams, useNavigate } from 'react-router-dom'
import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { Text, Stack, Button, Center, Loader, Alert, Box, UnstyledButton } from '@mantine/core'
import { api, useAuth, type ApiRequestError } from '../auth'
import { fetchUserProfiles, type UserProfile } from '../lib/userProfile'
import {
  ProfileRatingInline,
  PublicUserAvatar,
  profileFullName,
} from '../components/PublicUserMini'
import { formatExecutorSelectionCountdown, shouldShowCustomerExecutorChoice } from '../lib/taskMeta'
import {
  eqUuid,
  pickDealForTaskListing,
  pickHistoricTaskDealForViewer,
  listingHasCompletedTaskDeal,
  type DealSummaryLike,
} from '../lib/taskDealPick'
import { TaskSupportLinks } from '../lib/taskSupport'
import { useAppTheme } from '../hooks/useAppTheme'
import { NADOO } from '../theme/nadooTokens'
import { Map2GIS } from '../components/map/Map2GIS'
import { ExecutorChoiceTimerStrip } from '../components/ExecutorChoiceTimerStrip'
import { TaskCounterpartySection } from '../components/TaskCounterpartySection'
import { TaskDealPanel, type TaskDeal as TaskDealPanelDeal } from '../components/TaskDealPanel'
import { DealReviewModal } from '../components/DealReviewModal'
import { DEMO_TASK_LISTINGS, DEMO_TASK_IDS, type DemoExecutor } from '../data/demoTasks'

type Task = {
  id: string
  customer_id: string
  /** Публичное имя заказчика с бэкенда */
  customer_display_name?: string
  description: string
  latitude: number
  longitude: number
  reward_amount: number
  primary_image_url?: string
  media_urls?: string[]
  listing_status?: string
  archived_reason?: string
  /** ISO instant с бэкенда — срок выполнения */
  due_at?: string | null
  /** ISO — до какого момента заказчик должен выбрать исполнителя (режим choose). */
  executor_selection_deadline_at?: string | null
}
type Chat = { id: string }
type Deal = { id: string; deal_type: string; status: string }
type DealSummary = DealSummaryLike & {
  task_completion_photo_urls?: string[]
  task_travel_started_at?: string
  task_travel_free_until_at?: string
  task_executor_reported_arrival_at?: string
  task_execution_started_at?: string
  task_travel_extension_requested_at?: string
  task_travel_extension_total_minutes?: number
  task_cancel_penalty_rub?: string
}
type UserMe = { id: string; parent_id?: string | null }

// ─── Категории ────────────────────────────────────────────────────
const TASK_CATEGORY_MAP: Record<string, { emoji: string; gradient: string; label: string }> = {
  repair:   { emoji: '🔨', gradient: 'linear-gradient(135deg,#fff3bf,#ffd43b)',  label: 'Ремонт' },
  driver:   { emoji: '🚗', gradient: 'linear-gradient(135deg,#e7f5ff,#74c0fc)',  label: 'Водитель' },
  cleaning: { emoji: '🧹', gradient: 'linear-gradient(135deg,#f0fff4,#69db7c)',  label: 'Уборка' },
  moving:   { emoji: '📦', gradient: 'linear-gradient(135deg,#f3f0ff,#b197fc)',  label: 'Переезд' },
  it:       { emoji: '💻', gradient: 'linear-gradient(135deg,#e3fafc,#66d9e8)',  label: 'IT' },
  elderly:  { emoji: '👴', gradient: 'linear-gradient(135deg,#fff0f6,#f783ac)',  label: 'Помощь' },
  garden:   { emoji: '🌿', gradient: 'linear-gradient(135deg,#ebfbee,#8ce99a)',  label: 'Сад' },
  other:    { emoji: '📋', gradient: 'linear-gradient(135deg,#f1f3f5,#ced4da)',  label: 'Другое' },
}

function parseTaskCategory(description: string) {
  return description.match(/\nКатегория: (\w+)/)?.[1] ?? 'other'
}
function parseScheduledDate(description: string) {
  return description.match(/\nКогда: (.+)/)?.[1]?.trim() ?? null
}
function parseFullAddress(description: string) {
  return description.match(/\nАдрес: (.+)/)?.[1]?.trim() ?? null
}
function cleanDescription(description: string) {
  return description
    .replace(/\nКатегория: \w+/g, '')
    .replace(/\nРежим: \w+/g, '')
    .replace(/\nКогда: .+/g, '')
    .replace(/\nАдрес: .+/g, '')
    .replace(/\nПодъезд: .+/g, '')
    .replace(/\nКвартира: .+/g, '')
    .replace(/\nДомофон: .+/g, '')
    .replace(/\nКомментарий к адресу: .+/g, '')
    .trim()
}

function formatTaskDueAt(iso: string | null | undefined): string | null {
  if (!iso?.trim()) return null
  const t = Date.parse(iso)
  if (!Number.isFinite(t)) return null
  return new Intl.DateTimeFormat('ru-RU', {
    dateStyle: 'medium',
    timeStyle: 'short',
    timeZone: 'Europe/Moscow',
  }).format(new Date(t))
}

function isProbablyVideoUrl(u: string): boolean {
  const s = u.trim().toLowerCase()
  if (s.startsWith('data:video')) return true
  return /\.(mp4|webm|mov|m4v|ogg|mkv)(\?|#|$)/i.test(s)
}

function normalizeMediaUrl(u: string): string {
  const t = (u ?? '').trim()
  if (!t) return ''
  // API может возвращать относительные ссылки вида /v1/uploads/...
  if (t.startsWith('/')) return `${window.location.origin}${t}`
  return t
}

// ─── Блок «Исполнитель» с отзывами ───────────────────────────────
function ExecutorSection({ executor, th }: { executor: DemoExecutor; th: ReturnType<typeof useAppTheme> }) {
  const [showAll, setShowAll] = useState(false)
  const visibleReviews = showAll ? executor.reviews : executor.reviews.slice(0, 2)

  return (
    <Box style={{ background: th.isDark ? 'rgba(255,255,255,0.04)' : '#ffffff', borderRadius: 16, border: `1px solid ${th.isDark ? 'rgba(255,255,255,0.08)' : '#e9ecef'}`, overflow: 'hidden', marginBottom: 12, boxShadow: th.isDark ? '0 2px 12px rgba(0,0,0,0.3)' : '0 4px 16px rgba(0,0,0,0.08)' }}>
      <Box style={{ padding: '12px 16px', borderBottom: `1px solid ${th.divider}` }}>
        <Text fw={700} size="sm" style={{ color: th.textMain }}>Исполнитель</Text>
      </Box>

      <Box style={{ padding: '14px 16px', borderBottom: `1px solid ${th.divider}` }}>
        <Box style={{ display: 'flex', alignItems: 'center', gap: 12, marginBottom: 10 }}>
          <Box style={{
            width: 52, height: 52, borderRadius: '50%',
            background: executor.color,
            display: 'flex', alignItems: 'center', justifyContent: 'center',
            fontSize: 22, fontWeight: 800, color: 'white', flexShrink: 0,
            boxShadow: `0 4px 12px ${executor.color}55`,
          }}>
            {executor.initial}
          </Box>
          <Box style={{ flex: 1 }}>
            <Text fw={800} size="md" style={{ color: th.textMain }}>{executor.name}</Text>
            <Box style={{ display: 'flex', gap: 12, marginTop: 2, flexWrap: 'wrap' }}>
              <Text size="xs" style={{ color: th.textMuted }}>⭐ {executor.rating} · {executor.reviewsCount} отзывов</Text>
              <Text size="xs" style={{ color: th.textMuted }}>📋 {executor.dealsCount} сделок</Text>
            </Box>
          </Box>
        </Box>

        <Box style={{ display: 'flex', gap: 8, flexWrap: 'wrap', marginBottom: 10 }}>
          <Box style={{ padding: '3px 10px', background: th.isDark ? 'rgba(255,255,255,0.07)' : '#f1f3f5', borderRadius: 20 }}>
            <Text size="xs" style={{ color: th.textMuted }}>На платформе с {executor.memberSince}</Text>
          </Box>
          <Box style={{ padding: '3px 10px', background: th.isDark ? 'rgba(255,255,255,0.07)' : '#f1f3f5', borderRadius: 20 }}>
            <Text size="xs" style={{ color: th.textMuted }} fw={600}>✓ Верифицирован</Text>
          </Box>
        </Box>

        <Text size="sm" style={{ color: th.textSub, lineHeight: 1.5, marginBottom: 10 }}>{executor.bio}</Text>

        {/* Специализации */}
        <Box style={{ display: 'flex', gap: 6, flexWrap: 'wrap' }}>
          {executor.specializations.map((s) => (
            <Box key={s} style={{ padding: '3px 10px', background: th.isDark ? 'rgba(34,139,230,0.1)' : '#e7f5ff', borderRadius: 20, border: `1px solid ${th.isDark ? 'rgba(34,139,230,0.2)' : '#a5d8ff'}` }}>
              <Text size="xs" c="blue" fw={600}>{s}</Text>
            </Box>
          ))}
        </Box>
      </Box>

      <Box style={{ padding: '12px 16px' }}>
        <Text fw={700} size="xs" style={{ color: th.textMuted, marginBottom: 10, textTransform: 'uppercase', letterSpacing: 0.5 }}>
          Отзывы об исполнителе
        </Text>
        <Box style={{ display: 'flex', flexDirection: 'column', gap: 10 }}>
          {visibleReviews.map((rev, i) => (
            <Box key={i} style={{ background: th.isDark ? 'rgba(255,255,255,0.04)' : '#f8f9fa', borderRadius: 12, padding: '10px 12px' }}>
              <Box style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'flex-start', marginBottom: 4 }}>
                <Text fw={700} size="sm" style={{ color: th.textMain }}>{rev.author}</Text>
                <Text size="xs" style={{ color: th.textMuted }}>{rev.date}</Text>
              </Box>
              <Box style={{ display: 'flex', gap: 2, marginBottom: 5 }}>
                {[1, 2, 3, 4, 5].map((s) => (
                  <Text key={s} style={{ fontSize: 12 }}>{s <= rev.stars ? '⭐' : '☆'}</Text>
                ))}
              </Box>
              <Text size="sm" style={{ color: th.textSub, lineHeight: 1.5 }}>{rev.text}</Text>
            </Box>
          ))}
        </Box>
        {executor.reviews.length > 2 && (
          <UnstyledButton
            onClick={() => setShowAll((v) => !v)}
            style={{ marginTop: 10, width: '100%', textAlign: 'center', padding: '8px', fontSize: 13, fontWeight: 600, color: NADOO.mint }}
          >
            {showAll ? 'Скрыть' : `Ещё ${executor.reviews.length - 2} отзыва`}
          </UnstyledButton>
        )}
      </Box>
    </Box>
  )
}

export default function TaskDetail() {
  const { id } = useParams<{ id: string }>()
  const th = useAppTheme()
  const [task, setTask] = useState<Task | null>(null)
  const [demoExecutor, setDemoExecutor] = useState<DemoExecutor | null>(null)
  const [demoStatus, setDemoStatus] = useState<'active' | 'completed' | null>(null)
  const [demoScheduledDate, setDemoScheduledDate] = useState<string | null>(null)
  const [me, setMe] = useState<UserMe | null>(null)
  const [listingDeal, setListingDeal] = useState<DealSummary | null>(null)
  /** Снимок /v1/deals — чтобы «завершено» не зависело только от pickDeal (тип/статус в разном регистре и т.п.). */
  const [allDeals, setAllDeals] = useState<DealSummary[]>([])
  const [taskChats, setTaskChats] = useState<{ chat_id: string; responder_id: string }[]>([])
  const [taskChatsLoaded, setTaskChatsLoaded] = useState(false)
  const [responderProfiles, setResponderProfiles] = useState<Record<string, UserProfile>>({})
  const [selectingExecutor, setSelectingExecutor] = useState<string | null>(null)
  const [selectionClock, setSelectionClock] = useState(() => Date.now())
  const [bookingError, setBookingError] = useState('')
  const [bookingLoading, setBookingLoading] = useState(false)
  const [deleteBusy, setDeleteBusy] = useState(false)
  const [deleteError, setDeleteError] = useState<string | null>(null)
  /** Режим «выбор исполнителя»: отклик уже отправлен (чат не открываем до выбора заказчиком). */
  const [chooseRespondRecorded, setChooseRespondRecorded] = useState(false)
  const [withdrawLoading, setWithdrawLoading] = useState(false)
  const [withdrawPanelError, setWithdrawPanelError] = useState('')
  const [reviewOpen, setReviewOpen] = useState(false)
  const [reviewDealId, setReviewDealId] = useState<string | null>(null)
  const [reviewTargetId, setReviewTargetId] = useState<string | null>(null)
  const [executorProfile, setExecutorProfile] = useState<UserProfile | null>(null)
  const [customerProfile, setCustomerProfile] = useState<UserProfile | null>(null)
  const [loading, setLoading] = useState(true)
  const [notFound, setNotFound] = useState(false)
  /** Пока грузим /v1/deals, не показываем карточку объявления — сразу уводим на сделку. */
  const [dealsFetchDone, setDealsFetchDone] = useState(true)
  const [heroIdx, setHeroIdx] = useState(0)
  const touchStartRef = useRef<{ x: number; y: number } | null>(null)
  const navigate = useNavigate()
  const { token } = useAuth()

  // Hooks must be stable across renders: keep hero carousel hooks above early returns.
  const heroItems = useMemo(() => {
    const out: Array<{ url: string; isVideo: boolean }> = []
    const push = (u: string | null | undefined) => {
      const t = normalizeMediaUrl(u ?? '')
      if (!t) return
      if (!/^https?:\/\//i.test(t) && !t.startsWith('data:')) return
      const isVideo = isProbablyVideoUrl(t)
      if (out.some((x) => x.url === t)) return
      out.push({ url: t, isVideo })
    }
    push(task?.primary_image_url)
    for (const u of task?.media_urls ?? []) push(u)
    return out
  }, [task?.media_urls, task?.primary_image_url])

  useEffect(() => {
    setHeroIdx(0)
  }, [id])

  useEffect(() => {
    setChooseRespondRecorded(false)
  }, [id])

  useEffect(() => {
    if (!id) return
    setLoading(true)
    setNotFound(false)
    setDemoExecutor(null)

    // Демо-данные — без запроса к API
    if (DEMO_TASK_IDS.has(id)) {
      const demo = DEMO_TASK_LISTINGS.find((d) => d.id === id)!
      setTask(demo)
      setDemoExecutor(demo.executor)
      setDemoStatus(demo.status)
      setDemoScheduledDate(demo.scheduledDate)
      setLoading(false)
      return
    }

    api.get<Task>(`/v1/task-listings/${id}`)
      .then((listing) => setTask(listing))
      .catch(() => { setTask(null); setNotFound(true) })
      .finally(() => setLoading(false))
  }, [id])

  useEffect(() => {
    if (!id || !token || DEMO_TASK_IDS.has(id)) {
      setAllDeals([])
      setDealsFetchDone(true)
      return
    }
    if (!task?.customer_id) {
      setAllDeals([])
      setDealsFetchDone(true)
      return
    }
    setDealsFetchDone(false)
    Promise.all([
      api.get<DealSummary[]>('/v1/deals'),
      api.get<UserMe & { parent_id?: string | null }>('/v1/users/me'),
    ])
      .then(([deals, meData]) => {
        setMe(meData)
        const list = deals ?? []
        setAllDeals(list)
        let top = pickDealForTaskListing(list, id, task.customer_id, meData?.id ?? null, {
          listingStatus: task.listing_status,
        })
        if (!top && (task.listing_status ?? '').trim().toLowerCase() === 'archived') {
          top = pickHistoricTaskDealForViewer(list, id, task.customer_id, meData?.id ?? null)
        }
        setListingDeal(top)
      })
      .catch(() => {
        setMe(null)
        setListingDeal(null)
        setAllDeals([])
      })
      .finally(() => setDealsFetchDone(true))
  }, [id, token, task?.customer_id, task?.listing_status])

  useEffect(() => {
    if (!token || task?.customer_id) return
    api.get<UserMe>('/v1/users/me').then(setMe).catch(() => setMe(null))
  }, [token, task?.customer_id])

  const reloadTaskChats = useCallback(() => {
    if (!id || !token || !task?.customer_id || !me?.id || !eqUuid(task.customer_id, me.id)) {
      setTaskChats([])
      setResponderProfiles({})
      setTaskChatsLoaded(true)
      return
    }
    api
      .get<{ chat_id: string; responder_id: string }[]>(`/v1/task-listings/${id}/chats`)
      .then(async (rows) => {
        const list = Array.isArray(rows) ? rows : []
        setTaskChats(list)
        const ids = list.map((r) => r.responder_id)
        const prof = await fetchUserProfiles(ids)
        setResponderProfiles(prof)
      })
      .catch(() => {
        setTaskChats([])
        setResponderProfiles({})
      })
      .finally(() => setTaskChatsLoaded(true))
  }, [id, token, task?.customer_id, me?.id])

  useEffect(() => {
    setTaskChatsLoaded(false)
    reloadTaskChats()
  }, [reloadTaskChats])

  /** У исполнителя: есть ли уже отклик (чат deal_chats по заданию и текущему пользователю). */
  useEffect(() => {
    if (!id || !token || !task || !me?.id) return
    if (eqUuid(task.customer_id, me.id)) return
    api
      .get<Array<{ task_listing_id?: string; responder_id?: string }>>('/v1/chats')
      .then((chats) => {
        const hit = (chats ?? []).some(
          (c) => eqUuid(c.task_listing_id, id) && eqUuid(c.responder_id, me.id),
        )
        setChooseRespondRecorded(hit)
      })
      .catch(() => {})
  }, [id, token, task, me?.id])

  useEffect(() => {
    const eid = listingDeal?.executor_id?.trim()
    if (!eid) {
      setExecutorProfile(null)
      return
    }
    let cancelled = false
    fetchUserProfiles([eid]).then((m) => {
      if (!cancelled) {
        setExecutorProfile(m[eid] ?? Object.values(m).find((p) => eqUuid(p.id, eid)) ?? null)
      }
    })
    return () => {
      cancelled = true
    }
  }, [listingDeal?.executor_id])

  useEffect(() => {
    const cid = task?.customer_id?.trim()
    if (!cid || DEMO_TASK_IDS.has(id ?? '')) {
      setCustomerProfile(null)
      return
    }
    if (!token) return
    let cancelled = false
    fetchUserProfiles([cid]).then((m) => {
      const p = m[cid] ?? Object.values(m).find((x) => eqUuid(x.id, cid))
      if (!cancelled) setCustomerProfile(p ?? null)
    })
    return () => {
      cancelled = true
    }
  }, [id, task?.customer_id, token])

  const openReviewForDeal = (dealId: string, targetUserId: string) => {
    setReviewDealId(dealId)
    setReviewTargetId(targetUserId)
    setReviewOpen(true)
  }

  const handleDealClosed = ({ dealId, targetUserId }: { dealId: string; targetUserId: string }) => {
    openReviewForDeal(dealId, targetUserId)
  }

  const reloadDeal = () => {
    if (!token || !id || !task?.customer_id) return
    api.get<DealSummary[]>('/v1/deals').then((deals) => {
      const list = deals ?? []
      setAllDeals(list)
      let top = pickDealForTaskListing(list, id, task.customer_id, me?.id ?? null, {
        listingStatus: task.listing_status,
      })
      if (!top && (task.listing_status ?? '').trim().toLowerCase() === 'archived') {
        top = pickHistoricTaskDealForViewer(list, id, task.customer_id, me?.id ?? null)
      }
      setListingDeal(top)
    }).catch(() => {})
  }

  const reloadTaskFromApi = () => {
    if (!id || DEMO_TASK_IDS.has(id)) return
    api.get<Task>(`/v1/task-listings/${id}`).then(setTask).catch(() => {})
  }

  const isDemo = id ? DEMO_TASK_IDS.has(id) : false
  const isPaid = listingDeal?.status === 'active' || listingDeal?.status === 'completed'
  const isBooked = listingDeal?.status === 'draft' || isPaid
  const meTrim = me?.id?.trim() ?? ''
  const isOwner = !!task && !!me && eqUuid(task.customer_id, me.id)
  const isExecutor = !!(meTrim && listingDeal?.executor_id && eqUuid(listingDeal.executor_id, meTrim))
  const dealStatus = listingDeal?.status ?? ''

  useEffect(() => {
    if (isDemo || !task) return
    const choose = shouldShowCustomerExecutorChoice(task.description, task.listing_status)
    const waitingExecutorPick = !isOwner && !isExecutor && !listingDeal && chooseRespondRecorded
    const customerHasResponders = isOwner && choose && !listingDeal && taskChats.length > 0
    const needSelectionTick =
      task.listing_status === 'pending_selection' ||
      (choose && !listingDeal && (waitingExecutorPick || customerHasResponders))
    if (!needSelectionTick) return
    const id2 = window.setInterval(() => setSelectionClock(Date.now()), 1000)
    return () => clearInterval(id2)
  }, [
    isDemo,
    task,
    task?.listing_status,
    task?.description,
    isOwner,
    isExecutor,
    listingDeal,
    chooseRespondRecorded,
    taskChats.length,
  ])

  // Авто-обновление сделки, чтобы заказчик/исполнитель видели шаги друг друга
  // (например, «Задание выполнено» → pending_confirmation) без ручного перезахода.
  useEffect(() => {
    if (!token || !id || !task?.customer_id || isDemo) return
    // Поллинг нужен только участникам или в режиме выбора исполнителя, когда ждём появления сделки.
    const isParticipant = isOwner || isExecutor
    const pendingSel = task.listing_status === 'pending_selection'
    const pollSelection = pendingSel || chooseRespondRecorded
    const dealInFlight =
      listingDeal &&
      ['draft', 'active', 'pending_confirmation', 'pending_payment'].includes(dealStatus)
    if (!isParticipant && !pollSelection && !dealInFlight) return
    const tick = () => {
      reloadDeal()
      reloadTaskFromApi()
      if (
        isOwner &&
        task &&
        shouldShowCustomerExecutorChoice(task.description, task.listing_status) &&
        !listingDeal
      ) {
        reloadTaskChats()
      }
    }
    tick()
    const t = window.setInterval(tick, 4000)
    return () => window.clearInterval(t)
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [
    token,
    id,
    task?.customer_id,
    task?.listing_status,
    task?.description,
    listingDeal?.id,
    listingDeal?.status,
    isOwner,
    isExecutor,
    isDemo,
    chooseRespondRecorded,
    reloadTaskChats,
  ])

  // Раньше мы автоматически уводили участника сделки на /app/deals/:id.
  // Это ломало ожидание «Подробнее» → новая карточка задания: пользователь попадал на старый экран сделки.
  // Теперь оставляем на карточке задания, а сделка доступна по явной навигации из UI.

  const customerLabel =
    (customerProfile ? profileFullName(customerProfile) : '')
    || task?.customer_display_name?.trim()
    || 'Заказчик'

  const requireAuth = () => {
    if (!token) { navigate('/app/auth/register-request'); return false }
    return true
  }

  const submitDelete = async () => {
    if (!id) return
    if (!window.confirm('Удалить объявление? Оно переместится во вкладку «Удаленные».')) return
    setDeleteError(null)
    setDeleteBusy(true)
    try {
      await api.delete(`/v1/task-listings/${id}`)
      navigate('/app/tasks?tab=deleted')
    } catch (e) {
      setDeleteError(e instanceof Error ? e.message : 'Не удалось удалить задание')
    } finally {
      setDeleteBusy(false)
    }
  }

  const submitUnpublish = async () => {
    if (!id || !requireAuth()) return
    const travelOn = !!(listingDeal?.task_travel_started_at && String(listingDeal.task_travel_started_at).trim())
    const execReported = !!String(listingDeal?.task_executor_reported_arrival_at ?? '').trim()
    const executionOn = !!String(listingDeal?.task_execution_started_at ?? '').trim()
    const enRoute = travelOn && !execReported
    const awaitingArrivalConfirm = execReported && !executionOn
    const atCustomer = executionOn
    const msg = atCustomer
      ? 'Снять задание с публикации? Исполнитель уже приступил к выполнению у вас — будет штраф 50% в пользу исполнителя.'
      : awaitingArrivalConfirm
        ? 'Снять задание с публикации? Исполнитель ждёт подтверждения прибытия — возможен штраф 50% в пользу исполнителя.'
        : enRoute
        ? 'Снять задание с публикации? Исполнитель в пути — будет штраф 50% в пользу исполнителя.'
        : 'Снять задание с публикации?'
    if (!window.confirm(msg)) return
    setDeleteError(null)
    setDeleteBusy(true)
    try {
      await api.post(`/v1/task-listings/${id}/unpublish`, {})
      navigate('/app/tasks?tab=mine')
    } catch (e) {
      setDeleteError(e instanceof Error ? e.message : 'Не удалось снять с публикации')
    } finally {
      setDeleteBusy(false)
    }
  }

  /** Исполнитель пишет заказчику (до выбора заказчиком — отдельный чат отклика) */
  const openChatWithCustomer = async () => {
    if (!id || !requireAuth() || !me?.id) return
    try {
      const chat = await api.post<Chat>('/v1/chats', { task_listing_id: id, responder_id: me.id })
      if (chat?.id) navigate(`/app/chats/${chat.id}`)
    } catch { /* ignore */ }
  }

  // Действия сделки вынесены в TaskDealPanel — чтобы логика совпадала с мини-окном в «Активных».

  const handleWithdrawTaskResponse = async () => {
    if (!id || !requireAuth() || !task) return
    if (!window.confirm('Отозвать отклик? Заказчик больше не увидит вас в списке откликнувшихся.')) return
    setWithdrawLoading(true)
    setWithdrawPanelError('')
    try {
      await api.post('/v1/chats/withdraw-task-response', { task_listing_id: id })
      setChooseRespondRecorded(false)
      reloadTaskFromApi()
      reloadDeal()
    } catch (e) {
      const ae = e as ApiRequestError
      if (ae.status === 409) {
        setWithdrawPanelError('Нельзя отозвать: по заданию уже есть активная сделка с вами как исполнителем.')
      } else if (ae.status === 404) {
        setWithdrawPanelError('Отклик не найден или объявление уже недоступно.')
      } else {
        setWithdrawPanelError(e instanceof Error ? e.message : 'Не удалось отозвать отклик')
      }
    } finally {
      setWithdrawLoading(false)
    }
  }

  const handleRespond = async () => {
    if (!id || !requireAuth()) return
    setBookingLoading(true)
    setBookingError('')
    try {
      const meData = await api.get<UserMe>('/v1/users/me')
      const responderId = meData?.id
      if (!responderId) {
        setBookingError('Не удалось определить профиль')
        return
      }
      const parentId = meData.parent_id?.trim()
      if (parentId) {
        await api.post('/v1/family/external-task-requests', { task_listing_id: id })
        setBookingError('')
        navigate('/app/family')
        return
      }
      const useChooseFlow = task
        ? shouldShowCustomerExecutorChoice(task.description, task.listing_status)
        : false

      // Режим choose / pending_selection: только «отклик» (чат), заказчик выберет исполнителя позже.
      if (useChooseFlow) {
        await api.post<Chat>('/v1/chats', { task_listing_id: id, responder_id: responderId })
        setChooseRespondRecorded(true)
        const fresh = await api.get<Task>(`/v1/task-listings/${id}`).catch(() => null)
        if (fresh) setTask(fresh)
        reloadDeal()
        return
      }

      // Режим first (первый откликнувшийся): создаём сделку и переводим в «Активные» (без перехода в чат).
      await api.post<Deal>('/v1/deals', { deal_type: 'task', listing_id: id })
      navigate({ pathname: '/app/tasks', search: '?tab=active' })
    } catch (e) {
      setBookingError(e instanceof Error ? e.message : 'Не удалось откликнуться')
    } finally {
      setBookingLoading(false)
    }
  }

  const selectExecutor = async (executorId: string) => {
    if (!id || !requireAuth() || !task) return
    setBookingError('')
    setSelectingExecutor(executorId)
    try {
      await api.post<Deal>('/v1/deals/task-selection', { listing_id: id, executor_id: executorId })
      const [freshTask, deals] = await Promise.all([
        api.get<Task>(`/v1/task-listings/${id}`),
        api.get<DealSummary[]>('/v1/deals'),
      ])
      setTask(freshTask)
      const list = deals ?? []
      setAllDeals(list)
      let top = pickDealForTaskListing(list, id, task.customer_id, me?.id ?? null, {
        listingStatus: freshTask.listing_status,
      })
      if (!top && (freshTask.listing_status ?? '').trim().toLowerCase() === 'archived') {
        top = pickHistoricTaskDealForViewer(list, id, task.customer_id, me?.id ?? null)
      }
      setListingDeal(top)
    } catch (e) {
      setBookingError(e instanceof Error ? e.message : 'Не удалось выбрать исполнителя')
    } finally {
      setSelectingExecutor(null)
    }
  }

  if (loading || (token && task && !isDemo && !dealsFetchDone)) return <Center py="xl"><Loader /></Center>

  if (notFound || !task) return (
    <Box style={{ minHeight: '100dvh', display: 'flex', flexDirection: 'column', alignItems: 'center', justifyContent: 'center', padding: 32, gap: 16 }}>
      <Text style={{ fontSize: 48 }}>🔍</Text>
      <Text fw={700} size="lg" style={{ color: th.textMain }}>Задание не найдено</Text>
      <Text size="sm" style={{ color: th.textMuted, textAlign: 'center' }}>
        Возможно, оно было удалено или ещё не опубликовано
      </Text>
      <UnstyledButton
        onClick={() => navigate(-1)}
        style={{ marginTop: 8, padding: '10px 24px', borderRadius: 12, background: NADOO.gradient, color: NADOO.onMint, fontWeight: 700, fontSize: 14 }}
      >
        ← Назад
      </UnstyledButton>
    </Box>
  )

  const cat = parseTaskCategory(task.description)
  const catInfo = TASK_CATEGORY_MAP[cat] ?? TASK_CATEGORY_MAP.other
  const isChooseMode = shouldShowCustomerExecutorChoice(task.description, task.listing_status)
  const scheduledDate = isDemo ? demoScheduledDate : parseScheduledDate(task.description)
  const dueAtLabel = !isDemo ? formatTaskDueAt(task.due_at) : null
  const displayDesc = cleanDescription(task.description)
  const fullAddress = parseFullAddress(task.description)
  const panelBg = th.isDark ? 'rgba(255,255,255,0.04)' : '#ffffff'
  const panelBorder = th.isDark ? 'rgba(255,255,255,0.08)' : '#e9ecef'
  const selectionTimerLabel = formatExecutorSelectionCountdown(task.executor_selection_deadline_at, selectionClock)
  const listingStEarly = (task?.listing_status ?? '').trim().toLowerCase()
  const archiveReasonEarly = (task?.archived_reason ?? '').trim().toLowerCase()
  const dealStatusNormEarly = (listingDeal?.status ?? '').trim().toLowerCase()
  const hasCompletedTaskDealInListEarly = !!id && listingHasCompletedTaskDeal(allDeals, id)
  const isOwnerCompletedListing =
    isOwner &&
    !isDemo &&
    (hasCompletedTaskDealInListEarly ||
      dealStatusNormEarly === 'completed' ||
      (listingStEarly === 'archived' && archiveReasonEarly === 'completed'))
  const dealClosedForDock =
    dealStatusNormEarly === 'completed' || dealStatusNormEarly === 'cancelled'
  /** Исполнитель: ждём выбора ИЛИ уже есть сделка — одна нижняя панель не должна пропадать. */
  const showFixedExecutorFlowDock =
    !isDemo &&
    !isOwnerCompletedListing &&
    !dealClosedForDock &&
    !!me?.id &&
    !!task?.customer_id &&
    !eqUuid(task.customer_id, me.id) &&
    ((chooseRespondRecorded && !listingDeal) || (!!listingDeal && isExecutor))
  /**
   * Заказчик: нижняя панель не должна пропадать после «Выбрать».
   * `isChooseMode` часто гаснет (статус уходит с pending_selection), пока сделка уже есть — держим док по факту сделки.
   * Для завершённых объявлений панель скрыта — можно просматривать карточку без блокирующего overlay.
   */
  const showFixedCustomerChooseDock =
    !isDemo &&
    isOwner &&
    !isOwnerCompletedListing &&
    !dealClosedForDock &&
    (!!listingDeal || isChooseMode)

  const pageBottomPadClass =
    showFixedCustomerChooseDock || showFixedExecutorFlowDock
      ? 'pb-[min(46dvh,28rem)]'
      : 'pb-28'

  let statusBadge: { label: string; color: string; bg: string }
  if (isDemo) {
    statusBadge = demoStatus === 'completed'
      ? { label: 'Завершено', color: th.isDark ? '#e9ecef' : '#343a40', bg: th.isDark ? 'rgba(255,255,255,0.08)' : '#f1f3f5' }
      : { label: 'В работе', color: NADOO.mint, bg: 'rgba(7,251,180,0.14)' }
  } else if (listingDeal) {
    if (isExecutor) {
      if (dealStatus === 'draft') statusBadge = { label: 'Ожидает оплаты', color: '#e67700', bg: '#fff9db' }
      else if (dealStatus === 'active') statusBadge = { label: 'В работе', color: NADOO.mint, bg: 'rgba(7,251,180,0.14)' }
      else if (dealStatus === 'pending_confirmation') statusBadge = { label: 'На проверке у заказчика', color: NADOO.violet, bg: 'rgba(121,80,242,0.18)' }
      else if (dealStatus === 'pending_payment') statusBadge = { label: 'Ожидает оплаты', color: '#0d9488', bg: '#e6fffa' }
      else if (dealStatus === 'completed') statusBadge = { label: 'Завершено', color: th.isDark ? '#e9ecef' : '#343a40', bg: th.isDark ? 'rgba(255,255,255,0.08)' : '#f1f3f5' }
      else if (dealStatus === 'cancelled') statusBadge = { label: 'Отменено', color: '#e03131', bg: '#fff5f5' }
      else statusBadge = { label: 'Сделка', color: '#868e96', bg: '#f1f3f5' }
    } else if (isOwner) {
      if (dealStatus === 'draft') statusBadge = { label: 'Ожидает оплаты', color: '#e67700', bg: '#fff9db' }
      else if (dealStatus === 'active') statusBadge = { label: 'В работе', color: NADOO.mint, bg: 'rgba(7,251,180,0.14)' }
      else if (dealStatus === 'pending_confirmation') statusBadge = { label: 'Проверьте выполнение', color: NADOO.violet, bg: 'rgba(121,80,242,0.18)' }
      else if (dealStatus === 'pending_payment') statusBadge = { label: 'Подтвердите оплату', color: '#0d9488', bg: '#e6fffa' }
      else if (dealStatus === 'completed') statusBadge = { label: 'Завершено', color: th.isDark ? '#e9ecef' : '#343a40', bg: th.isDark ? 'rgba(255,255,255,0.08)' : '#f1f3f5' }
      else if (dealStatus === 'cancelled') statusBadge = { label: 'Отменено', color: '#e03131', bg: '#fff5f5' }
      else statusBadge = { label: 'Сделка', color: '#868e96', bg: '#f1f3f5' }
    } else {
      statusBadge = isPaid
        ? { label: 'Занято', color: '#e03131', bg: '#fff5f5' }
        : { label: 'Забронировано', color: '#e67700', bg: '#fff9db' }
    }
  } else {
    statusBadge = isPaid
      ? { label: 'Занято', color: '#e03131', bg: '#fff5f5' }
      : isBooked
        ? { label: 'Забронировано', color: '#e67700', bg: '#fff9db' }
        : { label: 'Открыто', color: th.isDark ? '#e9ecef' : '#343a40', bg: th.isDark ? 'rgba(255,255,255,0.08)' : '#f1f3f5' }
  }

  const activeHero = heroItems[Math.min(heroIdx, Math.max(0, heroItems.length - 1))] ?? null

  const onHeroTouchStart = (e: React.TouchEvent) => {
    const t = e.touches[0]
    if (!t) return
    touchStartRef.current = { x: t.clientX, y: t.clientY }
  }

  const onHeroTouchEnd = (e: React.TouchEvent) => {
    if (heroItems.length <= 1) return
    const start = touchStartRef.current
    touchStartRef.current = null
    const t = e.changedTouches[0]
    if (!start || !t) return
    const dx = t.clientX - start.x
    const dy = t.clientY - start.y
    // Не мешаем вертикальному скроллу
    if (Math.abs(dx) < 40 || Math.abs(dx) < Math.abs(dy)) return
    if (dx < 0) setHeroIdx((x) => (x + 1) % heroItems.length)
    else setHeroIdx((x) => (x - 1 + heroItems.length) % heroItems.length)
  }

  return (
    <div className={`bg-background text-on-background ${pageBottomPadClass}`}>
      {/* Hero / cover */}
      <section
        className="relative w-full h-[360px] bg-surface-container-low"
        onTouchStart={onHeroTouchStart}
        onTouchEnd={onHeroTouchEnd}
      >
        <div className="w-full h-full overflow-hidden relative">
          {activeHero ? (
            activeHero.isVideo ? (
              <video
                src={activeHero.url}
                controls
                playsInline
                className="w-full h-full object-cover object-center"
              />
            ) : (
              <img alt="" className="w-full h-full object-cover object-center" src={activeHero.url} />
            )
          ) : (
            <div className="w-full h-full flex items-center justify-center text-6xl">
              {catInfo.emoji}
            </div>
          )}
          <div className="absolute inset-0 bg-gradient-to-t from-background via-transparent to-transparent" />
        </div>
        <button
          type="button"
          onClick={() => navigate(-1)}
          aria-label="Назад"
          className="absolute top-3 left-3 z-10 text-secondary hover:opacity-80 active:scale-95 duration-150 flex items-center justify-center p-2 rounded-full bg-surface/55 backdrop-blur border border-white/10"
        >
          ←
        </button>
        {heroItems.length > 1 && (
          <>
            <button
              type="button"
              aria-label="Предыдущее фото"
              className="absolute left-3 top-1/2 -translate-y-1/2 z-10 px-3 py-2 rounded-full bg-surface/55 backdrop-blur border border-white/10 text-on-surface"
              onClick={() => setHeroIdx((x) => (x - 1 + heroItems.length) % heroItems.length)}
            >
              ‹
            </button>
            <button
              type="button"
              aria-label="Следующее фото"
              className="absolute right-3 top-1/2 -translate-y-1/2 z-10 px-3 py-2 rounded-full bg-surface/55 backdrop-blur border border-white/10 text-on-surface"
              onClick={() => setHeroIdx((x) => (x + 1) % heroItems.length)}
            >
              ›
            </button>
            <div className="absolute bottom-3 left-0 right-0 z-10 flex items-center justify-center gap-2">
              {heroItems.map((_, i) => (
                <button
                  key={i}
                  type="button"
                  aria-label={`Слайд ${i + 1}`}
                  onClick={() => setHeroIdx(i)}
                  className={`w-2.5 h-2.5 rounded-full border border-white/30 ${i === heroIdx ? 'bg-white/90' : 'bg-white/30'}`}
                />
              ))}
            </div>
          </>
        )}
      </section>

      <div className="px-container-padding mt-[-20px] relative z-20 space-y-xl max-w-lg mx-auto">
        {/* Title + meta */}
        <section className="space-y-sm">
          <div className="flex items-start justify-between gap-3">
            <div className="min-w-0">
              <div className="flex flex-wrap items-center gap-2 mb-2">
                <span
                  className="glass-panel rounded-full px-3 py-1 text-[11px] font-bold uppercase tracking-widest"
                  style={{ color: statusBadge.color }}
                >
                  {statusBadge.label}
                </span>
                {isOwner && (
                  <span className="glass-panel rounded-full px-3 py-1 text-[11px] font-bold uppercase tracking-widest text-on-surface-variant">
                    Вы заказчик
                  </span>
                )}
                {!isOwner && isExecutor && (
                  <span className="glass-panel rounded-full px-3 py-1 text-[11px] font-bold uppercase tracking-widest text-on-surface-variant">
                    Вы исполнитель
                  </span>
                )}
                <span className="glass-panel rounded-full px-3 py-1 text-[11px] font-bold uppercase tracking-widest text-on-surface-variant flex items-center gap-1.5">
                  <span className="text-[14px] leading-none">{catInfo.emoji}</span>
                  {catInfo.label}
                </span>
              </div>
              <h1 className="font-h1 text-h1 text-on-surface leading-tight line-clamp-2">
                {displayDesc.split('\n')[0] || 'Задание'}
              </h1>
            </div>
            <div className="text-right shrink-0">
              <span className="block font-label-sm text-[11px] text-on-surface-variant uppercase tracking-widest mb-1">Вознаграждение</span>
              <span className="font-h1 text-h1 text-primary tracking-tight leading-none">
                {task.reward_amount.toLocaleString('ru-RU')} ₽
              </span>
            </div>
          </div>
          {isOwner && !isDemo && (
            <div className="flex gap-2 pt-1 flex-wrap">
              {isOwnerCompletedListing ? (
                <>
                  <button
                    type="button"
                    onClick={() => navigate(`/app/listings/task/create?republish=${encodeURIComponent(id!)}`)}
                    className="px-4 py-2 rounded-full bg-primary/20 border border-primary/35 text-primary text-xs font-bold uppercase tracking-widest active:scale-[0.98]"
                  >
                    Опубликовать повторно
                  </button>
                  <button
                    type="button"
                    disabled={deleteBusy}
                    onClick={() => void submitDelete()}
                    className="px-4 py-2 rounded-full bg-danger/15 border border-danger/30 text-danger text-xs font-bold uppercase tracking-widest active:scale-[0.98] disabled:opacity-60"
                  >
                    {deleteBusy ? '...' : 'Удалить'}
                  </button>
                </>
              ) : (
                <>
                  <button
                    type="button"
                    onClick={() => navigate(`/app/listings/task/${id}/edit`)}
                    className="px-4 py-2 rounded-full bg-surface-container-highest/40 border border-outline-variant/30 text-on-surface text-xs font-bold uppercase tracking-widest active:scale-[0.98]"
                  >
                    Редактировать
                  </button>
                  <button
                    type="button"
                    disabled={deleteBusy}
                    onClick={() => void submitUnpublish()}
                    className="px-4 py-2 rounded-full bg-warning/15 border border-warning/30 text-warning text-xs font-bold uppercase tracking-widest active:scale-[0.98] disabled:opacity-60"
                  >
                    {deleteBusy ? '...' : 'Снять с публикации'}
                  </button>
                  <button
                    type="button"
                    disabled={deleteBusy}
                    onClick={() => void submitDelete()}
                    className="px-4 py-2 rounded-full bg-danger/15 border border-danger/30 text-danger text-xs font-bold uppercase tracking-widest active:scale-[0.98] disabled:opacity-60"
                  >
                    {deleteBusy ? '...' : 'Удалить'}
                  </button>
                </>
              )}
            </div>
          )}
          {isOwner && deleteError && (
            <Alert color="red" title="Ошибка">{deleteError}</Alert>
          )}
        </section>

        {isOwnerCompletedListing && (
          <section className="glass-panel rounded-card p-md glow-purple border border-outline-variant/30 mx-5 mb-4">
            <div className="flex items-start gap-3">
              <span className="material-symbols-outlined text-secondary shrink-0 mt-0.5">check_circle</span>
              <div className="min-w-0 flex-1">
                <p className="font-bold text-on-surface text-sm">Задание завершено</p>
                <p className="text-xs text-on-surface-variant mt-2 leading-relaxed">
                  Объявление в архиве. Можно опубликовать повторно или удалить из списка.
                </p>
              </div>
            </div>
          </section>
        )}

        {/* Основной контент — оставляем существующую логику/блоки ниже */}
        <Box style={{ marginTop: 0, paddingLeft: 0, paddingRight: 0 }}>

        {/* Вознаграждение + сроки */}
        <Box
          style={{
            display: 'grid',
            gridTemplateColumns: 'repeat(auto-fit, minmax(140px, 1fr))',
            gap: 10,
            marginBottom: 12,
          }}
        >
          <Box style={{ background: panelBg, borderRadius: 16, padding: '14px 16px', border: `1px solid ${panelBorder}`, boxShadow: th.isDark ? '0 2px 12px rgba(0,0,0,0.3)' : '0 4px 16px rgba(0,0,0,0.08)' }}>
            <Text size="xs" style={{ color: th.textMuted }}>Вознаграждение</Text>
            <Text fw={900} size="xl" style={{ color: th.isDark ? NADOO.mint : '#0d9488' }} mt={2}>
              {task.reward_amount.toLocaleString('ru-RU')} ₽
            </Text>
            <Text size="xs" style={{ color: th.textMuted }}>Выплата после завершения</Text>
          </Box>
          {scheduledDate && (
            <Box style={{ background: panelBg, borderRadius: 16, padding: '14px 16px', border: `1px solid ${panelBorder}`, boxShadow: th.isDark ? '0 2px 12px rgba(0,0,0,0.3)' : '0 4px 16px rgba(0,0,0,0.08)' }}>
              <Text size="xs" style={{ color: th.textMuted }}>Когда (пожелание)</Text>
              <Text fw={700} size="sm" style={{ color: th.textMain, marginTop: 4, lineHeight: 1.3 }}>{scheduledDate}</Text>
            </Box>
          )}
          {dueAtLabel && (
            <Box style={{ background: panelBg, borderRadius: 16, padding: '14px 16px', border: `1px solid ${panelBorder}`, boxShadow: th.isDark ? '0 2px 12px rgba(0,0,0,0.3)' : '0 4px 16px rgba(0,0,0,0.08)' }}>
              <Text size="xs" style={{ color: th.textMuted }}>Сделать до (дедлайн)</Text>
              <Text fw={700} size="sm" style={{ color: th.textMain, marginTop: 4, lineHeight: 1.3 }}>{dueAtLabel}</Text>
            </Box>
          )}
        </Box>

        {/* Заказчик (разместивший объявление) — с рейтингом, как у исполнителя */}
        {!isDemo && task.customer_id && (
          <Box style={{ background: panelBg, borderRadius: 16, padding: '14px 16px', marginBottom: 12, border: `1px solid ${panelBorder}` }}>
            <Text fw={700} size="sm" style={{ color: th.textMain }} mb={10}>Заказчик</Text>
            <Box style={{ display: 'flex', alignItems: 'center', gap: 12 }}>
              {customerProfile ? (
                <PublicUserAvatar profile={customerProfile} userId={task.customer_id} />
              ) : (
                <Box
                  style={{
                    width: 48,
                    height: 48,
                    borderRadius: '50%',
                    background: th.isDark ? 'rgba(121,80,242,0.2)' : '#f3f0ff',
                    display: 'flex',
                    alignItems: 'center',
                    justifyContent: 'center',
                    fontSize: 18,
                    fontWeight: 800,
                    color: NADOO.violet,
                    flexShrink: 0,
                  }}
                >
                  {customerLabel.charAt(0).toUpperCase()}
                </Box>
              )}
              <Box style={{ flex: 1, minWidth: 0 }}>
                <Text fw={700} size="sm" style={{ color: th.textMain }} lineClamp={2}>
                  {isOwner ? 'Вы' : customerLabel}
                </Text>
                <Text size="xs" c="dimmed" mt={2}>
                  {isOwner ? 'Вы разместили задание' : 'Разместил объявление'}
                </Text>
                <Box mt={4}>
                  <ProfileRatingInline
                    avg={customerProfile?.rating_avg}
                    count={customerProfile?.rating_count}
                  />
                </Box>
              </Box>
            </Box>
          </Box>
        )}

        {/* Описание задания */}
        <Box style={{ background: panelBg, borderRadius: 16, padding: '14px 16px', marginBottom: 12, border: `1px solid ${panelBorder}` }}>
          <Text fw={700} size="sm" style={{ color: th.textMain }} mb={8}>Описание задания</Text>
          <Text size="sm" style={{ color: th.textSub, whiteSpace: 'pre-wrap', lineHeight: 1.6 }}>{displayDesc}</Text>
          {fullAddress && (
            <Box mt={10} style={{ paddingTop: 10, borderTop: `1px solid ${th.divider}` }}>
              <Text size="xs" style={{ color: th.textMuted }}>Полный адрес</Text>
              <Text size="sm" fw={600} style={{ color: th.textMain, marginTop: 4 }}>{fullAddress}</Text>
            </Box>
          )}
        </Box>

        {!isDemo && listingDeal?.executor_id && (
          <Box style={{ background: panelBg, borderRadius: 16, padding: '14px 16px', marginBottom: 12, border: `1px solid ${panelBorder}` }}>
            <Text fw={700} size="sm" style={{ color: th.textMain }} mb={10}>Исполнитель</Text>
            <Box style={{ display: 'flex', alignItems: 'center', gap: 12 }}>
              <Box
                style={{
                  width: 48,
                  height: 48,
                  borderRadius: '50%',
                  background: th.isDark ? 'rgba(121,80,242,0.22)' : '#f3f0ff',
                  display: 'flex',
                  alignItems: 'center',
                  justifyContent: 'center',
                  fontSize: 18,
                  fontWeight: 800,
                  color: NADOO.violet,
                  flexShrink: 0,
                }}
              >
                {(executorProfile?.display_name ?? '?').trim().charAt(0).toUpperCase()}
              </Box>
              <Box style={{ flex: 1, minWidth: 0 }}>
                <Text fw={700} size="sm" style={{ color: th.textMain }}>
                  {isExecutor ? 'Вы' : (executorProfile?.display_name ?? 'Загрузка…')}
                </Text>
                <Text size="xs" c="dimmed" mt={2}>
                  {isExecutor ? 'Вы назначены исполнителем по этой сделке' : 'Исполнитель по сделке'}
                </Text>
              </Box>
            </Box>
          </Box>
        )}

        {/* Медиа внизу убрали — показываем сверху в hero-карусели */}

        {/* Исполнитель (для демо) */}
        {demoExecutor && <ExecutorSection executor={demoExecutor} th={th} />}

        {/* Карта */}
        <Box style={{ background: panelBg, borderRadius: 16, overflow: 'hidden', marginBottom: 12, border: `1px solid ${panelBorder}` }}>
          <Box style={{ padding: '12px 16px', borderBottom: `1px solid ${th.divider}`, display: 'flex', alignItems: 'center', gap: 8 }}>
            <Text style={{ fontSize: 16 }}>📍</Text>
            <Text fw={600} size="sm" style={{ color: th.textMain }}>Местоположение</Text>
          </Box>
          <Map2GIS
            center={[task.latitude, task.longitude]}
            zoom={15}
            markers={[
              {
                id: 'task',
                latitude: task.latitude,
                longitude: task.longitude,
                kind: 'task',
              },
            ]}
            height={200}
            style={{ width: '100%', borderRadius: 0 }}
          />
        </Box>

        {/* Кнопки действий */}
        <Stack gap="sm">
          {bookingError && <Alert color="red" title="Ошибка">{bookingError}</Alert>}

          {isDemo ? (
            <Box style={{ background: th.isDark ? 'rgba(255,255,255,0.06)' : '#f8f9fa', borderRadius: 14, padding: '12px 16px', textAlign: 'center', border: `1px solid ${th.cardBorder}` }}>
              <Text size="sm" fw={600} style={{ color: th.textMain }}>📋 Демо-задание</Text>
              <Text size="xs" style={{ color: th.textMuted, marginTop: 4 }}>
                {demoStatus === 'completed' ? 'Задание успешно завершено и оплачено' : 'Реальный отклик доступен для объявлений из каталога'}
              </Text>
            </Box>
          ) : (
            <>
              {isOwner && listingDeal && !showFixedCustomerChooseDock && !isOwnerCompletedListing && (
                <Stack gap="sm">
                  <TaskCounterpartySection deal={listingDeal} meId={me?.id ?? null} variant="page" />
                  <TaskDealPanel
                    deal={listingDeal as unknown as TaskDealPanelDeal}
                    meId={me?.id ?? null}
                    onRefresh={reloadDeal}
                    variant="page"
                    onDealClosed={handleDealClosed}
                  />
                </Stack>
              )}

              {isExecutor && listingDeal && !showFixedExecutorFlowDock && (
                <Stack gap="sm">
                  <TaskCounterpartySection deal={listingDeal} meId={me?.id ?? null} variant="page" />
                  <TaskDealPanel
                    deal={listingDeal as unknown as TaskDealPanelDeal}
                    meId={me?.id ?? null}
                    onRefresh={reloadDeal}
                    variant="page"
                    onDealClosed={handleDealClosed}
                  />
                  {(dealStatus === 'pending_confirmation' || dealStatus === 'pending_payment') && (
                    <Box mt={2}>
                      <TaskSupportLinks
                        compact
                        hint={
                          dealStatus === 'pending_confirmation'
                            ? 'Если заказчик не подтверждает без причины — обратитесь в поддержку.'
                            : undefined
                        }
                      />
                    </Box>
                  )}
                </Stack>
              )}

              {!isOwner && !isExecutor && listingDeal && (
                <Text size="sm" c="dimmed" ta="center">
                  Это задание уже в работе у другого исполнителя.
                </Text>
              )}

            </>
          )}
        </Stack>

        {/* Отклики — владелец; в режиме выбора без сделки список дублируется в нижней мини-панели */}
        {isOwner && taskChats.length > 0 && !(isChooseMode && !listingDeal) && (
          <Box mt="lg" style={{ background: panelBg, borderRadius: 16, padding: '14px 16px', border: `1px solid ${panelBorder}` }}>
            <Text fw={700} size="sm" style={{ color: th.textMain }} mb={10}>Отклики исполнителей</Text>
            <Stack gap="sm">
              {taskChats.map((row) => {
                const name = responderProfiles[row.responder_id]?.display_name ?? 'Пользователь'
                const isChosenExecutor =
                  !!listingDeal?.executor_id && eqUuid(row.responder_id, listingDeal.executor_id)
                const selectionClosed = !!listingDeal && ['draft', 'active', 'pending_confirmation', 'pending_payment', 'completed'].includes(dealStatus)
                return (
                  <Box key={row.chat_id} style={{ background: th.isDark ? 'rgba(255,255,255,0.04)' : '#f8f9fa', borderRadius: 12, padding: '12px 14px' }}>
                    <Box style={{ display: 'flex', alignItems: 'center', gap: 8, flexWrap: 'wrap' }}>
                      <Text size="sm" fw={600} style={{ color: th.textMain }}>{name}</Text>
                      {isChosenExecutor && selectionClosed && (
                        <Text size="xs" fw={700} style={{ color: th.textMain, background: th.isDark ? 'rgba(255,255,255,0.06)' : '#f1f3f5', padding: '2px 8px', borderRadius: 8 }}>
                          Исполнитель по сделке
                        </Text>
                      )}
                    </Box>
                    <Box style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginTop: 8, flexWrap: 'wrap', gap: 8 }}>
                      <UnstyledButton onClick={() => navigate(`/app/chats/${row.chat_id}`)} style={{ fontSize: 13, fontWeight: 600, color: NADOO.mint }}>
                        Открыть чат →
                      </UnstyledButton>
                      {isChooseMode && (
                        selectionClosed ? (
                          isChosenExecutor ? (
                            <Text size="xs" fw={700} style={{ color: th.textMain }}>Выбран исполнителем</Text>
                          ) : (
                            <Text size="xs" c="dimmed">Выбрали другого исполнителя</Text>
                          )
                        ) : (
                          <Button
                            size="xs"
                            onClick={() => selectExecutor(row.responder_id)}
                            loading={selectingExecutor === row.responder_id}
                            disabled={isPaid}
                          >
                            Выбрать исполнителем
                          </Button>
                        )
                      )}
                    </Box>
                  </Box>
                )
              })}
            </Stack>
          </Box>
        )}

      </Box>
      </div>

      {/* Fixed Bottom Action Bar (как в аренде) */}
      {!isDemo && !isOwner && !isExecutor && !listingDeal && !chooseRespondRecorded && (
        <div className="fixed bottom-20 left-0 right-0 z-40 bg-surface/90 backdrop-blur-2xl border-t border-white/5 px-container-padding py-md pb-safe flex justify-between items-center shadow-[0_-10px_25px_-5px_rgba(0,0,0,0.5)]">
          <div className="flex flex-col">
            <span className="font-label-sm text-[11px] text-on-surface-variant uppercase tracking-widest mb-1">Задание</span>
            <div className="flex items-baseline gap-1">
              <span className="font-h1 text-h1 text-primary text-glow tracking-tight leading-none">
                {task.reward_amount.toLocaleString('ru-RU')} ₽
              </span>
            </div>
          </div>
          <button
            type="button"
            disabled={bookingLoading}
            onClick={handleRespond}
            className="bg-gradient-emerald text-background font-label-sm text-[11px] uppercase tracking-widest px-lg py-3.5 rounded-full shadow-[0_0_25px_rgba(0,236,236,0.3)] active:scale-95 transition-all duration-200 font-bold flex items-center gap-2 disabled:opacity-50"
          >
            {!token ? 'Войти и откликнуться' : 'Откликнуться'}
            <span className="material-symbols-outlined text-[18px]">arrow_forward</span>
          </button>
        </div>
      )}

      {/* Одна нижняя панель: заказчик — выбор исполнителя → сделка (не исчезает после «Выбрать»). */}
      {showFixedCustomerChooseDock && (
        <div className="fixed bottom-20 left-0 right-0 z-40 bg-surface/90 backdrop-blur-2xl border-t border-white/5 px-container-padding py-md pb-safe shadow-[0_-10px_25px_-5px_rgba(0,0,0,0.5)]">
          <div className="max-w-lg mx-auto flex flex-col gap-2 max-h-[min(52vh,420px)]">
            {(listingDeal || (taskChatsLoaded && taskChats.length > 0)) && (
              <span className="font-label-sm text-[11px] text-on-surface-variant uppercase tracking-widest shrink-0">
                {listingDeal ? 'Сделка по заданию' : 'Отклики исполнителей'}
              </span>
            )}
            {listingDeal ? (
              <div className="overflow-y-auto min-h-0 flex-1 -mx-1 px-1 flex flex-col gap-3" onClick={(e) => e.stopPropagation()}>
                <TaskCounterpartySection deal={listingDeal} meId={me?.id ?? null} variant="page" />
                <TaskDealPanel
                  deal={listingDeal as unknown as TaskDealPanelDeal}
                  meId={me?.id ?? null}
                  onRefresh={() => {
                    void reloadDeal()
                    reloadTaskFromApi()
                  }}
                  variant="page"
                  onDealClosed={handleDealClosed}
                />
              </div>
            ) : !taskChatsLoaded ? (
              <div className="flex items-center justify-center gap-2 py-3 text-on-surface-variant text-xs">
                <Loader size="sm" />
                Загрузка откликов…
              </div>
            ) : taskChats.length === 0 ? (
              <p className="text-xs text-on-surface-variant leading-snug">
                Пока никто не откликнулся. Обновите список позже или откройте страницу задания.
              </p>
            ) : (
              <>
                <ExecutorChoiceTimerStrip countdownText={selectionTimerLabel} />
                <p className="text-xs text-on-surface-variant leading-snug">
                  Подтвердите исполнителя. Если не выберете вовремя, первый откликнувшийся получит заказ автоматически.
                </p>
                {bookingError ? (
                  <p className="text-xs text-danger font-medium">{bookingError}</p>
                ) : null}
                <div className="overflow-y-auto flex flex-col gap-2 pr-0.5 -mr-0.5 min-h-0 flex-1">
                  {taskChats.map((row) => {
                    const name = responderProfiles[row.responder_id]?.display_name ?? 'Исполнитель'
                    return (
                      <div
                        key={row.chat_id}
                        className="flex items-center justify-between gap-2 rounded-inner border border-outline-variant/40 bg-surface-container-high px-3 py-2.5"
                      >
                        <span className="text-sm font-semibold text-on-surface truncate min-w-0">{name}</span>
                        <div className="flex flex-wrap items-center justify-end gap-2 shrink-0 max-w-[55%] min-w-0">
                          <button
                            type="button"
                            onClick={() => navigate(`/app/chats/${row.chat_id}`)}
                            className="text-center text-[11px] font-semibold leading-snug text-primary px-2 py-2 rounded-lg border border-primary/30 whitespace-normal break-words max-w-full"
                          >
                            Чат
                          </button>
                          <button
                            type="button"
                            onClick={() => void selectExecutor(row.responder_id)}
                            disabled={!!selectingExecutor}
                            className="text-center text-[11px] font-semibold leading-snug bg-gradient-emerald text-background px-2 py-2 rounded-lg font-bold disabled:opacity-50 active:scale-95 transition-transform whitespace-normal break-words max-w-full"
                          >
                            {selectingExecutor === row.responder_id ? '…' : 'Выбрать'}
                          </button>
                        </div>
                      </div>
                    )
                  })}
                </div>
              </>
            )}
          </div>
        </div>
      )}

      {/* Одна нижняя панель: исполнитель — ожидание выбора → сделка. */}
      {showFixedExecutorFlowDock && (
        <div className="fixed bottom-20 left-0 right-0 z-40 bg-surface/90 backdrop-blur-2xl border-t border-white/5 px-container-padding py-md pb-safe shadow-[0_-10px_25px_-5px_rgba(0,0,0,0.5)]">
          <div className="max-w-lg mx-auto flex flex-col gap-2 max-h-[min(52vh,420px)]">
            <span className="font-label-sm text-[11px] text-on-surface-variant uppercase tracking-widest shrink-0">
              Сделка по заданию
            </span>
            {!listingDeal ? (
              <>
                <ExecutorChoiceTimerStrip countdownText={selectionTimerLabel} />
                <p className="text-sm text-on-surface leading-snug">
                  Вы откликнулись. Дождитесь, пока заказчик выберет исполнителя — здесь же появятся чат и дальнейшие шаги.
                </p>
                {task.listing_status === 'pending_selection' ? (
                  <p className="text-[11px] text-on-surface-variant leading-snug">
                    Если заказчик не выберет за 30 минут, задание закрепится за первым откликнувшимся и начнётся этап «время на дорогу».
                  </p>
                ) : null}
                {withdrawPanelError ? (
                  <p className="text-xs text-danger font-medium">{withdrawPanelError}</p>
                ) : null}
                <button
                  type="button"
                  onClick={() => void openChatWithCustomer()}
                  className="w-full rounded-lg border border-outline-variant/50 bg-surface-container-high py-2.5 text-sm font-bold text-on-surface"
                >
                  Чат с заказчиком
                </button>
                <button
                  type="button"
                  disabled={withdrawLoading}
                  onClick={() => void handleWithdrawTaskResponse()}
                  className="self-start text-center text-[11px] font-semibold leading-snug text-on-surface-variant border border-outline-variant/50 rounded-lg px-3 py-2 hover:bg-surface-container-high disabled:opacity-50 max-w-full whitespace-normal break-words"
                >
                  {withdrawLoading ? 'Отзыв…' : 'Отказаться от отклика'}
                </button>
              </>
            ) : (
              <div className="overflow-y-auto min-h-0 flex-1 -mx-1 px-1 flex flex-col gap-3" onClick={(e) => e.stopPropagation()}>
                <TaskCounterpartySection deal={listingDeal} meId={me?.id ?? null} variant="page" />
                <TaskDealPanel
                  deal={listingDeal as unknown as TaskDealPanelDeal}
                  meId={me?.id ?? null}
                  onRefresh={() => {
                    void reloadDeal()
                    reloadTaskFromApi()
                  }}
                  variant="page"
                  onDealClosed={handleDealClosed}
                />
                {(dealStatus === 'pending_confirmation' || dealStatus === 'pending_payment') && (
                  <div className="mt-2">
                    <TaskSupportLinks
                      compact
                      hint={
                        dealStatus === 'pending_confirmation'
                          ? 'Если заказчик не подтверждает без причины — обратитесь в поддержку.'
                          : undefined
                      }
                    />
                  </div>
                )}
              </div>
            )}
          </div>
        </div>
      )}

      <DealReviewModal
        dealId={reviewDealId}
        targetUserId={reviewTargetId}
        opened={reviewOpen}
        onClose={() => setReviewOpen(false)}
      />
    </div>
  )
}
