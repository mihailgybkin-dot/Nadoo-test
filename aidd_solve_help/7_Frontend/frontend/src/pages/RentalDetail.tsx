import { useParams, useNavigate, Link } from 'react-router-dom'
import { Component, useCallback, useEffect, useMemo, useRef, useState, type ReactNode } from 'react'
import { Text, Stack, Alert, Box, UnstyledButton, Radio } from '@mantine/core'
import { useDisclosure } from '@mantine/hooks'
import { api, useAuth, type ApiRequestError } from '../auth'
import { useAppTheme } from '../hooks/useAppTheme'
import { NADOO } from '../theme/nadooTokens'
import { fetchUserProfile, type UserProfile } from '../lib/userProfile'
import { listingPreviewUrl, mediaSrcForDisplay, type ListingPreviewFields } from '../lib/rentalPreviewUrl'
import { DEMO_RENTAL_LISTINGS, DEMO_IDS, type DemoOwner } from '../data/demoRentals'
import { RentalCounterpartySection } from '../components/RentalCounterpartySection'
import { RentalHandoverPanel, type RentalHandoverDeal } from '../components/RentalHandoverPanel'
import { Map2GIS } from '../components/map/Map2GIS'
import { bookingCountdownRemainingMs, formatCountdownMs } from '../lib/rentalElapsed'
import { isCompletedRentalListing, userParticipatesInRentalDeal } from '../lib/rentalDealPick'
import { Icon } from '../ui/Icon'
import { Spinner } from '../ui/Spinner'
import { ensureWalletBalanceAtLeast } from '../lib/walletGuard'

type Rental = ListingPreviewFields & {
  id: string
  owner_id: string
  /** Публичное имя с бэкенда (ФИО или телефон) */
  owner_display_name?: string
  title: string
  latitude: number
  longitude: number
  price_per_period: number
  description?: string
  /** Залог из служебного блока description (бэкенд парсит в API). */
  deposit_amount?: string | number
  /** Сохранённый с бэкенда текст адреса (приоритетнее парсинга из description) */
  address?: string
  listing_status?: string
  archived_reason?: string
}
type Chat = { id: string }
type Deal = { id: string; deal_type: string; status: string }

type DeliveryChoice = 'pickup' | 'delivery_city' | 'delivery_out_of_city'
type PeriodMode = 'daily' | 'hourly'

const IN_FLIGHT_DEAL = new Set(['draft', 'active', 'pending_confirmation', 'return_requested'])

const RENTAL_BOOKING_VERIFICATION_MSG =
  'Для бронирования нужна верификация уровня 2: документ, email, оферта и согласие на ПЭП.'

function formatRentalDate(iso?: string | null): string | null {
  if (!iso?.trim()) return null
  const t = Date.parse(iso)
  if (!Number.isFinite(t)) return null
  return new Intl.DateTimeFormat('ru-RU', { dateStyle: 'medium', timeStyle: 'short' }).format(new Date(t))
}

// ─── Категории ───────────────────────────────────────────────────
const CATEGORY_MAP: Record<string, { emoji: string; gradient: string; label: string }> = {
  tools:       { emoji: '🔧', gradient: 'linear-gradient(135deg,#fff3bf,#ffd43b)',  label: 'Инструменты' },
  car:         { emoji: '🚗', gradient: 'linear-gradient(135deg,#e7f5ff,#74c0fc)',  label: 'Авто' },
  moto:        { emoji: '🏍️', gradient: 'linear-gradient(135deg,#f3f0ff,#b197fc)',  label: 'Мото' },
  electronics: { emoji: '🖥️', gradient: 'linear-gradient(135deg,#e3fafc,#66d9e8)',  label: 'Электроника' },
  home:        { emoji: '🏠', gradient: 'linear-gradient(135deg,#fff0f6,#f783ac)',   label: 'Для дома' },
  baby:        { emoji: '👶', gradient: 'linear-gradient(135deg,#f0fff4,#69db7c)',   label: 'Детские' },
  medical:     { emoji: '🩺', gradient: 'linear-gradient(135deg,#e8f5e9,#a5d6a7)',   label: 'Медтехника' },
  sport:       { emoji: '🎿', gradient: 'linear-gradient(135deg,#fff8e1,#ffca28)',   label: 'Спорт' },
  other:       { emoji: '📦', gradient: 'linear-gradient(135deg,#f1f3f5,#ced4da)',   label: 'Другое' },
}

// ─── Парсинг метаданных из description ───────────────────────────
/** Совместимо со старым текстом («Доставка в пределах города», «Почасовая») и с формой CreateRental (ДоставкаГород, ЦенаЧас, Залог …). */
function parseMeta(description?: string, addressFromApi?: string) {
  const d = description ?? ''
  const esc = (k: string) => k.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
  const get = (key: string) => d.match(new RegExp(`(^|\\n)${esc(key)}: ([^\\n]+)`))?.[2]?.trim()

  const category = get('Категория') ?? 'other'
  const address = (addressFromApi && addressFromApi.trim()) || get('Адрес') || ''

  let depositLine = get('Залог')
  if (!depositLine?.trim()) {
    const dm = d.match(/(?:^|\n)\s*Залог\s*[:：]\s*([^\n]+)/im)
    depositLine = dm?.[1]?.trim()
  }
  const depositAmount: number | null = (() => {
    if (!depositLine?.trim()) return null
    const digits = depositLine.replace(/\D/g, '')
    if (!digits) return null
    const n = parseInt(digits, 10)
    return Number.isFinite(n) ? n : null
  })()

  /** Почасовая: «ЦенаЧас» из CreateRental; иначе число в строке «Почасовая» (не «да»). */
  let hourlyRate: number | null = null
  const priceHourLine = get('ЦенаЧас')
  if (priceHourLine) {
    const n = parseInt(priceHourLine.replace(/\D/g, ''), 10)
    if (Number.isFinite(n) && n > 0) hourlyRate = n
  }
  if (hourlyRate === null) {
    const hourlyRaw = get('Почасовая')
    if (hourlyRaw) {
      const n = parseInt(hourlyRaw.replace(/\D/g, ''), 10)
      if (Number.isFinite(n) && n > 0) hourlyRate = n
    }
  }

  /** Выкуп: «ЦенаВыкупа» или старая строка «Аренда с выкупом». */
  let buyoutPrice: number | null = null
  const buyoutPriceLine = get('ЦенаВыкупа')
  if (buyoutPriceLine) {
    const n = parseInt(buyoutPriceLine.replace(/\D/g, ''), 10)
    if (Number.isFinite(n) && n > 0) buyoutPrice = n
  }
  if (buyoutPrice === null) {
    const buyoutRaw = get('Аренда с выкупом')
    if (buyoutRaw) {
      const n = parseInt(buyoutRaw.replace(/\D/g, ''), 10)
      if (Number.isFinite(n) && n > 0) buyoutPrice = n
    }
  }

  const rawMode = get('Способ получения') ?? ''
  const legacyCityLine = get('Доставка в пределах города')
  const compactCityYes = get('ДоставкаГород')?.toLowerCase() === 'да'
  const compactCityPrice = get('ДоставкаГородЦена')
  const compactOutYes = get('ДоставкаЗаГород')?.toLowerCase() === 'да'

  let cityDeliveryPrice: number | null = null
  let cityDeliveryLineRaw: string | null = null
  if (compactCityYes) {
    cityDeliveryLineRaw =
      compactCityPrice != null && String(compactCityPrice).trim() !== ''
        ? compactCityPrice
        : '0'
    cityDeliveryPrice =
      compactCityPrice != null && String(compactCityPrice).trim() !== ''
        ? parseInt(String(compactCityPrice).replace(/\D/g, ''), 10) || 0
        : 0
  } else if (legacyCityLine != null && String(legacyCityLine).trim() !== '') {
    cityDeliveryLineRaw = legacyCityLine
    cityDeliveryPrice = parseInt(String(legacyCityLine).replace(/\D/g, ''), 10) || 0
  }

  const outOfCity = get('За город по согласованию') === 'да' || compactOutYes

  const x = rawMode.toLowerCase()
  let deliveryMode: 'pickup' | 'delivery' | 'both' = 'pickup'
  if (rawMode.trim()) {
    if (x.includes('доставка') && x.includes('самовывоз')) deliveryMode = 'both'
    else if (x.includes('доставк')) deliveryMode = 'delivery'
    else deliveryMode = 'pickup'
  }
  const legacyCityNonempty = legacyCityLine != null && String(legacyCityLine).trim() !== ''
  if (rawMode.trim()) {
    if (deliveryMode === 'pickup' && legacyCityNonempty) deliveryMode = 'both'
  } else if (compactCityYes || compactOutYes || legacyCityNonempty) {
    deliveryMode = 'both'
  }

  const clean = d
    .replace(
      /(^|\n)(Категория|Город|Адрес|Способ получения|Доставка в пределах города|За город по согласованию|Почасовая|Аренда с выкупом|Залог|Режим|Когда|ДоставкаГород|ДоставкаГородЦена|ДоставкаЗаГород|Выкуп|ЦенаВыкупа|ЦенаЧас): [^\n]*/g,
      '',
    )
    .trim()

  return {
    category,
    address,
    deliveryMode,
    cityDeliveryPrice,
    cityDeliveryLineRaw,
    outOfCity,
    hourlyRate,
    buyoutPrice,
    depositAmount,
    clean,
  }
}

function computeBookingTotals(
  rental: Rental,
  periodMode: PeriodMode,
  deliveryChoice: DeliveryChoice,
) {
  const meta = parseMeta(rental.description, rental.address)
  const first =
    periodMode === 'hourly' && meta.hourlyRate !== null && meta.hourlyRate > 0
      ? meta.hourlyRate
      : rental.price_per_period
  let delivery = 0
  if (deliveryChoice === 'delivery_city') delivery = meta.cityDeliveryPrice ?? 0
  const deposit = meta.depositAmount != null ? Number(meta.depositAmount) : 0
  return { deposit, first, delivery, total: deposit + first + delivery, meta }
}

function eqUuid(a: string | undefined, b: string | undefined) {
  const x = (a ?? '').trim().toLowerCase()
  const y = (b ?? '').trim().toLowerCase()
  return x.length > 0 && x === y
}

function asFiniteNumber(v: unknown): number {
  const n = typeof v === 'number' ? v : Number(String(v ?? '').replace(',', '.'))
  return Number.isFinite(n) ? n : 0
}

class RentalDetailErrorBoundary extends Component<
  { children: ReactNode; pageBg: string; textMain: string; textMuted: string; onBack: () => void },
  { error: Error | null }
> {
  constructor(props: { children: ReactNode; pageBg: string; textMain: string; textMuted: string; onBack: () => void }) {
    super(props)
    this.state = { error: null }
  }

  static getDerivedStateFromError(error: Error) {
    return { error }
  }

  render() {
    if (this.state.error) {
      return (
        <Box style={{ minHeight: '100dvh', display: 'flex', flexDirection: 'column', alignItems: 'center', justifyContent: 'center', padding: 24, gap: 12, background: this.props.pageBg }}>
          <Text style={{ fontSize: 44 }}>⚠️</Text>
          <Text fw={800} size="lg" style={{ color: this.props.textMain, textAlign: 'center' }}>Ошибка на экране объявления</Text>
          <Text size="sm" style={{ color: this.props.textMuted, textAlign: 'center', maxWidth: 520 }}>
            {this.state.error.message || String(this.state.error)}
          </Text>
          <div className="flex gap-2">
            <UnstyledButton
              onClick={() => window.location.reload()}
              style={{
                padding: '10px 18px',
                borderRadius: 12,
                background: NADOO.gradient,
                color: NADOO.onMint,
                fontWeight: 800,
                fontSize: 13,
              }}
            >
              Обновить
            </UnstyledButton>
            <UnstyledButton
              onClick={this.props.onBack}
              style={{
                padding: '10px 18px',
                borderRadius: 12,
                background: 'rgba(255,255,255,0.06)',
                color: this.props.textMain,
                border: '1px solid rgba(255,255,255,0.1)',
                fontWeight: 800,
                fontSize: 13,
              }}
            >
              Назад
            </UnstyledButton>
          </div>
        </Box>
      )
    }
    return this.props.children
  }
}

// ─── Блок «Об арендодателе» ──────────────────────────────────────
function OwnerSection({ owner, th }: { owner: DemoOwner; th: ReturnType<typeof useAppTheme> }) {
  const [showAll, setShowAll] = useState(false)
  const visibleReviews = showAll ? owner.reviews : owner.reviews.slice(0, 2)

  return (
    <Box style={{ background: th.cardBg, borderRadius: 16, border: `1px solid ${th.cardBorder}`, overflow: 'hidden', marginBottom: 12, boxShadow: th.isDark ? '0 2px 12px rgba(0,0,0,0.3)' : '0 4px 16px rgba(0,0,0,0.08)' }}>
      {/* Заголовок */}
      <Box style={{ padding: '12px 16px', borderBottom: `1px solid ${th.divider}` }}>
        <Text fw={700} size="sm" style={{ color: th.textMain }}>Арендодатель</Text>
      </Box>

      {/* Профиль */}
      <Box style={{ padding: '14px 16px', borderBottom: `1px solid ${th.divider}` }}>
        <Box style={{ display: 'flex', alignItems: 'center', gap: 12, marginBottom: 10 }}>
          <Box style={{
            width: 52, height: 52, borderRadius: '50%',
            background: owner.color,
            display: 'flex', alignItems: 'center', justifyContent: 'center',
            fontSize: 22, fontWeight: 800, color: 'white', flexShrink: 0,
            boxShadow: `0 4px 12px ${owner.color}55`,
          }}>
            {owner.initial}
          </Box>
          <Box style={{ flex: 1 }}>
            <Text fw={800} size="md" style={{ color: th.textMain }}>{owner.name}</Text>
            <Box style={{ display: 'flex', gap: 12, marginTop: 2, flexWrap: 'wrap' }}>
              <Text size="xs" style={{ color: th.textMuted }}>⭐ {owner.rating} · {owner.reviewsCount} отзывов</Text>
              <Text size="xs" style={{ color: th.textMuted }}>📦 {owner.dealsCount} сделок</Text>
            </Box>
          </Box>
        </Box>

        {/* Мета-строка */}
        <Box style={{ display: 'flex', gap: 8, flexWrap: 'wrap', marginBottom: 10 }}>
          <Box style={{ padding: '3px 10px', background: th.isDark ? 'rgba(255,255,255,0.07)' : '#f1f3f5', borderRadius: 20 }}>
            <Text size="xs" style={{ color: th.textMuted }}>На платформе с {owner.memberSince}</Text>
          </Box>
          <Box style={{ padding: '3px 10px', background: th.isDark ? 'rgba(64,192,87,0.1)' : '#ebfbee', borderRadius: 20 }}>
            <Text size="xs" c="green" fw={600}>✓ Верифицирован</Text>
          </Box>
        </Box>

        {/* Биография */}
        <Text size="sm" style={{ color: th.textSub, lineHeight: 1.5 }}>{owner.bio}</Text>
      </Box>

      {/* Отзывы */}
      <Box style={{ padding: '12px 16px' }}>
        <Text fw={700} size="xs" style={{ color: th.textMuted, marginBottom: 10, textTransform: 'uppercase', letterSpacing: 0.5 }}>
          Отзывы об арендодателе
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
        {owner.reviews.length > 2 && (
          <UnstyledButton
            onClick={() => setShowAll((v) => !v)}
            style={{ marginTop: 10, width: '100%', textAlign: 'center', padding: '8px', fontSize: 13, fontWeight: 600, color: NADOO.mint }}
          >
            {showAll ? 'Скрыть' : `Ещё ${owner.reviews.length - 2} отзыва`}
          </UnstyledButton>
        )}
      </Box>
    </Box>
  )
}

export default function RentalDetail() {
  const { id } = useParams<{ id: string }>()
  const th = useAppTheme()
  const [rental, setRental] = useState<Rental | null>(null)
  const [demoOwner, setDemoOwner] = useState<DemoOwner | null>(null)
  const [listingDeal, setListingDeal] = useState<RentalHandoverDeal | null>(null)
  const [rentalDeals, setRentalDeals] = useState<RentalHandoverDeal[]>([])
  const [bookingError, setBookingError] = useState('')
  const [bookingLoading, setBookingLoading] = useState(false)
  const [bookModalOpened, { open: openBookModal, close: closeBookModal }] = useDisclosure(false)
  const [chatGateOpened, setChatGateOpened] = useState(false)
  const [deleteBusy, setDeleteBusy] = useState(false)
  const [deleteError, setDeleteError] = useState<string | null>(null)
  const touchStartRef = useRef<{ x: number; y: number } | null>(null)
  const [periodMode, setPeriodMode] = useState<PeriodMode>('daily')
  const [deliveryChoice, setDeliveryChoice] = useState<DeliveryChoice>('pickup')
  const [loading, setLoading] = useState(true)
  const [notFound, setNotFound] = useState(false)
  const [loadSlow, setLoadSlow] = useState(false)
  const [loadError, setLoadError] = useState<string | null>(null)
  const [meId, setMeId] = useState<string | null>(null)
  const [verificationLevel, setVerificationLevel] = useState(1)
  const [bookingNeedsVerification, setBookingNeedsVerification] = useState(false)
  const [ownerProfileExtra, setOwnerProfileExtra] = useState<UserProfile | null>(null)
  const navigate = useNavigate()
  const { token } = useAuth()
  const [, setTick] = useState(0)

  // Галерея в hero: хуки должны вызываться ВСЕГДА (даже когда rental ещё null).
  const heroUrls = useMemo(() => {
    const out: string[] = []
    const push = (u?: string | null) => {
      if (!u || typeof u !== 'string') return
      const t = u.trim()
      if (!t) return
      const src = mediaSrcForDisplay(t)
      if (!src) return
      if (!out.includes(src)) out.push(src)
    }
    if (rental) {
      push(rental.primary_image_url)
      push((rental as Rental).primaryImageUrl)
      const mu = (rental as Rental).media_urls
      if (Array.isArray(mu)) for (const u of mu) push(u)
    }
    return out
  }, [rental])
  const [heroIdx, setHeroIdx] = useState(0)
  useEffect(() => {
    setHeroIdx(0)
  }, [id])

  const loadListing = useCallback(async () => {
    if (!id) return
    setLoading(true)
    setLoadSlow(false)
    setLoadError(null)
    setNotFound(false)
    setDemoOwner(null)

    // Демо-данные — без запроса к API
    if (DEMO_IDS.has(id)) {
      const demo = DEMO_RENTAL_LISTINGS.find((d) => d.id === id)!
      setRental(demo)
      setDemoOwner(demo.owner)
      setLoading(false)
      return
    }

    try {
      const listing = await api.get<Rental>(`/v1/rental-listings/${id}`)
      setRental(listing)
    } catch (e) {
      const msg = e instanceof Error ? e.message : 'Не удалось загрузить объявление'
      setRental(null)
      // если это не 404, покажем явную ошибку, а не "не найдено"
      if (String(msg).toLowerCase().includes('404') || String(msg).toLowerCase().includes('not found')) {
        setNotFound(true)
      } else {
        setLoadError(msg)
      }
    } finally {
      setLoading(false)
    }
  }, [id])

  useEffect(() => {
    if (!id) return
    void loadListing()

    if (token) {
      api.get<{ id: string; verification_level?: number }>('/v1/users/me')
        .then((m) => {
          setMeId(m?.id?.trim() ?? null)
          setVerificationLevel(m?.verification_level ?? 1)
        })
        .catch(() => {
          setMeId(null)
          setVerificationLevel(1)
        })
    } else {
      setMeId(null)
      setVerificationLevel(1)
    }

    if (token) {
      api.get<RentalHandoverDeal[]>('/v1/deals')
        .then((deals) => {
          const related = (deals ?? []).filter(
            (d) => d.deal_type === 'rental' && (d.rental_listing_id ?? '').trim() === id,
          )
          setRentalDeals(related)
          const statusWeight = (s: string) =>
            s === 'active' || s === 'completed' ? 3 : s === 'draft' ? 2 : 1
          const top = related.reduce<RentalHandoverDeal | null>(
            (acc, curr) => (!acc || statusWeight(curr.status) > statusWeight(acc.status) ? curr : acc),
            null,
          )
          setListingDeal(top)
        })
        .catch(() => {})
    } else {
      setRentalDeals([])
      setListingDeal(null)
    }
  }, [id, token])

  useEffect(() => {
    if (!id) return
    if (!loading) return
    const t = window.setTimeout(() => setLoadSlow(true), 12_000)
    return () => window.clearTimeout(t)
  }, [id, loading])

  const refreshListingDeal = useCallback(async () => {
    if (!token || !id) return
    try {
      const deals = await api.get<RentalHandoverDeal[]>('/v1/deals')
      const related = (deals ?? []).filter(
        (d) => d.deal_type === 'rental' && (d.rental_listing_id ?? '').trim() === id,
      )
      setRentalDeals(related)
      const statusWeight = (s: string) =>
        s === 'active' || s === 'completed' ? 3 : s === 'draft' ? 2 : 1
      const top = related.reduce<RentalHandoverDeal | null>(
        (acc, curr) => (!acc || statusWeight(curr.status) > statusWeight(acc.status) ? curr : acc),
        null,
      )
      setListingDeal(top)
    } catch {
      /* ignore */
    }
  }, [token, id])

  const isCompletedListing = useMemo(() => {
    if (!rental?.id) return false
    if ((listingDeal?.status ?? '').trim().toLowerCase() === 'completed') return true
    return isCompletedRentalListing(
      {
        id: rental.id,
        owner_id: rental.owner_id,
        listing_status: rental.listing_status,
        archived_reason: rental.archived_reason,
      },
      meId,
      rentalDeals,
    )
  }, [rental, listingDeal?.status, meId, rentalDeals])

  const participatesInDeal = !!(
    meId &&
    listingDeal &&
    userParticipatesInRentalDeal(listingDeal, meId)
  )


  useEffect(() => {
    if (!id || DEMO_IDS.has(id) || !rental?.owner_id) {
      setOwnerProfileExtra(null)
      return
    }
    if (rental.owner_display_name?.trim()) {
      setOwnerProfileExtra(null)
      return
    }
    if (!token) return
    let cancelled = false
    fetchUserProfile(rental.owner_id).then((p) => {
      if (!cancelled) setOwnerProfileExtra(p)
    })
    return () => {
      cancelled = true
    }
  }, [id, rental?.owner_id, rental?.owner_display_name, token, rental])

  const isPaid = listingDeal?.status === 'active' || listingDeal?.status === 'completed'
  const isBooked = listingDeal?.status === 'draft' || isPaid
  const isDemo = id ? DEMO_IDS.has(id) : false
  const iAmOwnerEarly = !!(meId && rental?.owner_id && eqUuid(meId, rental.owner_id))
  const bookingLeft = listingDeal?.booking_free_until_at
    ? bookingCountdownRemainingMs(listingDeal.booking_free_until_at)
    : 0
  const tenantAtHandoverLocation = !!(listingDeal?.tenant_reported_handover_arrival_at?.trim())
  const tenantReceiptOk = !!(listingDeal?.tenant_receipt_confirmed_at?.trim())
  const landlordHandoverDone = !!(listingDeal?.landlord_handover_confirmed_at?.trim())
  const rentalStarted =
    !!listingDeal?.first_period_paid_to_landlord && landlordHandoverDone
  const inInspectionPhase =
    !!listingDeal &&
    tenantAtHandoverLocation &&
    !tenantReceiptOk &&
    !rentalStarted
  const showBookingCountdown =
    !!listingDeal &&
    !rentalStarted &&
    !tenantAtHandoverLocation &&
    bookingLeft > 0
  const inspectionLeft = listingDeal?.handover_inspection_ends_at
    ? bookingCountdownRemainingMs(listingDeal.handover_inspection_ends_at)
    : 0
  const showInspectionCountdown =
    inInspectionPhase && !!listingDeal?.handover_inspection_ends_at?.trim()
  // Чат разрешён только после бронирования/сделки; переменная оставалась от старой логики.

  const requireAuth = () => {
    if (!token) { navigate('/app/auth/register-request'); return false }
    return true
  }

  const openChat = async () => {
    if (!id || !requireAuth()) return
    try {
      const chat = await api.post<Chat>('/v1/chats', { rental_listing_id: id })
      if (chat?.id) navigate(`/app/chats/${chat.id}`)
    } catch { /* ignore */ }
  }

  const onChatClick = () => {
    if (!id || !requireAuth()) return
    if (!listingDeal && !isCompletedListing) {
      setChatGateOpened(true)
      return
    }
    if (!listingDeal) return
    void openChat()
  }

  useEffect(() => {
    if (!showBookingCountdown) return
    const id = window.setInterval(() => setTick((x) => x + 1), 1000)
    return () => window.clearInterval(id)
  }, [showBookingCountdown])

  useEffect(() => {
    if (!showInspectionCountdown) return
    const id = window.setInterval(() => setTick((x) => x + 1), 1000)
    return () => window.clearInterval(id)
  }, [showInspectionCountdown])

  const submitBooking = async () => {
    if (!id || !requireAuth()) return
    if (meId && rental?.owner_id && eqUuid(meId, rental.owner_id)) {
      setBookingError('Нельзя забронировать собственное объявление.')
      return
    }
    setBookingError('')
    setBookingNeedsVerification(false)
    if ((verificationLevel ?? 1) < 2) {
      setBookingError(RENTAL_BOOKING_VERIFICATION_MSG)
      setBookingNeedsVerification(true)
      return
    }
    setBookingLoading(true)
    try {
      const bm = parseMeta(rental?.description, rental?.address)
      const canUseHourly = bm.hourlyRate !== null && bm.hourlyRate > 0
      const rental_period_mode = canUseHourly ? periodMode : 'daily'
      if (rental) {
        const totals = computeBookingTotals(rental, rental_period_mode === 'hourly' ? 'hourly' : 'daily', deliveryChoice)
        await ensureWalletBalanceAtLeast(totals.total, 'оформить бронь (залог + первый период + доставка)')
      }
      const deal = await api.post<Deal>('/v1/deals', {
        deal_type: 'rental',
        listing_id: id,
        rental_period_mode,
        delivery_choice: deliveryChoice,
      })
      if (deal?.id) {
        closeBookModal()
        navigate('/app/rentals?tab=active')
      }
    } catch (e) {
      const err = e as ApiRequestError
      const needsVerification =
        err.code === 'verification_required' || (verificationLevel ?? 1) < 2
      if (needsVerification) {
        setBookingError(err.message?.trim() || RENTAL_BOOKING_VERIFICATION_MSG)
        setBookingNeedsVerification(true)
      } else {
        setBookingError(err instanceof Error ? err.message : 'Не удалось оформить бронь')
        setBookingNeedsVerification(false)
      }
    } finally {
      setBookingLoading(false)
    }
  }

  const openBookingModal = () => {
    if (!id || !requireAuth()) return
    const meta = parseMeta(rental?.description, rental?.address)
    setPeriodMode('daily')
    if (meta.deliveryMode === 'delivery') {
      setDeliveryChoice('delivery_city')
    } else {
      setDeliveryChoice('pickup')
    }
    setBookingError('')
    setBookingNeedsVerification(false)
    openBookModal()
  }

  if (loading) {
    return (
      <div className="min-h-[50dvh] flex flex-col items-center justify-center gap-3 py-16">
        <Spinner />
        <p className="text-sm font-semibold text-on-surface">Загрузка объявления…</p>
        {loadSlow && (
          <>
            <Text size="sm" style={{ color: th.textMuted, textAlign: 'center' }}>
              Долго загружается. Проверьте, что бэкенд доступен, и попробуйте ещё раз.
            </Text>
            <div className="flex gap-2">
              <UnstyledButton
                onClick={() => void loadListing()}
                style={{
                  padding: '10px 18px',
                  borderRadius: 12,
                  background: NADOO.gradient,
                  color: NADOO.onMint,
                  fontWeight: 800,
                  fontSize: 13,
                }}
              >
                Повторить
              </UnstyledButton>
              <UnstyledButton
                onClick={() => navigate(-1)}
                style={{
                  padding: '10px 18px',
                  borderRadius: 12,
                  background: th.cardBg,
                  color: th.textMain,
                  border: `1px solid ${th.cardBorder}`,
                  fontWeight: 800,
                  fontSize: 13,
                }}
              >
                Назад
              </UnstyledButton>
            </div>
          </>
        )}
      </div>
    )
  }

  if (loadError) {
    return (
      <Box style={{ minHeight: '100dvh', display: 'flex', flexDirection: 'column', alignItems: 'center', justifyContent: 'center', padding: 24, gap: 14, background: th.pageBg }}>
        <Text style={{ fontSize: 44 }}>⚠️</Text>
        <Text fw={800} size="lg" style={{ color: th.textMain, textAlign: 'center' }}>Не удалось открыть объявление</Text>
        <Text size="sm" style={{ color: th.textMuted, textAlign: 'center' }}>{loadError}</Text>
        <div className="flex gap-2">
          <UnstyledButton
            onClick={() => void loadListing()}
            style={{
              padding: '10px 18px',
              borderRadius: 12,
              background: NADOO.gradient,
              color: NADOO.onMint,
              fontWeight: 800,
              fontSize: 13,
            }}
          >
            Повторить
          </UnstyledButton>
          <UnstyledButton
            onClick={() => navigate(-1)}
            style={{
              padding: '10px 18px',
              borderRadius: 12,
              background: th.cardBg,
              color: th.textMain,
              border: `1px solid ${th.cardBorder}`,
              fontWeight: 800,
              fontSize: 13,
            }}
          >
            Назад
          </UnstyledButton>
        </div>
      </Box>
    )
  }

  if (notFound || !rental) return (
    <Box style={{ minHeight: '100dvh', display: 'flex', flexDirection: 'column', alignItems: 'center', justifyContent: 'center', padding: 32, gap: 16 }}>
      <Text style={{ fontSize: 48 }}>🔍</Text>
      <Text fw={700} size="lg" style={{ color: th.textMain }}>Объявление не найдено</Text>
      <Text size="sm" style={{ color: th.textMuted, textAlign: 'center' }}>
        Возможно, оно было удалено или ещё не опубликовано
      </Text>
      <UnstyledButton
        onClick={() => navigate(-1)}
        style={{
          marginTop: 8, padding: '10px 24px', borderRadius: 12,
          background: NADOO.gradient, color: NADOO.onMint, fontWeight: 700, fontSize: 14,
        }}
      >
        ← Назад
      </UnstyledButton>
    </Box>
  )

  const {
    category,
    address,
    deliveryMode,
    cityDeliveryPrice,
    hourlyRate,
    depositAmount: depositFromMeta,
    clean,
  } = parseMeta(rental.description, rental.address)
  const depositAmount = (() => {
    const raw = rental.deposit_amount
    if (raw != null && String(raw).trim() !== '') {
      const n = Number(String(raw).replace(',', '.'))
      if (Number.isFinite(n)) return n
    }
    return depositFromMeta
  })()
  const catInfo = CATEGORY_MAP[category] ?? { emoji: '🔑', gradient: 'linear-gradient(135deg,#e7f5ff,#c5e6ff)', label: 'Аренда' }

  const offersDelivery =
    deliveryMode === 'delivery' || deliveryMode === 'both' || cityDeliveryPrice !== null

  const completedAtLabel = formatRentalDate(listingDeal?.completed_at ?? listingDeal?.started_at)

  const statusBadge = isCompletedListing
    ? { label: 'Завершено', color: th.isDark ? '#e9ecef' : '#868e96' }
    : isDemo
      ? { label: 'Доступно', color: '#2f9e44' }
      : isPaid
        ? { label: 'Занято', color: '#e03131' }
        : isBooked
          ? { label: 'Забронировано', color: '#e67700' }
          : { label: 'Доступно', color: '#2f9e44' }

  const rentalThumb = mediaSrcForDisplay(listingPreviewUrl(rental))
  const pricePerPeriodNum = asFiniteNumber(rental.price_per_period)
  const latNum = asFiniteNumber(rental.latitude)
  const lngNum = asFiniteNumber(rental.longitude)

  const ownerLabel =
    rental.owner_display_name?.trim()
    || ownerProfileExtra?.display_name?.trim()
    || 'Пользователь'
  const iAmOwner = iAmOwnerEarly

  const submitDelete = async () => {
    if (!id) return
    if (!window.confirm('Удалить объявление? Оно переместится во вкладку «Удаленные».')) return
    setDeleteError(null)
    setDeleteBusy(true)
    try {
      await api.delete(`/v1/rental-listings/${id}`)
      navigate('/app/rentals?tab=deleted')
    } catch (e) {
      setDeleteError(e instanceof Error ? e.message : 'Не удалось удалить объявление')
    } finally {
      setDeleteBusy(false)
    }
  }

  return (
    <RentalDetailErrorBoundary
      pageBg={th.pageBg}
      textMain={th.textMain}
      textMuted={th.textMuted}
      onBack={() => navigate(-1)}
    >
      <div className={`bg-background text-on-background ${isCompletedListing ? 'pb-10' : 'pb-28'}`}>
      {/* Hero / cover */}
      <section
        className="relative w-full h-[360px] bg-surface-container-low"
        onTouchStart={(e) => {
          const t = e.touches[0]
          if (!t) return
          touchStartRef.current = { x: t.clientX, y: t.clientY }
        }}
        onTouchEnd={(e) => {
          if (heroUrls.length <= 1) return
          const start = touchStartRef.current
          touchStartRef.current = null
          const t = e.changedTouches[0]
          if (!start || !t) return
          const dx = t.clientX - start.x
          const dy = t.clientY - start.y
          if (Math.abs(dx) < 40 || Math.abs(dx) < Math.abs(dy)) return
          if (dx < 0) setHeroIdx((i) => (i + 1) % heroUrls.length)
          else setHeroIdx((i) => (i - 1 + heroUrls.length) % heroUrls.length)
        }}
      >
        <div className="w-full h-full overflow-hidden relative">
          {heroUrls.length > 0 ? (
            <img alt="" className="w-full h-full object-cover object-center" src={heroUrls[Math.min(heroIdx, heroUrls.length - 1)]} />
          ) : rentalThumb ? (
            <img alt="" className="w-full h-full object-cover object-center" src={rentalThumb} />
          ) : (
            <div className="w-full h-full flex items-center justify-center text-6xl">
              {catInfo.emoji}
            </div>
          )}
          <div className="absolute inset-0 bg-gradient-to-t from-background via-transparent to-transparent" />
        </div>

        {heroUrls.length > 1 && (
          <>
            <button
              type="button"
              aria-label="Предыдущее фото"
              onClick={() => setHeroIdx((i) => (i - 1 + heroUrls.length) % heroUrls.length)}
              className="absolute left-3 top-1/2 -translate-y-1/2 z-10 w-10 h-10 rounded-full bg-surface/55 backdrop-blur border border-white/10 text-on-surface flex items-center justify-center"
            >
              ‹
            </button>
            <button
              type="button"
              aria-label="Следующее фото"
              onClick={() => setHeroIdx((i) => (i + 1) % heroUrls.length)}
              className="absolute right-3 top-1/2 -translate-y-1/2 z-10 w-10 h-10 rounded-full bg-surface/55 backdrop-blur border border-white/10 text-on-surface flex items-center justify-center"
            >
              ›
            </button>
            <div className="absolute bottom-3 left-0 right-0 z-10 flex justify-center gap-1.5">
              {heroUrls.slice(0, 10).map((_u: string, i: number) => (
                <button
                  key={i}
                  type="button"
                  aria-label={`Фото ${i + 1}`}
                  onClick={() => setHeroIdx(i)}
                  className={`h-1.5 rounded-full transition-all ${i === heroIdx ? 'w-6 bg-white/90' : 'w-2 bg-white/35'}`}
                />
              ))}
            </div>
          </>
        )}

        <button
          type="button"
          onClick={() => navigate(-1)}
          aria-label="Назад"
          className="absolute top-3 left-3 z-10 text-secondary hover:opacity-80 active:scale-95 duration-150 flex items-center justify-center p-2 rounded-full bg-surface/55 backdrop-blur border border-white/10"
        >
          ←
        </button>
      </section>

      <div className="px-container-padding mt-[-20px] relative z-20 space-y-xl max-w-lg mx-auto">
        {/* Title + meta */}
        <section className="space-y-sm">
          <div className="flex items-start justify-between gap-3">
            <h1 className="font-h1 text-h1 text-on-surface leading-tight">{rental.title}</h1>
            <span
              className="glass-panel rounded-full px-3 py-1 text-[11px] font-bold uppercase tracking-widest"
              style={{ color: statusBadge.color }}
            >
              {statusBadge.label}
            </span>
          </div>
          {iAmOwner && !isDemo && (
            <div className="flex gap-2 pt-1 flex-wrap">
              {isCompletedListing ? (
                <>
                  <button
                    type="button"
                    onClick={() => navigate(`/app/listings/rental/create?republish=${encodeURIComponent(id!)}`)}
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
                    onClick={() => navigate(`/app/listings/rental/${id}/edit`)}
                    className="px-4 py-2 rounded-full bg-surface-container-highest/40 border border-outline-variant/30 text-on-surface text-xs font-bold uppercase tracking-widest active:scale-[0.98]"
                  >
                    Редактировать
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
          {iAmOwner && deleteError && (
            <Alert color="red">{deleteError}</Alert>
          )}
          <div className="flex items-center gap-3 font-body-md text-body-md text-on-surface-variant">
            <div className="flex items-center gap-1">
              <span className="material-symbols-outlined text-[18px]">location_on</span>
              <span className="line-clamp-1">{address || 'Адрес уточняется'}</span>
            </div>
          </div>
        </section>

        {isCompletedListing && (
          <section className="glass-panel rounded-card p-md glow-cyan border border-outline-variant/30">
            <div className="flex items-start gap-3">
              <Icon name="check_circle" size={22} className="text-secondary shrink-0 mt-0.5" />
              <div className="min-w-0 flex-1">
                <p className="font-bold text-on-surface text-sm">Аренда завершена</p>
                {completedAtLabel && (
                  <p className="text-xs text-on-surface-variant mt-1">Завершено: {completedAtLabel}</p>
                )}
                <p className="text-xs text-on-surface-variant mt-2 leading-relaxed">
                  {iAmOwner
                    ? 'Объявление в архиве. Можно опубликовать повторно или удалить из списка.'
                    : participatesInDeal
                      ? 'Сделка закрыта. При необходимости напишите второй стороне в чат.'
                      : 'Объявление больше недоступно для бронирования.'}
                </p>
              </div>
            </div>
            {participatesInDeal && listingDeal && (
              <button
                type="button"
                onClick={() => void openChat()}
                className="mt-4 w-full py-2.5 rounded-lg border border-secondary/30 bg-secondary/10 text-secondary font-label-sm text-[11px] uppercase tracking-widest flex items-center justify-center gap-2 hover:bg-secondary/20 transition-all"
              >
                <Icon name="chat_bubble" size={18} />
                {iAmOwner ? 'Чат с арендатором' : 'Чат с арендодателем'}
              </button>
            )}
          </section>
        )}

        {/* Таймер бесплатной отмены (дублируем в объявление) */}
        {showBookingCountdown && (
          <section className="glass-panel rounded-card p-md glow-cyan border border-warning/30">
            <div className="flex items-center justify-between gap-3">
              <div className="min-w-0">
                <div className="text-[11px] uppercase tracking-widest text-on-surface-variant font-bold">
                  Бесплатная отмена
                </div>
                <div className="text-xs text-on-surface-variant mt-1">
                  Осталось времени до конца окна отмены
                </div>
              </div>
              <div className="shrink-0 text-right">
                <div className="headline text-h2 text-warning">
                  {formatCountdownMs(bookingLeft)}
                </div>
              </div>
            </div>
          </section>
        )}

        {/* Таймер осмотра (10 минут) — дублируем в объявление */}
        {showInspectionCountdown && (
          <section className="glass-panel rounded-card p-md glow-cyan border border-primary/25 bg-primary/5">
            <div className="flex items-center justify-between gap-3">
              <div className="min-w-0">
                <div className="text-[11px] uppercase tracking-widest text-on-surface-variant font-bold">
                  Осмотр (10 минут)
                </div>
                <div className="text-xs text-on-surface-variant mt-1">
                  Арендатор на месте — осмотр перед подтверждением получения
                </div>
              </div>
              <div className="shrink-0 text-right">
                <div className="headline text-h2 text-primary">
                  {formatCountdownMs(inspectionLeft)}
                </div>
              </div>
            </div>
          </section>
        )}

        {/* Specs bento */}
        <section className="grid grid-cols-2 gap-gutter">
          <div className="glass-panel rounded-card p-md flex flex-col gap-2 glow-cyan">
            <span className="material-symbols-outlined text-secondary">payments</span>
            <div>
              <div className="font-label-sm text-[11px] text-on-surface-variant uppercase tracking-widest mb-1">Цена</div>
              <div className="font-body-md text-body-md text-on-surface font-semibold">
                {pricePerPeriodNum.toLocaleString('ru-RU')} ₽ / день
              </div>
              {hourlyRate != null && hourlyRate > 0 && (
                <div className="text-[11px] text-on-surface-variant mt-1">
                  {hourlyRate.toLocaleString('ru-RU')} ₽ / час
                </div>
              )}
            </div>
          </div>
          <div className="glass-panel rounded-card p-md flex flex-col gap-2 glow-cyan">
            <span className="material-symbols-outlined text-primary">shield_lock</span>
            <div>
              <div className="font-label-sm text-[11px] text-on-surface-variant uppercase tracking-widest mb-1">Залог</div>
              <div className="font-body-md text-body-md text-on-surface font-semibold">
                {depositAmount != null ? `${depositAmount.toLocaleString('ru-RU')} ₽` : '—'}
              </div>
            </div>
          </div>
          <div className="glass-panel rounded-card p-md flex flex-col gap-2 glow-cyan">
            <span className="material-symbols-outlined text-secondary">local_shipping</span>
            <div>
              <div className="font-label-sm text-[11px] text-on-surface-variant uppercase tracking-widest mb-1">Доставка</div>
              <div className="font-body-md text-body-md text-on-surface font-semibold">
                {offersDelivery ? 'Возможна' : 'Нет'}
              </div>
            </div>
          </div>
          <div className="glass-panel rounded-card p-md flex flex-col gap-2 glow-cyan">
            <span className="material-symbols-outlined text-tertiary">calendar_clock</span>
            <div>
              <div className="font-label-sm text-[11px] text-on-surface-variant uppercase tracking-widest mb-1">Мин. срок</div>
              <div className="font-body-md text-body-md text-on-surface font-semibold">
                {hourlyRate != null && hourlyRate > 0 ? '1 час' : '1 день'}
              </div>
            </div>
          </div>
        </section>

        {/* Description */}
        {(clean || address) && (
          <section>
            <h2 className="font-h2 text-h2 text-on-surface mb-md">Описание</h2>
            {address && (
              <div className="glass-panel rounded-card p-md mb-md">
                <div className="text-[11px] uppercase tracking-widest text-on-surface-variant font-bold mb-1">
                  Полный адрес
                </div>
                <div className="text-sm text-on-surface font-semibold whitespace-pre-wrap">
                  {address}
                </div>
              </div>
            )}
            {clean && (
              <p className="font-body-md text-body-md text-on-surface-variant leading-relaxed whitespace-pre-wrap">
                {clean}
              </p>
            )}
          </section>
        )}

        {!isDemo && rental.owner_id && !(listingDeal && participatesInDeal) && (
          <section className="glass-panel rounded-card p-md flex items-center justify-between glow-cyan">
            <div className="flex items-center gap-md min-w-0">
              <div className="w-12 h-12 rounded-full overflow-hidden border-2 border-secondary/30 relative flex items-center justify-center bg-surface-container-highest">
                <span className="text-on-surface font-bold">{ownerLabel.charAt(0).toUpperCase()}</span>
              </div>
              <div className="min-w-0">
                <div className="font-body-lg text-body-lg text-on-surface font-semibold truncate">{iAmOwner ? 'Вы' : ownerLabel}</div>
                <div className="font-label-sm text-[11px] text-on-surface-variant flex items-center gap-1 mt-1">
                  <span className="material-symbols-outlined text-[14px]">task_alt</span>
                  <span>Профиль</span>
                </div>
              </div>
            </div>
            <button
              type="button"
              aria-label="Написать владельцу"
              onClick={onChatClick}
              className="w-10 h-10 rounded-full bg-surface-container-highest/30 border border-outline-variant/30 hover:bg-surface-container-highest transition-colors flex items-center justify-center text-on-surface disabled:opacity-40"
            >
              <span className="material-symbols-outlined text-[20px]">chat_bubble</span>
            </button>
          </section>
        )}

        {/* Действия по аренде — прямо в объявлении (кнопки подтверждения/осмотра/завершения) */}
        {listingDeal?.deal_type === 'rental' &&
          IN_FLIGHT_DEAL.has((listingDeal.status ?? '').trim().toLowerCase()) &&
          participatesInDeal && (
          <section className="space-y-3">
            <RentalCounterpartySection deal={listingDeal} meId={meId} listingId={id ?? undefined} variant="page" />
            <div className="glass-panel rounded-card p-md glow-cyan">
              <RentalHandoverPanel deal={listingDeal} meId={meId} onRefresh={refreshListingDeal} variant="page" />
            </div>
          </section>
        )}

        {/* Map */}
        <section className="space-y-md">
          <h2 className="font-h2 text-h2 text-on-surface">Местоположение</h2>
          <div className="w-full rounded-card overflow-hidden relative border border-outline-variant/30 glow-cyan">
            <Map2GIS
              center={[latNum, lngNum]}
              zoom={15}
              markers={[
                { id: 'listing', latitude: latNum, longitude: lngNum, kind: 'rental' },
              ]}
              height={180}
              style={{ width: '100%', borderRadius: 0 }}
            />
          </div>
        </section>

        {/* Демо-арендодатель: оставляем старый блок */}
        {demoOwner && <OwnerSection owner={demoOwner} th={th} />}
      </div>

      {!isCompletedListing && (
      <div className="fixed bottom-20 left-0 right-0 z-40 bg-surface/90 backdrop-blur-2xl border-t border-white/5 px-container-padding py-md pb-safe flex justify-between items-center shadow-[0_-10px_25px_-5px_rgba(0,0,0,0.5)]">
        <div className="flex flex-col">
          <span className="font-label-sm text-[11px] text-on-surface-variant uppercase tracking-widest mb-1">Аренда</span>
          <div className="flex items-baseline gap-1">
            <span className="font-h1 text-h1 text-secondary text-glow tracking-tight leading-none">
              {pricePerPeriodNum.toLocaleString('ru-RU')} ₽
            </span>
            <span className="font-body-md text-[12px] text-on-surface-variant">/ день</span>
          </div>
        </div>
        {!iAmOwner && (
          <button
            type="button"
            disabled={bookingLoading || isBooked || isPaid}
            onClick={openBookingModal}
            className="bg-gradient-emerald text-background font-label-sm text-[11px] uppercase tracking-widest px-lg py-3.5 rounded-full shadow-[0_0_25px_rgba(0,236,236,0.3)] active:scale-95 transition-all duration-200 font-bold flex items-center gap-2 disabled:opacity-50"
          >
            Забронировать
            <span className="material-symbols-outlined text-[18px]">arrow_forward</span>
          </button>
        )}
      </div>
      )}

      {bookModalOpened && rental && !isCompletedListing && (() => {
        const meta = parseMeta(rental.description, rental.address)
        const canUseHourly = meta.hourlyRate !== null && meta.hourlyRate > 0
        const effectivePeriod: PeriodMode = canUseHourly ? periodMode : 'daily'
        const t = computeBookingTotals(rental, effectivePeriod, deliveryChoice)
        return (
          <>
            <div
              className="fixed inset-0 z-50 bg-background/80 backdrop-blur-sm"
              role="button"
              tabIndex={0}
              onClick={closeBookModal}
              onKeyDown={(e) => e.key === 'Escape' && closeBookModal()}
            />
            <div className="fixed bottom-0 left-0 right-0 z-[60] bg-surface/90 backdrop-blur-xl rounded-t-sheet shadow-[0_-8px_32px_rgba(0,0,0,0.5)] border-t border-white/5 max-h-[85dvh] flex flex-col">
              <div className="w-full flex justify-center pt-sm pb-xs">
                <div className="w-12 h-1.5 bg-outline-variant rounded-full" />
              </div>

              <div className="px-container-padding py-md border-b border-white/5 flex justify-between items-center">
                <h2 className="headline text-h2 text-on-surface">Условия аренды</h2>
                <button
                  type="button"
                  onClick={closeBookModal}
                  className="p-2 rounded-full hover:bg-white/5 transition-colors text-on-surface-variant"
                  aria-label="Закрыть"
                >
                  ×
                </button>
              </div>

              <div className="overflow-y-auto px-container-padding py-lg flex-1 space-y-xl pb-36">
                <section>
                  <h3 className="font-body text-body-lg font-semibold text-on-surface mb-md">Тариф</h3>
                  <div className="space-y-sm">
                    <label className="flex items-center justify-between p-md rounded-card border border-secondary/50 bg-surface-container-highest/30 cursor-pointer transition-all glass-panel">
                      <div className="flex items-center gap-md">
                        <input
                          checked={(canUseHourly ? periodMode : 'daily') === 'daily'}
                          onChange={() => setPeriodMode('daily')}
                          className="w-5 h-5"
                          name="rate"
                          type="radio"
                        />
                        <div>
                          <div className="font-body text-body-md text-on-surface font-bold">Посуточно</div>
                          <div className="font-inter text-[10px] uppercase font-medium text-on-surface-variant mt-1 tracking-wider">От 1 дня</div>
                        </div>
                      </div>
                      <div className="font-body text-body-md font-bold text-secondary">
                        {pricePerPeriodNum.toLocaleString('ru-RU')} ₽ / день
                      </div>
                    </label>

                    {canUseHourly && (
                      <label className="flex items-center justify-between p-md rounded-card border border-outline-variant/30 bg-surface-container-highest/20 cursor-pointer hover:bg-surface-container-highest/40 transition-all">
                        <div className="flex items-center gap-md">
                          <input
                            checked={periodMode === 'hourly'}
                            onChange={() => setPeriodMode('hourly')}
                            className="w-5 h-5"
                            name="rate"
                            type="radio"
                          />
                          <div>
                            <div className="font-body text-body-md text-on-surface font-bold">Почасовая</div>
                            <div className="font-inter text-[10px] uppercase font-medium text-on-surface-variant mt-1 tracking-wider">От 1 часа</div>
                          </div>
                        </div>
                        <div className="font-body text-body-md font-bold text-on-surface">
                          {meta.hourlyRate!.toLocaleString('ru-RU')} ₽ / час
                        </div>
                      </label>
                    )}
                  </div>
                </section>

                <section>
                  <h3 className="font-body text-body-lg font-semibold text-on-surface mb-md">Способ получения</h3>
                  <Radio.Group value={deliveryChoice} onChange={(v) => setDeliveryChoice(v as DeliveryChoice)}>
                    <Stack gap="xs">
                      {(meta.deliveryMode === 'pickup' || meta.deliveryMode === 'both') && (
                        <Radio value="pickup" label="Самовывоз — бесплатно" />
                      )}
                      {meta.cityDeliveryPrice !== null && (meta.deliveryMode === 'delivery' || meta.deliveryMode === 'both') && (
                        <Radio
                          value="delivery_city"
                          label={`Доставка (по городу) — ${Number(meta.cityDeliveryPrice ?? 0).toLocaleString('ru-RU')} ₽`}
                        />
                      )}
                      {meta.outOfCity && meta.deliveryMode !== 'pickup' && (
                        <Radio value="delivery_out_of_city" label="За город — по согласованию" />
                      )}
                    </Stack>
                  </Radio.Group>
                </section>

                <section className="glass-panel rounded-card p-md glow-cyan">
                  <h3 className="font-body text-body-lg font-semibold text-on-surface mb-md">Сумма к заморозке</h3>
                  <div className="space-y-sm mb-md border-b border-white/5 pb-md">
                    <div className="flex justify-between items-center">
                      <span className="font-body text-body-md text-on-surface-variant">
                        Первый период ({effectivePeriod === 'hourly' ? '1 час' : '1 день'})
                      </span>
                      <span className="font-body text-body-md text-on-surface font-bold">{t.first.toLocaleString('ru-RU')} ₽</span>
                    </div>
                    <div className="flex justify-between items-center">
                      <span className="font-body text-body-md text-on-surface-variant">Залог</span>
                      <span className="font-body text-body-md text-on-surface font-bold">{t.deposit.toLocaleString('ru-RU')} ₽</span>
                    </div>
                    {t.delivery > 0 && (
                      <div className="flex justify-between items-center">
                        <span className="font-body text-body-md text-on-surface-variant">Доставка</span>
                        <span className="font-body text-body-md text-on-surface font-bold">{t.delivery.toLocaleString('ru-RU')} ₽</span>
                      </div>
                    )}
                  </div>
                  <div className="flex justify-between items-end">
                    <div>
                      <div className="font-body text-body-md text-on-surface font-bold">Итого к заморозке</div>
                      <div className="font-inter text-[10px] uppercase font-medium text-secondary mt-0.5 tracking-wider">
                        Залог вернется после завершения
                      </div>
                    </div>
                    <div className="headline text-h2 text-secondary">{t.total.toLocaleString('ru-RU')} ₽</div>
                  </div>
                </section>

                {(verificationLevel ?? 1) < 2 && (
                  <div className="glass-panel rounded-card p-md border border-warning/30 bg-warning/10 space-y-2">
                    <p className="text-sm font-bold text-on-surface">Нужна верификация уровня 2</p>
                    <p className="text-xs text-on-surface-variant leading-relaxed">
                      {RENTAL_BOOKING_VERIFICATION_MSG}
                    </p>
                    <Link
                      to="/app/verification"
                      className="inline-block text-sm font-bold text-primary"
                      onClick={closeBookModal}
                    >
                      Пройти верификацию →
                    </Link>
                  </div>
                )}

                {bookingError && (
                  <Alert color="red">
                    <div className="space-y-2">
                      <span>{bookingError}</span>
                      {bookingNeedsVerification && (
                        <Link
                          to="/app/verification"
                          className="inline-block text-sm font-bold text-primary underline"
                          onClick={closeBookModal}
                        >
                          Перейти к верификации →
                        </Link>
                      )}
                    </div>
                  </Alert>
                )}
              </div>

              <div className="sticky bottom-0 px-container-padding py-md bg-surface/95 backdrop-blur-xl border-t border-white/5 pb-[calc(24px+env(safe-area-inset-bottom))]">
                {(verificationLevel ?? 1) >= 2 ? (
                  <button
                    type="button"
                    disabled={bookingLoading}
                    onClick={() => void submitBooking()}
                    className="w-full bg-gradient-emerald py-4 rounded-card font-headline text-body-md font-extrabold uppercase tracking-wider text-background shadow-[0_0_25px_rgba(0,236,236,0.3)] transition-all active:scale-[0.98] disabled:opacity-60"
                  >
                    {bookingLoading ? '...' : 'Подтвердить бронирование'}
                  </button>
                ) : (
                  <Link
                    to="/app/verification"
                    className="block w-full text-center bg-gradient-cta py-4 rounded-card font-headline text-body-md font-extrabold uppercase tracking-wider text-white shadow-cta transition-all active:scale-[0.98]"
                    onClick={closeBookModal}
                  >
                    Пройти верификацию
                  </Link>
                )}
              </div>
            </div>
          </>
        )
      })()}

      {chatGateOpened && (
        <>
          <div
            className="fixed inset-0 z-50 bg-background/80 backdrop-blur-sm"
            role="button"
            tabIndex={0}
            onClick={() => setChatGateOpened(false)}
            onKeyDown={(e) => e.key === 'Escape' && setChatGateOpened(false)}
          />
          <div className="fixed left-0 right-0 bottom-0 z-[60] rounded-t-sheet bg-surface/92 backdrop-blur-xl border-t border-white/5 shadow-[0_-10px_35px_rgba(0,0,0,0.6)] px-container-padding py-lg pb-[calc(20px+env(safe-area-inset-bottom))]">
            <h3 className="headline text-h2 text-on-surface mb-2">Сначала забронируйте</h3>
            <p className="text-sm text-on-surface-variant leading-relaxed mb-5">
              Чтобы написать арендодателю, нужно сначала оформить бронирование.
            </p>
            <div className="flex gap-3">
              <button
                type="button"
                onClick={() => {
                  setChatGateOpened(false)
                  openBookingModal()
                }}
                className="flex-1 bg-gradient-emerald py-4 rounded-card font-bold uppercase tracking-wider text-background shadow-[0_0_25px_rgba(0,236,236,0.3)] active:scale-[0.98]"
              >
                Забронировать
              </button>
              <button
                type="button"
                onClick={() => setChatGateOpened(false)}
                className="px-5 py-4 rounded-card border border-outline-variant/40 text-on-surface font-semibold bg-surface-container-highest/40 active:scale-[0.98]"
              >
                Закрыть
              </button>
            </div>
          </div>
        </>
      )}
      </div>
    </RentalDetailErrorBoundary>
  )
}
