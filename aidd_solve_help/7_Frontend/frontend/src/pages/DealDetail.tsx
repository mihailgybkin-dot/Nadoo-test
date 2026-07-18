import { useNavigate, useParams, useSearchParams } from 'react-router-dom'
import { useEffect, useMemo, useRef, useState } from 'react'
import {
  Text,
  Paper,
  Stack,
  Button,
  Center,
  Loader,
  Alert,
  Group,
  Box,
  Badge,
  UnstyledButton,
  Textarea,
  Divider,
  Modal,
} from '@mantine/core'
import { api } from '../auth'
import { NADOO } from '../theme/nadooTokens'
import { Map2GIS } from '../components/map/Map2GIS'
import { fetchUserProfile, type UserProfile } from '../lib/userProfile'
import { TaskSupportLinks } from '../lib/taskSupport'
import {
  bookingCountdownRemainingMs,
  formatCountdownMs,
  formatHms,
  rentalActiveElapsedMs,
  rentalRemainingToNextChargeMs,
} from '../lib/rentalElapsed'

function normUuid(s: string | undefined | null): string {
  return (s ?? '').trim().toLowerCase()
}
function eqUuid(a: string | undefined | null, b: string | undefined | null): boolean {
  const x = normUuid(a)
  const y = normUuid(b)
  return x.length > 0 && x === y
}

/** Отмена доставки — только арендодатель, до зачисления первого периода. */
function canLandlordCancelDelivery(deal: Deal | null, meId: string | undefined): boolean {
  if (!deal || deal.deal_type !== 'rental' || deal.status !== 'active') return false
  if (deal.first_period_paid_to_landlord) return false
  const dc = (deal.delivery_choice || 'pickup').trim()
  if (dc !== 'delivery_city' && dc !== 'delivery_out_of_city') return false
  return eqUuid(deal.landlord_id, meId)
}

/** Отмена самовывоза — только арендатор, в первый час после старта сделки. */
function canTenantCancelPickup(deal: Deal | null, meId: string | undefined): boolean {
  if (!deal || deal.deal_type !== 'rental' || deal.status !== 'active') return false
  if (deal.first_period_paid_to_landlord) return false
  const dc = (deal.delivery_choice || 'pickup').trim()
  if (dc !== 'pickup') return false
  if (!eqUuid(deal.tenant_id, meId)) return false
  const started = deal.started_at ? Date.parse(deal.started_at) : NaN
  if (!Number.isFinite(started)) return false
  return Date.now() - started <= 60 * 60 * 1000
}

function tenantCancelPickupFeeHint(deal: Deal | null): string {
  const started = deal?.started_at ? Date.parse(deal.started_at) : NaN
  if (!Number.isFinite(started) || !deal) return ''
  const elapsedMin = (Date.now() - started) / 60000
  if (elapsedMin <= 10) return 'Первые 10 минут — отмена без удержаний с арендодателя.'
  if (elapsedMin <= 60) {
    return 'С 11-й по 60-ю минуту с баланса арендодателя удерживается до 50% стоимости выбранного периода (час или сутки).'
  }
  return ''
}

type Deal = {
  id: string
  deal_type: 'rental' | 'task'
  status: string
  started_at?: string
  completed_at?: string
  rental_listing_id?: string
  task_listing_id?: string
  tenant_id?: string
  landlord_id?: string
  customer_id?: string
  executor_id?: string
  total_amount?: number | string
  pickup_photo_urls?: string[]
  tenant_handover_photo_urls?: string[]
  landlord_handover_confirmed_at?: string
  return_photo_urls?: string[]
  return_note?: string
  return_requested_at?: string
  rental_period_mode?: string
  delivery_choice?: string
  delivery_fee_rub?: string
  buyout_requested?: boolean
  first_period_paid_to_landlord?: boolean
  escrow_deposit_rub?: string
  escrow_first_period_rub?: string
  /** ISO: следующее автосписание продления (час / сутки) */
  rental_next_charge_at?: string
  /** Конец окна бесплатной брони (60 мин после создания), до подтверждения получения */
  booking_free_until_at?: string
  delivery_fee_paid_to_landlord?: boolean
  /** После завершения сделки — можно оставить отзыв контрагенту */
  review_pending?: boolean
  review_target_user_id?: string
  handover_inspection_ends_at?: string
  tenant_reported_handover_arrival_at?: string
  tenant_receipt_confirmed_at?: string
  inspection_photo_urls?: string[]
  penalty_landlord_rub?: string
  dispute_opened_at?: string
  dispute_opened_by?: string
  dispute_reason?: string
  dispute_resolved_at?: string
  dispute_resolution?: string
}

/** Первый период и доставка (если есть) удержаны / зачислены — можно завершать возврат. */
function isRentalHandoverPayoutComplete(d: Deal): boolean {
  if (!d.first_period_paid_to_landlord) return false
  const del = Number(d.delivery_fee_rub ?? 0)
  if (del > 0) return !!d.delivery_fee_paid_to_landlord
  return true
}

type RentalListing = {
  id: string
  owner_id: string
  title: string
  latitude: number
  longitude: number
  price_per_period: number
  description?: string
}
type TaskListing = {
  id: string
  customer_id: string
  description: string
  latitude: number
  longitude: number
  reward_amount: number
}

function taskFrozenAmountRub(task: TaskListing | null): number {
  if (!task?.reward_amount && task?.reward_amount !== 0) return 0
  const n = Number(task.reward_amount)
  return Number.isFinite(n) ? n : 0
}

function dealHasRentalEscrow(d: Deal | null): boolean {
  if (!d || d.deal_type !== 'rental') return false
  const t = d.total_amount
  if (t !== undefined && t !== null && String(t).trim() !== '') return true
  const e = d.escrow_deposit_rub
  if (e !== undefined && e !== null && String(e).trim() !== '') return true
  const fp = d.escrow_first_period_rub
  return fp !== undefined && fp !== null && String(fp).trim() !== ''
}

function parseBuyoutRub(description?: string): number {
  if (!description) return 0
  const m = description.match(/\nАренда с выкупом: ([^\n]+)/)
  if (!m?.[1]) return 0
  const n = parseInt(m[1].replace(/\D/g, ''), 10)
  return Number.isFinite(n) ? n : 0
}
type UserMe = { id: string; first_name?: string; last_name?: string; phone?: string }

const NAMES = ['Иван', 'Егор', 'Алексей', 'Дмитрий', 'Андрей', 'Никита', 'Максим', 'Сергей']

function profileFor(id: string) {
  let acc = 0
  for (let i = 0; i < id.length; i++) acc += id.charCodeAt(i)
  const idx = acc % NAMES.length
  return {
    name: NAMES[idx],
    rating: (4.6 + (acc % 5) * 0.1).toFixed(1),
    reviews: 8 + (acc % 24),
  }
}

function displayNameFromProfile(profile: UserProfile | null, userId: string): string {
  const d = profile?.display_name?.trim()
  if (d) return d
  return profileFor(userId).name
}

function statusUi(status: string): { label: string; color: string } {
  switch (status) {
    case 'draft':                return { label: 'Ожидает оплаты',             color: 'yellow' }
    case 'active':               return { label: 'Активна',                    color: 'blue'   }
    case 'pending_confirmation': return { label: 'Ожидает подтверждения',      color: 'violet' }
    case 'pending_payment':      return { label: 'Ожидает оплаты исполнителю',  color: 'teal'   }
    case 'return_requested':     return { label: 'Ожидает приёмки возврата',   color: 'orange' }
    case 'dispute':              return { label: 'Спор — средства заморожены', color: 'red'    }
    case 'completed':            return { label: 'Завершена',                  color: 'green'  }
    case 'cancelled':            return { label: 'Отменена',                   color: 'red'    }
    default:                     return { label: status,                       color: 'gray'   }
  }
}

function colorForUserId(id: string): string {
  let acc = 0
  for (let i = 0; i < id.length; i++) acc += id.charCodeAt(i)
  const colors = ['#4c6ef5', '#d6336c', '#0ca678', NADOO.violet, '#e67700', '#1971c2', '#2f9e44', '#ae3ec9']
  return colors[acc % colors.length]
}

function formatDate(dateStr?: string): string {
  if (!dateStr) return '—'
  return new Date(dateStr).toLocaleDateString('ru-RU', { day: '2-digit', month: '2-digit', year: 'numeric' })
}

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

const CATEGORY_MAP: Record<string, { emoji: string; gradient: string; label: string }> = {
  tools:       { emoji: '🔧', gradient: 'linear-gradient(135deg, #fff3bf, #ffd43b)', label: 'Инструменты' },
  car:         { emoji: '🚗', gradient: 'linear-gradient(135deg, #e7f5ff, #74c0fc)', label: 'Авто'         },
  moto:        { emoji: '🏍️', gradient: 'linear-gradient(135deg, #f3f0ff, #b197fc)', label: 'Мото'         },
  electronics: { emoji: '🖥️', gradient: 'linear-gradient(135deg, #e3fafc, #66d9e8)', label: 'Электроника'  },
  home:        { emoji: '🏠', gradient: 'linear-gradient(135deg, #fff0f6, #f783ac)', label: 'Для дома'     },
  baby:        { emoji: '👶', gradient: 'linear-gradient(135deg, #f0fff4, #69db7c)', label: 'Детские'      },
  medical:     { emoji: '🩺', gradient: 'linear-gradient(135deg, #e8f5e9, #a5d6a7)', label: 'Медтехника'   },
  sport:       { emoji: '🎿', gradient: 'linear-gradient(135deg, #fff8e1, #ffca28)', label: 'Спорт'        },
  other:       { emoji: '📦', gradient: 'linear-gradient(135deg, #f1f3f5, #ced4da)', label: 'Другое'       },
}

const TASK_CATEGORY_MAP: Record<string, string> = {
  repair: '🔨', driver: '🚗', cleaning: '🧹',
  moving: '📦', it: '💻', elderly: '👴', garden: '🌿', other: '📋',
}
const TASK_CATEGORY_BG: Record<string, string> = {
  repair:  'linear-gradient(135deg, #fff3bf, #ffd43b)',
  driver:  'linear-gradient(135deg, #e7f5ff, #74c0fc)',
  cleaning:'linear-gradient(135deg, #f0fff4, #69db7c)',
  moving:  'linear-gradient(135deg, #f3f0ff, #b197fc)',
  it:      'linear-gradient(135deg, #e3fafc, #66d9e8)',
  elderly: 'linear-gradient(135deg, #fff0f6, #f783ac)',
  garden:  'linear-gradient(135deg, #ebfbee, #8ce99a)',
  other:   'linear-gradient(135deg, #f1f3f5, #ced4da)',
}

function parseRentalCategory(description?: string): string {
  if (!description) return 'other'
  const match = description.match(/\nКатегория: (\w+)/)
  return match?.[1] ?? 'other'
}

function parseTaskCategory(description: string): string {
  const match = description.match(/\nКатегория: (\w+)/)
  return match?.[1] ?? 'other'
}

function cleanDescription(description: string): string {
  return description
    .replace(/\nКатегория: \w+/g, '')
    .replace(/\nРежим: \w+/g, '')
    .replace(/\nКогда: .+/g, '')
    .trim()
}

// ─── Компонент загрузки фото ───────────────────────────────
function PhotoUploader({
  label,
  hint,
  onUploaded,
  loading,
  disabled,
  multiple = true,
}: {
  label: string
  hint?: string
  onUploaded: (url: string) => void
  loading: boolean
  disabled?: boolean
  multiple?: boolean
}) {
  const inputRef = useRef<HTMLInputElement>(null)
  const [preview, setPreview] = useState<string | null>(null)
  const [uploading, setUploading] = useState(false)
  const [err, setErr] = useState('')

  const handleFile = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const files = Array.from(e.target.files ?? [])
    if (files.length === 0) return
    setErr('')

    // Локальный превью (первый файл)
    try {
      const first = files[0]
      const reader = new FileReader()
      reader.onload = (ev) => setPreview(ev.target?.result as string)
      reader.readAsDataURL(first)
    } catch {
      // ignore preview failures
    }

    // Загрузка на сервер
    setUploading(true)
    try {
      const uploaded: string[] = []
      const errors: string[] = []
      for (const file of files) {
        try {
          const form = new FormData()
          form.append('file', file)
          const data = await api.postForm<{ url?: string }>('/v1/upload', form)
          if (!data?.url) throw new Error('Сервер не вернул URL файла')
          uploaded.push(data.url)
        } catch (ex) {
          errors.push(ex instanceof Error ? ex.message : 'Ошибка загрузки')
        }
      }
      for (const url of uploaded) onUploaded(url)
      if (uploaded.length === 0) {
        setErr(errors[0] ?? 'Ошибка загрузки')
      } else if (errors.length > 0) {
        setErr(`Загружено ${uploaded.length}, не удалось ${errors.length}`)
      }
    } catch (ex) {
      setErr(ex instanceof Error ? ex.message : 'Ошибка загрузки')
    } finally {
      setUploading(false)
      if (inputRef.current) inputRef.current.value = ''
    }
  }

  return (
    <Box>
      <Text size="xs" fw={600} mb={4}>{label}</Text>
      {hint && <Text size="xs" c="dimmed" mb={8}>{hint}</Text>}
      {preview && (
        <Box mb={8} style={{ borderRadius: 10, overflow: 'hidden', maxWidth: 240 }}>
          <img src={preview} alt="превью" style={{ width: '100%', display: 'block', borderRadius: 10 }} />
        </Box>
      )}
      <Group gap="sm">
        <Button
          variant="light"
          size="xs"
          loading={uploading || loading}
          disabled={disabled}
          onClick={() => inputRef.current?.click()}
        >
          📷 Выбрать фото
        </Button>
      </Group>
      <input
        ref={inputRef}
        type="file"
        accept="image/*"
        capture="environment"
        multiple={multiple}
        style={{ display: 'none' }}
        onChange={handleFile}
      />
      {err && <Text size="xs" c="red" mt={4}>{err}</Text>}
    </Box>
  )
}

// ─── Сетка фото ───────────────────────────────────────────
function PhotoGrid({ urls, label }: { urls: string[]; label: string }) {
  if (urls.length === 0) {
    return (
      <Box>
        <Text size="xs" c="dimmed" fw={600} mb={4}>{label}</Text>
        <Text size="xs" c="dimmed">Фото не добавлены</Text>
      </Box>
    )
  }
  return (
    <Box>
      <Text size="xs" fw={600} c="dimmed" mb={6}>{label}</Text>
      <Box style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
        {urls.map((u, i) => (
          <a key={i} href={u} target="_blank" rel="noreferrer">
            <img
              src={u}
              alt={`фото ${i + 1}`}
              style={{
                width: 100, height: 100,
                objectFit: 'cover', borderRadius: 10,
                border: '2px solid #dee2e6',
              }}
            />
          </a>
        ))}
      </Box>
    </Box>
  )
}

export default function DealDetail() {
  const { dealId } = useParams<{ dealId: string }>()
  const navigate = useNavigate()
  const [searchParams] = useSearchParams()
  const [deal, setDeal] = useState<Deal | null>(null)
  const [me, setMe] = useState<UserMe | null>(null)
  const [rentalListing, setRentalListing] = useState<RentalListing | null>(null)
  const [taskListing, setTaskListing] = useState<TaskListing | null>(null)
  const [paymentError, setPaymentError] = useState('')
  const [yookassaLoading, setYookassaLoading] = useState(false)
  const [pageLoading, setPageLoading] = useState(true)
  const [returnNote, setReturnNote] = useState('')
  const [rentalActLoading, setRentalActLoading] = useState(false)
  const [rentalActError, setRentalActError] = useState('')
  const [buyoutLoading, setBuyoutLoading] = useState(false)
  const [taskActLoading, setTaskActLoading] = useState(false)
  const [taskActError, setTaskActError] = useState('')
  const [rentalListingArchiveBusy, setRentalListingArchiveBusy] = useState(false)
  // Буфер URL для фото возврата (заполняется после загрузки файла)
  const [pendingReturnUrls, setPendingReturnUrls] = useState<string[]>([])
  const [pendingHandoverUrls, setPendingHandoverUrls] = useState<string[]>([])
  const [pendingInspectionUrls, setPendingInspectionUrls] = useState<string[]>([])
  const [pendingLandlordPickupUrls, setPendingLandlordPickupUrls] = useState<string[]>([])
  const [otherPartyProfile, setOtherPartyProfile] = useState<UserProfile | null>(null)
  const [landlordProfile, setLandlordProfile] = useState<UserProfile | null>(null)
  const [tenantProfile, setTenantProfile] = useState<UserProfile | null>(null)
  const [disputeFormOpen, setDisputeFormOpen] = useState(false)
  const [disputeReason, setDisputeReason] = useState('')
  const [disputeBusy, setDisputeBusy] = useState(false)
  const [disputeError, setDisputeError] = useState('')
  const [reviewOpen, setReviewOpen] = useState(false)
  const [reviewStars, setReviewStars] = useState(5)
  const [reviewText, setReviewText] = useState('')
  const [reviewBusy, setReviewBusy] = useState(false)
  const [reviewErr, setReviewErr] = useState('')

  const reloadDeal = async () => {
    if (!dealId) return
    try {
      const d = await api.get<Deal>(`/v1/deals/${dealId}`)
      setDeal(d)
    } catch { /* ignore */ }
  }

  useEffect(() => {
    if (!dealId) return
    const escrowDone = searchParams.get('escrow') === 'done'
    const stubOk = searchParams.get('stub_payment') === 'success'
    if (escrowDone || stubOk) {
      void (async () => {
        try {
          await api.post(`/v1/deals/${dealId}/deposit`, {})
        } catch { /* webhook may have already confirmed */ }
        await reloadDeal()
      })()
    }
  }, [dealId, searchParams])

  useEffect(() => {
    if (!dealId) return
    Promise.all([
      api.get<Deal>(`/v1/deals/${dealId}`),
      api.get<UserMe>('/v1/users/me'),
    ])
      .then(async ([dealData, meData]) => {
        setDeal(dealData)
        setMe(meData)

        if (dealData.rental_listing_id) {
          try {
            const listing = await api.get<RentalListing>(`/v1/rental-listings/${dealData.rental_listing_id}`)
            setRentalListing(listing)
          } catch { /* ignore */ }
        }
        if (dealData.task_listing_id) {
          try {
            const listing = await api.get<TaskListing>(`/v1/task-listings/${dealData.task_listing_id}`)
            setTaskListing(listing)
          } catch { /* ignore */ }
        }
      })
      .catch(() => setDeal(null))
      .finally(() => setPageLoading(false))
  }, [dealId])

  useEffect(() => {
    if (!deal) return
    const listingId = deal.rental_listing_id?.trim()
    if (deal.deal_type === 'rental' && deal.status === 'completed' && listingId) {
      navigate(`/app/rentals/${listingId}`, { replace: true })
      return
    }
    const st = (deal.status ?? '').trim().toLowerCase()
    if (
      deal.deal_type === 'rental' &&
      ['draft', 'active', 'pending_confirmation', 'return_requested'].includes(st)
    ) {
      navigate(`/app/rentals/active/${deal.id}`, { replace: true })
    }
  }, [deal, navigate])

  const [, setRenewalTick] = useState(0)
  useEffect(() => {
    if (!deal?.rental_next_charge_at || deal.status !== 'active') return
    const id = window.setInterval(() => setRenewalTick((x) => x + 1), 1000)
    return () => window.clearInterval(id)
  }, [deal?.rental_next_charge_at, deal?.status])

  const [, setBookingTick] = useState(0)
  useEffect(() => {
    if (
      deal?.deal_type !== 'rental'
      || deal.status !== 'active'
      || deal.first_period_paid_to_landlord
      || !deal.booking_free_until_at?.trim()
      || deal.tenant_reported_handover_arrival_at?.trim()
    ) {
      return
    }
    const id = window.setInterval(() => setBookingTick((x) => x + 1), 1000)
    return () => window.clearInterval(id)
  }, [deal?.deal_type, deal?.status, deal?.first_period_paid_to_landlord, deal?.booking_free_until_at, deal?.tenant_reported_handover_arrival_at])

  const [, setInspectionTick] = useState(0)
  useEffect(() => {
    if (deal?.deal_type !== 'rental' || deal.status !== 'active' || !deal.handover_inspection_ends_at?.trim()) {
      return
    }
    const id = window.setInterval(() => setInspectionTick((x) => x + 1), 1000)
    return () => window.clearInterval(id)
  }, [deal?.deal_type, deal?.status, deal?.handover_inspection_ends_at])

  useEffect(() => {
    const terminal = deal?.status === 'completed' || deal?.status === 'cancelled'
    if (terminal && deal.review_pending && deal.review_target_user_id) {
      setReviewOpen(true)
    }
  }, [deal?.status, deal?.review_pending, deal?.review_target_user_id])

  useEffect(() => {
    if (!dealId || !deal?.rental_next_charge_at || deal.status !== 'active') return
    const id = window.setInterval(() => {
      void api.get<Deal>(`/v1/deals/${dealId}`).then(setDeal).catch(() => {})
    }, 45000)
    return () => window.clearInterval(id)
  }, [dealId, deal?.rental_next_charge_at, deal?.status])

  // Роли: UUID сравниваем без учёта регистра (как в API)
  const isCustomer = !!(me?.id && deal?.customer_id && eqUuid(me.id, deal.customer_id))
  const isExecutor = !!(me?.id && deal?.executor_id && eqUuid(me.id, deal.executor_id))
  const isLandlord = !!(me?.id && deal?.landlord_id && eqUuid(me.id, deal.landlord_id))
  const isTenant = !!(me?.id && deal?.tenant_id && eqUuid(me.id, deal.tenant_id))

  const otherPartyIdTask = useMemo(() => {
    if (!deal || deal.deal_type !== 'task') return ''
    if (isCustomer && deal.executor_id) return deal.executor_id.trim()
    if (isExecutor && deal.customer_id) return deal.customer_id.trim()
    return ''
  }, [deal, isCustomer, isExecutor])

  useEffect(() => {
    if (!deal || deal.deal_type !== 'rental') {
      setLandlordProfile(null)
      setTenantProfile(null)
      return
    }
    const lid = deal.landlord_id?.trim()
    const tid = deal.tenant_id?.trim()
    if (!lid || !tid) {
      setLandlordProfile(null)
      setTenantProfile(null)
      return
    }
    let cancelled = false
    Promise.all([fetchUserProfile(lid), fetchUserProfile(tid)]).then(([lp, tp]) => {
      if (!cancelled) {
        setLandlordProfile(lp)
        setTenantProfile(tp)
      }
    })
    return () => {
      cancelled = true
    }
  }, [deal?.id, deal?.deal_type, deal?.landlord_id, deal?.tenant_id])

  useEffect(() => {
    if (!otherPartyIdTask) {
      setOtherPartyProfile(null)
      return
    }
    let cancelled = false
    fetchUserProfile(otherPartyIdTask).then((p) => {
      if (!cancelled) setOtherPartyProfile(p)
    })
    return () => {
      cancelled = true
    }
  }, [otherPartyIdTask])

  const isPaid = deal?.status === 'active' || deal?.status === 'completed'

  // ─── Оплата ────────────────────────────────────────────
  /** Подтверждение оплаты: сервер активирует сделку только при succeeded-платеже у провайдера. */
  const doDeposit = async () => {
    if (!dealId) return
    setPaymentError('')
    try {
      await api.post(`/v1/deals/${dealId}/deposit`, {})
      await reloadDeal()
    } catch (e) {
      setPaymentError(e instanceof Error ? e.message : 'Платёж ещё не подтверждён')
    }
  }

  const payEscrow = async () => {
    if (!dealId) return
    setPaymentError('')
    setYookassaLoading(true)
    try {
      const res = await api.post<{ confirmation_url?: string }>(`/v1/deals/${dealId}/escrow/pay`, {})
      if (res.confirmation_url) {
        window.location.href = res.confirmation_url
        return
      }
      await reloadDeal()
    } catch (e) {
      setPaymentError(e instanceof Error ? e.message : 'Не удалось инициировать оплату')
    } finally {
      setYookassaLoading(false)
    }
  }

  const payWithYooKassa = payEscrow

  // ─── Задание: двухшаговое завершение ───────────────────
  const doMarkDone = async () => {
    if (!dealId) return
    setTaskActError('')
    setTaskActLoading(true)
    try {
      await api.post(`/v1/deals/${dealId}/mark-done`, {})
      await reloadDeal()
    } catch (e) {
      setTaskActError(e instanceof Error ? e.message : 'Ошибка')
    } finally {
      setTaskActLoading(false)
    }
  }

  const doCustomerAcknowledge = async () => {
    if (!dealId) return
    setTaskActError('')
    setTaskActLoading(true)
    try {
      await api.post(`/v1/deals/${dealId}/customer-acknowledge`, {})
      await reloadDeal()
    } catch (e) {
      setTaskActError(e instanceof Error ? e.message : 'Ошибка')
    } finally {
      setTaskActLoading(false)
    }
  }

  const doConfirmTask = async () => {
    if (!dealId) return
    setTaskActError('')
    setTaskActLoading(true)
    try {
      await api.post(`/v1/deals/${dealId}/complete`, {})
      await reloadDeal()
    } catch (e) {
      setTaskActError(e instanceof Error ? e.message : 'Ошибка')
    } finally {
      setTaskActLoading(false)
    }
  }

  const confirmHandover = async () => {
    if (!dealId) return
    setRentalActError('')
    setRentalActLoading(true)
    try {
      await api.post(`/v1/deals/${dealId}/confirm-handover`, {})
      await reloadDeal()
    } catch (e) {
      setRentalActError(e instanceof Error ? e.message : 'Не удалось подтвердить получение')
    } finally {
      setRentalActLoading(false)
    }
  }

  const submitHandoverPhotos = async () => {
    if (!dealId || pendingHandoverUrls.length === 0) return
    setRentalActError('')
    setRentalActLoading(true)
    try {
      await api.post(`/v1/deals/${dealId}/handover-photos`, { photo_urls: pendingHandoverUrls })
      setPendingHandoverUrls([])
      await reloadDeal()
    } catch (e) {
      setRentalActError(e instanceof Error ? e.message : 'Не удалось отправить фото')
    } finally {
      setRentalActLoading(false)
    }
  }

  const submitInspectionPhotos = async () => {
    if (!dealId || pendingInspectionUrls.length === 0) return
    setRentalActError('')
    setRentalActLoading(true)
    try {
      await api.post(`/v1/deals/${dealId}/inspection-photos`, { photo_urls: pendingInspectionUrls })
      setPendingInspectionUrls([])
      await reloadDeal()
    } catch (e) {
      setRentalActError(e instanceof Error ? e.message : 'Не удалось сохранить фото осмотра')
    } finally {
      setRentalActLoading(false)
    }
  }

  const landlordConfirmHandoverTransfer = async () => {
    if (!dealId) return
    setRentalActError('')
    setRentalActLoading(true)
    try {
      await api.post(`/v1/deals/${dealId}/handover/landlord-confirm`, {})
      await reloadDeal()
    } catch (e) {
      setRentalActError(e instanceof Error ? e.message : 'Не удалось подтвердить передачу')
    } finally {
      setRentalActLoading(false)
    }
  }

  const reportHandoverArrival = async () => {
    if (!dealId) return
    setRentalActError('')
    setRentalActLoading(true)
    try {
      await api.post(`/v1/deals/${dealId}/report-handover-arrival`, {})
      await reloadDeal()
    } catch (e) {
      setRentalActError(e instanceof Error ? e.message : 'Не удалось отметить прибытие')
    } finally {
      setRentalActLoading(false)
    }
  }

  const submitLandlordPickupPhotos = async () => {
    if (!dealId || pendingLandlordPickupUrls.length === 0) return
    setRentalActError('')
    setRentalActLoading(true)
    try {
      await api.post(`/v1/deals/${dealId}/pickup-photos`, { photo_urls: pendingLandlordPickupUrls })
      setPendingLandlordPickupUrls([])
      await reloadDeal()
    } catch (e) {
      setRentalActError(e instanceof Error ? e.message : 'Не удалось сохранить фото')
    } finally {
      setRentalActLoading(false)
    }
  }

  const openDispute = async () => {
    if (!dealId || !disputeReason.trim()) return
    setDisputeError('')
    setDisputeBusy(true)
    try {
      const res = await api.post<Deal>(`/v1/deals/${dealId}/dispute`, { reason: disputeReason.trim() })
      setDeal(res)
      setDisputeFormOpen(false)
      setDisputeReason('')
    } catch (e) {
      setDisputeError(e instanceof Error ? e.message : 'Не удалось открыть спор')
    } finally {
      setDisputeBusy(false)
    }
  }

  const cancelRentalDeal = async () => {
    if (!dealId || !deal) return
    const landlordDel = canLandlordCancelDelivery(deal, me?.id)
    const tenantPu = canTenantCancelPickup(deal, me?.id)
    if (!landlordDel && !tenantPu) return
    let msg = 'Отменить сделку?'
    if (landlordDel) {
      msg = 'Отменить сделку? Замороженные средства арендатора вернутся на его баланс.'
    } else if (tenantPu) {
      const h = tenantCancelPickupFeeHint(deal)
      msg = h ? `Отменить сделку? ${h}` : 'Отменить сделку? Заморозка вернётся на ваш баланс.'
    }
    if (!window.confirm(msg)) return
    setRentalActError('')
    setRentalActLoading(true)
    try {
      const res = await api.post<Deal>(`/v1/deals/${dealId}/cancel-rental`, {})
      setDeal(res)
    } catch (e) {
      setRentalActError(e instanceof Error ? e.message : 'Не удалось отменить сделку')
    } finally {
      setRentalActLoading(false)
    }
  }

  // ─── Аренда: завершить аренду (фото необязательны) ──────────────────────
  const submitReturn = async () => {
    if (!dealId) return
    setRentalActError('')
    setRentalActLoading(true)
    try {
      const urls = pendingReturnUrls.map((u) => u.trim()).filter(Boolean)
      await api.post(`/v1/deals/${dealId}/return`, {
        photo_urls: urls,
        note: returnNote.trim() || undefined,
      })
      setPendingReturnUrls([])
      setReturnNote('')
      await reloadDeal()
    } catch (e) {
      setRentalActError(e instanceof Error ? e.message : 'Не удалось отправить')
    } finally {
      setRentalActLoading(false)
    }
  }

  const submitDealReview = async () => {
    if (!dealId || !deal?.review_target_user_id) return
    setReviewErr('')
    setReviewBusy(true)
    try {
      await api.post(`/v1/deals/${dealId}/review`, {
        target_user_id: deal.review_target_user_id,
        stars: reviewStars,
        comment: reviewText.trim() || undefined,
      })
      setReviewOpen(false)
      await reloadDeal()
    } catch (e) {
      setReviewErr(e instanceof Error ? e.message : 'Не удалось отправить отзыв')
    } finally {
      setReviewBusy(false)
    }
  }

  // ─── Аренда: принять возврат ───────────────────────────
  const submitAcceptReturn = async () => {
    if (!dealId) return
    setRentalActError('')
    setRentalActLoading(true)
    try {
      await api.post(`/v1/deals/${dealId}/accept-return`, {})
      await reloadDeal()
    } catch (e) {
      setRentalActError(e instanceof Error ? e.message : 'Ошибка')
    } finally {
      setRentalActLoading(false)
    }
  }

  const openChat = async () => {
    if (!deal) return
    const body = deal.rental_listing_id
      ? { rental_listing_id: deal.rental_listing_id }
      : { task_listing_id: deal.task_listing_id, responder_id: deal.executor_id }
    try {
      const chat = await api.post<{ id: string }>('/v1/chats', body)
      if (chat?.id) navigate(`/app/chats/${chat.id}`)
    } catch { /* ignore */ }
  }

  const doBuyout = async () => {
    if (!dealId) return
    setRentalActError('')
    setBuyoutLoading(true)
    try {
      await api.post(`/v1/deals/${dealId}/buyout`, {})
      await reloadDeal()
    } catch (e) {
      setRentalActError(e instanceof Error ? e.message : 'Не удалось оформить выкуп. Проверьте баланс.')
    } finally {
      setBuyoutLoading(false)
    }
  }

  if (pageLoading) return <Center py="xl"><Loader /></Center>
  if (!deal) return <Center py="xl"><Text c="dimmed">Сделка не найдена</Text></Center>

  const { label: sLabel, color: sColor } = statusUi(deal.status)

  const isRental  = deal.deal_type === 'rental'
  const lat       = rentalListing?.latitude ?? taskListing?.latitude
  const lng       = rentalListing?.longitude ?? taskListing?.longitude
  const listingId = rentalListing?.id ?? taskListing?.id ?? ''

  const rentalCat     = parseRentalCategory(rentalListing?.description)
  const rentalCatInfo = CATEGORY_MAP[rentalCat] ?? { emoji: '🔑', gradient: 'linear-gradient(135deg, #e7f5ff, #c5e6ff)', label: 'Аренда' }
  const taskCat       = taskListing ? parseTaskCategory(taskListing.description) : 'other'
  const taskEmoji     = TASK_CATEGORY_MAP[taskCat] ?? '📋'
  const taskBg        = TASK_CATEGORY_BG[taskCat] ?? TASK_CATEGORY_BG.other

  const landlordHandoverConfirmed = !!(deal.landlord_handover_confirmed_at?.trim())
  const tenantAtHandoverLocation = !!(deal.tenant_reported_handover_arrival_at?.trim())
  const isPickupRental = !deal.delivery_choice || deal.delivery_choice === 'pickup'
  const transferArchiveUrls =
    (deal.tenant_handover_photo_urls && deal.tenant_handover_photo_urls.length > 0)
      ? deal.tenant_handover_photo_urls
      : (deal.pickup_photo_urls ?? [])

  return (
    <Stack gap="md" p="md" style={{ minHeight: 'calc(100dvh - 52px - 62px)', background: '#f8f9fa' }}>
      <UnstyledButton
        onClick={() => navigate(-1)}
        style={{ color: NADOO.mint, fontSize: 14, display: 'flex', alignItems: 'center', gap: 4 }}
      >
        ← Назад
      </UnstyledButton>

      {isRental && dealHasRentalEscrow(deal) && (
        <Paper p="lg" radius="md" withBorder style={{ background: 'linear-gradient(145deg,#e7f5ff 0%,#ffffff 55%)', borderColor: '#74c0fc' }}>
          <Stack gap="sm">
            <Group justify="space-between" wrap="nowrap" align="flex-start">
              <Box>
                <Text fw={800} size="lg">Бронь и эскроу</Text>
                <Text size="xs" c="dimmed" mt={4}>
                  {isTenant ? (
                    <>
                      Средства заморожены на вашем кошельке до завершения сделки. После передачи вещи арендодателю первый период
                      {Number(deal.delivery_fee_rub ?? 0) > 0 ? ' и доставка ' : ' '}зачисляются арендодателю.
                    </>
                  ) : (
                    <>
                      По сделке заморожены средства арендатора (залог и первый период
                      {Number(deal.delivery_fee_rub ?? 0) > 0 ? ', доставка' : ''}
                      ). После того как арендатор подтвердит получение, вам зачислят оплату периода
                      {Number(deal.delivery_fee_rub ?? 0) > 0 ? ' и доставки' : ''}.
                    </>
                  )}
                </Text>
              </Box>
              <Badge size="lg" color={sColor} variant="filled">{sLabel}</Badge>
            </Group>
            <Divider />
            <Group grow>
              <Box>
                <Text size="xs" c="dimmed">Тариф</Text>
                <Text fw={600} size="sm">
                  {deal.rental_period_mode === 'hourly' ? 'Почасовая' : 'Посуточная'}
                </Text>
              </Box>
              <Box>
                <Text size="xs" c="dimmed">Получение</Text>
                <Text fw={600} size="sm">
                  {deal.delivery_choice === 'delivery_city' ? 'Доставка по городу' : deal.delivery_choice === 'delivery_out_of_city' ? 'За город (доставка по согласованию)' : 'Самовывоз'}
                </Text>
              </Box>
            </Group>
            <Group grow>
              <Box p="sm" style={{ background: '#fff', borderRadius: 8, border: '1px solid #e9ecef' }}>
                <Text size="xs" c="dimmed">Залог</Text>
                <Text fw={700} size="sm">{Number(deal.escrow_deposit_rub ?? 0).toLocaleString('ru-RU')} ₽</Text>
              </Box>
              <Box p="sm" style={{ background: '#fff', borderRadius: 8, border: '1px solid #e9ecef' }}>
                <Text size="xs" c="dimmed">Первый период</Text>
                <Text fw={700} size="sm">{Number(deal.escrow_first_period_rub ?? 0).toLocaleString('ru-RU')} ₽</Text>
              </Box>
              <Box p="sm" style={{ background: '#fff', borderRadius: 8, border: '1px solid #e9ecef' }}>
                <Text size="xs" c="dimmed">Доставка</Text>
                <Text fw={700} size="sm">{Number(deal.delivery_fee_rub ?? 0).toLocaleString('ru-RU')} ₽</Text>
              </Box>
            </Group>
            <Group grow>
              <Box p="sm" style={{ background: '#fff', borderRadius: 8, border: '1px solid #e9ecef' }}>
                <Text size="xs" c="dimmed">Всего заморожено</Text>
                <Text fw={800} c="blue">{Number(deal.total_amount ?? 0).toLocaleString('ru-RU')} ₽</Text>
              </Box>
              <Box p="sm" style={{ background: '#fff', borderRadius: 8, border: '1px solid #e9ecef' }}>
                <Text size="xs" c="dimmed">Перечисление арендодателю</Text>
                <Text fw={700} size="sm" c={deal.first_period_paid_to_landlord ? 'green' : 'orange'}>
                  {deal.first_period_paid_to_landlord ? 'Выполнено (аренда и доставка — отдельные проводки в кошельке)' : 'После подтверждения передачи и получения'}
                </Text>
              </Box>
            </Group>
          </Stack>
        </Paper>
      )}

      {isRental && deal.status === 'active' && !isRentalHandoverPayoutComplete(deal) && !deal.tenant_receipt_confirmed_at?.trim() && deal.booking_free_until_at?.trim() && !tenantAtHandoverLocation && (() => {
        const bookingLeft = bookingCountdownRemainingMs(deal.booking_free_until_at)
        const isPickup = !deal.delivery_choice || deal.delivery_choice === 'pickup'
        return (
          <Paper p="md" radius="md" withBorder style={{ borderColor: '#ffec99', background: 'linear-gradient(145deg,#fff9db 0%,#fff 100%)' }}>
            <Stack gap="xs">
              <Text fw={700} size="md">⏳ Бронь (бесплатно)</Text>
              <Text size="sm">
                {isPickup ? 'Осталось приехать за вещью: ' : 'Осталось времени брони: '}
                <Text span fw={800} component="span" c={bookingLeft > 0 ? 'orange' : 'red'}>
                  {formatCountdownMs(bookingLeft)}
                </Text>
              </Text>
              <Text size="xs" c="dimmed">
                {bookingLeft > 0
                  ? (isPickup
                    ? 'Самовывоз: платная аренда начнётся только после подтверждения получения (10 минут на осмотр после передачи). Списание по таймеру брони без получения не выполняется.'
                    : 'Доставка: списание первого периода и доставки — только после подтверждения получения вещи. Подтвердите получение в сделке.')
                  : 'Время бесплатной брони истекло — подтвердите передачу и получение в сделке. Если передача не начнётся в течение часа, бронь отменится автоматически с полным возвратом заморозки арендатору.'}
              </Text>
            </Stack>
          </Paper>
        )
      })()}

      {isRental && deal.status === 'active' && !deal.tenant_receipt_confirmed_at?.trim() && tenantAtHandoverLocation && deal.handover_inspection_ends_at?.trim() && (() => {
        const inspLeft = bookingCountdownRemainingMs(deal.handover_inspection_ends_at)
        return (
          <Paper p="md" radius="md" withBorder style={{ borderColor: '#d0bfff', background: 'linear-gradient(145deg,#f3f0ff 0%,#fff 100%)' }}>
            <Stack gap="xs">
              <Text fw={700} size="md">🔍 Осмотр (10 мин)</Text>
              <Text size="sm">
                Осталось:{' '}
                <Text span fw={800} component="span" c={inspLeft > 0 ? 'indigo' : 'dimmed'}>
                  {inspLeft > 0 ? formatCountdownMs(inspLeft) : '0:00:00 — авто-подтверждение получения'}
                </Text>
              </Text>
              <Text size="xs" c="dimmed">
                Можно приложить фото дефектов. Подтвердите получение или дождитесь автоподтверждения, если бронь не отменена.
              </Text>
            </Stack>
          </Paper>
        )
      })()}

      {isRental && deal.status === 'active' && isRentalHandoverPayoutComplete(deal) && deal.rental_next_charge_at && (() => {
        const nextRub = deal.rental_period_mode === 'hourly'
          ? parseHourlyRateFromDesc(rentalListing?.description)
          : (rentalListing?.price_per_period ?? 0)
        const elapsed = rentalActiveElapsedMs({
          rental_next_charge_at: deal.rental_next_charge_at,
          rental_period_mode: deal.rental_period_mode,
          first_period_paid_to_landlord: deal.first_period_paid_to_landlord,
          started_at: deal.started_at,
        })
        const rem = rentalRemainingToNextChargeMs(deal.rental_next_charge_at)
        const modeLabel = deal.rental_period_mode === 'hourly' ? 'часа' : 'суток'
        return (
          <Paper p="md" radius="md" withBorder style={{ borderColor: '#69db7c', background: 'linear-gradient(145deg,#ebfbee 0%,#fff 100%)' }}>
            <Stack gap="xs">
              <Text fw={700} size="md">⏱ Аренда идёт</Text>
              <Text size="sm">
                Прошло в текущем периоде ({modeLabel}):{' '}
                <Text span fw={800} component="span" c="green">{formatHms(elapsed)}</Text>
              </Text>
              <Text size="xs" c="dimmed">
                До следующего списания: {formatHms(rem)} · затем с баланса арендатора спишется{' '}
                {deal.rental_period_mode === 'hourly' ? 'следующий час' : 'следующие сутки'} ({Number(nextRub).toLocaleString('ru-RU')} ₽). Участники получат уведомление.
              </Text>
            </Stack>
          </Paper>
        )
      })()}

      {isRental && isTenant && parseBuyoutRub(rentalListing?.description) > 0 && !deal.buyout_requested
        && (deal.status === 'active' || deal.status === 'return_requested') && (
        <Paper p="md" radius="md" withBorder style={{ borderColor: '#8ce99a', background: 'linear-gradient(145deg,#ebfbee 0%,#fff 100%)' }}>
          <Stack gap="sm">
            <Text fw={700} size="md">💰 Выкуп</Text>
            <Text size="xs" c="dimmed">
              Оформить выкуп по цене из объявления. Учитываются замороженные средства и баланс (операции отобразятся в кошельке).
            </Text>
            <Button color="green" loading={buyoutLoading} onClick={doBuyout}>
              Выкупить за {parseBuyoutRub(rentalListing?.description).toLocaleString('ru-RU')} ₽
            </Button>
          </Stack>
        </Paper>
      )}

      {/* Задание: сразу под «Назад» — главные действия, без прокрутки через карту и статусы */}
      {!isRental && taskActError && (
        <Alert color="red" title="Ошибка">{taskActError}</Alert>
      )}

      {!isRental && isCustomer && (deal.status === 'active' || deal.status === 'pending_confirmation' || deal.status === 'pending_payment') && (
        <Paper p="md" radius="md" withBorder>
          <Stack gap="sm">
            <Text fw={700} size="md">Задание и оплата</Text>
            <Text size="xs" c="dimmed">
              «Задание выполнено» станет доступна после того, как исполнитель отметит выполнение.
              «Оплатить задание» — после вашего «Задание выполнено».
            </Text>
            <Stack gap="xs">
              <Button
                color="green"
                variant={deal.status === 'pending_payment' ? 'light' : 'filled'}
                disabled={deal.status === 'active' || deal.status === 'pending_payment'}
                loading={taskActLoading && deal.status === 'pending_confirmation'}
                onClick={doCustomerAcknowledge}
              >
                {deal.status === 'pending_payment' ? '✓ Задание выполнено (принято вами)' : 'Задание выполнено'}
              </Button>
              <Text size="xs" fw={600} c="dimmed">
                Оплата исполнителю
              </Text>
              <Button
                color="blue"
                variant={deal.status === 'pending_payment' ? 'filled' : 'light'}
                disabled={deal.status !== 'pending_payment'}
                loading={taskActLoading && deal.status === 'pending_payment'}
                onClick={doConfirmTask}
                style={{
                  fontWeight: 800,
                  borderWidth: deal.status === 'pending_payment' ? undefined : 1,
                  borderStyle: 'solid',
                  borderColor: '#dee2e6',
                }}
              >
                Оплатить задание
              </Button>
              {deal.status !== 'pending_payment' && (
                <Text size="xs" c="dimmed" style={{ lineHeight: 1.45 }}>
                  Кнопка «Оплатить задание» активируется после вашего «Задание выполнено» (когда исполнитель уже отметил работу выполненной).
                </Text>
              )}
              <TaskSupportLinks
                hint={
                  deal.status === 'pending_confirmation'
                    ? 'Если исполнитель отметил выполнение, а вы не готовы подтвердить или возник спор — напишите в поддержку.'
                    : undefined
                }
              />
            </Stack>
          </Stack>
        </Paper>
      )}

      {!isRental && (deal.status === 'active' || deal.status === 'draft') && isExecutor && (
        <Paper p="md" radius="md" withBorder style={{ borderColor: NADOO.mint }}>
          <Stack gap="sm">
            <Text fw={700} size="sm">Задание выполнено</Text>
            <Text size="xs" c="dimmed">
              Нажмите, когда работа сделана. После этого у заказчика активируется его кнопка «Задание выполнено».
            </Text>
            <Button color="blue" loading={taskActLoading} onClick={doMarkDone}>
              Задание выполнено
            </Button>
          </Stack>
        </Paper>
      )}

      {!isRental && (deal.status === 'pending_confirmation' || deal.status === 'pending_payment') && isExecutor && (
        <Paper p="md" radius="md" withBorder style={{ borderColor: NADOO.violet }}>
          <Stack gap="sm">
            <Text fw={700} size="sm" c="violet">⏳ Ожидаем действий заказчика</Text>
            <Text size="xs" c="dimmed">
              Заказчик подтверждает приёмку и нажимает «Оплатить задание».
            </Text>
            <TaskSupportLinks
              hint={
                deal.status === 'pending_confirmation'
                  ? 'Если заказчик не нажимает подтверждение без причины — обратитесь в поддержку.'
                  : undefined
              }
            />
          </Stack>
        </Paper>
      )}

      {/* ─── Карточка объявления ─── */}
      <Paper p="md" radius="md" withBorder>
        <Stack gap="sm">
          <Group gap="md" wrap="nowrap">
            <Box style={{
              width: 56, height: 56, borderRadius: 12,
              background: isRental ? rentalCatInfo.gradient : taskBg,
              display: 'flex', alignItems: 'center', justifyContent: 'center',
              fontSize: 26, flexShrink: 0,
            }}>
              {isRental ? rentalCatInfo.emoji : taskEmoji}
            </Box>
            <Box style={{ flex: 1, minWidth: 0 }}>
              <Text fw={700} size="md" lineClamp={2}>
                {isRental
                  ? (rentalListing?.title ?? 'Аренда')
                  : (taskListing ? cleanDescription(taskListing.description).split('\n')[0] : 'Задание')}
              </Text>
              <Group gap="xs" mt={4} align="center">
                <Text fw={700} c={isRental ? 'blue' : 'green'} size="sm">
                  {isRental
                    ? `${rentalListing?.price_per_period?.toLocaleString('ru-RU') ?? '—'} ₽/день`
                    : `💰 ${taskListing?.reward_amount?.toLocaleString('ru-RU') ?? '—'} ₽`}
                </Text>
                <Badge color={sColor} variant="light" size="sm">{sLabel}</Badge>
              </Group>
            </Box>
          </Group>

          {lat !== undefined && lng !== undefined && (
            <>
              <Text size="xs" c="dimmed" fw={500}>📍 На карте</Text>
              <Map2GIS
                center={[lat, lng]}
                zoom={14}
                markers={[{ id: listingId, latitude: lat, longitude: lng, kind: isRental ? 'rental' : 'task' }]}
                height={200}
              />
            </>
          )}
        </Stack>
      </Paper>

      {/* ─── Участники: аренда — обе стороны; задание — контрагент ─── */}
      {isRental && deal.tenant_id?.trim() && deal.landlord_id?.trim() && (() => {
        const lid = deal.landlord_id.trim()
        const tid = deal.tenant_id.trim()
        const landlordName = displayNameFromProfile(landlordProfile, lid)
        const tenantName = displayNameFromProfile(tenantProfile, tid)
        const iAmL = eqUuid(me?.id, lid)
        const iAmT = eqUuid(me?.id, tid)
        return (
          <Paper p="md" radius="md" withBorder>
            <Text fw={700} size="md" mb="sm">Участники сделки</Text>
            <Stack gap="md">
              <Group gap="md" wrap="nowrap" align="flex-start">
                <Box
                  style={{
                    width: 48,
                    height: 48,
                    borderRadius: 10,
                    flexShrink: 0,
                    background: colorForUserId(lid),
                    display: 'flex',
                    alignItems: 'center',
                    justifyContent: 'center',
                    fontSize: 18,
                    fontWeight: 800,
                    color: 'white',
                  }}
                  aria-hidden
                >
                  {landlordName.charAt(0).toUpperCase() || '?'}
                </Box>
                <Box style={{ flex: 1, minWidth: 0 }}>
                  <Group gap={6} mb={2}>
                    <Badge size="sm" variant="light" color="blue">Арендодатель</Badge>
                    {iAmL ? <Badge size="xs" color="blue">Вы</Badge> : null}
                  </Group>
                  <Text fw={700} size="sm">{landlordName}</Text>
                  <Text size="xs" c="dimmed">Владелец объявления</Text>
                </Box>
                {!iAmL && (
                  <Button size="xs" variant="light" onClick={openChat}>Написать</Button>
                )}
              </Group>
              <Group gap="md" wrap="nowrap" align="flex-start">
                <Box
                  style={{
                    width: 48,
                    height: 48,
                    borderRadius: 10,
                    flexShrink: 0,
                    background: colorForUserId(tid),
                    display: 'flex',
                    alignItems: 'center',
                    justifyContent: 'center',
                    fontSize: 18,
                    fontWeight: 800,
                    color: 'white',
                  }}
                  aria-hidden
                >
                  {tenantName.charAt(0).toUpperCase() || '?'}
                </Box>
                <Box style={{ flex: 1, minWidth: 0 }}>
                  <Group gap={6} mb={2}>
                    <Badge size="sm" variant="light" color="grape">Арендатор</Badge>
                    {iAmT ? <Badge size="xs" color="grape">Вы</Badge> : null}
                  </Group>
                  <Text fw={700} size="sm">{tenantName}</Text>
                  <Text size="xs" c="dimmed">Бронирует вещь</Text>
                </Box>
                {!iAmT && (
                  <Button size="xs" variant="light" onClick={openChat}>Написать</Button>
                )}
              </Group>
            </Stack>
          </Paper>
        )
      })()}

      {!isRental && otherPartyIdTask && (() => {
        const fallback = profileFor(otherPartyIdTask)
        const displayName = otherPartyProfile?.display_name?.trim() || fallback.name
        const initial = displayName.trim().charAt(0).toUpperCase() || '?'
        const avatarBg = colorForUserId(otherPartyIdTask)
        const roleLabel = isCustomer ? 'Исполнитель' : 'Заказчик'
        return (
          <Paper p="md" radius="md" withBorder>
            <Group gap="md" wrap="nowrap">
              <Box
                style={{
                  width: 56,
                  height: 56,
                  borderRadius: 10,
                  flexShrink: 0,
                  background: avatarBg,
                  display: 'flex',
                  alignItems: 'center',
                  justifyContent: 'center',
                  fontSize: 22,
                  fontWeight: 800,
                  color: 'white',
                  boxShadow: `0 4px 12px ${avatarBg}55`,
                }}
                aria-hidden
              >
                {initial}
              </Box>
              <Box style={{ flex: 1 }}>
                <Text fw={700}>{displayName}</Text>
                {otherPartyProfile ? (
                  <Text size="xs" c="dimmed">Профиль на платформе</Text>
                ) : (
                  <Text size="xs" c="dimmed">⭐ {fallback.rating} · {fallback.reviews} отзывов</Text>
                )}
                <Text size="xs" c="dimmed">{roleLabel}</Text>
              </Box>
              <Button size="sm" variant="light" onClick={openChat}>Написать</Button>
            </Group>
          </Paper>
        )
      })()}

      {/* ─── Статус сделки ─── */}
      <Paper p="md" radius="md" withBorder>
        <Stack gap="xs">
          <Text fw={700} size="md">Статус сделки</Text>
          <Group gap="xs">
            <Text size="sm" c="dimmed">Статус:</Text>
            <Badge color={sColor} variant="light">{sLabel}</Badge>
          </Group>
          {deal.total_amount !== undefined && deal.total_amount !== '' && (
            <Group gap="xs">
              <Text size="sm" c="dimmed">Сумма:</Text>
              <Text size="sm" fw={600}>{Number(deal.total_amount).toLocaleString('ru-RU')} ₽</Text>
            </Group>
          )}
          {!isRental && taskListing && (
            <Group gap="xs">
              <Text size="sm" c="dimmed">Заморожено по объявлению:</Text>
              <Text size="sm" fw={600}>{taskFrozenAmountRub(taskListing).toLocaleString('ru-RU')} ₽</Text>
            </Group>
          )}
          {deal.started_at && (
            <Group gap="xs">
              <Text size="sm" c="dimmed">Создана:</Text>
              <Text size="sm">{formatDate(deal.started_at)}</Text>
            </Group>
          )}
          {deal.completed_at && (
            <Group gap="xs">
              <Text size="sm" c="dimmed">Завершена:</Text>
              <Text size="sm">{formatDate(deal.completed_at)}</Text>
            </Group>
          )}
        </Stack>
      </Paper>

      {/* ─── Алерты по статусу ─── */}
      {deal.status === 'active' && (
        <Alert color="green" icon={<span>✅</span>}>Сделка активна</Alert>
      )}
      {deal.status === 'pending_confirmation' && (
        <Alert color="violet" icon={<span>⏳</span>}>
          Исполнитель отметил задание как выполненное. Заказчик: сначала «Задание выполнено», затем «Оплатить задание».
        </Alert>
      )}
      {deal.status === 'pending_payment' && !isRental && (
        <Alert color="teal" icon={<span>💳</span>}>
          Подтвердите приёмку работы кнопкой «Оплатить задание» — сделка перейдёт в завершённые для всех участников.
        </Alert>
      )}
      {deal.status === 'completed' && (
        <Alert color="gray" icon={<span>🎉</span>}>Сделка завершена</Alert>
      )}
      {deal.status === 'completed' && !isRental && isCustomer && deal.task_listing_id && (
        <Button
          variant="light"
          color="green"
          fullWidth
          onClick={() => navigate(`/app/listings/task/create?republish=${encodeURIComponent(deal.task_listing_id!)}`)}
        >
          Повторить задание
        </Button>
      )}
      {deal.status === 'completed' && isRental && isLandlord && deal.rental_listing_id && (
        <Group grow>
          <Button
            variant="light"
            color="green"
            onClick={() => navigate(`/app/listings/rental/create?republish=${encodeURIComponent(deal.rental_listing_id!)}`)}
          >
            Опубликовать повторно
          </Button>
          <Button
            variant="light"
            color="red"
            loading={rentalListingArchiveBusy}
            onClick={async () => {
              if (!deal.rental_listing_id) return
              if (!window.confirm('Убрать объявление из списка «Мои аренды»?')) return
              setRentalListingArchiveBusy(true)
              try {
                await api.delete(`/v1/rental-listings/${deal.rental_listing_id}`)
                setRentalListing(null)
                await reloadDeal()
              } catch {
                /* ignore */
              } finally {
                setRentalListingArchiveBusy(false)
              }
            }}
          >
            Удалить объявление
          </Button>
        </Group>
      )}
      {deal.status === 'return_requested' && (
        <Alert color="orange" icon={<span>📷</span>}>
          Арендатор отправил фото возврата. Арендодатель осматривает вещь.
        </Alert>
      )}

      {/* ─── Спор ─── */}
      {deal.status === 'dispute' && (
        <Alert color="red" icon={<span>⚖️</span>} title="По сделке открыт спор">
          <Stack gap={4}>
            <Text size="sm">
              Средства по сделке заморожены до решения администратора.
            </Text>
            {deal.dispute_reason?.trim() && (
              <Text size="sm" c="dimmed">Причина: {deal.dispute_reason}</Text>
            )}
          </Stack>
        </Alert>
      )}
      {(isTenant || isLandlord || isCustomer || isExecutor)
        && ['active', 'return_requested', 'pending_confirmation', 'pending_payment'].includes(deal.status) && (
        <Paper p="md" radius="md" withBorder>
          <Stack gap="sm">
            <Text fw={700} size="md">Проблема со сделкой?</Text>
            {!disputeFormOpen ? (
              <>
                <Text size="sm" c="dimmed">
                  Если договориться со второй стороной не получилось, откройте спор —
                  средства будут заморожены до решения администратора.
                </Text>
                <Button variant="light" color="red" onClick={() => setDisputeFormOpen(true)}>
                  Открыть спор
                </Button>
              </>
            ) : (
              <>
                <Textarea
                  label="Причина спора"
                  placeholder="Опишите, что пошло не так"
                  minRows={3}
                  value={disputeReason}
                  onChange={(e) => setDisputeReason(e.currentTarget.value)}
                />
                {disputeError && <Alert color="red">{disputeError}</Alert>}
                <Group grow>
                  <Button variant="default" onClick={() => { setDisputeFormOpen(false); setDisputeError('') }}>
                    Отмена
                  </Button>
                  <Button
                    color="red"
                    loading={disputeBusy}
                    disabled={!disputeReason.trim()}
                    onClick={openDispute}
                  >
                    Отправить спор
                  </Button>
                </Group>
              </>
            )}
          </Stack>
        </Paper>
      )}

      {/* ─── Оплата через номинальный счёт (ЮKassa) ─── */}
      {isRental && isTenant && deal.status === 'pending_escrow' && (
        <Paper p="md" radius="md" withBorder>
          <Stack gap="sm">
            <Text fw={700} size="md">Оплата брони</Text>
            <Text size="sm">
              Сумма к оплате: {Number(deal.total_amount || 0).toLocaleString('ru-RU')} ₽
            </Text>
            <Text size="xs" c="dimmed">
              Средства поступят на номинальный счёт и будут заморожены до завершения сделки. Комиссия платформы удерживается при выплате арендодателю.
            </Text>
            <Group>
              <Button onClick={payEscrow} loading={yookassaLoading} disabled={isPaid}>
                Оплатить через ЮKassa
              </Button>
              <Button type="button" variant="light" onClick={doDeposit} disabled={isPaid}>
                Я оплатил — проверить
              </Button>
            </Group>
            {paymentError && <Alert color="red" title="Ошибка">{paymentError}</Alert>}
          </Stack>
        </Paper>
      )}

      {/* Legacy: черновик без эскроу */}
      {isRental && isTenant && deal.status === 'draft' && !dealHasRentalEscrow(deal) && (
        <Paper p="md" radius="md" withBorder>
          <Stack gap="sm">
            <Text fw={700} size="md">Оплата сделки</Text>
            <Text size="sm">
              Сумма к оплате: {Number(deal.total_amount || 0).toLocaleString('ru-RU')} ₽
            </Text>
            <Group>
              <Button onClick={payWithYooKassa} loading={yookassaLoading} disabled={isPaid}>
                Перейти к оплате
              </Button>
              <Button type="button" variant="light" onClick={doDeposit} disabled={isPaid}>
                Я оплатил — проверить
              </Button>
            </Group>
            {paymentError && <Alert color="red" title="Ошибка">{paymentError}</Alert>}
            <Text size="xs" c="dimmed">
              Сделка активируется только после подтверждения платежа платёжным сервисом.
            </Text>
          </Stack>
        </Paper>
      )}

      {/* Задание: ожидание оплаты эскроу */}
      {!isRental && isCustomer && deal.status === 'pending_escrow' && (
        <Paper p="md" radius="md" withBorder>
          <Stack gap="sm">
            <Text fw={700} size="md">Оплата задания</Text>
            <Text size="xs" c="dimmed">
              Оплата через ЮKassa на номинальный счёт. Сделка активируется после подтверждения платежа.
            </Text>
            <Group>
              <Button onClick={payEscrow} loading={yookassaLoading}>
                Оплатить через ЮKassa
              </Button>
              <Button type="button" variant="light" onClick={doDeposit}>
                Я оплатил — проверить
              </Button>
            </Group>
            {paymentError && <Alert color="red" title="Ошибка">{paymentError}</Alert>}
          </Stack>
        </Paper>
      )}

      {/* Задание: legacy черновик */}
      {!isRental && isCustomer && deal.status === 'draft' && (
        <Paper p="md" radius="md" withBorder>
          <Stack gap="sm">
            <Text fw={700} size="md">Сделка по заданию</Text>
            <Text size="xs" c="dimmed">
              Сделка активируется после подтверждения оплаты платёжным сервисом.
            </Text>
            <Group>
              <Button onClick={payWithYooKassa} loading={yookassaLoading}>
                Перейти к оплате
              </Button>
              <Button type="button" variant="light" onClick={doDeposit}>
                Я оплатил — проверить
              </Button>
            </Group>
            {paymentError && <Alert color="red" title="Ошибка">{paymentError}</Alert>}
          </Stack>
        </Paper>
      )}

      {/* ════════════════════════════════════════════════════
          АРЕНДА: каршеринг-логика
          ════════════════════════════════════════════════════ */}

      {isRental && rentalActError && (
        <Alert color="red" title="Ошибка">{rentalActError}</Alert>
      )}

      {isRental && deal.status === 'active' && isLandlord && (
        <Paper p="md" radius="md" withBorder style={{ borderColor: '#40c057' }}>
          <Stack gap="sm">
            <Text fw={700} size="md">📦 Передать вещь арендатору</Text>
            <Text size="xs" c="dimmed">
              Сначала арендатор подтверждает получение после осмотра — затем вы можете подтвердить передачу вещи. Фото передачи можно добавить после этого.
            </Text>
            {!landlordHandoverConfirmed ? (
              <>
                {tenantAtHandoverLocation && !deal.tenant_receipt_confirmed_at?.trim() && (
                  <Text size="xs" c="dimmed">
                    Идёт осмотр. Кнопка «Подтвердить передачу и подписать акт» появится после подтверждения получения арендатором.
                  </Text>
                )}
                {!!deal.tenant_receipt_confirmed_at?.trim() && !landlordHandoverConfirmed && (
                  <Button
                    loading={rentalActLoading}
                    color="green"
                    size="md"
                    onClick={landlordConfirmHandoverTransfer}
                  >
                    Подтвердить передачу и подписать акт
                  </Button>
                )}
              </>
            ) : (
              <Text size="sm" c="dimmed">Вы отметили передачу вещи.</Text>
            )}
            {(deal.tenant_handover_photo_urls?.length ?? 0) > 0 && (
              <PhotoGrid urls={deal.tenant_handover_photo_urls!} label="Фото от арендатора при получении:" />
            )}
            {(deal.pickup_photo_urls?.length ?? 0) > 0 && (
              <PhotoGrid urls={deal.pickup_photo_urls!} label="Ваши фото передачи:" />
            )}
            <Text fw={600} size="sm">Фото передачи (необязательно)</Text>
            <PhotoUploader
              label="Добавить фото передачи"
              hint="Доступно после подтверждения передачи"
              loading={rentalActLoading}
              disabled={!landlordHandoverConfirmed}
              onUploaded={(url) => setPendingLandlordPickupUrls((p) => [...p, url])}
            />
            {pendingLandlordPickupUrls.length > 0 && landlordHandoverConfirmed && (
              <>
                <PhotoGrid urls={pendingLandlordPickupUrls} label="Будут сохранены:" />
                <Button variant="light" loading={rentalActLoading} onClick={submitLandlordPickupPhotos}>
                  Сохранить фото
                </Button>
              </>
            )}
            {canLandlordCancelDelivery(deal, me?.id) && (
              <Button variant="outline" color="red" loading={rentalActLoading} onClick={() => void cancelRentalDeal()}>
                Отменить сделку
              </Button>
            )}
          </Stack>
        </Paper>
      )}

      {/* Арендатор: передача / получение / возврат */}
      {isRental && deal.status === 'active' && isTenant && (
        <Paper p="md" radius="md" withBorder>
          <Stack gap="sm">
            {canTenantCancelPickup(deal, me?.id) && (
              <Alert color="gray" icon={<span>🚫</span>}>
                <Text size="sm">{tenantCancelPickupFeeHint(deal)}</Text>
                <Button mt="sm" variant="outline" color="red" loading={rentalActLoading} onClick={() => void cancelRentalDeal()}>
                  Отменить бронь
                </Button>
              </Alert>
            )}
            {!isRentalHandoverPayoutComplete(deal) && (
              <>
                <Text fw={700} size="sm">📦 Получение вещи</Text>
                {isPickupRental && !tenantAtHandoverLocation && !landlordHandoverConfirmed && (
                  <Button loading={rentalActLoading} color="teal" onClick={reportHandoverArrival}>
                    Я на месте, начать осмотр
                  </Button>
                )}
                {(tenantAtHandoverLocation || !isPickupRental) && !deal.tenant_receipt_confirmed_at?.trim() && deal.handover_inspection_ends_at?.trim() && (() => {
                      const inspLeft = bookingCountdownRemainingMs(deal.handover_inspection_ends_at)
                      return (
                        <Paper p="sm" withBorder style={{ borderColor: '#91a7ff', background: '#f3f0ff' }}>
                          <Text size="xs" fw={700}>Осмотр (10 мин)</Text>
                          <Text size="sm" fw={800} c={inspLeft > 0 ? 'indigo' : 'dimmed'}>
                            {inspLeft > 0 ? formatCountdownMs(inspLeft) : '0:00:00 — при отсутствии нажатия получение будет подтверждено автоматически'}
                          </Text>
                          <Text size="xs" c="dimmed" mt={4}>
                            Можно приложить фото дефектов. Затем подтвердите получение.
                          </Text>
                        </Paper>
                      )
                    })()}
                {(tenantAtHandoverLocation || !isPickupRental) && !deal.tenant_receipt_confirmed_at?.trim() && (
                  <>
                    <Text size="xs" c="dimmed">
                      После осмотра подтвердите получение — затем арендодатель сможет подтвердить передачу и подписать акт.
                    </Text>
                    <Text fw={600} size="sm">Фото дефектов при осмотре (необязательно)</Text>
                    <PhotoUploader
                      label="Добавить фото дефектов"
                      hint="В течение 10 минут осмотра"
                      loading={rentalActLoading}
                      onUploaded={(url) => setPendingInspectionUrls((p) => [...p, url])}
                    />
                    {pendingInspectionUrls.length > 0 && (
                      <Button variant="light" loading={rentalActLoading} onClick={() => void submitInspectionPhotos()}>
                        Сохранить фото осмотра
                      </Button>
                    )}
                    {(deal.inspection_photo_urls?.length ?? 0) > 0 && (
                      <PhotoGrid urls={deal.inspection_photo_urls!} label="Фото осмотра (дефекты):" />
                    )}
                    <Button loading={rentalActLoading} onClick={confirmHandover} color="blue">
                      Подтвердить получение и подписать акт
                    </Button>
                  </>
                )}
                {!!deal.tenant_receipt_confirmed_at?.trim() && !landlordHandoverConfirmed && (
                  <Text size="xs" c="dimmed">
                    Получение подтверждено. Ожидаем подтверждение передачи и акт от арендодателя.
                  </Text>
                )}
                {landlordHandoverConfirmed && isRentalHandoverPayoutComplete(deal) && (
                  <>
                    <Text size="xs" c="dimmed">
                      Передача подтверждена арендодателем.
                    </Text>
                    <PhotoUploader
                      label="Фото при получении (необязательно)"
                      hint="Можно добавить после подтверждения получения"
                      loading={rentalActLoading}
                      onUploaded={(url) => setPendingHandoverUrls((p) => [...p, url])}
                    />
                    {pendingHandoverUrls.length > 0 && (
                      <>
                        <PhotoGrid urls={pendingHandoverUrls} label="Будут отправлены:" />
                        <Button loading={rentalActLoading} onClick={submitHandoverPhotos}>
                          Сохранить фото
                        </Button>
                      </>
                    )}
                    {(deal.tenant_handover_photo_urls?.length ?? 0) > 0 && (
                      <PhotoGrid urls={deal.tenant_handover_photo_urls!} label="Сохранённые фото:" />
                    )}
                  </>
                )}
                <Divider my="xs" />
              </>
            )}

            {isRentalHandoverPayoutComplete(deal) && (
              <>
                <Text fw={700} size="sm">↩️ Завершение аренды</Text>
                <Text size="xs" c="dimmed">
                  Нажмите «Завершить аренду», когда готовы передать вещь на приёмку. Фото при возврате — по желанию.
                </Text>
                <Button
                  loading={rentalActLoading}
                  onClick={() => void submitReturn()}
                  color="orange"
                >
                  ✓ Завершить аренду
                </Button>
                <PhotoUploader
                  label="Фото при возврате (необязательно)"
                  hint="При желании приложите снимки — они уйдут вместе с завершением"
                  loading={rentalActLoading}
                  onUploaded={(url) => setPendingReturnUrls((p) => [...p, url])}
                />
                {pendingReturnUrls.length > 0 && (
                  <PhotoGrid urls={pendingReturnUrls} label="Будут отправлены при возврате:" />
                )}
                <Textarea
                  label="Комментарий (необязательно)"
                  placeholder="Например: небольшая царапина с левой стороны — была до аренды"
                  value={returnNote}
                  onChange={(e) => setReturnNote(e.target.value)}
                  minRows={2}
                />
                {pendingReturnUrls.length > 0 ? (
                  <Button
                    loading={rentalActLoading}
                    variant="light"
                    onClick={() => void submitReturn()}
                    color="orange"
                  >
                    Завершить с прикреплёнными фото
                  </Button>
                ) : null}
              </>
            )}
          </Stack>
        </Paper>
      )}

      {/* Шаг 3: сравнение фото и приёмка */}
      {isRental && deal.status === 'return_requested' && (
        <Paper p="md" radius="md" withBorder>
          <Text fw={700} size="sm" mb="sm">📋 Сравнение состояния вещи</Text>

          <Group align="flex-start" gap="md" wrap="wrap" mb="md">
            <Box style={{ flex: '1 1 140px' }}>
              <PhotoGrid urls={transferArchiveUrls} label="📸 При передаче:" />
            </Box>
            <Divider orientation="vertical" />
            <Box style={{ flex: '1 1 140px' }}>
              <PhotoGrid urls={deal.return_photo_urls ?? []} label="↩️ При возврате:" />
            </Box>
          </Group>

          {deal.return_note && (
            <Alert color="blue" icon={<span>💬</span>} mb="sm">
              Комментарий арендатора: {deal.return_note}
            </Alert>
          )}
          {deal.return_requested_at && (
            <Text size="xs" c="dimmed" mb="sm">
              Запрос отправлен: {new Date(deal.return_requested_at).toLocaleString('ru-RU')}
            </Text>
          )}

          {isLandlord && (
            <Stack gap="xs">
              <Text size="xs" c="dimmed">
                Осмотрите вещь и убедитесь в соответствии с фото передачи. Нажмите кнопку для завершения сделки.
              </Text>
              <Button color="green" loading={rentalActLoading} onClick={submitAcceptReturn}>
                ✅ Принять возврат и завершить сделку
              </Button>
            </Stack>
          )}
          {isTenant && (
            <Text size="sm" c="dimmed">⏳ Ожидаем подтверждения арендодателя.</Text>
          )}
        </Paper>
      )}

      <Modal
        opened={reviewOpen}
        onClose={() => setReviewOpen(false)}
        title="Оцените контрагента"
        centered
      >
        <Stack gap="sm">
          <Text size="sm" c="dimmed">
            Звёзды и комментарий учитываются в рейтинге другого участника сделки.
          </Text>
          {reviewErr ? <Alert color="red">{reviewErr}</Alert> : null}
          <Group gap={6}>
            {[1, 2, 3, 4, 5].map((n) => (
              <UnstyledButton
                key={n}
                type="button"
                onClick={() => setReviewStars(n)}
                style={{ fontSize: 28, lineHeight: 1, color: n <= reviewStars ? '#fab005' : '#ced4da' }}
                aria-label={`${n} звёзд`}
              >
                ★
              </UnstyledButton>
            ))}
          </Group>
          <Textarea
            label="Комментарий (необязательно)"
            value={reviewText}
            onChange={(e) => setReviewText(e.target.value)}
            minRows={3}
          />
          <Group justify="flex-end" gap="sm">
            <Button variant="subtle" onClick={() => setReviewOpen(false)}>Позже</Button>
            <Button loading={reviewBusy} onClick={() => void submitDealReview()}>
              Отправить отзыв
            </Button>
          </Group>
        </Stack>
      </Modal>
    </Stack>
  )
}
