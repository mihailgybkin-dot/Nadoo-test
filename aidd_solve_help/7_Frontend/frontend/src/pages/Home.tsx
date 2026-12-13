import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { Link, useNavigate, useLocation } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { api, useAuth } from '../auth'
import { Map2GIS, type Map2GISMarker } from '../components/map/Map2GIS'
import { TaskDealPanel, isTaskDeal, type TaskDeal } from '../components/TaskDealPanel'
import { listingPreviewUrl, mediaSrcForDisplay } from '../lib/rentalPreviewUrl'
import { bboxFromCenterZoom, pointInBBox, type MapBBox } from '../lib/homeMapViewport'
import { isGeolocationGranted, requestGeolocation } from '../lib/nativeGeo'
import { pickDealForTaskListing } from '../lib/taskDealPick'
import { parseTaskCategory, taskListingTitle } from '../lib/taskMeta'
import { Icon } from '../ui/Icon'
import { NadooCategoryGlyph } from '../ui/NadooCategoryGlyph'
import { Spinner } from '../ui/Spinner'
import { ListingCarousel } from '../components/ListingCarousel'
import { buildMapClusters, clusterTone, type ListingPin } from '../lib/mapListingClusters'
import { useThemeMode } from '../theme/useThemeMode'

type RentalSummary = {
  id: string
  title: string
  latitude: number
  longitude: number
  price_per_period: number
  description?: string
  primary_image_url?: string
  primaryImageUrl?: string
  media_urls?: string[]
}
type TaskSummary = {
  id: string
  description: string
  latitude: number
  longitude: number
  reward_amount: number
  primary_image_url?: string
  primaryImageUrl?: string
  media_urls?: string[]
  child_friendly?: boolean
  min_age?: number | null
  due_at?: string | null
}

type PopupTaskListingApi = {
  id: string
  customer_id?: string
  listing_status?: string
}

const DEFAULT_CENTER: [number, number] = [55.751574, 37.573856]
const DEFAULT_ZOOM = 12
const ALL_BBOX = { lat_min: 35, lat_max: 82, lon_min: 19, lon_max: 180 }
const MAP_FALLBACK_EACH = 20

const TASK_CATEGORY_OPTIONS: { value: string; labelKey: string }[] = [
  { value: '', labelKey: 'categories.any' },
  { value: 'repair', labelKey: 'categories.repair' },
  { value: 'driver', labelKey: 'categories.driver' },
  { value: 'cleaning', labelKey: 'categories.cleaning' },
  { value: 'moving', labelKey: 'categories.moving' },
  { value: 'it', labelKey: 'IT' },
  { value: 'elderly', labelKey: 'categories.elderly' },
  { value: 'garden', labelKey: 'categories.garden' },
  { value: 'other', labelKey: 'categories.other' },
]

const RENTAL_CATEGORY_OPTIONS: { value: string; labelKey: string }[] = [
  { value: '', labelKey: 'categories.any' },
  { value: 'tools', labelKey: 'categories.tools' },
  { value: 'car', labelKey: 'categories.car' },
  { value: 'moto', labelKey: 'categories.moto' },
  { value: 'electronics', labelKey: 'categories.electronics' },
  { value: 'home', labelKey: 'categories.home' },
  { value: 'baby', labelKey: 'categories.baby' },
  { value: 'medical', labelKey: 'categories.medical' },
  { value: 'sport', labelKey: 'categories.sport' },
  { value: 'other', labelKey: 'categories.other' },
]

const POPUP_GAP_PX = 10
const POPUP_CARD_W = 220
const POPUP_CARD_H_EST = 132

/** Центр карты так, чтобы пин оказался в заданной точке экрана (px от левого верхнего угла). */
function mapCenterForPinScreen(
  pinLat: number,
  pinLng: number,
  zoom: number,
  targetX: number,
  targetY: number,
  mapW: number,
  mapH: number,
): [number, number] {
  const dx = targetX - mapW / 2
  const dy = targetY - mapH / 2
  const cos = Math.cos((pinLat * Math.PI) / 180)
  const mpp = (156543.03392 * Math.max(0.2, cos)) / Math.pow(2, Math.max(1, zoom))
  const dLat = (dy * mpp) / 111_320
  const dLng = (dx * mpp) / (111_320 * Math.max(0.2, cos))
  return [pinLat + dLat, pinLng - dLng]
}

/** Пин у левого нижнего угла карточки, карточка по центру экрана. */
function pinScreenForCenteredCard(mapW: number, mapH: number, cardW = POPUP_CARD_W, cardH = POPUP_CARD_H_EST) {
  return {
    x: mapW / 2 - cardW / 2 - POPUP_GAP_PX,
    y: mapH / 2 + cardH / 2 + POPUP_GAP_PX,
  }
}

function hourlyRateFromDescription(description?: string): number | null {
  const line = (description ?? '').match(/(?:^|\n)ЦенаЧас:\s*([^\n]+)/)?.[1]
    ?? (description ?? '').match(/(?:^|\n)Почасовая:\s*([^\n]+)/)?.[1]
  if (!line) return null
  const n = parseInt(line.replace(/\D/g, ''), 10)
  return Number.isFinite(n) && n > 0 ? n : null
}

function parseRentalCategory(description?: string): string {
  if (!description) return 'other'
  return description.match(/(?:^|\n)Категория:\s*(\w+)/)?.[1] ?? 'other'
}
function dist(a: { latitude: number; longitude: number }, b: [number, number]) {
  return Math.hypot(a.latitude - b[0], a.longitude - b[1])
}
function pickClosestOutsideViewport<T extends { latitude: number; longitude: number }>(
  list: T[],
  center: [number, number],
  bbox: MapBBox,
  take: number,
): T[] {
  return [...list]
    .filter((x) => !pointInBBox(x.latitude, x.longitude, bbox))
    .sort((a, b) => dist(a, center) - dist(b, center))
    .slice(0, take)
}

/** Одинаковые republish-фантомы (одно название + точка) — одна карточка в карусели. */
function dedupeIdenticalRentals<T extends { id: string; title: string; latitude: number; longitude: number }>(
  list: T[],
): T[] {
  const seen = new Set<string>()
  const out: T[] = []
  for (const r of list) {
    const key = `${(r.title ?? '').trim().toLowerCase()}|${Number(r.latitude).toFixed(4)}|${Number(r.longitude).toFixed(4)}`
    if (seen.has(key)) continue
    seen.add(key)
    out.push(r)
  }
  return out
}
function calcAgeFromDob(dob?: string | null): number | null {
  if (!dob) return null
  const birth = new Date(dob)
  const now = new Date()
  let age = now.getFullYear() - birth.getFullYear()
  const m = now.getMonth() - birth.getMonth()
  if (m < 0 || (m === 0 && now.getDate() < birth.getDate())) age--
  return age
}
function taskStillValid(t: TaskSummary): boolean {
  if (!t.due_at) return true
  const ms = Date.parse(t.due_at)
  return !Number.isFinite(ms) || ms >= Date.now()
}
function childMatchesTaskMinAge(age: number | null, t: TaskSummary): boolean {
  if (age === null) return true
  if (t.min_age == null || typeof t.min_age !== 'number') return true
  return age >= t.min_age
}

function TaskCard({ t: task }: { t: TaskSummary }) {
  const { t } = useTranslation()
  const cat = parseTaskCategory(task.description)
  const title = taskListingTitle(task.description, t('home.taskFallback'))
  const preview = mediaSrcForDisplay(listingPreviewUrl(task))
  return (
    <div className="flex gap-3">
      <div className="w-16 h-16 rounded-inner overflow-hidden shrink-0 bg-surface-container-highest flex items-center justify-center">
        {preview ? (
          <img src={preview} alt="" className="w-full h-full object-cover" />
        ) : (
          <NadooCategoryGlyph category={cat} kind="task" size={56} />
        )}
      </div>
      <div className="flex flex-col justify-between min-w-0 flex-1">
        <div>
          <h3 className="text-[12px] font-semibold text-on-surface truncate uppercase tracking-wide">
            {title}
          </h3>
          <p className="text-[11px] text-on-surface-variant mt-0.5">{t('home.layerTask')}</p>
        </div>
        <span className="bg-primary/20 text-primary text-[10px] font-bold px-2 py-0.5 rounded-full inline-block w-fit">
          {task.reward_amount.toLocaleString('ru-RU')} ₽
        </span>
      </div>
    </div>
  )
}

function RentalCard({ r }: { r: RentalSummary }) {
  const { t } = useTranslation()
  const cat = parseRentalCategory(r.description)
  const thumb = mediaSrcForDisplay(listingPreviewUrl(r))
  return (
    <div className="flex gap-3">
      <div className="w-16 h-16 rounded-inner overflow-hidden shrink-0 bg-surface-container-highest flex items-center justify-center">
        {thumb ? (
          <img src={thumb} alt="" className="w-full h-full object-cover" />
        ) : (
          <NadooCategoryGlyph category={cat} kind="rental" size={56} />
        )}
      </div>
      <div className="flex flex-col justify-between min-w-0 flex-1">
        <div>
          <h3 className="text-[12px] font-semibold text-on-surface truncate uppercase tracking-wide">
            {r.title}
          </h3>
          <p className="text-[11px] text-on-surface-variant mt-0.5">{t('home.layerRental')}</p>
        </div>
        {(() => {
          const hourly = hourlyRateFromDescription(r.description)
          return (
            <span className="flex flex-wrap gap-1">
              {hourly != null && (
                <span className="bg-secondary/20 text-secondary text-[10px] font-bold px-2 py-0.5 rounded-full inline-block w-fit">
                  {hourly.toLocaleString('ru-RU')} {t('home.perHour')}
                </span>
              )}
              <span className={`${hourly != null ? 'bg-surface-container-highest text-on-surface' : 'bg-secondary/20 text-secondary'} text-[10px] font-bold px-2 py-0.5 rounded-full inline-block w-fit`}>
                {r.price_per_period.toLocaleString('ru-RU')} {t('home.perDay')}
              </span>
            </span>
          )
        })()}
      </div>
    </div>
  )
}

export default function Home() {
  const { t } = useTranslation()
  const { token } = useAuth()
  const navigate = useNavigate()
  const location = useLocation()
  const { isDark } = useThemeMode()

  const catLabel = useCallback(
    (labelKey: string) => (labelKey.startsWith('categories.') ? t(labelKey) : labelKey),
    [t],
  )

  const [rentals, setRentals] = useState<RentalSummary[]>([])
  const [tasks, setTasks] = useState<TaskSummary[]>([])
  const [childFriendlyTasks, setChildFriendlyTasks] = useState<TaskSummary[]>([])
  const [userAge, setUserAge] = useState<number | null>(null)
  const [loading, setLoading] = useState(true)
  const [search, setSearch] = useState('')
  /** Пустая строка — без фильтра по категории (только в режиме «только задания» или «только аренда»). */
  const [categoryFilter, setCategoryFilter] = useState<string>('')
  const [categoryOpen, setCategoryOpen] = useState(false)
  const [mapCenter, setMapCenter] = useState<[number, number]>(DEFAULT_CENTER)
  const [mapZoom, setMapZoom] = useState(DEFAULT_ZOOM)
  // Старое поведение: можно включить только "Задания", только "Аренда" или оба сразу.
  const [showTasks, setShowTasks] = useState(true)
  const [showRentals, setShowRentals] = useState(true)
  const [popupStack, setPopupStack] = useState<{ kind: 'rental' | 'task'; id: string }[] | null>(null)
  const [popupIndex, setPopupIndex] = useState(0)
  const [popupPos, setPopupPos] = useState<{ x: number; y: number } | null>(null)
  /** Геоточка открытого мини-окна — карточка следует за пином при пан/зуме */
  const [popupAnchor, setPopupAnchor] = useState<[number, number] | null>(null)
  const popupSwipeYRef = useRef<number | null>(null)
  const [popupTaskCtx, setPopupTaskCtx] = useState<{
    detail: PopupTaskListingApi | null
    deals: TaskDeal[]
    meId: string | null
  } | null>(null)
  const [userLocation, setUserLocation] = useState<[number, number] | null>(null)
  const [geoStatus, setGeoStatus] = useState<'idle' | 'loading' | 'ok' | 'denied'>('idle')
  const [geoHint, setGeoHint] = useState<string | null>(null)
  const [bookedRentalIds, setBookedRentalIds] = useState<Set<string>>(new Set())
  const mapContainerRef = useRef<HTMLDivElement>(null)
  const lastClickPosRef = useRef<{ x: number; y: number } | null>(null)
  const didAutoFocusRef = useRef(false)
  const lastUserViewportChangeAtRef = useRef<number>(0)

  const viewportBBox = useMemo<MapBBox>(
    () => bboxFromCenterZoom(mapCenter[0], mapCenter[1], mapZoom),
    [mapCenter, mapZoom],
  )

  const exclusiveCategoryMode = showTasks !== showRentals
  const categoryOptions = showTasks && !showRentals ? TASK_CATEGORY_OPTIONS : RENTAL_CATEGORY_OPTIONS
  const categoryCompactLabel = useMemo(() => {
    if (!exclusiveCategoryMode) return ''
    if (!categoryFilter) return t('categories.anyShort')
    const opt = categoryOptions.find((o) => o.value === categoryFilter)
    return opt ? catLabel(opt.labelKey) : t('categories.catShort')
  }, [categoryFilter, categoryOptions, exclusiveCategoryMode, t, catLabel])

  const homeCategoryWrapRef = useRef<HTMLDivElement>(null)

  useEffect(() => {
    if (!categoryOpen) return
    const onDoc = (e: MouseEvent) => {
      const el = homeCategoryWrapRef.current
      if (!el || !(e.target instanceof Node)) return
      if (!el.contains(e.target)) setCategoryOpen(false)
    }
    document.addEventListener('mousedown', onDoc)
    return () => document.removeEventListener('mousedown', onDoc)
  }, [categoryOpen])

  const taskSource = useMemo(
    () => (userAge !== null && userAge < 18 ? childFriendlyTasks : tasks),
    [userAge, childFriendlyTasks, tasks],
  )

  const popup = popupStack && popupStack.length > 0
    ? popupStack[Math.min(popupIndex, popupStack.length - 1)] ?? null
    : null
  const popupRental = popup?.kind === 'rental' ? rentals.find((r) => r.id === popup.id) ?? null : null
  const popupTask = popup?.kind === 'task' ? taskSource.find((t) => t.id === popup.id) ?? null : null

  const refreshPopupTaskDeals = useCallback(async () => {
    if (!token || !popup || popup.kind !== 'task') return
    const listingId = popup.id
    try {
      const [detail, deals, me] = await Promise.all([
        api.get<PopupTaskListingApi>(`/v1/task-listings/${listingId}`).catch(() => null),
        api.get<TaskDeal[]>('/v1/deals').catch(() => []),
        api.get<{ id: string }>('/v1/users/me').catch(() => null),
      ])
      const meId = me?.id?.trim() ? String(me.id).trim() : null
      const ds = Array.isArray(deals) ? deals.filter((d) => isTaskDeal(d)) : []
      setPopupTaskCtx({ detail: detail && detail.id ? detail : null, deals: ds, meId })
    } catch {
      setPopupTaskCtx(null)
    }
  }, [token, popup])

  useEffect(() => {
    if (!popup) {
      setPopupTaskCtx(null)
      return
    }
    if (popup.kind !== 'task' || !token) {
      setPopupTaskCtx(null)
      return
    }
    void refreshPopupTaskDeals()
  }, [popup, token, refreshPopupTaskDeals])

  const popupTaskActiveDeal = useMemo(() => {
    if (!popup || popup.kind !== 'task' || !popupTaskCtx?.detail?.customer_id) return null
    const row = pickDealForTaskListing(
      popupTaskCtx.deals,
      popup.id,
      popupTaskCtx.detail.customer_id,
      popupTaskCtx.meId,
      { listingStatus: popupTaskCtx.detail.listing_status },
    )
    return row as TaskDeal | null
  }, [popup, popupTaskCtx])

  const handleMapMouseDown = (e: React.MouseEvent<HTMLDivElement>) => {
    if (mapContainerRef.current) {
      const rect = mapContainerRef.current.getBoundingClientRect()
      lastClickPosRef.current = { x: e.clientX - rect.left, y: e.clientY - rect.top }
    }
  }
  const handleMapTouchStart = (e: React.TouchEvent<HTMLDivElement>) => {
    if (mapContainerRef.current && e.touches[0]) {
      const rect = mapContainerRef.current.getBoundingClientRect()
      lastClickPosRef.current = {
        x: e.touches[0].clientX - rect.left,
        y: e.touches[0].clientY - rect.top,
      }
    }
  }

  const openPopupStack = (
    items: { kind: 'rental' | 'task'; id: string }[],
    anchor?: { lat: number; lng: number } | null,
  ) => {
    if (!items.length) return
    if (anchor) setPopupAnchor([anchor.lat, anchor.lng])
    else setPopupAnchor(null)
    setPopupStack(items)
    setPopupIndex(0)
  }

  const closePopup = () => {
    setPopupStack(null)
    setPopupIndex(0)
    setPopupPos(null)
    setPopupAnchor(null)
  }

  const shiftPopup = (delta: number) => {
    if (!popupStack || popupStack.length < 2) return
    setPopupIndex((i) => {
      const n = popupStack.length
      return (i + delta + n * 10) % n
    })
  }

  useEffect(() => {
    setLoading(true)
    const { lat_min, lat_max, lon_min, lon_max } = ALL_BBOX
    const q = `lat_min=${lat_min}&lat_max=${lat_max}&lon_min=${lon_min}&lon_max=${lon_max}`
    Promise.all([
      api.get<RentalSummary[]>(`/v1/rental-listings?${q}`).catch(() => []),
      api.get<TaskSummary[]>(`/v1/task-listings?${q}`).catch(() => []),
      api.get<TaskSummary[]>(`/v1/task-listings?${q}&child_friendly=true`).catch(() => []),
      token
        ? api.get<{ rental_listing_id?: string; status: string }[]>('/v1/deals').catch(() => [])
        : Promise.resolve([]),
      token
        ? api.get<{ date_of_birth?: string | null }>('/v1/users/me').catch(() => null)
        : Promise.resolve(null),
    ])
      .then(([r, t, cf, deals, me]) => {
        setRentals(r ?? [])
        setTasks(t ?? [])
        setChildFriendlyTasks(cf ?? [])
        const booked = new Set<string>(
          (deals ?? [])
            .filter((d) => d.status === 'active' || d.status === 'completed')
            .map((d) => d.rental_listing_id)
            .filter(Boolean) as string[],
        )
        setBookedRentalIds(booked)
        if (me && 'date_of_birth' in me) {
          setUserAge(calcAgeFromDob((me as { date_of_birth?: string | null }).date_of_birth))
        }
      })
      .catch(() => {})
      .finally(() => setLoading(false))
  }, [token, location.pathname])

  /** Без user gesture браузер не показывает prompt — восстанавливаем только если разрешение уже есть. */
  useEffect(() => {
    let cancelled = false
    void (async () => {
      const granted = await isGeolocationGranted()
      if (cancelled || !granted) return
      setGeoStatus('loading')
      const result = await requestGeolocation({ timeoutMs: 12_000 })
      if (cancelled) return
      if (!result.ok) {
        setGeoStatus('idle')
        return
      }
      const coords: [number, number] = [result.latitude, result.longitude]
      setUserLocation(coords)
      setMapCenter(coords)
      setMapZoom(14)
      setGeoStatus('ok')
      didAutoFocusRef.current = true
    })()
    return () => { cancelled = true }
  }, [])

  const goToMyLocation = () => {
    lastUserViewportChangeAtRef.current = Date.now()
    if (userLocation && geoStatus === 'ok') {
      setMapCenter([userLocation[0], userLocation[1]])
      setMapZoom(15)
      setGeoHint(null)
      return
    }
    if (geoStatus === 'loading') return
    setGeoStatus('loading')
    setGeoHint(null)
    void (async () => {
      const result = await requestGeolocation({ timeoutMs: 15_000 })
      if (!result.ok) {
        setGeoStatus('denied')
        setGeoHint(result.message)
        return
      }
      const coords: [number, number] = [result.latitude, result.longitude]
      setUserLocation(coords)
      setMapCenter(coords)
      setMapZoom(15)
      setGeoStatus('ok')
      setGeoHint(null)
      didAutoFocusRef.current = true
    })()
  }

  const bumpZoom = (delta: number) => {
    lastUserViewportChangeAtRef.current = Date.now()
    setMapZoom((z) => Math.min(19, Math.max(4, z + delta)))
  }

  const searchLower = search.toLowerCase().trim()

  const rentalsBaseFiltered = useMemo(
    () =>
      dedupeIdenticalRentals(
        rentals.filter((r) => {
          if (bookedRentalIds.has(r.id)) return false
          if (searchLower && !r.title.toLowerCase().includes(searchLower)) return false
          if (!showRentals) return false
          if (categoryFilter && !(showTasks && showRentals)) {
            if (parseRentalCategory(r.description) !== categoryFilter) return false
          }
          return true
        }),
      ),
    [rentals, searchLower, bookedRentalIds, categoryFilter, showRentals, showTasks],
  )

  const tasksBaseFiltered = useMemo(
    () =>
      taskSource.filter((t) => {
        if (searchLower && !t.description.toLowerCase().includes(searchLower)) return false
        if (!taskStillValid(t)) return false
        if (!childMatchesTaskMinAge(userAge, t)) return false
        if (!showTasks) return false
        if (categoryFilter && !(showTasks && showRentals)) {
          if (parseTaskCategory(t.description) !== categoryFilter) return false
        }
        return true
      }),
    [taskSource, searchLower, userAge, categoryFilter, showTasks, showRentals],
  )

  const rentalsInViewport = useMemo(
    () => rentalsBaseFiltered.filter((r) => pointInBBox(r.latitude, r.longitude, viewportBBox)),
    [rentalsBaseFiltered, viewportBBox],
  )
  const tasksInViewport = useMemo(
    () => tasksBaseFiltered.filter((t) => pointInBBox(t.latitude, t.longitude, viewportBBox)),
    [tasksBaseFiltered, viewportBBox],
  )

  const showsTasks = showTasks
  const showsRentals = showRentals

  // Если геолокация недоступна (часто iOS Safari по http) — фокусируем карту на ближайших активных точках,
  // чтобы не оставаться на дефолтной Москве при наличии объявлений/заданий в других городах.
  useEffect(() => {
    if (loading) return
    if (didAutoFocusRef.current) return
    const isDefaultCenter = mapCenter[0] === DEFAULT_CENTER[0] && mapCenter[1] === DEFAULT_CENTER[1]
    if (!isDefaultCenter) return
    if (geoStatus === 'loading') return

    const pool: { latitude: number; longitude: number }[] = []
    if (showsTasks) pool.push(...tasksBaseFiltered)
    if (showsRentals) pool.push(...rentalsBaseFiltered)
    if (pool.length === 0) return

    const best = [...pool].sort((a, b) => dist(a, mapCenter) - dist(b, mapCenter))[0]
    if (!best) return
    setMapCenter([best.latitude, best.longitude])
    setMapZoom(12)
    didAutoFocusRef.current = true
  }, [
    geoStatus,
    loading,
    mapCenter,
    rentalsBaseFiltered,
    showsRentals,
    showsTasks,
    tasksBaseFiltered,
  ])

  // Если пользователь выключил оба — включаем оба (чтобы не было пустого состояния).
  useEffect(() => {
    if (!showTasks && !showRentals) {
      setShowTasks(true)
      setShowRentals(true)
    }
  }, [showTasks, showRentals])

  // Категория: при двух типах сбрасываем; при переключении «только задания» ↔ «только аренда» — тоже (чужие value).
  useEffect(() => {
    if (showsTasks && showsRentals) {
      setCategoryFilter('')
      setCategoryOpen(false)
      return
    }
    setCategoryFilter('')
  }, [showsTasks, showRentals])

  const tasksForMap = useMemo(() => {
    if (!showsTasks) return []
    // Поиск: все совпадения на карте, не только видимый viewport.
    if (searchLower) {
      return [...tasksBaseFiltered].sort((a, b) => dist(a, mapCenter) - dist(b, mapCenter))
    }
    if (tasksInViewport.length > 0) return tasksInViewport
    const outside = pickClosestOutsideViewport(tasksBaseFiltered, mapCenter, viewportBBox, MAP_FALLBACK_EACH)
    if (outside.length > 0) return outside
    return [...tasksBaseFiltered].sort((a, b) => dist(a, mapCenter) - dist(b, mapCenter)).slice(0, MAP_FALLBACK_EACH)
  }, [showsTasks, searchLower, tasksInViewport, tasksBaseFiltered, mapCenter, viewportBBox])

  const rentalsForMap = useMemo(() => {
    if (!showsRentals) return []
    if (searchLower) {
      return [...rentalsBaseFiltered].sort((a, b) => dist(a, mapCenter) - dist(b, mapCenter))
    }
    if (rentalsInViewport.length > 0) return rentalsInViewport
    const outside = pickClosestOutsideViewport(rentalsBaseFiltered, mapCenter, viewportBBox, MAP_FALLBACK_EACH)
    if (outside.length > 0) return outside
    return [...rentalsBaseFiltered].sort((a, b) => dist(a, mapCenter) - dist(b, mapCenter)).slice(0, MAP_FALLBACK_EACH)
  }, [showsRentals, searchLower, rentalsInViewport, rentalsBaseFiltered, mapCenter, viewportBBox])

  // Авто-подсказка карты: если в видимой зоне пусто — мягко переходим к ближайшей активной зоне,
  // но не мешаем пользователю после его ручного перемещения карты.
  useEffect(() => {
    if (loading) return
    if (didAutoFocusRef.current) return
    const userMovedRecently = Date.now() - lastUserViewportChangeAtRef.current < 1500
    if (userMovedRecently) return
    if (geoStatus === 'loading') return

    const inViewCount = (showsTasks ? tasksInViewport.length : 0) + (showsRentals ? rentalsInViewport.length : 0)
    if (inViewCount > 0) return

    const pool: { latitude: number; longitude: number }[] = []
    if (showsTasks) pool.push(...tasksBaseFiltered)
    if (showsRentals) pool.push(...rentalsBaseFiltered)
    if (pool.length === 0) return
    const best = [...pool].sort((a, b) => dist(a, mapCenter) - dist(b, mapCenter))[0]
    if (!best) return
    setMapCenter([best.latitude, best.longitude])
    setMapZoom(12)
    didAutoFocusRef.current = true
  }, [
    geoStatus,
    loading,
    mapCenter,
    rentalsBaseFiltered,
    rentalsInViewport.length,
    showsRentals,
    showsTasks,
    tasksBaseFiltered,
    tasksInViewport.length,
  ])

  const filteredTasks = useMemo(
    () =>
      (() => {
        if (!showsTasks) return []
        if (searchLower) {
          return [...tasksBaseFiltered].sort((a, b) => dist(a, mapCenter) - dist(b, mapCenter)).slice(0, 30)
        }
        if (tasksInViewport.length > 0) return [...tasksInViewport].sort((a, b) => dist(a, mapCenter) - dist(b, mapCenter)).slice(0, 12)
        const outside = pickClosestOutsideViewport(tasksBaseFiltered, mapCenter, viewportBBox, 12)
        return outside.length > 0 ? outside : [...tasksBaseFiltered].sort((a, b) => dist(a, mapCenter) - dist(b, mapCenter)).slice(0, 12)
      })(),
    [showsTasks, searchLower, tasksBaseFiltered, tasksInViewport, mapCenter, viewportBBox],
  )
  const filteredRentals = useMemo(
    () =>
      (() => {
        if (!showsRentals) return []
        if (searchLower) {
          return [...rentalsBaseFiltered].sort((a, b) => dist(a, mapCenter) - dist(b, mapCenter)).slice(0, 30)
        }
        if (rentalsInViewport.length > 0) return [...rentalsInViewport].sort((a, b) => dist(a, mapCenter) - dist(b, mapCenter)).slice(0, 12)
        const outside = pickClosestOutsideViewport(rentalsBaseFiltered, mapCenter, viewportBBox, 12)
        return outside.length > 0 ? outside : [...rentalsBaseFiltered].sort((a, b) => dist(a, mapCenter) - dist(b, mapCenter)).slice(0, 12)
      })(),
    [showsRentals, searchLower, rentalsBaseFiltered, rentalsInViewport, mapCenter, viewportBBox],
  )

  // При поиске центрируем карту на ближайшем совпадении.
  useEffect(() => {
    if (!searchLower) return
    const pool: { latitude: number; longitude: number }[] = []
    if (showsTasks) pool.push(...tasksBaseFiltered)
    if (showsRentals) pool.push(...rentalsBaseFiltered)
    if (pool.length === 0) return
    const best = [...pool].sort((a, b) => dist(a, mapCenter) - dist(b, mapCenter))[0]
    if (!best) return
    setMapCenter([best.latitude, best.longitude])
    setMapZoom((z) => (z < 12 ? 13 : z))
  }, [searchLower]) // eslint-disable-line react-hooks/exhaustive-deps -- только при смене строки поиска

  // ── Синхронизация карусели с картой: карточка по центру → центр карты ──
  const tasksScrollerRef = useRef<HTMLDivElement | null>(null)
  const rentalsScrollerRef = useRef<HTMLDivElement | null>(null)

  useEffect(() => {
    const scroller = showsTasks ? tasksScrollerRef.current : null
    if (!scroller) return
    const cards = Array.from(scroller.querySelectorAll<HTMLElement>('[data-kind="task"][data-lat][data-lng]'))
    if (cards.length === 0) return
    let raf = 0
    const onScroll = () => {
      cancelAnimationFrame(raf)
      raf = requestAnimationFrame(() => {
        const rect = scroller.getBoundingClientRect()
        const centerX = rect.left + rect.width / 2
        let best: { el: HTMLElement; d: number } | null = null
        for (const el of cards) {
          const r = el.getBoundingClientRect()
          const cx = r.left + r.width / 2
          const d = Math.abs(cx - centerX)
          if (!best || d < best.d) best = { el, d }
        }
        if (!best) return
        const lat = Number(best.el.dataset.lat)
        const lng = Number(best.el.dataset.lng)
        if (Number.isFinite(lat) && Number.isFinite(lng)) {
          setMapCenter([lat, lng])
        }
      })
    }
    scroller.addEventListener('scroll', onScroll, { passive: true })
    return () => {
      scroller.removeEventListener('scroll', onScroll)
      cancelAnimationFrame(raf)
    }
  }, [showsTasks, filteredTasks.length])

  useEffect(() => {
    const scroller = showsRentals ? rentalsScrollerRef.current : null
    if (!scroller) return
    const cards = Array.from(scroller.querySelectorAll<HTMLElement>('[data-kind="rental"][data-lat][data-lng]'))
    if (cards.length === 0) return
    let raf = 0
    const onScroll = () => {
      cancelAnimationFrame(raf)
      raf = requestAnimationFrame(() => {
        const rect = scroller.getBoundingClientRect()
        const centerX = rect.left + rect.width / 2
        let best: { el: HTMLElement; d: number } | null = null
        for (const el of cards) {
          const r = el.getBoundingClientRect()
          const cx = r.left + r.width / 2
          const d = Math.abs(cx - centerX)
          if (!best || d < best.d) best = { el, d }
        }
        if (!best) return
        const lat = Number(best.el.dataset.lat)
        const lng = Number(best.el.dataset.lng)
        if (Number.isFinite(lat) && Number.isFinite(lng)) {
          setMapCenter([lat, lng])
        }
      })
    }
    scroller.addEventListener('scroll', onScroll, { passive: true })
    return () => {
      scroller.removeEventListener('scroll', onScroll)
      cancelAnimationFrame(raf)
    }
  }, [showsRentals, filteredRentals.length])

  const mapClusters = useMemo(() => {
    const pins: ListingPin[] = [
      ...rentalsForMap.map((r) => ({
        id: r.id,
        kind: 'rental' as const,
        latitude: r.latitude,
        longitude: r.longitude,
      })),
      ...tasksForMap.map((t) => ({
        id: t.id,
        kind: 'task' as const,
        latitude: t.latitude,
        longitude: t.longitude,
      })),
    ]
    return buildMapClusters(pins, mapZoom)
  }, [rentalsForMap, tasksForMap, mapZoom])

  const markers = useMemo<Map2GISMarker[]>(() => {
    const out: Map2GISMarker[] = []
    // Сначала «я» (ниже по zIndex), потом объявления — чтобы геолокация не перехватывала тап.
    if (userLocation) {
      out.push({
        id: '__user__',
        latitude: userLocation[0],
        longitude: userLocation[1],
        kind: 'user',
      })
    }
    for (const c of mapClusters) {
      if (c.items.length === 1) {
        const it = c.items[0]!
        out.push({
          id: c.key,
          latitude: c.latitude,
          longitude: c.longitude,
          kind: it.kind,
        })
      } else {
        out.push({
          id: c.key,
          latitude: c.latitude,
          longitude: c.longitude,
          kind: 'cluster',
          count: c.items.length,
          clusterTone: clusterTone(c.items),
        })
      }
    }
    return out
  }, [mapClusters, userLocation])

  const handleSearchKey = (e: React.KeyboardEvent<HTMLInputElement>) => {
    if (e.key !== 'Enter' || !search.trim()) return
    e.preventDefault()
    const pool: { latitude: number; longitude: number }[] = []
    if (showsTasks) pool.push(...tasksBaseFiltered)
    if (showsRentals) pool.push(...rentalsBaseFiltered)
    if (pool.length === 0) return
    const best = [...pool].sort((a, b) => dist(a, mapCenter) - dist(b, mapCenter))[0]
    if (!best) return
    setMapCenter([best.latitude, best.longitude])
    setMapZoom(14)
  }

  return (
    <div className="relative w-full h-full overflow-hidden flex flex-col">
      {/* ─── Карта на весь экран ─────────────────────────────── */}
      <div
        ref={mapContainerRef}
        onMouseDown={handleMapMouseDown}
        onTouchStart={handleMapTouchStart}
        className="absolute inset-0 z-0"
      >
        <Map2GIS
          center={mapCenter}
          zoom={mapZoom}
          markers={markers}
          appearance={isDark ? 'dark' : 'light'}
          trackPoint={popupAnchor}
          onTrackPointScreen={(screen) => {
            if (screen) setPopupPos(screen)
          }}
          onViewportChange={(c, z) => {
            lastUserViewportChangeAtRef.current = Date.now()
            setMapCenter(c)
            setMapZoom(z)
          }}
          onMapClick={(lat, lng) => {
            setMapCenter([lat, lng])
            closePopup()
          }}
          onMarkerClick={(m) => {
            if (!m.kind || m.kind === 'user') return
            const cluster = mapClusters.find((c) => c.key === m.id)
            if (!cluster) return
            lastUserViewportChangeAtRef.current = Date.now()
            if (cluster.expandOnClick) {
              // Крупный кластер — только приблизить район.
              setMapCenter([cluster.latitude, cluster.longitude])
              setMapZoom((z) => Math.min(18, z + 2))
              closePopup()
              return
            }
            // Точка / дом: зум; карта так, чтобы карточка (слева от пина) была по центру экрана.
            const nextZoom = mapZoom < 16 ? Math.min(17, Math.max(mapZoom + 2, 16)) : mapZoom
            const mapW = mapContainerRef.current?.offsetWidth ?? window.innerWidth
            const mapH = mapContainerRef.current?.offsetHeight ?? window.innerHeight
            const pinScreen = pinScreenForCenteredCard(mapW, mapH)
            setMapCenter(
              mapCenterForPinScreen(
                cluster.latitude,
                cluster.longitude,
                nextZoom,
                pinScreen.x,
                pinScreen.y,
                mapW,
                mapH,
              ),
            )
            setMapZoom(nextZoom)
            setPopupPos(pinScreen)
            openPopupStack(
              cluster.items.map((it) => ({ kind: it.kind, id: it.id })),
              { lat: cluster.latitude, lng: cluster.longitude },
            )
          }}
          height="100%"
          style={{ borderRadius: 0 }}
        />
        {/* Градиент снизу для читаемости карусели */}
        <div
          className="pointer-events-none absolute inset-0"
          style={{
            background: isDark
              ? 'linear-gradient(to top, rgba(12,14,23,0.92) 0%, rgba(12,14,23,0.45) 18%, rgba(12,14,23,0.10) 38%, rgba(12,14,23,0.00) 62%)'
              : 'linear-gradient(to top, rgba(245,245,250,0.92) 0%, rgba(245,245,250,0.40) 18%, rgba(245,245,250,0.08) 38%, rgba(245,245,250,0.00) 62%)',
          }}
        />
        {/* Зум и геолокация — по центру правого края */}
        <div className="absolute right-3 top-1/2 z-20 flex -translate-y-1/2 flex-col items-end gap-2 pointer-events-auto">
          <div className="flex flex-col gap-2">
          <button
            type="button"
            onClick={() => bumpZoom(1)}
            aria-label={t('home.zoomIn')}
            className="flex h-11 w-11 items-center justify-center rounded-full border border-white/10 bg-surface-container-low/90 text-on-surface shadow-lg backdrop-blur-md active:scale-95"
          >
            <Icon name="add" size={22} />
          </button>
          <button
            type="button"
            onClick={() => bumpZoom(-1)}
            aria-label={t('home.zoomOut')}
            className="flex h-11 w-11 items-center justify-center rounded-full border border-white/10 bg-surface-container-low/90 text-on-surface shadow-lg backdrop-blur-md active:scale-95"
          >
            <Icon name="remove" size={22} />
          </button>
          <button
            type="button"
            onClick={goToMyLocation}
            aria-label={t('home.myLocation')}
            title={geoHint ?? t('home.myLocationTitle')}
            className={`flex h-11 w-11 items-center justify-center rounded-full border border-white/10 shadow-lg backdrop-blur-md transition-colors active:scale-95 ${
              geoStatus === 'ok' ? 'bg-primary text-on-primary' : 'bg-surface-container-low/90 text-primary'
            }`}
          >
            {geoStatus === 'loading' ? (
              <Spinner size="xs" />
            ) : (
              <Icon name="my_location" size={22} filled={geoStatus === 'ok'} />
            )}
          </button>
          </div>
          {geoHint && (
            <p className="max-w-[160px] text-right text-[10px] leading-snug text-danger glass-panel rounded-lg px-2 py-1.5 border border-danger/25">
              {geoHint}
            </p>
          )}
        </div>
      </div>

      {/* ─── Верхний оверлей: поиск (одна строка) + переключатель ─────────── */}
      <div className="relative z-20 mt-0.5 flex flex-col gap-1.5 px-container-padding pointer-events-none">
        <div ref={homeCategoryWrapRef} className="relative mx-auto w-full max-w-[420px] pointer-events-auto">
          <div className="relative flex h-11 items-center gap-sm glass-panel rounded-card px-sm">
            <Icon name="search" size={20} className="mr-xs shrink-0 text-on-surface-variant" />
            {exclusiveCategoryMode ? (
              <>
                <button
                  type="button"
                  onClick={() => setCategoryOpen((v) => !v)}
                  aria-expanded={categoryOpen}
                  aria-haspopup="listbox"
                  aria-label={t('home.categoryAria')}
                  className="flex shrink-0 items-center gap-0.5 rounded-inner border border-outline-variant/50 bg-surface-container-highest/90 px-2 py-1.5 text-left transition-transform active:scale-[0.98]"
                >
                  <Icon name="tune" size={18} className="shrink-0 text-on-surface-variant" />
                  <span className="max-w-[4.25rem] truncate text-[11px] font-bold uppercase tracking-wide text-on-surface sm:max-w-[6.5rem]">
                    {categoryCompactLabel}
                  </span>
                  <Icon
                    name={categoryOpen ? 'expand_less' : 'expand_more'}
                    size={18}
                    className="shrink-0 text-on-surface-variant"
                  />
                </button>
                <div className="h-7 w-px shrink-0 bg-outline-variant/40" aria-hidden />
              </>
            ) : null}
            <input
              type="text"
              value={search}
              onChange={(e) => setSearch(e.target.value)}
              onKeyDown={handleSearchKey}
              placeholder={t('home.searchPlaceholder')}
              className="min-w-0 flex-1 border-none bg-transparent text-sm text-on-surface outline-none placeholder:text-on-surface-variant/50 focus:ring-0"
            />
            {search ? (
              <button
                type="button"
                onClick={() => setSearch('')}
                aria-label={t('common.clear')}
                className="ml-1 shrink-0 text-xl leading-none text-on-surface-variant"
              >
                ×
              </button>
            ) : null}
          </div>

          {exclusiveCategoryMode && categoryOpen ? (
            <div className="absolute left-0 right-0 top-[calc(100%+6px)] z-30 max-h-48 overflow-hidden rounded-card border border-outline-variant/40 bg-surface-container-low glass-panel shadow-xl">
              <div className="max-h-48 overflow-y-auto py-1">
                {categoryOptions.map((o) => (
                  <button
                    key={o.value || '__any__'}
                    type="button"
                    onClick={() => {
                      setCategoryFilter(o.value)
                      setCategoryOpen(false)
                    }}
                    className={`flex w-full px-3 py-2.5 text-left text-sm ${
                      categoryFilter === o.value
                        ? 'bg-primary/15 font-bold text-primary'
                        : 'text-on-surface hover:bg-on-surface/5'
                    }`}
                  >
                    {catLabel(o.labelKey)}
                  </button>
                ))}
              </div>
            </div>
          ) : null}
        </div>

        <div className="mx-auto flex w-full max-w-[960px] rounded-full border border-white/10 bg-surface-container-low/80 p-1 shadow-lg backdrop-blur-md pointer-events-auto">
          <button
            type="button"
            onClick={() => setShowTasks((v) => !v)}
            className={`flex-[2] rounded-full py-2 text-center text-[11px] font-bold uppercase tracking-widest transition-colors ${
              showTasks ? 'bg-primary/20 text-primary' : 'text-on-surface'
            }`}
          >
            {t('home.layerTask')}
          </button>
          <button
            type="button"
            onClick={() => setShowRentals((v) => !v)}
            className={`flex-[2] rounded-full py-2 text-center text-[11px] font-bold uppercase tracking-widest transition-colors ${
              showRentals ? 'bg-secondary/20 text-secondary' : 'text-on-surface'
            }`}
          >
            {t('home.layerRental')}
          </button>
        </div>
      </div>

      {/* ─── Поп-ап маркера (стек при нескольких объявлениях на точке) ─ */}
      {popup && popupPos && (popupRental || popupTask) && (() => {
        const stackLen = popupStack?.length ?? 1
        const CARD_W = popupTask && token && popupTaskActiveDeal ? 300 : POPUP_CARD_W
        const gap = POPUP_GAP_PX
        // Жёстко: пин у левого нижнего угла карточки, без зеркалки.
        const cardStyle: React.CSSProperties = {
          position: 'absolute',
          left: popupPos.x,
          top: popupPos.y,
          width: CARD_W,
          zIndex: 25,
          transform: `translate(${gap}px, calc(-100% - ${gap}px))`,
          pointerEvents: 'auto',
        }
        const stackNav =
          stackLen > 1 ? (
            <div className="flex items-center justify-between gap-2 px-2.5 pb-2 pt-0">
              <button
                type="button"
                aria-label="Предыдущее"
                onClick={() => shiftPopup(-1)}
                className="w-7 h-7 rounded-full bg-surface-container-highest text-on-surface flex items-center justify-center"
              >
                <Icon name="expand_less" size={18} />
              </button>
              <span className="text-[10px] font-bold uppercase tracking-widest text-on-surface-variant">
                {popupIndex + 1} / {stackLen}
              </span>
              <button
                type="button"
                aria-label="Следующее"
                onClick={() => shiftPopup(1)}
                className="w-7 h-7 rounded-full bg-surface-container-highest text-on-surface flex items-center justify-center"
              >
                <Icon name="expand_more" size={18} />
              </button>
            </div>
          ) : null
        const swipeProps = {
          onTouchStart: (e: React.TouchEvent) => {
            popupSwipeYRef.current = e.touches[0]?.clientY ?? null
          },
          onTouchEnd: (e: React.TouchEvent) => {
            const start = popupSwipeYRef.current
            popupSwipeYRef.current = null
            if (start == null || stackLen < 2) return
            const end = e.changedTouches[0]?.clientY
            if (end == null) return
            const dy = end - start
            if (Math.abs(dy) < 40) return
            shiftPopup(dy < 0 ? 1 : -1)
          },
        }

        if (popupRental) {
          const cat = parseRentalCategory(popupRental.description)
          const thumb = mediaSrcForDisplay(listingPreviewUrl(popupRental))
          return (
            <div
              style={cardStyle}
              className="pointer-events-auto bg-surface-container-low/95 backdrop-blur-md rounded-card overflow-hidden shadow-2xl shadow-black/60 border border-white/10"
              {...swipeProps}
            >
              <div className="h-16 relative bg-surface-container-high flex items-center justify-center overflow-hidden">
                {thumb ? (
                  <img src={thumb} alt="" className="w-full h-full object-cover" />
                ) : (
                  <NadooCategoryGlyph category={cat} kind="rental" size={52} />
                )}
                <button
                  type="button"
                  onClick={closePopup}
                  className="absolute top-1 right-1.5 w-6 h-6 rounded-full bg-surface/70 text-on-surface flex items-center justify-center text-base leading-none"
                >
                  ×
                </button>
              </div>
              <div className="p-2.5">
                <p className="text-sm font-bold text-on-surface line-clamp-1">{popupRental.title}</p>
                {(() => {
                  const hourly = hourlyRateFromDescription(popupRental.description)
                  return (
                    <div className="mb-2">
                      {hourly != null && (
                        <p className="text-xs font-bold text-secondary">
                          {hourly.toLocaleString('ru-RU')} {t('home.perHour')}
                        </p>
                      )}
                      <p className={hourly != null ? 'text-[11px] font-semibold text-on-surface' : 'text-xs font-bold text-secondary'}>
                        {popupRental.price_per_period.toLocaleString('ru-RU')} {t('home.perDay')}
                      </p>
                    </div>
                  )
                })()}
                <button
                  type="button"
                  onClick={() => navigate(`/app/rentals/${popupRental.id}`)}
                  className="w-full bg-gradient-cta shadow-cta text-white rounded-lg py-1.5 text-xs font-bold"
                >
                  {t('home.openArrow')}
                </button>
              </div>
              {stackNav}
            </div>
          )
        }
        if (popupTask) {
          const cat = parseTaskCategory(popupTask.description)
          const title = popupTask.description.split('\n')[0].replace('Название: ', '') || t('home.taskFallback')
          const thumb = mediaSrcForDisplay(listingPreviewUrl(popupTask))
          return (
            <div
              style={cardStyle}
              className="pointer-events-auto bg-surface-container-low/95 backdrop-blur-md rounded-card overflow-hidden shadow-2xl shadow-black/60 border border-white/10"
              {...swipeProps}
            >
              <div className="h-16 relative bg-surface-container-high flex items-center justify-center overflow-hidden">
                {thumb ? (
                  <img src={thumb} alt="" className="w-full h-full object-cover" />
                ) : (
                  <NadooCategoryGlyph category={cat} kind="task" size={52} />
                )}
                <button
                  type="button"
                  onClick={closePopup}
                  className="absolute top-1 right-1.5 w-6 h-6 rounded-full bg-surface/70 text-on-surface flex items-center justify-center text-base leading-none"
                >
                  ×
                </button>
              </div>
              <div className="p-2.5">
                <p className="text-sm font-bold text-on-surface line-clamp-1">{title}</p>
                <p className="text-xs font-bold text-primary mb-2">
                  {popupTask.reward_amount.toLocaleString('ru-RU')} ₽
                </p>
                <button
                  type="button"
                  onClick={() => navigate(`/app/tasks/${popupTask.id}`)}
                  className="w-full bg-gradient-cta shadow-cta text-white rounded-lg py-1.5 text-xs font-bold"
                >
                  {t('home.openArrow')}
                </button>
                {token && popupTaskActiveDeal && popupTaskCtx?.meId ? (
                  <div className="mt-2 max-h-[min(52vh,380px)] overflow-y-auto text-left" onClick={(e) => e.stopPropagation()}>
                    <TaskDealPanel
                      deal={popupTaskActiveDeal}
                      meId={popupTaskCtx.meId}
                      onRefresh={refreshPopupTaskDeals}
                      variant="card"
                    />
                  </div>
                ) : null}
              </div>
              {stackNav}
            </div>
          )
        }
        return null
      })()}

      {/* ─── Нижняя панель с горизонтальными лентами ──────────── */}
      <div
        className="mt-auto relative z-30 w-full pt-2 flex flex-col gap-2 pointer-events-none"
        style={{ paddingBottom: 'calc(80px + env(safe-area-inset-bottom, 0px) + 12px)' }}
      >
        <div className="pointer-events-auto">
          {loading ? (
            <div className="flex justify-center py-3">
              <Spinner size="sm" />
            </div>
          ) : (
            <>
              {showsTasks && (
                <div className="mb-2">
                  <div className="px-container-padding">
                    <h2 className="text-h2 font-headline font-bold text-white drop-shadow-md">{t('home.layerTask')}</h2>
                  </div>
                  {filteredTasks.length === 0 ? (
                    <p className="px-container-padding text-sm text-on-surface-variant">{t('home.emptyTasksNearby')}</p>
                  ) : (
                    <ListingCarousel
                      ref={tasksScrollerRef}
                      showSoundToggle
                      items={filteredTasks.map((task) => ({
                        id: task.id,
                        href: `/app/tasks/${task.id}`,
                        kind: 'task',
                        lat: task.latitude,
                        lng: task.longitude,
                        node: <TaskCard t={task} />,
                      }))}
                    />
                  )}
                </div>
              )}

              {showsRentals && (
                <div>
                  <div className="px-container-padding">
                    <h2 className="text-h2 font-headline font-bold text-white drop-shadow-md">{t('home.layerRental')}</h2>
                  </div>
                  {filteredRentals.length === 0 ? (
                    <p className="px-container-padding text-sm text-on-surface-variant">{t('home.emptyRentalsNearby')}</p>
                  ) : (
                    <ListingCarousel
                      ref={rentalsScrollerRef}
                      showSoundToggle={!showsTasks}
                      items={filteredRentals.map((r) => ({
                        id: r.id,
                        href: `/app/rentals/${r.id}`,
                        kind: 'rental',
                        lat: r.latitude,
                        lng: r.longitude,
                        node: <RentalCard r={r} />,
                      }))}
                    />
                  )}
                </div>
              )}
            </>
          )}
        </div>

        {/* Призыв войти, если не авторизован */}
        {!token && (
          <div className="px-container-padding pt-1 pointer-events-auto">
            <Link
              to="/app/auth/register-request"
              className="flex items-center justify-center gap-2 w-full rounded-card px-4 py-2.5 bg-gradient-cta shadow-cta text-white text-sm font-semibold"
            >
              <Icon name="login" size={18} />
              Войдите, чтобы откликнуться или разместить
            </Link>
          </div>
        )}
      </div>
    </div>
  )
}
