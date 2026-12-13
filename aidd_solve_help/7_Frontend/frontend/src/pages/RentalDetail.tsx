import { useParams, useNavigate, Link } from 'react-router-dom'
import {
  Component,
  useCallback,
  useEffect,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
  type PointerEvent as ReactPointerEvent,
  type ReactNode,
} from 'react'
import { useTranslation } from 'react-i18next'
import i18n from 'i18next'
import { Text, Stack, Alert, Box, UnstyledButton, Radio } from '@mantine/core'
import { useDisclosure } from '@mantine/hooks'
import { api, useAuth, type ApiRequestError } from '../auth'
import { useAppTheme } from '../hooks/useAppTheme'
import { NADOO } from '../theme/nadooTokens'
import { fetchUserProfile, type UserProfile } from '../lib/userProfile'
import { listingPreviewUrl, mediaSrcForDisplay, type ListingPreviewFields } from '../lib/rentalPreviewUrl'
import { RentalCounterpartySection } from '../components/RentalCounterpartySection'
import { RentalHandoverPanel, type RentalHandoverDeal } from '../components/RentalHandoverPanel'
import { DealHistoryPanel } from '../components/DealHistoryPanel'
import { PublicUserAvatar, ProfileRatingInline, profileFullName } from '../components/PublicUserMini'
import { Map2GIS } from '../components/map/Map2GIS'
import {
  bookingCountdownRemainingMs,
  formatCountdownMs,
  rentalFreeCancelRemainingMs,
  COUNTDOWN_TABULAR_CLASS,
} from '../lib/rentalElapsed'
import { submitPaygineAutoPost, type PaygineAutoPost } from '../lib/paygineAutoPost'
import { rentalBankPartnerFee, rentalPayQuote } from '../lib/paygineEconomics'
import { isCompletedRentalListing, userParticipatesInRentalDeal } from '../lib/rentalDealPick'
import { DragScrubGallery } from '../components/DragScrubGallery'
import { Icon } from '../ui/Icon'
import { Spinner } from '../ui/Spinner'
import { trackBookingStart, trackListingView } from '../lib/analytics'
import { stripLeadingCityRepeats } from '../lib/addressFormat'
import {
  payMethodFromPrimaryWallet,
  type WalletPrimaryCardDto,
} from '../lib/walletPrimaryPayMethod'
import { PaymentBrandIcon } from '../components/PaymentBrandIcon'
type DepositMethod = 'platform' | 'cash'
type PayMethod = 'card' | 'sbp'

type Rental = ListingPreviewFields & {
  id: string
  owner_id: string
  /** Публичное имя с бэкенда (ФИО или телефон) */
  owner_display_name?: string
  owner_avatar_url?: string
  owner_rating_avg?: number | string | null
  owner_rating_count?: number
  owner_verification_status?: string
  owner_first_name?: string
  owner_last_name?: string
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
  /** API: залог наличными разрешён (из meta description). */
  cash_deposit_allowed?: boolean
  meetup_extra_docs?: boolean
  meetup_extra_docs_note?: string
  view_count?: number
}
type Chat = { id: string }
type Deal = { id: string; deal_type: string; status: string }

type DeliveryChoice = 'pickup' | 'delivery_city' | 'delivery_out_of_city'
type PeriodMode = 'daily' | 'hourly'

const IN_FLIGHT_DEAL = new Set(['draft', 'active', 'pending_confirmation', 'return_requested'])

function formatRentalDate(iso?: string | null): string | null {
  if (!iso?.trim()) return null
  const t = Date.parse(iso)
  if (!Number.isFinite(t)) return null
  return new Intl.DateTimeFormat('ru-RU', { dateStyle: 'medium', timeStyle: 'short' }).format(new Date(t))
}

// ─── Категории (emoji/gradient only; labels via deal.cat*) ───────
const CATEGORY_STYLE: Record<string, { emoji: string; gradient: string }> = {
  tools:       { emoji: '🔧', gradient: 'linear-gradient(135deg,#fff3bf,#ffd43b)' },
  car:         { emoji: '🚗', gradient: 'linear-gradient(135deg,#e7f5ff,#74c0fc)' },
  moto:        { emoji: '🏍️', gradient: 'linear-gradient(135deg,#f3f0ff,#b197fc)' },
  electronics: { emoji: '🖥️', gradient: 'linear-gradient(135deg,#e3fafc,#66d9e8)' },
  home:        { emoji: '🏠', gradient: 'linear-gradient(135deg,#fff0f6,#f783ac)' },
  baby:        { emoji: '👶', gradient: 'linear-gradient(135deg,#f0fff4,#69db7c)' },
  medical:     { emoji: '🩺', gradient: 'linear-gradient(135deg,#e8f5e9,#a5d6a7)' },
  sport:       { emoji: '🎿', gradient: 'linear-gradient(135deg,#fff8e1,#ffca28)' },
  other:       { emoji: '📦', gradient: 'linear-gradient(135deg,#f1f3f5,#ced4da)' },
}

// ─── Парсинг метаданных из description ───────────────────────────
/** Совместимо со старым текстом («Доставка в пределах города», «Почасовая») и с формой CreateRental (ДоставкаГород, ЦенаЧас, Залог …). */
function parseMeta(
  description?: string,
  addressFromApi?: string,
  apiFlags?: {
    cash_deposit_allowed?: boolean
    meetup_extra_docs?: boolean
    meetup_extra_docs_note?: string
  },
) {
  const d = description ?? ''
  const esc = (k: string) => k.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
  const get = (key: string) => d.match(new RegExp(`(^|\\n)${esc(key)}: ([^\\n]+)`))?.[2]?.trim()

  const category = get('Категория') ?? 'other'
  const city = get('Город') || ''
  const addressRaw = (addressFromApi && addressFromApi.trim()) || get('Адрес') || ''
  const address = stripLeadingCityRepeats(addressRaw, city)
  const addressWithCity = city && address
    ? (address.toLowerCase().startsWith(city.toLowerCase()) ? address : `${city}, ${address}`)
    : (address || city)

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

  const cashDepositAllowed =
    typeof apiFlags?.cash_deposit_allowed === 'boolean'
      ? apiFlags.cash_deposit_allowed
      : get('ЗалогНаличка')?.toLowerCase() === 'да'
  const meetupExtraDocs =
    typeof apiFlags?.meetup_extra_docs === 'boolean'
      ? apiFlags.meetup_extra_docs
      : get('ДокументыВстреча')?.toLowerCase() === 'да'
  const meetupExtraDocsNote =
    (apiFlags?.meetup_extra_docs_note && String(apiFlags.meetup_extra_docs_note).trim()) ||
    get('ДокументыВстречаТекст') ||
    ''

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
      /(^|\n)(Категория|Город|Адрес|Способ получения|Доставка в пределах города|За город по согласованию|Почасовая|Аренда с выкупом|Залог|ЗалогНаличка|ДокументыВстреча|ДокументыВстречаТекст|Режим|Когда|ДоставкаГород|ДоставкаГородЦена|ДоставкаЗаГород|Выкуп|ЦенаВыкупа|ЦенаЧас): [^\n]*/g,
      '',
    )
    .trim()

  return {
    category,
    address: addressWithCity || address,
    deliveryMode,
    cityDeliveryPrice,
    cityDeliveryLineRaw,
    outOfCity,
    hourlyRate,
    buyoutPrice,
    depositAmount,
    cashDepositAllowed,
    meetupExtraDocs,
    meetupExtraDocsNote,
    clean,
  }
}

function rentalMetaFlags(rental?: Rental | null) {
  if (!rental) return undefined
  return {
    cash_deposit_allowed: rental.cash_deposit_allowed,
    meetup_extra_docs: rental.meetup_extra_docs,
    meetup_extra_docs_note: rental.meetup_extra_docs_note,
  }
}

function roundMoney(x: number): number {
  return Math.round(x * 100) / 100
}

function parseDurationCount(text: string, periodMode: PeriodMode): number {
  const max = periodMode === 'hourly' ? 72 : 365
  const parsed = parseInt(String(text ?? '').replace(/\D/g, ''), 10)
  if (!Number.isFinite(parsed) || parsed < 1) return 1
  return Math.min(max, parsed)
}

function computeBookingTotals(
  rental: Rental,
  periodMode: PeriodMode,
  deliveryChoice: DeliveryChoice,
  durationCount = 1,
  _depositMethod: DepositMethod = 'platform',
) {
  const meta = parseMeta(rental.description, rental.address, rentalMetaFlags(rental))
  const unit =
    periodMode === 'hourly' && meta.hourlyRate !== null && meta.hourlyRate > 0
      ? meta.hourlyRate
      : rental.price_per_period
  const max = periodMode === 'hourly' ? 72 : 365
  const n = Math.max(1, Math.min(max, durationCount || 1))
  const longSafe = periodMode === 'daily' && n > 7
  const prepaid = n > 1
  const first = unit * n
  let delivery = 0
  if (deliveryChoice === 'delivery_city') delivery = meta.cityDeliveryPrice ?? 0
  const deposit = (() => {
    const raw = rental.deposit_amount
    if (raw != null && String(raw).trim() !== '') {
      const num = Number(String(raw).replace(',', '.'))
      if (Number.isFinite(num)) return num
    }
    return meta.depositAmount != null ? Number(meta.depositAmount) : 0
  })()
  const guestFee = roundMoney((first + delivery) * 0.05)
  // Залог и сбор за залог — после осмотра, не в сумме брони.
  const holdFee = deposit > 0 ? Math.max(49, roundMoney(deposit * 0.045)) : 0
  const rentCapture = first + delivery + guestFee
  const chargeNow = rentCapture
  const nadooOnlyDeposit = deposit > 0 && !meta.cashDepositAllowed
  return {
    deposit,
    first,
    delivery,
    guestFee,
    holdFee,
    rentCapture,
    chargeNow,
    holdAmount: 0,
    total: chargeNow,
    nadooOnlyDeposit,
    meta,
    days: n,
    hours: n,
    longSafe,
    prepaidDays: periodMode === 'daily' && prepaid,
    prepaidHours: periodMode === 'hourly' && prepaid,
    unit,
  }
}

function eqUuid(a: string | undefined | null, b: string | undefined | null) {
  const x = (a ?? '').trim().toLowerCase()
  const y = (b ?? '').trim().toLowerCase()
  return x.length > 0 && x === y
}

function isUnpaidRentalBooking(status?: string) {
  const s = (status ?? '').trim().toLowerCase()
  return s === 'pending_escrow' || s === 'pending_payment'
}

const BOOKING_IN_FLIGHT = new Set([
  'draft',
  'active',
  'pending_confirmation',
  'return_requested',
  'pending_escrow',
  'pending_payment',
])

/** Текущая бронь для UI. На open-объявлении игнорируем completed/cancelled — иначе нельзя заново арендовать. */
function pickListingDeal(related: RentalHandoverDeal[], listingStatus?: string | null) {
  const ls = (listingStatus ?? '').trim().toLowerCase()
  const listingOpen = !ls || ls === 'open'
  const inFlight = related.filter((d) => BOOKING_IN_FLIGHT.has((d.status ?? '').trim().toLowerCase()))
  if (listingOpen) {
    if (inFlight.length === 0) return null
    return inFlight.reduce<RentalHandoverDeal | null>(
      (acc, curr) => (!acc || startedDealMs(curr) >= startedDealMs(acc) ? curr : acc),
      null,
    )
  }
  const open = related.filter((d) => {
    const s = (d.status ?? '').trim().toLowerCase()
    return s !== 'cancelled'
  })
  const pool = open.length > 0 ? open : related
  const statusWeight = (s: string) =>
    s === 'active' || s === 'completed' ? 3 : s === 'draft' ? 2 : 1
  return pool.reduce<RentalHandoverDeal | null>(
    (acc, curr) => (!acc || statusWeight(curr.status) > statusWeight(acc.status) ? curr : acc),
    null,
  )
}

function startedDealMs(d: RentalHandoverDeal): number {
  const s = d.started_at?.trim()
  if (!s) return 0
  const t = Date.parse(s)
  return Number.isFinite(t) ? t : 0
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
          <Text fw={800} size="lg" style={{ color: this.props.textMain, textAlign: 'center' }}>{i18n.t('rental.errorScreenTitle')}</Text>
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
              {i18n.t('rental.reload')}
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
              {i18n.t('rental.back')}
            </UnstyledButton>
          </div>
        </Box>
      )
    }
    return this.props.children
  }
}

export default function RentalDetail() {
  const { t } = useTranslation()
  const { id } = useParams<{ id: string }>()
  useEffect(() => {
    if (id) trackListingView('rental', id)
  }, [id])
  useEffect(() => {
    if (!id) return
    let cancelled = false
    api.post<{ view_count: number }>(`/v1/rental-listings/${id}/view`, {})
      .then((res) => {
        if (!cancelled && typeof res?.view_count === 'number') setViewCount(res.view_count)
      })
      .catch(() => {})
    return () => {
      cancelled = true
    }
  }, [id])
  const th = useAppTheme()
  const [rental, setRental] = useState<Rental | null>(null)
  const [listingDeal, setListingDeal] = useState<RentalHandoverDeal | null>(null)
  const [rentalDeals, setRentalDeals] = useState<RentalHandoverDeal[]>([])
  const [bookingError, setBookingError] = useState('')
  const [bookingLoading, setBookingLoading] = useState(false)
  const [sbpPayUrl, setSbpPayUrl] = useState<string | null>(null)
  const [bookModalOpened, { open: openBookModal, close: closeBookModal }] = useDisclosure(false)
  const [chatGateOpened, setChatGateOpened] = useState(false)
  const [deleteBusy, setDeleteBusy] = useState(false)
  const [deleteError, setDeleteError] = useState<string | null>(null)
  const [periodMode, setPeriodMode] = useState<PeriodMode>('daily')
  const [durationText, setDurationText] = useState('1')
  const [deliveryChoice, setDeliveryChoice] = useState<DeliveryChoice>('pickup')
  const [depositMethod, setDepositMethod] = useState<DepositMethod>('platform')
  const [payMethod, setPayMethod] = useState<PayMethod>('card')
  const [paygineReady, setPaygineReady] = useState(false)
  const [primaryCardLast4, setPrimaryCardLast4] = useState<string | null>(null)
  const [primaryCardBrand, setPrimaryCardBrand] = useState<string | null>(null)
  const [loading, setLoading] = useState(true)
  const [notFound, setNotFound] = useState(false)
  const [loadSlow, setLoadSlow] = useState(false)
  const [loadError, setLoadError] = useState<string | null>(null)
  const [meId, setMeId] = useState<string | null>(null)
  const [viewCount, setViewCount] = useState<number | null>(null)
  const [verificationLevel, setVerificationLevel] = useState(1)
  const [bookingNeedsVerification, setBookingNeedsVerification] = useState(false)
  const [bookSheetSnap, setBookSheetSnap] = useState<'expanded' | 'collapsed'>('expanded')
  const [bookSheetPeekPx, setBookSheetPeekPx] = useState(0)
  const [bookSheetDragAbs, setBookSheetDragAbs] = useState<number | null>(null)
  const [bookSheetDragging, setBookSheetDragging] = useState(false)
  const bookSheetRef = useRef<HTMLDivElement | null>(null)
  const bookSheetHeaderRef = useRef<HTMLDivElement | null>(null)
  const bookSheetDragOriginY = useRef(0)
  const bookSheetDragStartAbs = useRef(0)
  const bookSheetDraggingRef = useRef(false)
  const bookSheetDragAbsRef = useRef(0)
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
  const bookingTotals = useMemo(() => {
    if (!rental) return null
    const meta = parseMeta(rental.description, rental.address, rentalMetaFlags(rental))
    const effectiveDepositMethod: DepositMethod =
      !meta.cashDepositAllowed ? 'platform' : depositMethod
    const effectivePeriod: PeriodMode =
      meta.hourlyRate !== null && meta.hourlyRate > 0 ? periodMode : 'daily'
    return computeBookingTotals(
      rental,
      effectivePeriod,
      deliveryChoice,
      parseDurationCount(durationText, effectivePeriod),
      effectiveDepositMethod,
    )
  }, [rental, periodMode, deliveryChoice, durationText, depositMethod])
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

    try {
      const listing = await api.get<Rental>(`/v1/rental-listings/${id}`)
      setRental(listing)
    } catch (e) {
      const msg = e instanceof Error ? e.message : t('rental.loadFail')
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
  }, [id, t])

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

    if (!token) {
      setRentalDeals([])
      setListingDeal(null)
    }
  }, [id, token])

  useEffect(() => {
    if (!token || !id || !meId) return
    let cancelled = false
    const applyDeals = (related: RentalHandoverDeal[]) => {
      setRentalDeals(related)
      setListingDeal(pickListingDeal(related, rental?.listing_status))
    }
    const syncBooking = async () => {
      try {
        const deals = await api.get<RentalHandoverDeal[]>('/v1/deals')
        if (cancelled) return
        let related = (deals ?? []).filter(
          (d) => d.deal_type === 'rental' && (d.rental_listing_id ?? '').trim() === id,
        )
        const unpaid = related.find(
          (d) => isUnpaidRentalBooking(d.status) && eqUuid(d.tenant_id, meId),
        )
        if (unpaid) {
          try {
            await api.post(`/v1/deals/${unpaid.id}/deposit`, {})
          } catch {
            /* банк ещё не подтвердил — следующий опрос */
          }
          if (cancelled) return
          const again = await api.get<RentalHandoverDeal[]>('/v1/deals')
          if (cancelled) return
          related = (again ?? []).filter(
            (d) => d.deal_type === 'rental' && (d.rental_listing_id ?? '').trim() === id,
          )
        }
        const active = related.find(
          (d) => (d.status ?? '').trim().toLowerCase() === 'active' && eqUuid(d.tenant_id, meId),
        )
        if (active) {
          navigate('/app/rentals?tab=active', { replace: true })
          return
        }
        if (!cancelled) applyDeals(related)
      } catch {
        /* ignore */
      }
    }
    void syncBooking()
    const timer = window.setInterval(() => void syncBooking(), 4000)
    const onPageShow = () => {
      if (document.visibilityState === 'hidden') return
      void syncBooking()
    }
    window.addEventListener('pageshow', onPageShow)
    document.addEventListener('visibilitychange', onPageShow)
    return () => {
      cancelled = true
      window.clearInterval(timer)
      window.removeEventListener('pageshow', onPageShow)
      document.removeEventListener('visibilitychange', onPageShow)
    }
  }, [id, token, meId, rental?.listing_status, navigate])

  // Listing status may arrive after deals — re-pick so finished history doesn't stick as current booking.
  useEffect(() => {
    if (!rental?.listing_status) return
    setListingDeal(pickListingDeal(rentalDeals, rental.listing_status))
  }, [rental?.listing_status, rentalDeals])

  useEffect(() => {
    let cancelled = false
    api
      .get<{ paygine_configured?: boolean }>('/v1/escrow/status')
      .then((s) => {
        if (!cancelled) setPaygineReady(!!s?.paygine_configured)
      })
      .catch(() => {
        if (!cancelled) setPaygineReady(false)
      })
    return () => {
      cancelled = true
    }
  }, [])

  const applyPrimaryWalletPayMethod = useCallback(async () => {
    if (!token) {
      setPrimaryCardLast4(null)
      setPrimaryCardBrand(null)
      setPayMethod('sbp')
      return
    }
    try {
      const [c, cardsRes] = await Promise.all([
        api.get<WalletPrimaryCardDto>('/v1/wallet/card'),
        api.get<{ cards?: Array<{ kind?: string; last4?: string; card_type?: string; is_primary?: boolean }> }>('/v1/wallet/cards')
          .catch(() => ({ cards: [] as Array<{ kind?: string; last4?: string; card_type?: string; is_primary?: boolean }> })),
      ])
      const cardRows = (cardsRes?.cards ?? []).filter((x) => (x.kind ?? 'card') !== 'sbp')
      const primaryCard = cardRows.find((x) => x.is_primary) ?? cardRows[0]
      const next = payMethodFromPrimaryWallet(c, primaryCard?.last4)
      setPrimaryCardLast4(next.cardLast4)
      setPrimaryCardBrand(primaryCard?.card_type?.trim() || null)
      setPayMethod(next.payMethod)
    } catch {
      setPrimaryCardLast4(null)
      setPrimaryCardBrand(null)
      setPayMethod('sbp')
    }
  }, [token])

  useEffect(() => {
    void applyPrimaryWalletPayMethod()
  }, [applyPrimaryWalletPayMethod])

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
      setListingDeal(pickListingDeal(related, rental?.listing_status))
    } catch {
      /* ignore */
    }
  }, [token, id, rental?.listing_status])

  const isCompletedListing = useMemo(() => {
    if (!rental?.id) return false
    const ls = (rental.listing_status ?? '').trim().toLowerCase()
    // Снова в каталоге — можно бронировать (в т.ч. прежнему арендатору после отмены со штрафом).
    if (!ls || ls === 'open') return false
    if (ls === 'active') return false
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
    if (!id || !rental?.owner_id) {
      setOwnerProfileExtra(null)
      return
    }
    // Всегда тянем профиль: аватар и отзывы не приходят в owner_display_name.
    if (!token) {
      setOwnerProfileExtra(null)
      return
    }
    let cancelled = false
    fetchUserProfile(rental.owner_id)
      .then((p) => {
        if (!cancelled) setOwnerProfileExtra(p)
      })
      .catch(() => {
        if (!cancelled) setOwnerProfileExtra(null)
      })
    return () => {
      cancelled = true
    }
  }, [id, rental?.owner_id, token])

  const listingDealStatus = (listingDeal?.status ?? '').trim().toLowerCase()
  const isPaid = listingDealStatus === 'active'
  // Неоплаченная попытка (pending_escrow/pending_payment, напр. нажали «Назад» на 3DS) не считается бронью.
  const isBooked =
    listingDealStatus === 'draft' ||
    listingDealStatus === 'pending_confirmation' ||
    isPaid
  const iAmOwnerEarly = !!(meId && rental?.owner_id && eqUuid(meId, rental.owner_id))
  const bookingLeft = listingDeal?.booking_free_until_at
    ? bookingCountdownRemainingMs(listingDeal.booking_free_until_at)
    : 0
  const cancelLeft = listingDeal ? rentalFreeCancelRemainingMs(listingDeal) : 0
  const bookingPhaseTitle = cancelLeft > 0
    ? t('rental.freeCancelTitle')
    : t('rental.arrivalTimer')
  const bookingPhaseHint = cancelLeft > 0
    ? t('rental.freeCancelHint')
    : t('rental.bookingBeforePaidHint')
  const bookingPhaseLeft = cancelLeft > 0 ? cancelLeft : bookingLeft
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

  useEffect(() => {
    if (!rental) return
    const meta = parseMeta(rental.description, rental.address, rentalMetaFlags(rental))
    if (!meta.cashDepositAllowed) setDepositMethod('platform')
  }, [rental])

  useEffect(() => {
    if (!bookModalOpened) return
    const prev = document.body.style.overflow
    document.body.style.overflow = 'hidden'
    return () => {
      document.body.style.overflow = prev
    }
  }, [bookModalOpened])

  useEffect(() => {
    if (!bookModalOpened) {
      setBookSheetSnap('expanded')
      setBookSheetDragAbs(null)
      setBookSheetDragging(false)
      setBookSheetPeekPx(0)
      bookSheetDraggingRef.current = false
      bookSheetDragAbsRef.current = 0
      return
    }
    setBookSheetSnap('expanded')
    setBookSheetDragAbs(null)
    setBookSheetDragging(false)
    bookSheetDraggingRef.current = false
    bookSheetDragAbsRef.current = 0
  }, [bookModalOpened])

  const measureBookSheetPeek = useCallback(() => {
    const sheet = bookSheetRef.current
    const header = bookSheetHeaderRef.current
    if (!sheet || !header) return 0
    return Math.max(0, Math.round(sheet.offsetHeight - header.offsetHeight))
  }, [])

  useLayoutEffect(() => {
    if (!bookModalOpened) return
    const run = () => setBookSheetPeekPx(measureBookSheetPeek())
    run()
    window.addEventListener('resize', run)
    return () => window.removeEventListener('resize', run)
  }, [bookModalOpened, measureBookSheetPeek, paygineReady, periodMode, durationText, deliveryChoice, depositMethod, payMethod])

  const bookSheetTranslateY =
    bookSheetDragAbs != null
      ? bookSheetDragAbs
      : bookSheetSnap === 'collapsed'
        ? bookSheetPeekPx
        : 0

  const onBookSheetHeaderPointerDown = (e: ReactPointerEvent<HTMLDivElement>) => {
    if (e.button !== 0) return
    const peek = measureBookSheetPeek()
    setBookSheetPeekPx(peek)
    bookSheetDragOriginY.current = e.clientY
    bookSheetDragStartAbs.current = bookSheetSnap === 'collapsed' ? peek : 0
    bookSheetDragAbsRef.current = bookSheetDragStartAbs.current
    bookSheetDraggingRef.current = true
    setBookSheetDragAbs(bookSheetDragStartAbs.current)
    setBookSheetDragging(true)
    e.currentTarget.setPointerCapture(e.pointerId)
  }

  const onBookSheetHeaderPointerMove = (e: ReactPointerEvent<HTMLDivElement>) => {
    if (!bookSheetDraggingRef.current) return
    const peek = bookSheetPeekPx || measureBookSheetPeek()
    const next = Math.max(-28, Math.min(peek + 140, bookSheetDragStartAbs.current + (e.clientY - bookSheetDragOriginY.current)))
    bookSheetDragAbsRef.current = next
    setBookSheetDragAbs(next)
  }

  const onBookSheetHeaderPointerUp = (e: ReactPointerEvent<HTMLDivElement>) => {
    if (!bookSheetDraggingRef.current) return
    bookSheetDraggingRef.current = false
    try {
      e.currentTarget.releasePointerCapture(e.pointerId)
    } catch {
      /* already released */
    }
    const peek = bookSheetPeekPx || measureBookSheetPeek()
    const y = bookSheetDragAbsRef.current
    setBookSheetDragging(false)
    setBookSheetDragAbs(null)
    if (y > peek + 72) {
      closeBookModal()
      return
    }
    if (y > peek * 0.42) {
      setBookSheetSnap('collapsed')
      return
    }
    setBookSheetSnap('expanded')
  }

  const submitBooking = async () => {
    if (!id || !requireAuth()) return
    if (meId && rental?.owner_id && eqUuid(meId, rental.owner_id)) {
      setBookingError(t('rental.cannotBookOwn'))
      return
    }
    setBookingError('')
    setBookingNeedsVerification(false)
    if ((verificationLevel ?? 1) < 2) {
      setBookingError(t('rental.level2Required'))
      setBookingNeedsVerification(true)
      return
    }
    if (paygineReady && payMethod === 'card' && !primaryCardLast4) {
      setBookingError(t('rental.payCardNeedBind'))
      return
    }
    const bm = parseMeta(rental?.description, rental?.address, rentalMetaFlags(rental))
    setBookingLoading(true)
    try {
      const staleUnpaid = rentalDeals.find(
        (d) => isUnpaidRentalBooking(d.status) && eqUuid(d.tenant_id, meId),
      )
      if (staleUnpaid) {
        try {
          await api.post(`/v1/deals/${staleUnpaid.id}/escrow/abandon`, {})
        } catch {
          /* ignore */
        }
      }
      const canUseHourly = bm.hourlyRate !== null && bm.hourlyRate > 0
      const rental_period_mode = canUseHourly ? periodMode : 'daily'
      const days = parseDurationCount(durationText, rental_period_mode)
      const deal = await api.post<
        Deal & {
          rent_confirmation_url?: string
          deposit_confirmation_url?: string
          sber_confirmation_url?: string
          confirmation_url?: string
          payment_rail?: string
          charged?: boolean
          paygine_auto_post?: PaygineAutoPost
          paygine_sbp_test?: boolean
        }
      >('/v1/deals', {
        deal_type: 'rental',
        listing_id: id,
        rental_period_mode,
        delivery_choice: deliveryChoice,
        rental_duration_days: days,
        meetup_extra_docs_accepted: true,
        cancel_terms_accepted: true,
        pay_method: payMethod,
      })
      if (!deal?.id) {
        setBookingError(t('rental.bookFail'))
        return
      }
      trackBookingStart()
      closeBookModal()
      if (deal.charged) {
        navigate('/app/rentals?tab=active')
        return
      }
      // Тест СБП: бэкенд сам SBPTestCase — сразу активная бронь, без окна банков.
      if (deal.paygine_sbp_test) {
        navigate('/app/rentals?tab=active')
        return
      }
      if (submitPaygineAutoPost(deal.paygine_auto_post)) {
        return
      }
      // Anna: Debit с привязанной картой (CVV) или живой СБП-QR.
      const payUrl =
        deal.rent_confirmation_url ||
        deal.sber_confirmation_url ||
        deal.confirmation_url ||
        deal.deposit_confirmation_url
      if (payUrl) {
        const isSbp =
          deal.payment_rail === 'paygine_sbp' ||
          payMethod === 'sbp' ||
          /nspk|sbp/i.test(payUrl)
        if (isSbp) {
          setSbpPayUrl(payUrl)
          window.open(payUrl, '_blank', 'noopener,noreferrer')
          return
        }
        const { openPaygineDebitOnce } = await import('../lib/paygineDebitOnce')
        if (!openPaygineDebitOnce(deal.id, payUrl)) {
          navigate('/app/rentals?tab=active')
        }
        return
      }
      navigate('/app/rentals?tab=active')
    } catch (e) {
      const err = e as ApiRequestError
      const needsVerification =
        err.code === 'verification_required' || (verificationLevel ?? 1) < 2
      if (needsVerification) {
        setBookingError(err.message?.trim() || t('rental.level2Required'))
        setBookingNeedsVerification(true)
      } else {
        setBookingError(err instanceof Error ? err.message : t('rental.bookFail'))
        setBookingNeedsVerification(false)
      }
    } finally {
      setBookingLoading(false)
    }
  }

  const openBookingModal = () => {
    if (!id || !requireAuth()) return
    const meta = parseMeta(rental?.description, rental?.address, rentalMetaFlags(rental))
    setPeriodMode('daily')
    setDurationText('1')
    if (meta.deliveryMode === 'delivery') {
      setDeliveryChoice('delivery_city')
    } else {
      setDeliveryChoice('pickup')
    }
    setDepositMethod('platform')
    setBookingError('')
    setBookingNeedsVerification(false)
    // Снова читаем основной способ из кошелька (могли сменить СБП/карту без перезагрузки).
    void applyPrimaryWalletPayMethod()
    openBookModal()
  }

  if (loading) {
    return (
      <div className="min-h-[50dvh] flex flex-col items-center justify-center gap-3 py-16">
        <Spinner />
        <p className="text-sm font-semibold text-on-surface">{t('create.loadingListing')}</p>
        {loadSlow && (
          <>
            <Text size="sm" style={{ color: th.textMuted, textAlign: 'center' }}>
              {t('rental.loadSlowHint')}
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
                {t('common.retry')}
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
                {t('rental.back')}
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
        <Text fw={800} size="lg" style={{ color: th.textMain, textAlign: 'center' }}>{t('rental.openFailTitle')}</Text>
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
            {t('common.retry')}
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
            {t('rental.back')}
          </UnstyledButton>
        </div>
      </Box>
    )
  }

  if (notFound || !rental) return (
    <Box style={{ minHeight: '100dvh', display: 'flex', flexDirection: 'column', alignItems: 'center', justifyContent: 'center', padding: 32, gap: 16 }}>
      <Text style={{ fontSize: 48 }}>🔍</Text>
      <Text fw={700} size="lg" style={{ color: th.textMain }}>{t('rental.notFound')}</Text>
      <Text size="sm" style={{ color: th.textMuted, textAlign: 'center' }}>
{t('rental.notFoundHint')}
      </Text>
      <UnstyledButton
        onClick={() => navigate(-1)}
        style={{
          marginTop: 8, padding: '10px 24px', borderRadius: 12,
          background: NADOO.gradient, color: NADOO.onMint, fontWeight: 700, fontSize: 14,
        }}
      >
{t('rental.backWithArrow')}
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
    cashDepositAllowed,
    clean,
  } = parseMeta(rental.description, rental.address, rentalMetaFlags(rental))
  const depositAmount = (() => {
    const raw = rental.deposit_amount
    if (raw != null && String(raw).trim() !== '') {
      const n = Number(String(raw).replace(',', '.'))
      if (Number.isFinite(n)) return n
    }
    return depositFromMeta
  })()
  const catInfo = CATEGORY_STYLE[category] ?? { emoji: '🔑', gradient: 'linear-gradient(135deg,#e7f5ff,#c5e6ff)' }

  const offersDelivery =
    deliveryMode === 'delivery' || deliveryMode === 'both' || cityDeliveryPrice !== null

  const completedAtLabel = formatRentalDate(listingDeal?.completed_at ?? listingDeal?.started_at)

  const statusBadge = isCompletedListing
    ? { label: t('rental.statusCompleted'), color: th.isDark ? '#e9ecef' : '#868e96' }
    : isPaid
      ? { label: t('rental.statusBusy'), color: '#e03131' }
      : isBooked
        ? { label: t('rental.statusBooked'), color: '#e67700' }
        : { label: t('rental.statusAvailable'), color: '#2f9e44' }

  const rentalThumb = mediaSrcForDisplay(listingPreviewUrl(rental))
  const pricePerPeriodNum = asFiniteNumber(rental.price_per_period)
  const latNum = asFiniteNumber(rental.latitude)
  const lngNum = asFiniteNumber(rental.longitude)

  const ownerProfileFromListing: UserProfile | null = rental.owner_id
    ? {
        id: rental.owner_id,
        first_name: (rental.owner_first_name ?? '').trim(),
        last_name: (rental.owner_last_name ?? '').trim(),
        display_name:
          rental.owner_display_name?.trim()
          || ownerProfileExtra?.display_name?.trim()
          || t('rental.landlord'),
        avatar_url: rental.owner_avatar_url?.trim() || ownerProfileExtra?.avatar_url || null,
        verification_status:
          rental.owner_verification_status?.trim()
          || ownerProfileExtra?.verification_status,
        rating_avg:
          ownerProfileExtra?.rating_avg ??
          (typeof rental.owner_rating_avg === 'string'
            ? parseFloat(rental.owner_rating_avg)
            : rental.owner_rating_avg ?? null),
        rating_count:
          ownerProfileExtra?.rating_count ??
          (typeof rental.owner_rating_count === 'number' ? rental.owner_rating_count : 0),
      }
    : null
  const ownerProfile: UserProfile | null = ownerProfileExtra
    ? {
        ...ownerProfileFromListing!,
        ...ownerProfileExtra,
        avatar_url: ownerProfileExtra.avatar_url || ownerProfileFromListing?.avatar_url,
        rating_avg: ownerProfileExtra.rating_avg ?? ownerProfileFromListing?.rating_avg,
        rating_count: ownerProfileExtra.rating_count ?? ownerProfileFromListing?.rating_count,
      }
    : ownerProfileFromListing
  const ownerLabel =
    (ownerProfile ? profileFullName(ownerProfile) : '')
    || rental.owner_display_name?.trim()
    || ownerProfileExtra?.display_name?.trim()
    || t('rental.landlord')
  const iAmOwner = iAmOwnerEarly

  const submitDelete = async () => {
    if (!id) return
    if (!window.confirm(t('rental.deleteConfirm'))) return
    setDeleteError(null)
    setDeleteBusy(true)
    try {
      if (listingDeal?.id && (listingDeal.status === 'completed' || listingDeal.completed_at)) {
        await api.post(`/v1/deals/${listingDeal.id}/hide-from-list`, {})
      } else {
        await api.delete(`/v1/rental-listings/${id}`)
      }
      navigate('/app/rentals?tab=completed')
    } catch (e) {
      setDeleteError(e instanceof Error ? e.message : t('rental.deleteFail'))
    } finally {
      setDeleteBusy(false)
    }
  }

  const submitUnpublish = async () => {
    if (!id) return
    if (!window.confirm(t('rental.unpublishConfirm'))) return
    setDeleteError(null)
    setDeleteBusy(true)
    try {
      await api.post(`/v1/rental-listings/${id}/unpublish`, {})
      navigate('/app/rentals')
    } catch (e) {
      setDeleteError(e instanceof Error ? e.message : t('rental.unpublishFail'))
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
      {/* Hero / cover — перетаскивание пальцем/мышью «как в руке» */}
      <DragScrubGallery
        className="h-[360px]"
        objectFit="cover"
        items={(heroUrls.length > 0 ? heroUrls : rentalThumb ? [rentalThumb] : []).map((url) => ({ url }))}
        index={heroIdx}
        onIndexChange={setHeroIdx}
        emptyFallback={<div className="text-6xl">{catInfo.emoji}</div>}
        prevLabel={t('rental.prevPhoto')}
        nextLabel={t('rental.nextPhoto')}
        slideLabel={(n) => t('rental.photoN', { n })}
        topOverlay={
          <button
            type="button"
            onClick={() => navigate(-1)}
            aria-label={t('rental.back')}
            className="absolute top-3 left-3 z-10 text-secondary hover:opacity-80 active:scale-95 duration-150 flex items-center justify-center p-2 rounded-full bg-surface/55 backdrop-blur border border-white/10"
          >
            ←
          </button>
        }
      />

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
          {iAmOwner && (
            <div className="flex gap-2 pt-1 flex-wrap">
              {isCompletedListing ? (
                <>
                  <button
                    type="button"
                    onClick={() => navigate(`/app/listings/rental/create?republish=${encodeURIComponent(id!)}`)}
                    className="px-4 py-2 rounded-full bg-primary/20 border border-primary/35 text-primary text-xs font-bold uppercase tracking-widest active:scale-[0.98]"
                  >
{t('create.republishBtn')}
                  </button>
                  <button
                    type="button"
                    disabled={deleteBusy}
                    onClick={() => void submitDelete()}
                    className="px-4 py-2 rounded-full bg-danger/15 border border-danger/30 text-danger text-xs font-bold uppercase tracking-widest active:scale-[0.98] disabled:opacity-60"
                  >
                    {deleteBusy ? '...' : t('common.delete')}
                  </button>
                </>
              ) : (
                <>
                  <button
                    type="button"
                    onClick={() => navigate(`/app/listings/rental/${id}/edit`)}
                    className="px-4 py-2 rounded-full bg-surface-container-highest/40 border border-outline-variant/30 text-on-surface text-xs font-bold uppercase tracking-widest active:scale-[0.98]"
                  >
{t('rental.edit')}
                  </button>
                  <button
                    type="button"
                    disabled={deleteBusy}
                    onClick={() => void submitUnpublish()}
                    className="px-4 py-2 rounded-full bg-warning/15 border border-warning/30 text-warning text-xs font-bold uppercase tracking-widest active:scale-[0.98] disabled:opacity-60"
                  >
                    {deleteBusy ? '...' : t('rental.unpublish')}
                  </button>
                </>
              )}
            </div>
          )}
          {iAmOwner && deleteError && (
            <Alert color="red">{deleteError}</Alert>
          )}
          <div className="flex items-start gap-3 font-body-md text-body-md text-on-surface-variant">
            <div className="flex items-start gap-1 min-w-0">
              <span className="material-symbols-outlined text-[18px] shrink-0 mt-0.5">location_on</span>
              <span className="whitespace-normal break-words">{address || t('rental.addressPending')}</span>
            </div>
          </div>
        </section>

        {isCompletedListing && (
          <section className="glass-panel rounded-card p-md glow-cyan border border-outline-variant/30">
            <div className="flex items-start gap-3">
              <Icon name="check_circle" size={22} className="text-secondary shrink-0 mt-0.5" />
              <div className="min-w-0 flex-1">
                <p className="font-bold text-on-surface text-sm">{t('rental.rentalCompleted')}</p>
                {completedAtLabel && (
                  <p className="text-xs text-on-surface-variant mt-1">{t('rental.completedAt', { date: completedAtLabel })}</p>
                )}
                <p className="text-xs text-on-surface-variant mt-2 leading-relaxed">
                  {iAmOwner
                    ? t('rental.archivedHint')
                    : participatesInDeal
                      ? t('rental.dealClosedHint')
                      : t('rental.unavailableHint')}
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
                {iAmOwner ? t('rental.chatWithTenant') : t('rental.chatWithLandlord')}
              </button>
            )}
          </section>
        )}

        {/* Таймер брони: 10 мин без штрафа → затем время на прибытие */}
        {showBookingCountdown && (
          <section className="glass-panel rounded-card p-md glow-cyan border border-warning/30">
            <div className="flex items-center justify-between gap-3">
              <div className="min-w-0">
                <div className="text-[11px] uppercase tracking-widest text-on-surface-variant font-bold min-h-[1.25rem]">
                  {bookingPhaseTitle}
                </div>
                <div className="text-xs text-on-surface-variant mt-1">
                  {bookingPhaseHint}
                </div>
              </div>
              <div className="shrink-0 text-right">
                <div className={`headline text-h2 text-warning ${COUNTDOWN_TABULAR_CLASS}`}>
                  {formatCountdownMs(bookingPhaseLeft)}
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
{t('handover.inspection10')}
                </div>
                <div className="text-xs text-on-surface-variant mt-1">
{t('rental.inspectionHint')}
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
              <div className="font-label-sm text-[11px] text-on-surface-variant uppercase tracking-widest mb-1">{t('rental.price')}</div>
              {hourlyRate != null && hourlyRate > 0 && (
                <div className="font-body-md text-body-md text-secondary font-semibold text-glow">
                  {t('rental.pricePerHour', { price: hourlyRate.toLocaleString('ru-RU') })}
                </div>
              )}
              <div className={`font-body-md text-on-surface font-semibold ${hourlyRate != null && hourlyRate > 0 ? 'text-[13px] mt-1' : 'text-body-md'}`}>
                {t('rental.pricePerDay', { price: pricePerPeriodNum.toLocaleString('ru-RU') })}
              </div>
            </div>
          </div>
          <div className="glass-panel rounded-card p-md flex flex-col gap-2 glow-cyan">
            <span className="material-symbols-outlined text-primary">shield_lock</span>
            <div>
              <div className="font-label-sm text-[11px] text-on-surface-variant uppercase tracking-widest mb-1">{t('rental.deposit')}</div>
              <div className="font-body-md text-body-md text-on-surface font-semibold">
                {depositAmount != null ? `${depositAmount.toLocaleString('ru-RU')} ₽` : '—'}
              </div>
                  {depositAmount != null && depositAmount > 0 && (
                <div className="text-[11px] text-on-surface-variant mt-1 leading-snug">
                  {cashDepositAllowed ? t('rental.depositCashOkOnListing') : t('rental.depositCardOnlyOnListing')}
                </div>
              )}
            </div>
          </div>
          <div className="glass-panel rounded-card p-md flex flex-col gap-2 glow-cyan">
            <span className="material-symbols-outlined text-secondary">local_shipping</span>
            <div>
              <div className="font-label-sm text-[13px] text-on-surface-variant mb-1">{t('rental.delivery')}</div>
              <div className="font-body-md text-[13px] text-on-surface font-semibold leading-snug">
                {deliveryMode === 'delivery'
                  ? t('rental.deliveryToTenant')
                  : deliveryMode === 'both' || offersDelivery
                    ? t('rental.pickupAndDelivery')
                    : t('rental.pickupOnly')}
              </div>
            </div>
          </div>
          <div className="glass-panel rounded-card p-md flex flex-col gap-2 glow-cyan">
            <span className="material-symbols-outlined text-tertiary">calendar_clock</span>
            <div>
              <div className="font-label-sm text-[11px] text-on-surface-variant uppercase tracking-widest mb-1">{t('rental.minTerm')}</div>
              <div className="font-body-md text-body-md text-on-surface font-semibold">
                {hourlyRate != null && hourlyRate > 0 ? t('rental.minOneHour') : t('rental.minOneDay')}
              </div>
            </div>
          </div>
        </section>

        {/* Description */}
        {(clean || address) && (
          <section>
            <h2 className="font-h2 text-h2 text-on-surface mb-md">{t('create.description')}</h2>
            {address && (
              <div className="glass-panel rounded-card p-md mb-md">
                <div className="text-[11px] uppercase tracking-widest text-on-surface-variant font-bold mb-1">
{t('rental.fullAddress')}
                </div>
                <div className="text-sm text-on-surface font-semibold whitespace-pre-wrap break-words">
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

        {rental.owner_id && !(listingDeal && participatesInDeal) && (
          <section className="glass-panel rounded-card p-md flex items-center justify-between glow-cyan gap-3">
            <div className="flex items-center gap-md min-w-0 flex-1">
              {ownerProfile ? (
                <PublicUserAvatar profile={ownerProfile} userId={rental.owner_id} />
              ) : (
                <div className="w-10 h-10 rounded-full overflow-hidden border border-outline-variant/40 relative flex items-center justify-center bg-surface-container-highest shrink-0">
                  <span className="text-on-surface font-bold text-[11px]">{ownerLabel.charAt(0).toUpperCase()}</span>
                </div>
              )}
              <div className="min-w-0 flex-1">
                <div className="font-body-lg text-body-lg text-on-surface font-semibold truncate">
                  {iAmOwner ? t('rental.you') : ownerLabel}
                </div>
                <div className="font-label-sm text-[11px] text-on-surface-variant flex items-center gap-1 mt-0.5">
                  <Icon name="task_alt" size={14} className="text-secondary shrink-0" />
                  <span className="truncate">
                    {iAmOwner ? t('rental.you') : t('rental.ownerOfListing')}
                  </span>
                </div>
                <div className="mt-1">
                  <ProfileRatingInline
                    avg={ownerProfile?.rating_avg}
                    count={ownerProfile?.rating_count}
                  />
                </div>
              </div>
            </div>
            <button
              type="button"
              aria-label={t('rental.writeOwner')}
              onClick={onChatClick}
              className="w-10 h-10 shrink-0 rounded-full bg-surface-container-highest/30 border border-outline-variant/30 hover:bg-surface-container-highest transition-colors flex items-center justify-center text-on-surface disabled:opacity-40"
            >
              <Icon name="chat_bubble" size={20} />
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
              <RentalHandoverPanel deal={listingDeal} meId={meId} onRefresh={refreshListingDeal} variant="page" listingAddress={rental?.address} />
            </div>
          </section>
        )}

        {listingDeal?.deal_type === 'rental' &&
          (listingDeal.status ?? '').trim().toLowerCase() === 'completed' &&
          participatesInDeal && (
          <section>
            <DealHistoryPanel dealId={listingDeal.id} variant="page" />
          </section>
        )}

        {/* Map */}
        <section className="space-y-md">
          <h2 className="font-h2 text-h2 text-on-surface">{t('rental.location')}</h2>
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

        <p className="text-center text-[12px] text-on-surface-variant pb-2">
          {t('rental.views', { count: viewCount ?? rental.view_count ?? 0 })}
        </p>

      </div>

      {!isCompletedListing && (
      <div className="fixed bottom-[calc(5rem+16px)] left-0 right-0 z-40 bg-surface/90 backdrop-blur-2xl border-t border-white/5 px-container-padding py-md pb-safe flex justify-between items-center shadow-[0_-10px_25px_-5px_rgba(0,0,0,0.5)]">
        <div className="flex flex-col">
          <span className="font-label-sm text-[11px] text-on-surface-variant uppercase tracking-widest mb-1">{t('rental.fallbackTitle')}</span>
          {!bookModalOpened && hourlyRate != null && hourlyRate > 0 ? (
            <div className="flex flex-col gap-0.5">
              <div className="flex items-baseline gap-1">
                <span className="font-h1 text-h1 text-secondary text-glow tracking-tight leading-none">
                  {hourlyRate.toLocaleString('ru-RU')} ₽
                </span>
                <span className="font-body-md text-[12px] text-secondary">{t('rental.perHourSuffix')}</span>
              </div>
              <div className="flex items-baseline gap-1">
                <span className="text-[15px] font-bold text-on-surface leading-none">
                  {pricePerPeriodNum.toLocaleString('ru-RU')} ₽
                </span>
                <span className="font-body-md text-[12px] text-on-surface-variant">{t('rental.perDaySuffix')}</span>
              </div>
            </div>
          ) : (
            <div className="flex items-baseline gap-1">
              <span className="font-h1 text-h1 text-secondary text-glow tracking-tight leading-none">
                {(bookModalOpened && bookingTotals
                  ? (bookingTotals.holdAmount > 0 ? bookingTotals.total : bookingTotals.chargeNow)
                  : pricePerPeriodNum
                ).toLocaleString('ru-RU')} ₽
              </span>
              <span className="font-body-md text-[12px] text-on-surface-variant">
                {bookModalOpened
                  ? t('rental.chargeNowSuffix')
                  : t('rental.perDaySuffix')}
              </span>
            </div>
          )}
        </div>
        {!iAmOwner && (
          <button
            type="button"
            disabled={bookingLoading || isBooked || isPaid}
            onClick={openBookingModal}
            className="bg-gradient-emerald text-background font-label-sm text-[11px] uppercase tracking-widest px-lg py-3.5 rounded-full shadow-[0_0_25px_rgba(0,236,236,0.3)] active:scale-95 transition-all duration-200 font-bold flex items-center gap-2 disabled:opacity-50"
          >
{t('rental.book')}
            <span className="material-symbols-outlined text-[18px]">arrow_forward</span>
          </button>
        )}
      </div>
      )}

      {bookModalOpened && rental && !isCompletedListing && (() => {
        const meta = parseMeta(rental.description, rental.address, rentalMetaFlags(rental))
        const canUseHourly = meta.hourlyRate !== null && meta.hourlyRate > 0
        const effectivePeriod: PeriodMode = canUseHourly ? periodMode : 'daily'
        const effectiveDepositMethod: DepositMethod =
          !meta.cashDepositAllowed ? 'platform' : depositMethod
        const totals = computeBookingTotals(
          rental,
          effectivePeriod,
          deliveryChoice,
          parseDurationCount(durationText, effectivePeriod),
          effectiveDepositMethod,
        )
        const serviceSum = totals.first + totals.delivery
        const payByCard = rentalPayQuote(serviceSum, 0, 0, true)
        const payBySbp = rentalPayQuote(serviceSum, 0, 0, false)
        const serviceFeeCard = Math.round((totals.guestFee + rentalBankPartnerFee(serviceSum, 0, 0, true)) * 100) / 100
        const serviceFeeSbp = Math.round((totals.guestFee + rentalBankPartnerFee(serviceSum, 0, 0, false)) * 100) / 100
        const serviceFeeNow = payMethod === 'card' ? serviceFeeCard : serviceFeeSbp
        const payNow = payMethod === 'card' ? payByCard : payBySbp
        const durationMax = effectivePeriod === 'hourly' ? 72 : 365
        const applyDurationText = (raw: string) => {
          const digits = raw.replace(/\D/g, '').slice(0, 3)
          setDurationText(digits)
        }
        const commitDurationText = () => {
          setDurationText(String(parseDurationCount(durationText, effectivePeriod)))
        }
        const bumpDuration = (delta: number) => {
          const next = Math.max(1, Math.min(durationMax, parseDurationCount(durationText, effectivePeriod) + delta))
          setDurationText(String(next))
        }
        const switchPeriod = (mode: PeriodMode) => {
          setPeriodMode(mode)
          setDurationText('1')
        }
        return (
          <>
            <div
              className="fixed inset-0 z-[70] bg-background/80 backdrop-blur-sm"
              role="button"
              tabIndex={0}
              onClick={closeBookModal}
              onKeyDown={(e) => e.key === 'Escape' && closeBookModal()}
            />
            <div
              ref={bookSheetRef}
              className="fixed left-0 right-0 z-[80] bottom-[calc(80px+env(safe-area-inset-bottom,0px))] max-h-[calc(100dvh-56px-80px-env(safe-area-inset-bottom,0px))] bg-surface/90 backdrop-blur-xl rounded-t-sheet shadow-[0_-8px_32px_rgba(0,0,0,0.5)] border-t border-white/5 flex flex-col overflow-hidden min-h-0 will-change-transform"
              style={{
                transform: `translate3d(0, ${bookSheetTranslateY}px, 0)`,
                transition: bookSheetDragging ? 'none' : 'transform 280ms cubic-bezier(0.22, 1, 0.36, 1)',
              }}
            >
              <div
                ref={bookSheetHeaderRef}
                className={`select-none touch-none ${bookSheetDragging ? 'cursor-grabbing' : 'cursor-grab'}`}
                onPointerDown={onBookSheetHeaderPointerDown}
                onPointerMove={onBookSheetHeaderPointerMove}
                onPointerUp={onBookSheetHeaderPointerUp}
                onPointerCancel={onBookSheetHeaderPointerUp}
                onDoubleClick={() =>
                  setBookSheetSnap((s) => (s === 'collapsed' ? 'expanded' : 'collapsed'))
                }
              >
                <div className="w-full flex justify-center pt-sm pb-xs">
                  <div className="w-12 h-1.5 bg-outline-variant rounded-full" />
                </div>

                <div className="px-container-padding py-md border-b border-white/5 flex justify-between items-center">
                  <h2 className="headline text-h2 text-on-surface">{t('rental.bookingTerms')}</h2>
                  <button
                    type="button"
                    onClick={closeBookModal}
                    onPointerDown={(ev) => ev.stopPropagation()}
                    className="p-2 rounded-full hover:bg-white/5 transition-colors text-on-surface-variant"
                    aria-label={t('rental.close')}
                  >
                    ×
                  </button>
                </div>
              </div>

              <div
                className={`overflow-y-auto overscroll-contain touch-pan-y min-h-0 px-container-padding py-lg flex-1 space-y-xl pb-6 ${
                  bookSheetSnap === 'collapsed' && bookSheetDragAbs == null ? 'pointer-events-none' : ''
                }`}
                aria-hidden={bookSheetSnap === 'collapsed' && bookSheetDragAbs == null}
              >
                <section>
                  <h3 className="font-body text-body-lg font-semibold text-on-surface mb-md">{t('rental.tariff')}</h3>
                  <div className="space-y-sm">
                    <label className={`flex items-center justify-between p-md rounded-card border cursor-pointer transition-all glass-panel ${
                      effectivePeriod === 'daily'
                        ? 'border-secondary/50 bg-surface-container-highest/30'
                        : 'border-outline-variant/30 bg-surface-container-highest/20 hover:bg-surface-container-highest/40'
                    }`}>
                      <div className="flex items-center gap-md">
                        <input
                          checked={effectivePeriod === 'daily'}
                          onChange={() => switchPeriod('daily')}
                          className="w-5 h-5"
                          name="rate"
                          type="radio"
                        />
                        <div>
                          <div className="font-body text-body-md text-on-surface font-bold">{t('deal.daily')}</div>
                          <div className="font-inter text-[10px] uppercase font-medium text-on-surface-variant mt-1 tracking-wider">{t('rental.fromOneDay')}</div>
                        </div>
                      </div>
                      <div className="font-body text-body-md font-bold text-secondary">
                        {t('rental.pricePerDay', { price: pricePerPeriodNum.toLocaleString('ru-RU') })}
                      </div>
                    </label>

                    {canUseHourly && (
                      <label className={`flex items-center justify-between p-md rounded-card border cursor-pointer transition-all ${
                        effectivePeriod === 'hourly'
                          ? 'border-secondary/50 bg-surface-container-highest/30 glass-panel'
                          : 'border-outline-variant/30 bg-surface-container-highest/20 hover:bg-surface-container-highest/40'
                      }`}>
                        <div className="flex items-center gap-md">
                          <input
                            checked={effectivePeriod === 'hourly'}
                            onChange={() => switchPeriod('hourly')}
                            className="w-5 h-5"
                            name="rate"
                            type="radio"
                          />
                          <div>
                            <div className="font-body text-body-md text-on-surface font-bold">{t('deal.hourly')}</div>
                            <div className="font-inter text-[10px] uppercase font-medium text-on-surface-variant mt-1 tracking-wider">{t('rental.fromOneHour')}</div>
                          </div>
                        </div>
                        <div className="font-body text-body-md font-bold text-on-surface">
                          {t('rental.pricePerHour', { price: meta.hourlyRate!.toLocaleString('ru-RU') })}
                        </div>
                      </label>
                    )}
                  </div>
                </section>

                <section>
                  <h3 className="font-body text-body-lg font-semibold text-on-surface mb-md">{t('rental.rentalDuration')}</h3>
                  <div className="flex items-center gap-3">
                    <button
                      type="button"
                      onClick={() => bumpDuration(-1)}
                      className="w-10 h-10 rounded-lg bg-surface-container-highest border border-white/10 text-on-surface text-lg font-bold"
                      aria-label="−"
                    >
                      −
                    </button>
                    <input
                      type="text"
                      inputMode="numeric"
                      pattern="[0-9]*"
                      min={1}
                      max={durationMax}
                      value={durationText}
                      onChange={(e) => applyDurationText(e.target.value)}
                      onFocus={(e) => e.target.select()}
                      onBlur={commitDurationText}
                      className="w-20 bg-surface-container-highest text-on-surface border border-white/10 rounded-lg px-3 py-2 text-sm font-bold text-center"
                    />
                    <button
                      type="button"
                      onClick={() => bumpDuration(1)}
                      className="w-10 h-10 rounded-lg bg-surface-container-highest border border-white/10 text-on-surface text-lg font-bold"
                      aria-label="+"
                    >
                      +
                    </button>
                    <span className="text-sm text-on-surface-variant">
                      {effectivePeriod === 'hourly' ? t('rental.hoursPlural') : t('rental.daysPlural')}
                    </span>
                  </div>
                  <p className="text-xs text-on-surface-variant mt-2 leading-relaxed">
                    {totals.prepaidHours
                      ? t('rental.prepaidHoursHint', { hours: totals.hours })
                      : totals.prepaidDays
                        ? t('rental.prepaidDaysHint', { days: totals.days })
                        : totals.longSafe
                          ? t('rental.longSafeHint')
                          : t('rental.cardHoldHint')}
                  </p>
                </section>

                <section>
                  <h3 className="font-body text-body-lg font-semibold text-on-surface mb-md">{t('rental.deliveryMethod')}</h3>
                  <Radio.Group value={deliveryChoice} onChange={(v) => setDeliveryChoice(v as DeliveryChoice)}>
                    <Stack gap="xs">
                      {(meta.deliveryMode === 'pickup' || meta.deliveryMode === 'both') && (
                        <Radio value="pickup" label={t('rental.pickupFree')} />
                      )}
                      {meta.cityDeliveryPrice !== null && (meta.deliveryMode === 'delivery' || meta.deliveryMode === 'both') && (
                        <Radio
                          value="delivery_city"
                          label={t('rental.deliveryCityPrice', { price: Number(meta.cityDeliveryPrice ?? 0).toLocaleString('ru-RU') })}
                        />
                      )}
                      {meta.outOfCity && meta.deliveryMode !== 'pickup' && (
                        <Radio value="delivery_out_of_city" label={t('rental.deliveryOutNegotiated')} />
                      )}
                    </Stack>
                  </Radio.Group>
                </section>

                <section className="glass-panel rounded-card p-md glow-cyan space-y-md">
                  <h3 className="font-body text-body-lg font-semibold text-on-surface">{t('rental.payment')}</h3>

                  <div className="space-y-sm border-b border-white/5 pb-md">
                    <div className="flex justify-between items-center">
                      <span className="font-body text-body-md text-on-surface-variant">
                        {totals.prepaidHours
                          ? t('rental.rentHours', { hours: totals.hours })
                          : totals.prepaidDays
                            ? t('rental.rentDays', { days: totals.days })
                            : effectivePeriod === 'hourly'
                              ? t('rental.rentOneHour')
                              : t('rental.rentOneDay')}
                      </span>
                      <span className="font-body text-body-md text-on-surface font-bold">
                        {totals.first.toLocaleString('ru-RU')} ₽
                      </span>
                    </div>
                    <div className="flex justify-between items-start gap-3">
                      <span className="font-body text-body-md text-on-surface-variant">
                        {t('rental.serviceFee')}
                        <span className="block text-[10px] uppercase tracking-wider mt-0.5 opacity-80">
                          {t('rental.nonRefundable')}
                        </span>
                        {serviceFeeCard !== serviceFeeSbp && (
                          <span className="block text-[10px] uppercase tracking-wider mt-0.5 opacity-80">
                            {t('rental.serviceFeeByRail', {
                              card: serviceFeeCard.toLocaleString('ru-RU'),
                              sbp: serviceFeeSbp.toLocaleString('ru-RU'),
                            })}
                          </span>
                        )}
                      </span>
                      <span className="font-body text-body-md text-on-surface font-bold shrink-0">
                        {serviceFeeNow.toLocaleString('ru-RU')} ₽
                      </span>
                    </div>
                    {totals.delivery > 0 && (
                      <div className="flex justify-between items-center">
                        <span className="font-body text-body-md text-on-surface-variant">{t('deal.delivery')}</span>
                        <span className="font-body text-body-md text-on-surface font-bold">
                          {totals.delivery.toLocaleString('ru-RU')} ₽
                        </span>
                      </div>
                    )}
                  </div>

                  {totals.deposit > 0 && (
                    <div className="space-y-sm border-b border-white/5 pb-md">
                      <p className="text-xs text-on-surface-variant leading-relaxed">
                        {t('rental.depositAfterInspectHint', {
                          deposit: totals.deposit.toLocaleString('ru-RU'),
                        })}
                      </p>
                    </div>
                  )}

                  <div className="space-y-sm">
                    <div className="flex justify-between items-end">
                      <div>
                        <div className="font-body text-body-md text-on-surface font-bold">
                          {t('rental.totalChargeNow')}
                        </div>
                        <div className="font-inter text-[10px] uppercase font-medium text-secondary mt-0.5 tracking-wider">
                          {t('rental.chargeBreakdownPeriodOnly')}
                        </div>
                      </div>
                      <div className="headline text-h2 text-secondary">
                        {payNow.toLocaleString('ru-RU')} ₽
                      </div>
                    </div>
                  </div>
                </section>

                {paygineReady && (
                  <section>
                    <h3 className="font-body text-body-lg font-semibold text-on-surface mb-md">{t('rental.payMethodTitle')}</h3>
                    <div className="space-y-sm">
                      {payMethod === 'card' ? (
                        <div className="space-y-sm">
                          <div className="flex items-center justify-between p-md rounded-card border border-secondary/50 bg-surface-container-highest/30 glass-panel">
                            <div className="flex items-center gap-md min-w-0">
                              <span className="w-4 h-4 rounded-full border-2 border-secondary flex items-center justify-center shrink-0">
                                <span className="w-2 h-2 rounded-full bg-secondary" />
                              </span>
                              <PaymentBrandIcon brand={primaryCardBrand || 'card'} size={28} className="shrink-0" />
                              <div className="font-body text-body-md text-on-surface font-bold truncate">
                                {primaryCardLast4
                                  ? `···· ${primaryCardLast4} — ${payByCard.toLocaleString('ru-RU')} ₽`
                                  : `${t('rental.payCard')} — ${payByCard.toLocaleString('ru-RU')} ₽`}
                              </div>
                            </div>
                          </div>
                          {!primaryCardLast4 && (
                            <div className="glass-panel rounded-card p-md border border-warning/30 bg-warning/10 space-y-2">
                              <p className="text-xs text-on-surface-variant leading-relaxed">
                                {t('rental.payCardNeedBind')}
                              </p>
                              <Link
                                to="/app/wallet"
                                className="inline-flex items-center justify-center w-full py-3 rounded-card bg-gradient-emerald font-headline text-sm font-extrabold uppercase tracking-wider text-background"
                                onClick={closeBookModal}
                              >
                                {t('rental.bindPaymentMethod')}
                              </Link>
                            </div>
                          )}
                        </div>
                      ) : (
                        <div className="flex items-center justify-between p-md rounded-card border border-secondary/50 bg-surface-container-highest/30 glass-panel">
                          <div className="flex items-center gap-md min-w-0">
                            <span className="w-4 h-4 rounded-full border-2 border-secondary flex items-center justify-center shrink-0">
                              <span className="w-2 h-2 rounded-full bg-secondary" />
                            </span>
                            <PaymentBrandIcon brand="sbp" size={28} className="shrink-0" />
                            <div className="font-body text-body-md text-on-surface font-bold truncate">
                              {t('rental.paySbp')} — {payBySbp.toLocaleString('ru-RU')} ₽
                            </div>
                          </div>
                        </div>
                      )}
                    </div>
                  </section>
                )}

                {(verificationLevel ?? 1) < 2 && (
                  <div className="glass-panel rounded-card p-md border border-warning/30 bg-warning/10 space-y-2">
                    <p className="text-sm font-bold text-on-surface">{t('rental.level2Title')}</p>
                    <p className="text-xs text-on-surface-variant leading-relaxed">
{t('rental.level2Required')}
                    </p>
                    <Link
                      to="/app/verification"
                      className="inline-block text-sm font-bold text-primary"
                      onClick={closeBookModal}
                    >
{t('rental.goVerification')}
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
{t('rental.goVerificationLink')}
                        </Link>
                      )}
                      {!bookingNeedsVerification &&
                        payMethod === 'card' &&
                        !primaryCardLast4 &&
                        bookingError.includes('карт') && (
                        <Link
                          to="/app/wallet"
                          className="inline-block text-sm font-bold text-primary underline"
                          onClick={closeBookModal}
                        >
                          {t('rental.bindPaymentMethod')}
                        </Link>
                      )}
                    </div>
                  </Alert>
                )}
                {(verificationLevel ?? 1) >= 2 && (
                  <p className="text-xs text-on-surface-variant leading-relaxed">
                    {t('rental.confirmByButton')}
                    {meta.meetupExtraDocs ? ` ${t('rental.confirmMeetupDocsByButton')}` : ''}
                  </p>
                )}
              </div>

              <div className="shrink-0 px-container-padding py-md bg-surface/95 backdrop-blur-xl border-t border-white/5">
                {(verificationLevel ?? 1) >= 2 ? (
                  <button
                    type="button"
                    disabled={bookingLoading}
                    onClick={() => void submitBooking()}
                    className="w-full bg-gradient-emerald py-4 rounded-card font-headline text-body-md font-extrabold uppercase tracking-wider text-background shadow-[0_0_25px_rgba(0,236,236,0.3)] transition-all active:scale-[0.98] disabled:opacity-60"
                  >
                    {bookingLoading
                      ? (payMethod === 'card' ? 'Резервируем бронь…' : '…')
                      : t('rental.confirmBooking')}
                  </button>
                ) : (
                  <Link
                    to="/app/verification"
                    className="block w-full text-center bg-gradient-cta py-4 rounded-card font-headline text-body-md font-extrabold uppercase tracking-wider text-white shadow-cta transition-all active:scale-[0.98]"
                    onClick={closeBookModal}
                  >
{t('rental.goVerificationBtn')}
                  </Link>
                )}
              </div>
            </div>
          </>
        )
      })()}

      {sbpPayUrl && (
        <>
          <div
            className="fixed inset-0 z-50 bg-background/80 backdrop-blur-sm"
            role="button"
            tabIndex={0}
            onClick={() => setSbpPayUrl(null)}
            onKeyDown={(e) => e.key === 'Escape' && setSbpPayUrl(null)}
          />
          <div className="fixed left-0 right-0 bottom-0 z-[60] rounded-t-sheet bg-surface/95 backdrop-blur-xl border-t border-white/10 shadow-[0_-10px_35px_rgba(0,0,0,0.6)] px-container-padding py-lg pb-[calc(20px+env(safe-area-inset-bottom))]">
            <h3 className="headline text-h2 text-on-surface mb-2">Оплата по СБП</h3>
            <p className="text-sm text-on-surface-variant leading-relaxed mb-5">
              Завершите оплату в приложении банка. Как только платёж пройдёт, бронь активируется автоматически.
            </p>
            <div className="flex flex-col gap-3">
              <a
                href={sbpPayUrl}
                target="_blank"
                rel="noopener noreferrer"
                className="w-full text-center bg-gradient-emerald py-3.5 rounded-card font-bold uppercase tracking-wider text-background shadow-[0_0_20px_rgba(0,236,236,0.28)] active:scale-[0.98]"
              >
                Открыть оплату СБП
              </a>
              <button
                type="button"
                onClick={() => {
                  setSbpPayUrl(null)
                  navigate('/app/rentals?tab=active')
                }}
                className="w-full py-3.5 rounded-card border border-outline-variant/40 text-on-surface font-semibold bg-surface-container-highest/40 active:scale-[0.98]"
              >
                Вернуться в приложение
              </button>
            </div>
          </div>
        </>
      )}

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
            <h3 className="headline text-h2 text-on-surface mb-2">{t('rental.chatGateTitle')}</h3>
            <p className="text-sm text-on-surface-variant leading-relaxed mb-5">
{t('rental.chatGateHint')}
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
    {t('rental.book')}
              </button>
              <button
                type="button"
                onClick={() => setChatGateOpened(false)}
                className="px-5 py-4 rounded-card border border-outline-variant/40 text-on-surface font-semibold bg-surface-container-highest/40 active:scale-[0.98]"
              >
{t('rental.close')}
              </button>
            </div>
          </div>
        </>
      )}
      </div>
    </RentalDetailErrorBoundary>
  )
}
