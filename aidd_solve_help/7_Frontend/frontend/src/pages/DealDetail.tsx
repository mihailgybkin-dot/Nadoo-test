import { useNavigate, useParams, useSearchParams } from 'react-router-dom'
import { useEffect, useMemo, useRef, useState } from 'react'
import { useTranslation } from 'react-i18next'
import {
  Text,
  Paper,
  Stack,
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
import { submitPaygineAutoPost, type PaygineAutoPost } from '../lib/paygineAutoPost'
import { reportClientError } from '../lib/clientErrorReporter'
import { NADOO } from '../theme/nadooTokens'
import { Map2GIS } from '../components/map/Map2GIS'
import { fetchUserProfile, type UserProfile } from '../lib/userProfile'
import { TaskSupportLinks } from '../lib/taskSupport'
import { parseTaskCategory } from '../lib/taskMeta'
import { DepositClaimPanel, type DepositReturnMode } from '../components/DepositClaimPanel'
import { DealActionButton } from '../components/DealActionButton'
import {
  bookingCountdownRemainingMs,
  formatCountdownMs,
  formatHms,
  rentalActiveElapsedMs,
  rentalBookingStartMs,
  RENTAL_BOOKING_MS,
  RENTAL_FREE_CANCEL_MS,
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

/** Отмена доставки — арендодатель, первые 10 минут. */
function canLandlordCancelDelivery(deal: Deal | null, meId: string | undefined): boolean {
  if (!deal || deal.deal_type !== 'rental' || deal.status !== 'active') return false
  if (deal.first_period_paid_to_landlord) return false
  const dc = (deal.delivery_choice || 'pickup').trim()
  if (dc !== 'delivery_city' && dc !== 'delivery_out_of_city') return false
  if (!eqUuid(deal.landlord_id, meId)) return false
  const started = rentalBookingStartMs(deal)
  if (!Number.isFinite(started)) return false
  return Date.now() - started <= RENTAL_FREE_CANCEL_MS
}

/** Отмена брони арендатором — самовывоз и доставка, первый час после оплаты. */
function canTenantCancelPickup(deal: Deal | null, meId: string | undefined): boolean {
  if (!deal || deal.deal_type !== 'rental' || deal.status !== 'active') return false
  if (deal.first_period_paid_to_landlord) return false
  const dc = (deal.delivery_choice || 'pickup').trim()
  if (dc !== 'pickup' && dc !== 'delivery_city' && dc !== 'delivery_out_of_city') return false
  if (!eqUuid(deal.tenant_id, meId)) return false
  const started = rentalBookingStartMs(deal)
  if (!Number.isFinite(started)) return false
  return Date.now() - started <= RENTAL_BOOKING_MS
}

function tenantCancelPickupFeeHint(deal: Deal | null, t: (k: string) => string): string {
  const started = deal ? rentalBookingStartMs(deal) : NaN
  if (!Number.isFinite(started) || !deal) return ''
  const elapsedMin = (Date.now() - started) / 60000
  if (elapsedMin <= 10) return t('deal.landlordCancelHint10')
  if (elapsedMin <= 60) return t('deal.landlordCancelHint50')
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
  landlord_legal_fio?: string
  tenant_legal_fio?: string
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
  guest_fee_rub?: string
  hold_fee_rub?: string
  escrow_deposit_rub?: string
  escrow_first_period_rub?: string
  deposit_method?: string
  deposit_hold_status?: string
  deposit_confirmed_at?: string
  deposit_step_complete?: boolean
  deposit_cash_tenant_acked_at?: string
  /** ISO: следующее автосписание продления (час / сутки) */
  rental_next_charge_at?: string
  /** Конец окна бесплатной брони (60 мин после оплаты), до подтверждения получения */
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
  payment_rail?: string
  paygine_sbp_test?: boolean
  escrow?: { paygine_sbp_test?: boolean; sbp_page_url?: string }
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

function statusUi(status: string, t: (k: string) => string): { label: string; color: string } {
  switch (status) {
    case 'draft':                return { label: t('deal.statusDraft'), color: 'yellow' }
    case 'active':               return { label: t('deal.statusActive'), color: 'blue' }
    case 'pending_confirmation': return { label: t('deal.statusPendingConfirm'), color: 'violet' }
    case 'pending_payment':      return { label: t('deal.statusPendingPayment'), color: 'teal' }
    case 'pending_escrow':       return { label: t('deal.statusPendingEscrow'), color: 'gray' }
    case 'return_requested':     return { label: t('deal.statusReturnRequested'), color: 'orange' }
    case 'dispute':              return { label: t('deal.statusDispute'), color: 'red' }
    case 'completed':            return { label: t('deal.statusCompleted'), color: 'green' }
    case 'cancelled':            return { label: t('deal.statusCancelled'), color: 'red' }
    default:                     return { label: status, color: 'gray' }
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

const CATEGORY_META: Record<string, { emoji: string; gradient: string; labelKey: string }> = {
  tools:       { emoji: '🔧', gradient: 'linear-gradient(135deg, #fff3bf, #ffd43b)', labelKey: 'deal.catTools' },
  car:         { emoji: '🚗', gradient: 'linear-gradient(135deg, #e7f5ff, #74c0fc)', labelKey: 'deal.catCar' },
  moto:        { emoji: '🏍️', gradient: 'linear-gradient(135deg, #f3f0ff, #b197fc)', labelKey: 'deal.catMoto' },
  electronics: { emoji: '🖥️', gradient: 'linear-gradient(135deg, #e3fafc, #66d9e8)', labelKey: 'deal.catElectronics' },
  home:        { emoji: '🏠', gradient: 'linear-gradient(135deg, #fff0f6, #f783ac)', labelKey: 'deal.catHome' },
  baby:        { emoji: '👶', gradient: 'linear-gradient(135deg, #f0fff4, #69db7c)', labelKey: 'deal.catBaby' },
  medical:     { emoji: '🩺', gradient: 'linear-gradient(135deg, #e8f5e9, #a5d6a7)', labelKey: 'deal.catMedical' },
  sport:       { emoji: '🎿', gradient: 'linear-gradient(135deg, #fff8e1, #ffca28)', labelKey: 'deal.catSport' },
  other:       { emoji: '📦', gradient: 'linear-gradient(135deg, #f1f3f5, #ced4da)', labelKey: 'deal.catOther' },
}

function rentalCategoryInfo(cat: string, t: (k: string) => string) {
  const meta = CATEGORY_META[cat] ?? CATEGORY_META.other
  return { emoji: meta.emoji, gradient: meta.gradient, label: t(meta.labelKey) }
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
  const { t } = useTranslation()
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
          if (!data?.url) throw new Error(t('deal.uploadNoUrl'))
          uploaded.push(data.url)
        } catch (ex) {
          errors.push(ex instanceof Error ? ex.message : t('deal.uploadFail'))
        }
      }
      for (const url of uploaded) onUploaded(url)
      if (uploaded.length === 0) {
        setErr(errors[0] ?? t('deal.uploadFail'))
      } else if (errors.length > 0) {
        setErr(t('deal.uploadPartial', { ok: uploaded.length, fail: errors.length }))
      }
    } catch (ex) {
      setErr(ex instanceof Error ? ex.message : t('deal.uploadFail'))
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
          <img src={preview} alt={t('deal.previewAlt')} style={{ width: '100%', display: 'block', borderRadius: 10 }} />
        </Box>
      )}
      <Group gap="sm">
        <DealActionButton
          tone="ghost"
          loading={uploading || loading}
          disabled={disabled}
          onClick={() => inputRef.current?.click()}
        >
          {t('deal.choosePhoto')}
        </DealActionButton>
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
  const { t } = useTranslation()
  if (urls.length === 0) {
    return (
      <Box>
        <Text size="xs" c="dimmed" fw={600} mb={4}>{label}</Text>
        <Text size="xs" c="dimmed">{t('deal.photosEmpty')}</Text>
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
              alt={t('deal.photoAlt', { n: i + 1 })}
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
  const { t } = useTranslation()
  const { dealId } = useParams<{ dealId: string }>()
  const navigate = useNavigate()
  const [searchParams] = useSearchParams()
  const [deal, setDeal] = useState<Deal | null>(null)
  const [me, setMe] = useState<UserMe | null>(null)
  const [rentalListing, setRentalListing] = useState<RentalListing | null>(null)
  const [taskListing, setTaskListing] = useState<TaskListing | null>(null)
  const [paymentError, setPaymentError] = useState('')
  const [yookassaLoading, setYookassaLoading] = useState(false)
  const [abandonBusy, setAbandonBusy] = useState(false)
  const [pageLoading, setPageLoading] = useState(true)
  const [returnNote, setReturnNote] = useState('')
  const [rentalActLoading, setRentalActLoading] = useState(false)
  const [rentalActError, setRentalActError] = useState('')
  const [depositReady, setDepositReady] = useState(false)
  const [depositMode, setDepositMode] = useState<DepositReturnMode | null>(null)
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

  const pendingEscrowConfirmRef = useRef<string | null>(null)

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
    if (!escrowDone && !stubOk) return
    let cancelled = false
    void (async () => {
      for (let i = 0; i < 8; i++) {
        try {
          await api.post(`/v1/deals/${dealId}/deposit`, {})
        } catch { /* webhook may have already confirmed */ }
        if (cancelled) return
        try {
          const d = await api.get<Deal>(`/v1/deals/${dealId}`)
          setDeal(d)
          const st = (d.status ?? '').trim().toLowerCase()
          if (['active', 'pending_confirmation', 'return_requested', 'completed'].includes(st)) {
            return
          }
        } catch { /* ignore */ }
        await new Promise((r) => setTimeout(r, 1500))
      }
    })()
    return () => { cancelled = true }
  }, [dealId, searchParams])

  useEffect(() => {
    if (!dealId) return
    if (searchParams.get('escrow') !== 'fail') return
    let cancelled = false
    void (async () => {
      try {
        const res = await api.post<{ listing_id?: string; rental_listing_id?: string }>(
          `/v1/deals/${dealId}/escrow/abandon`,
          {},
        )
        if (cancelled) return
        const listingId = res.listing_id || res.rental_listing_id
        if (listingId) navigate(`/app/rentals/${listingId}`, { replace: true })
      } catch {
        /* оплата уже прошла — остаёмся на сделке */
      }
    })()
    return () => { cancelled = true }
  }, [dealId, searchParams, navigate])

  useEffect(() => {
    if (!dealId || !deal || deal.deal_type !== 'rental') return
    if ((deal.status ?? '').trim().toLowerCase() !== 'pending_escrow') return
    if (searchParams.get('escrow') === 'done' || searchParams.get('escrow') === 'fail') return
    if (pendingEscrowConfirmRef.current === dealId) return
    pendingEscrowConfirmRef.current = dealId
    let cancelled = false
    void (async () => {
      try {
        const res = await api.post<{
          confirmation_url?: string
          charged?: boolean
          paygine_sbp_test?: boolean
          paygine_auto_post?: PaygineAutoPost
        }>(`/v1/deals/${dealId}/escrow/pay`, {})
        if (cancelled) return
        if (res.charged) {
          await reloadDeal()
          return
        }
        // Тест СБП: не открываем список банков — бэкенд сам SBPTestCase.
        if (res.paygine_sbp_test) {
          await reloadDeal()
          return
        }
        if (submitPaygineAutoPost(res.paygine_auto_post)) return
        if (res.confirmation_url) {
          const { openPaygineDebitOnce } = await import('../lib/paygineDebitOnce')
          if (openPaygineDebitOnce(dealId, res.confirmation_url)) return
        }
      } catch { /* poll / deposit confirm ниже */ }
      for (let i = 0; i < 6; i++) {
        try {
          await api.post(`/v1/deals/${dealId}/deposit`, {})
        } catch { /* ignore */ }
        if (cancelled) return
        try {
          const d = await api.get<Deal>(`/v1/deals/${dealId}`)
          setDeal(d)
          if ((d.status ?? '').trim().toLowerCase() !== 'pending_escrow') return
        } catch { /* ignore */ }
        await new Promise((r) => setTimeout(r, 1500))
      }
    })()
    return () => { cancelled = true }
  }, [dealId, deal?.status, deal?.deal_type, searchParams])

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
      const escrowDone = searchParams.get('escrow') === 'done'
      navigate(
        escrowDone ? `/app/rentals/active/${deal.id}?escrow=done` : `/app/rentals/active/${deal.id}`,
        { replace: true },
      )
    }
  }, [deal, navigate, searchParams])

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
  const payEscrow = async () => {
    if (!dealId) return
    setPaymentError('')
    setYookassaLoading(true)
    try {
      const res = await api.post<{
        confirmation_url?: string
        charged?: boolean
        paygine_sbp_test?: boolean
        paygine_auto_post?: PaygineAutoPost
      }>(`/v1/deals/${dealId}/escrow/pay`, {})
      if (res.charged) {
        await reloadDeal()
        return
      }
      if (submitPaygineAutoPost(res.paygine_auto_post)) {
        return
      }
      if (res.paygine_sbp_test) {
        await reloadDeal()
        return
      }
      if (res.confirmation_url) {
        const { openPaygineDebitOnce } = await import('../lib/paygineDebitOnce')
        if (openPaygineDebitOnce(dealId, res.confirmation_url)) return
      }
      await reloadDeal()
    } catch (e) {
      setPaymentError(e instanceof Error ? e.message : t('deal.paymentInitFail'))
    } finally {
      setYookassaLoading(false)
    }
  }

  const payWithYooKassa = payEscrow

  const abandonUnpaidBooking = async () => {
    if (!dealId) return
    setPaymentError('')
    setAbandonBusy(true)
    try {
      const res = await api.post<{ listing_id?: string; rental_listing_id?: string }>(
        `/v1/deals/${dealId}/escrow/abandon`,
        {},
      )
      const listingId = res.listing_id || res.rental_listing_id || deal?.rental_listing_id
      if (listingId) {
        navigate(`/app/rentals/${listingId}`, { replace: true })
        return
      }
      await reloadDeal()
    } catch (e) {
      setPaymentError(e instanceof Error ? e.message : t('deal.cancelFail'))
    } finally {
      setAbandonBusy(false)
    }
  }

  // ─── Задание: двухшаговое завершение ───────────────────
  const doMarkDone = async () => {
    if (!dealId) return
    setTaskActError('')
    setTaskActLoading(true)
    try {
      await api.post(`/v1/deals/${dealId}/mark-done`, {})
      await reloadDeal()
    } catch (e) {
      setTaskActError(e instanceof Error ? e.message : t('deal.genericError'))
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
      setRentalActError(e instanceof Error ? e.message : t('deal.confirmReceiveFail'))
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
      setRentalActError(e instanceof Error ? e.message : t('deal.sendPhotoFail'))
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
      setRentalActError(e instanceof Error ? e.message : t('deal.saveInspectionFail'))
    } finally {
      setRentalActLoading(false)
    }
  }

  const landlordConfirmHandoverTransfer = async () => {
    if (!dealId) return
    setRentalActError('')
    setRentalActLoading(true)
    const optimisticAt = new Date().toISOString()
    const prevLandlordAt = deal?.landlord_handover_confirmed_at
    if (deal?.tenant_receipt_confirmed_at?.trim()) {
      setDeal((d) => (d ? { ...d, landlord_handover_confirmed_at: optimisticAt } : d))
    }
    try {
      await api.post(`/v1/deals/${dealId}/handover/landlord-confirm`, {
        photo_urls: pendingLandlordPickupUrls,
      })
      setPendingLandlordPickupUrls([])
      await reloadDeal()
    } catch (e) {
      setDeal((d) => (d ? { ...d, landlord_handover_confirmed_at: prevLandlordAt } : d))
      setRentalActError(e instanceof Error ? e.message : t('deal.confirmHandoverFail'))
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
      setRentalActError(e instanceof Error ? e.message : t('deal.markArrivalFail'))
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
      setRentalActError(e instanceof Error ? e.message : t('deal.savePhotoFail'))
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
      setDisputeError(e instanceof Error ? e.message : t('deal.disputeFail'))
    } finally {
      setDisputeBusy(false)
    }
  }

  const cancelRentalDeal = async () => {
    if (!dealId || !deal) return
    const landlordDel = canLandlordCancelDelivery(deal, me?.id)
    const tenantPu = canTenantCancelPickup(deal, me?.id)
    if (!landlordDel && !tenantPu) return
    let msg = t('deal.cancelConfirm')
    if (landlordDel) {
      msg = t('deal.cancelConfirmTenantRefund')
    } else if (tenantPu) {
      const h = tenantCancelPickupFeeHint(deal, t)
      msg = h ? `${t('deal.cancelConfirm')} ${h}` : t('deal.cancelConfirmLandlord')
    }
    if (!window.confirm(msg)) return
    setRentalActError('')
    setRentalActLoading(true)
    try {
      const res = await api.post<Deal>(`/v1/deals/${dealId}/cancel-rental`, {})
      setDeal(res)
    } catch (e) {
      setRentalActError(e instanceof Error ? e.message : t('deal.cancelFail'))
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
      setRentalActError(e instanceof Error ? e.message : t('deal.sendFail'))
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
      setReviewErr(e instanceof Error ? e.message : t('deal.reviewFail'))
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
      await api.post(`/v1/deals/${dealId}/accept-return`, {
        deposit_return: depositMode ?? 'full',
      })
      await reloadDeal()
    } catch (e) {
      const message = e instanceof Error ? e.message : t('deal.genericError')
      setRentalActError(message)
      reportClientError({
        source: 'deal.accept-return',
        message,
        meta: { deal_id: dealId, deposit_return: depositMode ?? 'full' },
      })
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
      setRentalActError(e instanceof Error ? e.message : t('deal.buyoutFail'))
    } finally {
      setBuyoutLoading(false)
    }
  }

  if (pageLoading) return <Center py="xl"><Loader /></Center>
  if (!deal) return <Center py="xl"><Text c="dimmed">{t('deal.notFound')}</Text></Center>

  const { label: sLabel, color: sColor } = statusUi(deal.status, t)

  const isRental  = deal.deal_type === 'rental'
  const pendingEscrowPay = deal.status === 'pending_escrow' || deal.status === 'pending_payment'
  const lat       = rentalListing?.latitude ?? taskListing?.latitude
  const lng       = rentalListing?.longitude ?? taskListing?.longitude
  const listingId = rentalListing?.id ?? taskListing?.id ?? ''

  const rentalCat     = parseRentalCategory(rentalListing?.description)
  const rentalCatInfo = rentalCategoryInfo(rentalCat, t)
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
        {t('deal.back')}
      </UnstyledButton>

      {(isTenant || isLandlord || isCustomer || isExecutor) && (
        <Paper p="md" radius="md" withBorder>
          <TaskSupportLinks
            dealId={deal.id}
            rentalListingId={deal.rental_listing_id || undefined}
            taskListingId={deal.task_listing_id || undefined}
            responderId={deal.executor_id || undefined}
            hint={t('deposit.supportAlwaysHint')}
          />
        </Paper>
      )}

      {isRental && dealHasRentalEscrow(deal) && (
        <Paper p="lg" radius="md" withBorder style={{ background: 'linear-gradient(145deg,#e7f5ff 0%,#ffffff 55%)', borderColor: '#74c0fc' }}>
          <Stack gap="sm">
            <Group justify="space-between" wrap="nowrap" align="flex-start">
              <Box>
                <Text fw={800} size="lg">{t('deal.escrowTitle')}</Text>
                <Text size="xs" c="dimmed" mt={4}>
                  {isTenant ? (
                    t('deal.escrowTenantHint', {
                      delivery: Number(deal.delivery_fee_rub ?? 0) > 0 ? t('deal.escrowTenantDelivery') : ' ',
                    })
                  ) : pendingEscrowPay ? (
                    t('deal.escrowLandlordPendingHint')
                  ) : (
                    t('deal.escrowLandlordHint', {
                      deliveryPrefix: Number(deal.delivery_fee_rub ?? 0) > 0 ? t('deal.escrowLandlordDeliveryPrefix') : '',
                      deliverySuffix: Number(deal.delivery_fee_rub ?? 0) > 0 ? t('deal.escrowLandlordDeliverySuffix') : '',
                    })
                  )}
                </Text>
              </Box>
              <Badge size="lg" color={sColor} variant="filled">{sLabel}</Badge>
            </Group>
            <Divider />
            <Group grow>
              <Box>
                <Text size="xs" c="dimmed">{t('deal.tariff')}</Text>
                <Text fw={600} size="sm">
                  {deal.rental_period_mode === 'hourly' ? t('deal.hourly') : t('deal.daily')}
                </Text>
              </Box>
              <Box>
                <Text size="xs" c="dimmed">{t('deal.receiving')}</Text>
                <Text fw={600} size="sm">
                  {deal.delivery_choice === 'delivery_city'
                    ? t('deal.deliveryCity')
                    : deal.delivery_choice === 'delivery_out_of_city'
                      ? t('deal.deliveryOutOfCity')
                      : t('deal.pickup')}
                </Text>
              </Box>
            </Group>
            <Group grow>
              <Box p="sm" style={{ background: '#fff', borderRadius: 8, border: '1px solid #e9ecef' }}>
                <Text size="xs" c="dimmed">{t('deal.deposit')}</Text>
                <Text fw={700} size="sm">{Number(deal.escrow_deposit_rub ?? 0).toLocaleString('ru-RU')} ₽</Text>
              </Box>
              <Box p="sm" style={{ background: '#fff', borderRadius: 8, border: '1px solid #e9ecef' }}>
                <Text size="xs" c="dimmed">{t('deal.firstPeriod')}</Text>
                <Text fw={700} size="sm">{Number(deal.escrow_first_period_rub ?? 0).toLocaleString('ru-RU')} ₽</Text>
              </Box>
              <Box p="sm" style={{ background: '#fff', borderRadius: 8, border: '1px solid #e9ecef' }}>
                <Text size="xs" c="dimmed">{t('deal.delivery')}</Text>
                <Text fw={700} size="sm">{Number(deal.delivery_fee_rub ?? 0).toLocaleString('ru-RU')} ₽</Text>
              </Box>
            </Group>
            {(Number(deal.guest_fee_rub ?? 0) > 0 || Number(deal.hold_fee_rub ?? 0) > 0) && (
              <Group grow>
                {Number(deal.guest_fee_rub ?? 0) > 0 && (
                  <Box p="sm" style={{ background: '#fff', borderRadius: 8, border: '1px solid #e9ecef' }}>
                    <Text size="xs" c="dimmed">{t('deal.serviceFee')}</Text>
                    <Text size="xs" c="dimmed">{t('rental.nonRefundable')}</Text>
                    <Text fw={700} size="sm">{Number(deal.guest_fee_rub).toLocaleString('ru-RU')} ₽</Text>
                  </Box>
                )}
                {Number(deal.hold_fee_rub ?? 0) > 0 && (
                  <Box p="sm" style={{ background: '#fff', borderRadius: 8, border: '1px solid #e9ecef' }}>
                    <Text size="xs" c="dimmed">{t('deal.holdFee')}</Text>
                    <Text size="xs" c="dimmed">{t('rental.nonRefundable')}</Text>
                    <Text fw={700} size="sm">{Number(deal.hold_fee_rub).toLocaleString('ru-RU')} ₽</Text>
                  </Box>
                )}
              </Group>
            )}
            <Group grow>
              <Box p="sm" style={{ background: '#fff', borderRadius: 8, border: '1px solid #e9ecef' }}>
                <Text size="xs" c="dimmed">
                  {pendingEscrowPay
                    ? t('deal.totalToPay')
                    : isTenant
                      ? t('deal.historyTenantPaidTotal')
                      : t('deal.totalFrozen')}
                </Text>
                <Text fw={800} c="blue">
                  {(
                    Number(deal.total_amount ?? 0) > 0
                      ? Number(deal.total_amount)
                      : Number(deal.escrow_first_period_rub ?? 0) +
                        Number(deal.delivery_fee_rub ?? 0) +
                        Number(deal.guest_fee_rub ?? 0) +
                        Number(deal.hold_fee_rub ?? 0) +
                        Number(deal.escrow_deposit_rub ?? 0)
                  ).toLocaleString('ru-RU')}{' '}
                  ₽
                </Text>
              </Box>
              <Box p="sm" style={{ background: '#fff', borderRadius: 8, border: '1px solid #e9ecef' }}>
                <Text size="xs" c="dimmed">{t('deal.landlordPayout')}</Text>
                <Text fw={700} size="sm" c={deal.first_period_paid_to_landlord ? 'green' : 'orange'}>
                  {deal.first_period_paid_to_landlord ? t('deal.paidDone') : t('deal.paidAfterHandover')}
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
              <Text fw={700} size="md">{t('deal.bookingFreeTitle')}</Text>
              <Text size="sm">
                {isPickup ? t('deal.bookingLeftPickup') : t('deal.bookingLeftGeneric')}
                <Text span fw={800} component="span" c={bookingLeft > 0 ? 'orange' : 'red'}>
                  {formatCountdownMs(bookingLeft)}
                </Text>
              </Text>
              <Text size="xs" c="dimmed">
                {bookingLeft > 0
                  ? (isPickup ? t('deal.bookingHintPickup') : t('deal.bookingHintDelivery'))
                  : t('deal.bookingExpired')}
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
              <Text fw={700} size="md">{t('deal.inspectionTitle')}</Text>
              <Text size="sm">
                {t('deal.inspectionLeft')}{' '}
                <Text span fw={800} component="span" c={inspLeft > 0 ? 'indigo' : 'dimmed'}>
                  {inspLeft > 0 ? formatCountdownMs(inspLeft) : t('deal.inspectionAutoConfirm')}
                </Text>
              </Text>
              <Text size="xs" c="dimmed">
                {t('deal.inspectionHint')}
              </Text>
            </Stack>
          </Paper>
        )
      })()}

      {isRental && deal.status === 'active' && landlordHandoverConfirmed && !!deal.tenant_receipt_confirmed_at?.trim() && (() => {
        const nextRub = deal.rental_period_mode === 'hourly'
          ? parseHourlyRateFromDesc(rentalListing?.description)
          : (rentalListing?.price_per_period ?? 0)
        const elapsed = rentalActiveElapsedMs({
          rental_next_charge_at: deal.rental_next_charge_at,
          rental_period_mode: deal.rental_period_mode,
          first_period_paid_to_landlord: deal.first_period_paid_to_landlord,
          landlord_handover_confirmed_at: deal.landlord_handover_confirmed_at,
          tenant_receipt_confirmed_at: deal.tenant_receipt_confirmed_at,
          started_at: deal.started_at,
        })
        const rem = deal.rental_next_charge_at
          ? rentalRemainingToNextChargeMs(deal.rental_next_charge_at)
          : 0
        const modeLabel = deal.rental_period_mode === 'hourly' ? t('deal.hoursUnit') : t('deal.daysUnit')
        const periodLabel = deal.rental_period_mode === 'hourly' ? t('deal.nextHour') : t('deal.nextDay')
        return (
          <Paper p="md" radius="md" withBorder style={{ borderColor: '#69db7c', background: 'linear-gradient(145deg,#ebfbee 0%,#fff 100%)' }}>
            <Stack gap="xs">
              <Text fw={700} size="md">{t('deal.rentalRunning')}</Text>
              <Text size="sm">
                {t('deal.elapsedInPeriod', { unit: modeLabel })}{' '}
                <Text span fw={800} component="span" c="green">{formatHms(elapsed)}</Text>
              </Text>
              {deal.rental_next_charge_at ? (
                <Text size="xs" c="dimmed">
                  {t('deal.untilNextCharge', {
                    rem: formatHms(rem),
                    period: periodLabel,
                    amount: Number(nextRub).toLocaleString('ru-RU'),
                    notify: t('deal.renewNotify'),
                  })}
                </Text>
              ) : null}
            </Stack>
          </Paper>
        )
      })()}

      {isRental && isTenant && parseBuyoutRub(rentalListing?.description) > 0 && !deal.buyout_requested
        && (deal.status === 'active' || deal.status === 'return_requested') && (
        <Paper p="md" radius="md" withBorder style={{ borderColor: '#8ce99a', background: 'linear-gradient(145deg,#ebfbee 0%,#fff 100%)' }}>
          <Stack gap="sm">
            <Text fw={700} size="md">{t('deal.buyoutTitle')}</Text>
            <Text size="xs" c="dimmed">
              {t('deal.buyoutHint')}
            </Text>
            <DealActionButton tone="green" loading={buyoutLoading} onClick={doBuyout}>
              {t('deal.buyoutBtn', { amount: parseBuyoutRub(rentalListing?.description).toLocaleString('ru-RU') })}
            </DealActionButton>
          </Stack>
        </Paper>
      )}

      {/* Задание: сразу под «Назад» — главные действия, без прокрутки через карту и статусы */}
      {!isRental && taskActError && (
        <Alert color="red" title={t('deal.errorTitle')}>{taskActError}</Alert>
      )}

      {!isRental && isCustomer && (deal.status === 'active' || deal.status === 'pending_confirmation' || deal.status === 'pending_payment') && (
        <Paper p="md" radius="md" withBorder>
          <Stack gap="sm">
            <Text fw={700} size="md">{t('deal.taskPayTitle')}</Text>
            <Text size="xs" c="dimmed">
              {t('deal.taskPayHint')}
            </Text>
            <Stack gap="xs">
              {(deal.status === 'pending_confirmation' || deal.status === 'pending_payment') && (
                <DealActionButton
                  tone="green"
                  loading={taskActLoading}
                  onClick={async () => {
                    if (!dealId) return
                    setTaskActError('')
                    setTaskActLoading(true)
                    try {
                      if (deal.status === 'pending_confirmation') {
                        await api.post(`/v1/deals/${dealId}/customer-acknowledge`, {})
                      }
                      await api.post(`/v1/deals/${dealId}/complete`, {})
                      await reloadDeal()
                    } catch (e) {
                      setTaskActError(e instanceof Error ? e.message : t('deal.genericError'))
                      await reloadDeal()
                    } finally {
                      setTaskActLoading(false)
                    }
                  }}
                  style={{ fontWeight: 800 }}
                >
                  {deal.status === 'pending_confirmation' ? 'Принять и оплатить' : t('deal.payTask')}
                </DealActionButton>
              )}
              {deal.status === 'active' && (
                <Text size="xs" c="dimmed" style={{ lineHeight: 1.45 }}>
                  {t('deal.payTaskHint')}
                </Text>
              )}
              <TaskSupportLinks
                dealId={deal.id}
                rentalListingId={deal.rental_listing_id || undefined}
                taskListingId={deal.task_listing_id || undefined}
                responderId={deal.executor_id || undefined}
                hint="Споры и вопросы — только в чате сделки. Поддержка подключается через «Позвать поддержку»."
              />
            </Stack>
          </Stack>
        </Paper>
      )}

      {!isRental && (deal.status === 'active' || deal.status === 'draft') && isExecutor && (
        <Paper p="md" radius="md" withBorder style={{ borderColor: NADOO.mint }}>
          <Stack gap="sm">
            <Text fw={700} size="sm">{t('deal.taskDone')}</Text>
            <Text size="xs" c="dimmed">
              {t('deal.executorDoneHint')}
            </Text>
            <DealActionButton tone="blue" loading={taskActLoading} onClick={doMarkDone}>
              {t('deal.taskDone')}
            </DealActionButton>
          </Stack>
        </Paper>
      )}

      {!isRental && (deal.status === 'pending_confirmation' || deal.status === 'pending_payment') && isExecutor && (
        <Paper p="md" radius="md" withBorder style={{ borderColor: NADOO.violet }}>
          <Stack gap="sm">
            <Text fw={700} size="sm" c="violet">{t('deal.waitCustomerTitle')}</Text>
            <Text size="xs" c="dimmed">
              {t('deal.waitCustomerHint')}
            </Text>
            <TaskSupportLinks
              dealId={deal.id}
              rentalListingId={deal.rental_listing_id || undefined}
              taskListingId={deal.task_listing_id || undefined}
              responderId={deal.executor_id || undefined}
              hint="Споры и вопросы — только в чате сделки. Поддержка подключается через «Позвать поддержку»."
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
                  ? (rentalListing?.title ?? t('deal.rentalFallback'))
                  : (taskListing ? cleanDescription(taskListing.description).split('\n')[0] : t('deal.taskFallback'))}
              </Text>
              <Group gap="xs" mt={4} align="center">
                <Text fw={700} c={isRental ? 'blue' : 'green'} size="sm">
                  {isRental
                    ? `${rentalListing?.price_per_period?.toLocaleString('ru-RU') ?? '—'} ${t('home.perDay')}`
                    : `💰 ${taskListing?.reward_amount?.toLocaleString('ru-RU') ?? '—'} ₽`}
                </Text>
                <Badge color={sColor} variant="light" size="sm">{sLabel}</Badge>
              </Group>
            </Box>
          </Group>

          {lat !== undefined && lng !== undefined && (
            <>
              <Text size="xs" c="dimmed" fw={500}>{t('deal.onMap')}</Text>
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
        const landlordLegal = deal.landlord_legal_fio?.trim() || ''
        const tenantLegal = deal.tenant_legal_fio?.trim() || ''
        const iAmL = eqUuid(me?.id, lid)
        const iAmT = eqUuid(me?.id, tid)
        return (
          <Paper p="md" radius="md" withBorder>
            <Text fw={700} size="md" mb="sm">{t('deal.participants')}</Text>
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
                    <Badge size="sm" variant="light" color="blue">{t('rental.landlord')}</Badge>
                    {iAmL ? <Badge size="xs" color="blue">{t('rental.you')}</Badge> : null}
                  </Group>
                  <Text fw={700} size="sm">{landlordName}</Text>
                  {landlordProfile ? (
                    <Text size="xs" c="dimmed">
                      {t('deal.reviewsMeta', {
                        rating: landlordProfile.rating_avg != null ? Number(landlordProfile.rating_avg).toFixed(1) : '—',
                        reviews: landlordProfile.rating_count ?? 0,
                      })}
                    </Text>
                  ) : (
                    <Text size="xs" c="dimmed">{t('rental.ownerOfListing')}</Text>
                  )}
                  {landlordLegal ? (
                    <Text size="xs" mt={4}>
                      {t('rental.legalFioLabel')}: <Text span fw={600}>{landlordLegal}</Text>
                    </Text>
                  ) : null}
                </Box>
                {!iAmL && (
                  <DealActionButton tone="ghost" className="deal-action-inline" onClick={openChat}>{t('deal.write')}</DealActionButton>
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
                    <Badge size="sm" variant="light" color="grape">{t('rental.tenant')}</Badge>
                    {iAmT ? <Badge size="xs" color="grape">{t('rental.you')}</Badge> : null}
                  </Group>
                  <Text fw={700} size="sm">{tenantName}</Text>
                  {tenantProfile ? (
                    <Text size="xs" c="dimmed">
                      {t('deal.reviewsMeta', {
                        rating: tenantProfile.rating_avg != null ? Number(tenantProfile.rating_avg).toFixed(1) : '—',
                        reviews: tenantProfile.rating_count ?? 0,
                      })}
                    </Text>
                  ) : (
                    <Text size="xs" c="dimmed">{t('deal.tenantBooks')}</Text>
                  )}
                  {tenantLegal ? (
                    <Text size="xs" mt={4}>
                      {t('rental.legalFioLabel')}: <Text span fw={600}>{tenantLegal}</Text>
                    </Text>
                  ) : null}
                </Box>
                {!iAmT && (
                  <DealActionButton tone="ghost" className="deal-action-inline" onClick={openChat}>{t('deal.write')}</DealActionButton>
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
        const roleLabel = isCustomer ? t('deal.executor') : t('deal.customer')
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
                  <Text size="xs" c="dimmed">{t('deal.profileOnPlatform')}</Text>
                ) : (
                  <Text size="xs" c="dimmed">{t('deal.reviewsMeta', { rating: fallback.rating, reviews: fallback.reviews })}</Text>
                )}
                <Text size="xs" c="dimmed">{roleLabel}</Text>
              </Box>
              <DealActionButton tone="ghost" className="deal-action-inline" onClick={openChat}>{t('deal.write')}</DealActionButton>
            </Group>
          </Paper>
        )
      })()}

      {/* ─── Статус сделки ─── */}
      <Paper p="md" radius="md" withBorder>
        <Stack gap="xs">
          <Text fw={700} size="md">{t('deal.dealStatus')}</Text>
          <Group gap="xs">
            <Text size="sm" c="dimmed">{t('deal.statusColon')}</Text>
            <Badge color={sColor} variant="light">{sLabel}</Badge>
          </Group>
          {deal.total_amount !== undefined && deal.total_amount !== '' && (
            <Group gap="xs">
              <Text size="sm" c="dimmed">{t('deal.amountLabel', { amount: Number(deal.total_amount).toLocaleString('ru-RU') })}</Text>
            </Group>
          )}
          {!isRental && taskListing && (
            <Group gap="xs">
              <Text size="sm" c="dimmed">{t('deal.frozenListing')}</Text>
              <Text size="sm" fw={600}>{taskFrozenAmountRub(taskListing).toLocaleString('ru-RU')} ₽</Text>
            </Group>
          )}
          {deal.started_at && (
            <Group gap="xs">
              <Text size="sm" c="dimmed">{t('deal.created')}</Text>
              <Text size="sm">{formatDate(deal.started_at)}</Text>
            </Group>
          )}
          {deal.completed_at && (
            <Group gap="xs">
              <Text size="sm" c="dimmed">{t('deal.completed')}</Text>
              <Text size="sm">{formatDate(deal.completed_at)}</Text>
            </Group>
          )}
        </Stack>
      </Paper>

      {/* ─── Алерты по статусу ─── */}
      {deal.status === 'active' && (
        <Alert color="green" icon={<span>✅</span>}>{t('deal.dealActive')}</Alert>
      )}
      {deal.status === 'pending_confirmation' && (
        <Alert color="violet" icon={<span>⏳</span>}>
          {t('deal.pendingConfirmAlert')}
        </Alert>
      )}
      {deal.status === 'pending_payment' && !isRental && (
        <Alert color="teal" icon={<span>💳</span>}>
          {t('deal.pendingPaymentAlert')}
        </Alert>
      )}
      {deal.status === 'completed' && (
        <Alert color="gray" icon={<span>🎉</span>}>{t('deal.dealCompleted')}</Alert>
      )}
      {deal.status === 'completed' && !isRental && isCustomer && deal.task_listing_id && (
        <DealActionButton
          tone="green"
          onClick={() => navigate(`/app/listings/task/create?republish=${encodeURIComponent(deal.task_listing_id!)}`)}
        >
          {t('deal.repeatTask')}
        </DealActionButton>
      )}
      {deal.status === 'completed' && isRental && isLandlord && deal.rental_listing_id && (
        <Group grow>
          <DealActionButton
            tone="green"
            onClick={() => navigate(`/app/listings/rental/create?republish=${encodeURIComponent(deal.rental_listing_id!)}`)}
          >
            {t('create.republishBtn')}
          </DealActionButton>
          <DealActionButton
            tone="danger"
            loading={rentalListingArchiveBusy}
            onClick={async () => {
              if (!deal.rental_listing_id) return
              if (!window.confirm(t('deal.removeFromMyRentals'))) return
              setRentalListingArchiveBusy(true)
              try {
                await api.post(`/v1/deals/${deal.id}/hide-from-list`, {})
                setRentalListing(null)
                await reloadDeal()
              } catch {
                try {
                  await api.delete(`/v1/rental-listings/${deal.rental_listing_id}`)
                  setRentalListing(null)
                  await reloadDeal()
                } catch {
                  /* ignore */
                }
              } finally {
                setRentalListingArchiveBusy(false)
              }
            }}
          >
            {t('deal.deleteListing')}
          </DealActionButton>
        </Group>
      )}
      {deal.status === 'return_requested' && (
        <Alert color="orange" icon={<span>📷</span>}>
          {t('deal.returnRequestedAlert')}
        </Alert>
      )}

      {/* ─── Спор ─── */}
      {deal.status === 'dispute' && (
        <Alert color="red" icon={<span>⚖️</span>} title={t('deal.disputeOpenTitle')}>
          <Stack gap={4}>
            <Text size="sm">
              {t('deal.disputeFrozen')}
            </Text>
            {deal.dispute_reason?.trim() && (
              <Text size="sm" c="dimmed">{t('deal.disputeReasonPrefix')} {deal.dispute_reason}</Text>
            )}
          </Stack>
        </Alert>
      )}
      {(isTenant || isLandlord || isCustomer || isExecutor)
        && ['active', 'return_requested', 'pending_confirmation', 'pending_payment'].includes(deal.status) && (
        <Paper p="md" radius="md" withBorder>
          <Stack gap="sm">
            <Text fw={700} size="md">{t('deal.problemTitle')}</Text>
            {!disputeFormOpen ? (
              <>
                <Text size="sm" c="dimmed">
                  {t('deal.problemHint')}
                </Text>
                <DealActionButton tone="danger" onClick={() => setDisputeFormOpen(true)}>
                  {t('deal.openDispute')}
                </DealActionButton>
              </>
            ) : (
              <>
                <Textarea
                  label={t('deal.disputeReason')}
                  placeholder={t('deal.disputePlaceholder')}
                  minRows={3}
                  value={disputeReason}
                  onChange={(e) => setDisputeReason(e.currentTarget.value)}
                />
                {disputeError && <Alert color="red">{disputeError}</Alert>}
                <Group grow>
                  <DealActionButton tone="ghost" onClick={() => { setDisputeFormOpen(false); setDisputeError('') }}>
                    {t('deal.cancel')}
                  </DealActionButton>
                  <DealActionButton
                    tone="danger"
                    loading={disputeBusy}
                    disabled={!disputeReason.trim()}
                    onClick={openDispute}
                  >
                    {t('deal.sendDispute')}
                  </DealActionButton>
                </Group>
              </>
            )}
          </Stack>
        </Paper>
      )}

      {/* ─── Оплата брони: без «я оплатил / проверить» — автодожим + отмена ─── */}
      {isRental && isTenant && deal.status === 'pending_escrow' && (
        <Paper p="md" radius="md" withBorder>
          <Stack gap="sm">
            <Text fw={700} size="md">{t('deal.payBooking')}</Text>
            <Text size="sm">
              {t('deal.amountToPay', { amount: Number(deal.total_amount || 0).toLocaleString('ru-RU') })}
            </Text>
            <Text size="xs" c="dimmed">
              Оплата обрабатывается автоматически. Не закрывайте страницу.
            </Text>
            <Group>
              <DealActionButton type="button" tone="danger" onClick={() => void abandonUnpaidBooking()} loading={abandonBusy}>
                {t('deal.cancelUnpaidBooking')}
              </DealActionButton>
            </Group>
            {paymentError && <Alert color="red" title={t('deal.errorTitle')}>{paymentError}</Alert>}
          </Stack>
        </Paper>
      )}

      {/* Legacy: черновик без эскроу */}
      {isRental && isTenant && deal.status === 'draft' && !dealHasRentalEscrow(deal) && (
        <Paper p="md" radius="md" withBorder>
          <Stack gap="sm">
            <Text fw={700} size="md">{t('deal.payDeal')}</Text>
            <Text size="sm">
              {t('deal.amountToPay', { amount: Number(deal.total_amount || 0).toLocaleString('ru-RU') })}
            </Text>
            <Group>
              <DealActionButton tone="cta" onClick={payWithYooKassa} loading={yookassaLoading} disabled={isPaid}>
                {t('deal.goToPay')}
              </DealActionButton>
            </Group>
            {paymentError && <Alert color="red" title={t('deal.errorTitle')}>{paymentError}</Alert>}
            <Text size="xs" c="dimmed">
              {t('deal.activateAfterPay')}
            </Text>
          </Stack>
        </Paper>
      )}

      {/* Задание: ожидание оплаты эскроу */}
      {!isRental && isCustomer && deal.status === 'pending_escrow' && (
        <Paper p="md" radius="md" withBorder>
          <Stack gap="sm">
            <Text fw={700} size="md">{t('deal.payTaskTitle')}</Text>
            <Text size="xs" c="dimmed">
              Оплата обрабатывается автоматически.
            </Text>
            <Group>
              <DealActionButton tone="cta" onClick={payEscrow} loading={yookassaLoading}>
                {t('deal.payYooKassa')}
              </DealActionButton>
            </Group>
            {paymentError && <Alert color="red" title={t('deal.errorTitle')}>{paymentError}</Alert>}
          </Stack>
        </Paper>
      )}

      {/* Задание: legacy черновик */}
      {!isRental && isCustomer && deal.status === 'draft' && (
        <Paper p="md" radius="md" withBorder>
          <Stack gap="sm">
            <Text fw={700} size="md">{t('deal.taskDealTitle')}</Text>
            <Text size="xs" c="dimmed">
              {t('deal.activateAfterPayShort')}
            </Text>
            <Group>
              <DealActionButton tone="cta" onClick={payWithYooKassa} loading={yookassaLoading}>
                {t('deal.goToPay')}
              </DealActionButton>
            </Group>
            {paymentError && <Alert color="red" title={t('deal.errorTitle')}>{paymentError}</Alert>}
          </Stack>
        </Paper>
      )}

      {/* ════════════════════════════════════════════════════
          АРЕНДА: каршеринг-логика
          ════════════════════════════════════════════════════ */}

      {isRental && rentalActError && (
        <Alert color="red" title={t('deal.errorTitle')}>{rentalActError}</Alert>
      )}

      {isRental && deal.status === 'active' && isLandlord && (
        <Paper p="md" radius="md" withBorder style={{ borderColor: '#40c057' }}>
          <Stack gap="sm">
            <Text fw={700} size="md">{t('deal.handoverLandlordTitle')}</Text>
            <Text size="xs" c="dimmed">
              {isPickupRental ? t('deal.handoverLandlordHint') : t('deal.handoverLandlordHintDelivery')}
            </Text>
            {!landlordHandoverConfirmed ? (
              <>
                {isPickupRental && tenantAtHandoverLocation && !deal.tenant_receipt_confirmed_at?.trim() && (
                  <Text size="xs" c="dimmed">
                    {t('deal.handoverWaitInspection')}
                  </Text>
                )}
                {(!isPickupRental || !!deal.tenant_receipt_confirmed_at?.trim()) && (
                  <DealActionButton
                    tone="green"
                    loading={rentalActLoading}
                    onClick={landlordConfirmHandoverTransfer}
                  >
                    {isPickupRental ? t('deal.confirmHandoverAct') : t('handover.confirmSendAct')}
                  </DealActionButton>
                )}
              </>
            ) : (
              <Text size="sm" c="dimmed">
                {isPickupRental ? t('deal.handoverMarked') : t('handover.waitTenantReceiveDelivery')}
              </Text>
            )}
            {(deal.tenant_handover_photo_urls?.length ?? 0) > 0 && (
              <PhotoGrid urls={deal.tenant_handover_photo_urls!} label={t('deal.photosFromTenant')} />
            )}
            {(deal.pickup_photo_urls?.length ?? 0) > 0 && (
              <PhotoGrid urls={deal.pickup_photo_urls!} label={t('deal.yourHandoverPhotos')} />
            )}
            <Text fw={600} size="sm">{t('deal.handoverPhotosLabel')}</Text>
            <PhotoUploader
              label={t('deal.addHandoverPhotos')}
              hint={t('deal.addHandoverHint')}
              loading={rentalActLoading}
              disabled={false}
              onUploaded={(url) => setPendingLandlordPickupUrls((p) => [...p, url])}
            />
            {pendingLandlordPickupUrls.length > 0 && (
              <>
                <PhotoGrid urls={pendingLandlordPickupUrls} label={t('deal.willBeSaved')} />
                {landlordHandoverConfirmed ? (
                  <DealActionButton tone="ghost" loading={rentalActLoading} onClick={submitLandlordPickupPhotos}>
                    {t('deal.savePhotos')}
                  </DealActionButton>
                ) : (
                  <Text size="xs" c="dimmed">
                    {t('deal.photosAttachBeforeAct')}
                  </Text>
                )}
              </>
            )}
            {canLandlordCancelDelivery(deal, me?.id) && (
              <DealActionButton tone="danger" loading={rentalActLoading} onClick={() => void cancelRentalDeal()}>
                {t('handover.cancelDealBtn')}
              </DealActionButton>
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
                <Text size="sm">{tenantCancelPickupFeeHint(deal, t)}</Text>
                <DealActionButton tone="danger" loading={rentalActLoading} onClick={() => void cancelRentalDeal()}>
                  {t('deal.cancelBooking')}
                </DealActionButton>
              </Alert>
            )}
            {!isRentalHandoverPayoutComplete(deal) && (
              <>
                <Text fw={700} size="sm">{t('deal.receiveTitle')}</Text>
                {isPickupRental && !tenantAtHandoverLocation && !landlordHandoverConfirmed && (
                  <DealActionButton tone="cta" loading={rentalActLoading} onClick={reportHandoverArrival}>
                    {t('handover.atLocationStart')}
                  </DealActionButton>
                )}
                {!isPickupRental && !landlordHandoverConfirmed && !deal.tenant_receipt_confirmed_at?.trim() && (
                  <Text size="xs" c="dimmed">{t('handover.waitLandlordSend')}</Text>
                )}
                {(tenantAtHandoverLocation || (!isPickupRental && landlordHandoverConfirmed)) && !deal.tenant_receipt_confirmed_at?.trim() && deal.handover_inspection_ends_at?.trim() && (() => {
                      const inspLeft = bookingCountdownRemainingMs(deal.handover_inspection_ends_at)
                      return (
                        <Paper p="sm" withBorder style={{ borderColor: '#91a7ff', background: '#f3f0ff' }}>
                          <Text size="xs" fw={700}>{t('handover.inspection10')}</Text>
                          <Text size="sm" fw={800} c={inspLeft > 0 ? 'indigo' : 'dimmed'}>
                            {inspLeft > 0 ? formatCountdownMs(inspLeft) : t('deal.inspectionAutoTenant')}
                          </Text>
                          <Text size="xs" c="dimmed" mt={4}>
                            {t('deal.inspectionTenantShort')}
                          </Text>
                        </Paper>
                      )
                    })()}
                {(tenantAtHandoverLocation || (!isPickupRental && landlordHandoverConfirmed)) && !deal.tenant_receipt_confirmed_at?.trim() && (
                  <>
                    <Text size="xs" c="dimmed">
                      {isPickupRental ? t('deal.afterInspectHint') : t('deal.afterInspectHintDelivery')}
                    </Text>
                    <Text fw={600} size="sm">{t('deal.defectPhotosLabel')}</Text>
                    <PhotoUploader
                      label={t('deal.addDefectPhotos')}
                      hint={t('deal.defectHint')}
                      loading={rentalActLoading}
                      onUploaded={(url) => setPendingInspectionUrls((p) => [...p, url])}
                    />
                    {pendingInspectionUrls.length > 0 && (
                      <DealActionButton tone="ghost" loading={rentalActLoading} onClick={() => void submitInspectionPhotos()}>
                        {t('deal.saveInspection')}
                      </DealActionButton>
                    )}
                    {(deal.inspection_photo_urls?.length ?? 0) > 0 && (
                      <PhotoGrid urls={deal.inspection_photo_urls!} label={t('deal.inspectionPhotos')} />
                    )}
                    <DealActionButton tone="blue" loading={rentalActLoading} onClick={confirmHandover}>
                      {t('deal.confirmReceiveAct')}
                    </DealActionButton>
                  </>
                )}
                {!!deal.tenant_receipt_confirmed_at?.trim() && !landlordHandoverConfirmed && (
                  <Text size="xs" c="dimmed">
                    {t('deal.receiveConfirmedWait')}
                  </Text>
                )}
                {landlordHandoverConfirmed && isRentalHandoverPayoutComplete(deal) && (
                  <>
                    <Text size="xs" c="dimmed">
                      {t('deal.handoverConfirmed')}
                    </Text>
                    <PhotoUploader
                      label={t('deal.receivePhotosOptional')}
                      hint={t('deal.receivePhotosHint')}
                      loading={rentalActLoading}
                      onUploaded={(url) => setPendingHandoverUrls((p) => [...p, url])}
                    />
                    {pendingHandoverUrls.length > 0 && (
                      <>
                        <PhotoGrid urls={pendingHandoverUrls} label={t('deal.willBeSent')} />
                        <DealActionButton tone="ghost" loading={rentalActLoading} onClick={submitHandoverPhotos}>
                          {t('deal.savePhotos')}
                        </DealActionButton>
                      </>
                    )}
                    {(deal.tenant_handover_photo_urls?.length ?? 0) > 0 && (
                      <PhotoGrid urls={deal.tenant_handover_photo_urls!} label={t('deal.savedPhotos')} />
                    )}
                  </>
                )}
                <Divider my="xs" />
              </>
            )}

            {isRentalHandoverPayoutComplete(deal)
              && deal.status === 'active'
              && !deal.return_requested_at && (
              <>
                <Text fw={700} size="sm">{t('deal.finishRentalTitle')}</Text>
                <Text size="xs" c="dimmed">
                  {t('deal.finishRentalHint')}
                </Text>
                <DealActionButton
                  tone="orange"
                  loading={rentalActLoading}
                  onClick={() => void submitReturn()}
                >
                  {t('deal.finishRental')}
                </DealActionButton>
                <PhotoUploader
                  label={t('deal.returnPhotosOptional')}
                  hint={t('deal.returnPhotosHint')}
                  loading={rentalActLoading}
                  onUploaded={(url) => setPendingReturnUrls((p) => [...p, url])}
                />
                {pendingReturnUrls.length > 0 && (
                  <PhotoGrid urls={pendingReturnUrls} label={t('deal.willBeSentOnReturn')} />
                )}
                <Textarea
                  label={t('deal.commentOptional')}
                  placeholder={t('deal.returnCommentPlaceholder')}
                  value={returnNote}
                  onChange={(e) => setReturnNote(e.target.value)}
                  minRows={2}
                />
                {pendingReturnUrls.length > 0 ? (
                  <DealActionButton
                    tone="orange"
                    loading={rentalActLoading}
                    onClick={() => void submitReturn()}
                  >
                    {t('deal.finishWithPhotos')}
                  </DealActionButton>
                ) : null}
              </>
            )}
          </Stack>
        </Paper>
      )}

      {/* Шаг 3: сравнение фото и приёмка */}
      {isRental && deal.status === 'return_requested' && (
        <Paper p="md" radius="md" withBorder>
          <Text fw={700} size="sm" mb="sm">{t('deal.compareTitle')}</Text>

          <Group align="flex-start" gap="md" wrap="wrap" mb="md">
            <Box style={{ flex: '1 1 140px' }}>
              <PhotoGrid urls={transferArchiveUrls} label={t('deal.photoAtHandover')} />
            </Box>
            <Divider orientation="vertical" />
            <Box style={{ flex: '1 1 140px' }}>
              <PhotoGrid urls={deal.return_photo_urls ?? []} label={t('deal.photoAtReturn')} />
            </Box>
          </Group>

          {deal.return_note && (
            <Alert color="blue" icon={<span>💬</span>} mb="sm">
              {t('deal.tenantComment', { text: deal.return_note })}
            </Alert>
          )}
          {deal.return_requested_at && (
            <Text size="xs" c="dimmed" mb="sm">
              {t('deal.returnRequestedAt', { date: new Date(deal.return_requested_at).toLocaleString('ru-RU') })}
            </Text>
          )}

          {isLandlord && (
            <Stack gap="xs">
              <DepositClaimPanel
                dealId={deal.id}
                isLandlord={isLandlord}
                isTenant={isTenant}
                depositRub={Number(deal.escrow_deposit_rub ?? 0)}
                depositMethod={deal.deposit_method}
                paymentRail={deal.payment_rail}
                rentalListingId={deal.rental_listing_id}
                onReadyChange={(ready, nextMode) => {
                  setDepositReady(ready)
                  setDepositMode(nextMode)
                }}
              />
              <Text size="xs" c="dimmed">
                {t('deal.acceptReturnHint')}
              </Text>
              <DealActionButton
                tone="green"
                loading={rentalActLoading}
                disabled={
                  Number(deal.escrow_deposit_rub ?? 0) > 0 &&
                  (deal.deposit_method ?? '').trim().toLowerCase() !== 'cash' &&
                  (deal.deposit_method ?? '').trim().toLowerCase() !== 'none' &&
                  !depositReady
                }
                onClick={submitAcceptReturn}
              >
                {t('deal.acceptReturn')}
              </DealActionButton>
            </Stack>
          )}
          {isTenant && (
            <Stack gap="xs">
              <DepositClaimPanel
                dealId={deal.id}
                isLandlord={isLandlord}
                isTenant={isTenant}
                depositRub={Number(deal.escrow_deposit_rub ?? 0)}
                depositMethod={deal.deposit_method}
                paymentRail={deal.payment_rail}
                rentalListingId={deal.rental_listing_id}
              />
              <Text size="sm" c="dimmed">{t('deal.waitLandlord')}</Text>
            </Stack>
          )}
        </Paper>
      )}

      <Modal
        opened={reviewOpen}
        onClose={() => setReviewOpen(false)}
        title={t('deal.reviewTitle')}
        centered
      >
        <Stack gap="sm">
          <Text size="sm" c="dimmed">
            {t('deal.reviewHint')}
          </Text>
          {reviewErr ? <Alert color="red">{reviewErr}</Alert> : null}
          <Group gap={6}>
            {[1, 2, 3, 4, 5].map((n) => (
              <UnstyledButton
                key={n}
                type="button"
                onClick={() => setReviewStars(n)}
                style={{ fontSize: 28, lineHeight: 1, color: n <= reviewStars ? '#fab005' : '#ced4da' }}
                aria-label={t('deal.starAria', { n })}
              >
                ★
              </UnstyledButton>
            ))}
          </Group>
          <Textarea
            label={t('deal.reviewComment')}
            value={reviewText}
            onChange={(e) => setReviewText(e.target.value)}
            minRows={3}
          />
          <Group justify="flex-end" gap="sm">
            <DealActionButton tone="ghost" className="deal-action-inline" onClick={() => setReviewOpen(false)}>{t('deal.reviewLater')}</DealActionButton>
            <DealActionButton tone="cta" className="deal-action-inline" loading={reviewBusy} onClick={() => void submitDealReview()}>
              {t('deal.reviewSubmit')}
            </DealActionButton>
          </Group>
        </Stack>
      </Modal>
    </Stack>
  )
}
