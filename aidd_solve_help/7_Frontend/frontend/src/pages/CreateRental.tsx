import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { useNavigate, useSearchParams } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { api, resolveApiBaseUrl } from '../auth'
import { ensureValidAccessToken } from '../lib/authSession'
import { getTokenSync } from '../lib/authStorage'
import { Icon } from '../ui/Icon'
import { GradientButton } from '../ui/GradientButton'
import { Spinner } from '../ui/Spinner'
import { ListingPublishGuard } from '../components/ListingPublishGuard'
import { usePayoutMethodPicker } from '../components/PayoutMethodPicker'
import { getCurrentMapPosition } from '../lib/nativeGeo'
import { MapPicker } from '../components/map/MapPicker'
import { AddressSuggestInput } from '../components/AddressSuggestInput'
import { parseGeocodeItems, splitAddressFromGeocodeLabel } from '../lib/geocode2gis'
import { resolveListingCoordinates } from '../lib/listingAddressGeo'
import { composeCityStreet, stripLeadingCityRepeats } from '../lib/addressFormat'
import { mediaSrcForDisplay, mediaUrlsWithPrimaryFirst, MAX_LISTING_MEDIA } from '../lib/rentalPreviewUrl'

const CATEGORIES = [
  { value: 'tools', emoji: '🔧', labelKey: 'categories.tools' },
  { value: 'car', emoji: '🚗', labelKey: 'categories.car' },
  { value: 'moto', emoji: '🏍️', labelKey: 'categories.moto' },
  { value: 'electronics', emoji: '🖥️', labelKey: 'categories.electronics' },
  { value: 'home', emoji: '🏠', labelKey: 'categories.home' },
  { value: 'baby', emoji: '👶', labelKey: 'categories.baby' },
  { value: 'medical', emoji: '🩺', labelKey: 'categories.medical' },
  { value: 'sport', emoji: '🎿', labelKey: 'categories.sport' },
  { value: 'other', emoji: '📦', labelKey: 'categories.other' },
]

const fieldClass =
  'w-full bg-surface-container-highest text-on-surface border border-outline-variant/40 rounded-card px-3 py-3 text-sm placeholder:text-on-surface-variant/50 focus:outline-none focus:ring-2 focus:ring-secondary/40 focus:border-secondary'

function parseMoneyInput(raw: string): number {
  const s = String(raw ?? '')
    .trim()
    .replace(/\s+/g, '')
    .replace(',', '.')
  if (!s) return NaN
  const n = Number(s)
  return Number.isFinite(n) ? n : NaN
}

function cleanRentalUserDescription(description: string): string {
  return (description || '')
    .replace(
      /(^|\n)(Категория|Город|Адрес|Способ получения|Доставка в пределах города|За город по согласованию|Почасовая|Аренда с выкупом|Залог|ЗалогНаличка|ДокументыВстреча|ДокументыВстречаТекст|Режим|Когда|ДоставкаГород|ДоставкаГородЦена|ДоставкаЗаГород|Выкуп|ЦенаВыкупа|ЦенаЧас|Комментарий к адресу): [^\n]*/g,
      '',
    )
    .replace(/\n{3,}/g, '\n\n')
    .trim()
}

/** Разбор метаданных из description (как в RentalDetail). */
function parseRentalFormMeta(description?: string, addressFromApi?: string | null) {
  const d = description ?? ''
  const esc = (k: string) => k.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
  const get = (key: string) => d.match(new RegExp(`(^|\\n)${esc(key)}: ([^\\n]+)`))?.[2]?.trim()

  const category = get('Категория') ?? 'other'
  const city = get('Город') ?? ''
  const addressRaw = (addressFromApi && addressFromApi.trim()) || get('Адрес') || ''
  const address = stripLeadingCityRepeats(addressRaw, city)
  const addressComment = get('Комментарий к адресу') ?? ''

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

  const cashDepositAllowed = get('ЗалогНаличка')?.toLowerCase() === 'да'
  const meetupExtraDocs = get('ДокументыВстреча')?.toLowerCase() === 'да'
  const meetupExtraDocsNote = get('ДокументыВстречаТекст') ?? ''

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

  const rawMode = get('Способ получения') ?? ''
  const legacyCityLine = get('Доставка в пределах города')
  const compactCityYes = get('ДоставкаГород')?.toLowerCase() === 'да'
  const compactCityPrice = get('ДоставкаГородЦена')
  const compactOutYes = get('ДоставкаЗаГород')?.toLowerCase() === 'да'

  let cityDeliveryPrice: number | null = null
  if (compactCityYes) {
    cityDeliveryPrice =
      compactCityPrice != null && String(compactCityPrice).trim() !== ''
        ? parseInt(String(compactCityPrice).replace(/\D/g, ''), 10) || 0
        : 0
  } else if (legacyCityLine != null && String(legacyCityLine).trim() !== '') {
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

  return {
    category,
    city,
    address,
    addressComment,
    depositAmount,
    cashDepositAllowed,
    meetupExtraDocs,
    meetupExtraDocsNote,
    hourlyRate,
    deliveryMode,
    cityDeliveryPrice,
    outOfCity,
  }
}

type RentalTemplatePayload = {
  title?: string
  description?: string
  price_per_period?: number
  latitude?: number
  longitude?: number
  address?: string | null
  media_urls?: string[] | null
  primary_image_url?: string | null
}

function buildRentalTariffMetaBlock(
  deliveryMode: 'pickup' | 'delivery' | 'both',
  deliveryCityFee: number,
  outOfCityNegotiated: boolean,
  hourlyEnabled: boolean,
  hourlyPrice: number,
  deposit: number,
  cashDepositAllowed: boolean,
  meetupExtraDocs: boolean,
  meetupExtraDocsNote: string,
): string {
  const deliveryLabel =
    deliveryMode === 'pickup'
      ? 'Самовывоз'
      : deliveryMode === 'delivery'
        ? 'Доставка'
        : 'Самовывоз и доставка'
  const lines: string[] = [`Способ получения: ${deliveryLabel}`]
  if (deliveryMode === 'delivery' || deliveryMode === 'both') {
    lines.push('ДоставкаГород: да')
    lines.push(`ДоставкаГородЦена: ${Math.max(0, Math.round(Number(deliveryCityFee) || 0))}`)
    if (outOfCityNegotiated) lines.push('За город по согласованию: да')
  }
  if (hourlyEnabled && hourlyPrice > 0) {
    lines.push(`ЦенаЧас: ${Math.round(hourlyPrice)} ₽`)
  }
  lines.push(`Залог: ${Math.max(0, Math.round(Number(deposit) || 0))} ₽`)
  if (deposit > 0) {
    lines.push(`ЗалогНаличка: ${cashDepositAllowed ? 'да' : 'нет'}`)
  }
  if (meetupExtraDocs) {
    lines.push('ДокументыВстреча: да')
    const note = (meetupExtraDocsNote || '').trim().slice(0, 200)
    if (note) lines.push(`ДокументыВстречаТекст: ${note}`)
  }
  return `\n${lines.join('\n')}`
}

export default function CreateRental({ editId }: { editId?: string | null }) {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const [searchParams] = useSearchParams()
  const republishId = useMemo(() => {
    const raw = searchParams.get('republish')?.trim()
    if (!raw) return null
    const norm = raw.replace(/-/g, '').toLowerCase()
    if (norm.length >= 32) return raw
    return null
  }, [searchParams])

  /** Редактирование или «опубликовать повторно» — подтягиваем данные с API. */
  const templateId = editId ?? republishId
  const [title, setTitle] = useState('')
  const [description, setDescription] = useState('')
  const [category, setCategory] = useState<string>('other')
  const [priceStr, setPriceStr] = useState<string>('500')
  const [depositStr, setDepositStr] = useState<string>('0')
  const [cashDepositAllowed, setCashDepositAllowed] = useState(false)
  const [meetupExtraDocs, setMeetupExtraDocs] = useState(false)
  const [meetupExtraDocsNote, setMeetupExtraDocsNote] = useState('')
  const [hourlyEnabled, setHourlyEnabled] = useState(false)
  const [hourlyPriceStr, setHourlyPriceStr] = useState<string>('150')
  const [deliveryMode, setDeliveryMode] = useState<'pickup' | 'delivery' | 'both'>('pickup')
  const [deliveryCityFeeStr, setDeliveryCityFeeStr] = useState<string>('0')
  const [outOfCityNegotiated, setOutOfCityNegotiated] = useState(true)
  const [latitude, setLatitude] = useState<number>(55.7558)
  const [longitude, setLongitude] = useState<number>(37.6173)
  const [city, setCity] = useState<string>('')
  const [street, setStreet] = useState<string>('')
  const [house, setHouse] = useState<string>('')
  const [flat, setFlat] = useState<string>('')
  const [entrance, setEntrance] = useState<string>('')
  const [floor, setFloor] = useState<string>('')
  const [addressComment, setAddressComment] = useState<string>('')
  const [files, setFiles] = useState<File[]>([])
  const [existingMediaUrls, setExistingMediaUrls] = useState<string[]>([])
  /** Индекс главного фото в объединённом списке: сначала existingMediaUrls, затем новые files */
  const [coverSlot, setCoverSlot] = useState(0)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const [loadedTemplate, setLoadedTemplate] = useState(false)
  const payout = usePayoutMethodPicker({
    required: !editId,
    onError: (msg) => setError(msg),
  })

  const draftKey = useMemo(() => {
    if (editId) return null
    if (republishId) return `nadoo_draft_republish_rental_${republishId}`
    return 'nadoo_draft_create_rental_v1'
  }, [editId, republishId])
  const persistDraft = useCallback(() => {
    try {
      if (!draftKey) return
      const payload = {
        title,
        description,
        category,
        priceStr,
        depositStr,
        hourlyEnabled,
        hourlyPriceStr,
        deliveryMode,
        deliveryCityFeeStr,
        outOfCityNegotiated,
        latitude,
        longitude,
        city,
        street,
        house,
        flat,
        entrance,
        floor,
        addressComment,
      }
      sessionStorage.setItem(draftKey, JSON.stringify(payload))
    } catch {
      /* ignore */
    }
  }, [
    addressComment,
    category,
    city,
    deliveryCityFeeStr,
    deliveryMode,
    depositStr,
    description,
    draftKey,
    entrance,
    flat,
    floor,
    house,
    hourlyEnabled,
    hourlyPriceStr,
    latitude,
    longitude,
    outOfCityNegotiated,
    priceStr,
    street,
    title,
  ])

  const applyListingToForm = useCallback((listing: RentalTemplatePayload) => {
    const desc = listing.description ?? ''
    const meta = parseRentalFormMeta(desc, listing.address)
    const category0 = meta.category || 'other'
    setTitle(String(listing.title ?? '').trim())
    setCategory(CATEGORIES.some((c) => c.value === category0) ? category0 : 'other')
    if (typeof listing.price_per_period === 'number') setPriceStr(String(listing.price_per_period))
    setDepositStr(meta.depositAmount != null ? String(meta.depositAmount) : '0')
    setCashDepositAllowed(!!meta.cashDepositAllowed)
    setMeetupExtraDocs(!!meta.meetupExtraDocs)
    setMeetupExtraDocsNote(meta.meetupExtraDocsNote || '')
    setHourlyEnabled(meta.hourlyRate != null && meta.hourlyRate > 0)
    if (meta.hourlyRate != null && meta.hourlyRate > 0) setHourlyPriceStr(String(meta.hourlyRate))
    setDeliveryMode(meta.deliveryMode)
    setDeliveryCityFeeStr(String(meta.cityDeliveryPrice ?? 0))
    setOutOfCityNegotiated(meta.outOfCity)
    setCity(meta.city)
    // meta.address уже полный «Город, улица» — в street только хвост, иначе при сохранении
    // снова префиксуется город → «Краснодар, Краснодар, …».
    setStreet(stripLeadingCityRepeats(meta.address, meta.city))
    setAddressComment(meta.addressComment === '—' ? '' : meta.addressComment)
    setDescription(cleanRentalUserDescription(desc))
    if (typeof listing.latitude === 'number') setLatitude(listing.latitude)
    if (typeof listing.longitude === 'number') setLongitude(listing.longitude)
    let urls = Array.isArray(listing.media_urls) ? listing.media_urls.filter(Boolean) : []
    const primary = (listing.primary_image_url ?? '').trim()
    if (primary && urls.length > 0) urls = mediaUrlsWithPrimaryFirst(urls, primary)
    setExistingMediaUrls(urls)
    setCoverSlot(0)
  }, [])

  useEffect(() => {
    if (!templateId) return
    if (loadedTemplate) return
    void (async () => {
      try {
        const listing = await api.get<RentalTemplatePayload>(`/v1/rental-listings/${templateId}`)
        applyListingToForm(listing)
      } catch (e) {
        setError(
          e instanceof Error
            ? e.message
            : republishId
              ? t('create.loadRepublishFail')
              : t('create.loadEditFail'),
        )
      } finally {
        setLoadedTemplate(true)
      }
    })()
  }, [templateId, loadedTemplate, republishId, applyListingToForm])

  useEffect(() => {
    try {
      if (!draftKey) return
      if (templateId) return
      const raw = sessionStorage.getItem(draftKey)
      if (!raw) return
      const d = JSON.parse(raw) as Partial<Record<string, unknown>>
      if (typeof d.title === 'string') setTitle(d.title)
      if (typeof d.description === 'string') setDescription(d.description)
      if (typeof d.category === 'string') setCategory(d.category)
      if (typeof d.priceStr === 'string') setPriceStr(d.priceStr)
      if (typeof d.depositStr === 'string') setDepositStr(d.depositStr)
      if (typeof d.hourlyEnabled === 'boolean') setHourlyEnabled(d.hourlyEnabled)
      if (typeof d.hourlyPriceStr === 'string') setHourlyPriceStr(d.hourlyPriceStr)
      if (typeof d.deliveryMode === 'string') setDeliveryMode(d.deliveryMode as 'pickup' | 'delivery' | 'both')
      if (typeof d.deliveryCityFeeStr === 'string') setDeliveryCityFeeStr(d.deliveryCityFeeStr)
      if (typeof d.outOfCityNegotiated === 'boolean') setOutOfCityNegotiated(d.outOfCityNegotiated)
      if (typeof d.latitude === 'number') setLatitude(d.latitude)
      if (typeof d.longitude === 'number') setLongitude(d.longitude)
      if (typeof d.city === 'string') setCity(d.city)
      if (typeof d.street === 'string') setStreet(d.street)
      if (typeof d.house === 'string') setHouse(d.house)
      if (typeof d.flat === 'string') setFlat(d.flat)
      if (typeof d.entrance === 'string') setEntrance(d.entrance)
      if (typeof d.floor === 'string') setFloor(d.floor)
      if (typeof d.addressComment === 'string') setAddressComment(d.addressComment)
    } catch {
      /* ignore */
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [draftKey, templateId])

  // Черновик живёт пока не обновили страницу (F5) / не закрыли вкладку.
  useEffect(() => {
    if (!draftKey) return
    const clear = () => {
      try { sessionStorage.removeItem(draftKey) } catch { /* ignore */ }
    }
    window.addEventListener('beforeunload', clear)
    return () => window.removeEventListener('beforeunload', clear)
  }, [draftKey])

  useEffect(() => {
    const id = window.setTimeout(persistDraft, 300)
    return () => window.clearTimeout(id)
  }, [persistDraft])

  /** После выбора адреса/дома GPS не должен перебить точку. */
  const addressPinnedRef = useRef(false)

  const applyCoordsOnly = useCallback((lat: number, lng: number) => {
    addressPinnedRef.current = true
    setLatitude(lat)
    setLongitude(lng)
  }, [])

  const applyCoordsFromMap = useCallback(async (lat: number, lng: number, opts?: { fromGps?: boolean }) => {
    if (opts?.fromGps && addressPinnedRef.current) return
    if (!opts?.fromGps) addressPinnedRef.current = true
    setLatitude(lat)
    setLongitude(lng)
    try {
      const raw = await api.get<unknown>(`/v1/geocode/reverse?lat=${encodeURIComponent(String(lat))}&lon=${encodeURIComponent(String(lng))}`)
      const first = parseGeocodeItems(raw)[0]
      if (!first?.label) return
      const { city: c, street: s } = splitAddressFromGeocodeLabel(first.label)
      if (c) setCity(c)
      if (s) setStreet(s)
    } catch {
      /* геокодер необязателен */
    }
  }, [])

  useEffect(() => {
    if (templateId) return
    void (async () => {
      const p = await getCurrentMapPosition({ timeoutMs: 8000 })
      if (p && !addressPinnedRef.current) {
        void applyCoordsFromMap(p.latitude, p.longitude, { fromGps: true })
      }
    })()
  }, [templateId, applyCoordsFromMap])

  // Номер дома → перегеокод полного адреса (пин на карте едет к дому, не к середине улицы).
  useEffect(() => {
    const h = house.trim()
    if (!city.trim() || !street.trim() || !h) return
    const t = window.setTimeout(() => {
      void resolveListingCoordinates(city, street, h).then((hit) => {
        if (hit) applyCoordsOnly(hit.lat, hit.lon)
      })
    }, 450)
    return () => window.clearTimeout(t)
  }, [city, street, house, applyCoordsOnly])

  const filePreviewUrls = useMemo(() => files.map((f) => URL.createObjectURL(f)), [files])
  useEffect(() => {
    return () => {
      filePreviewUrls.forEach((u) => URL.revokeObjectURL(u))
    }
  }, [filePreviewUrls])

  useEffect(() => {
    const n = existingMediaUrls.length + files.length
    if (n <= 0) setCoverSlot(0)
    else setCoverSlot((s) => Math.min(Math.max(0, s), n - 1))
  }, [existingMediaUrls.length, files.length])

  const handleFiles = (e: React.ChangeEvent<HTMLInputElement>) => {
    const list = e.currentTarget.files
    if (!list) return
    const picked: File[] = []
    for (let i = 0; i < list.length; i++) picked.push(list[i])
    setFiles((prev) => {
      const cap = Math.max(0, MAX_LISTING_MEDIA - existingMediaUrls.length)
      const next = [...prev, ...picked]
      return next.slice(0, cap)
    })
    e.currentTarget.value = ''
  }

  const withTimeout = async <T,>(p: Promise<T>, ms: number, label: string): Promise<T> => {
    let id: ReturnType<typeof setTimeout> | null = null
    try {
      return await Promise.race([
        p,
        new Promise<T>((_, rej) => {
          id = setTimeout(() => rej(new Error(t('create.timeout', { label }))), ms)
        }),
      ])
    } finally {
      if (id) clearTimeout(id)
    }
  }

  const submit = async (e: React.FormEvent) => {
    e.preventDefault()
    if (!title.trim() || !description.trim()) {
      setError(t('create.fillTitleDesc'))
      return
    }
    const price = parseMoneyInput(priceStr)
    const deposit = parseMoneyInput(depositStr)
    const hourlyPrice = parseMoneyInput(hourlyPriceStr)
    const deliveryCityFee = parseMoneyInput(deliveryCityFeeStr)
    if (!Number.isFinite(price) || price < 0) {
      setError(t('create.pricePerDay'))
      return
    }
    if (!Number.isFinite(deposit) || deposit < 0) {
      setError(t('create.depositRequired'))
      return
    }
    if (hourlyEnabled && (!Number.isFinite(hourlyPrice) || hourlyPrice <= 0)) {
      setError(t('create.hourlyRequired'))
      return
    }
    if ((deliveryMode === 'delivery' || deliveryMode === 'both') && (!Number.isFinite(deliveryCityFee) || deliveryCityFee < 0)) {
      setError(t('create.deliveryFeeRequired'))
      return
    }
    setError(null)
    setBusy(true)
    try {
      if (!(await payout.ensurePrimary())) {
        return
      }
      await ensureValidAccessToken(getTokenSync(), resolveApiBaseUrl())
      const prevMediaCount = existingMediaUrls.length
      const media_urls: string[] = [...existingMediaUrls]
      const uploadErrors: string[] = []
      for (const f of files) {
        const fd = new FormData()
        fd.append('file', f)
        try {
          const up = await withTimeout(
            api.postForm<{ url?: string }>('/v1/upload', fd),
            45_000,
            t('create.uploadingFile'),
          )
          if (up && up.url) media_urls.push(up.url)
        } catch (uErr) {
          uploadErrors.push(uErr instanceof Error ? uErr.message : String(uErr))
          console.warn('Upload skipped:', uErr)
        }
      }
      if (files.length > 0 && media_urls.length === prevMediaCount) {
        const extra = uploadErrors.length ? ` (${uploadErrors[0]})` : ''
        setError(`${t('create.uploadMediaFail')}${extra}`)
        return
      }
      const primaryPick =
        media_urls.length > 0 ? media_urls[Math.min(coverSlot, media_urls.length - 1)] : undefined
      const mediaOrdered = mediaUrlsWithPrimaryFirst(media_urls, primaryPick)
      const primaryOut = mediaOrdered.length ? mediaOrdered[0] : undefined
      const tail = [
        street,
        house && `д. ${house}`,
        flat && `кв. ${flat}`,
        entrance && `подъезд ${entrance}`,
        floor && `этаж ${floor}`,
      ]
        .filter(Boolean)
        .join(', ')
        .trim()
      const addressFull = composeCityStreet(city, tail)
      const addressLine = addressFull || '—'
      let pinLat = latitude
      let pinLon = longitude
      try {
        const hit = await resolveListingCoordinates(city, street, house)
        if (hit) {
          pinLat = hit.lat
          pinLon = hit.lon
          applyCoordsOnly(hit.lat, hit.lon)
        }
      } catch {
        /* оставляем текущий пин */
      }
      const meta = buildRentalTariffMetaBlock(
        deliveryMode,
        deliveryCityFee,
        outOfCityNegotiated && (deliveryMode === 'delivery' || deliveryMode === 'both'),
        hourlyEnabled,
        hourlyPrice,
        deposit,
        cashDepositAllowed && deposit > 0,
        meetupExtraDocs,
        meetupExtraDocsNote,
      )
      const merged =
        `Категория: ${category}\nГород: ${city.trim() || '—'}\nАдрес: ${addressLine}\nКомментарий к адресу: ${addressComment.trim() || '—'}${meta}\n\n${description.trim()}`
      await withTimeout(
        editId
          ? api.patch(`/v1/rental-listings/${editId}`, {
            title: title.trim(),
            description: merged,
            address: addressFull || null,
            latitude: pinLat,
            longitude: pinLon,
            price_per_period: price,
            deposit_amount: deposit || 0,
            ...(mediaOrdered.length
              ? { media_urls: mediaOrdered, primary_image_url: primaryOut }
              : { media_urls: [] }),
          })
          : api.post('/v1/rental-listings', {
            title: title.trim(),
            category,
            description: merged,
            address: addressFull || null,
            latitude: pinLat,
            longitude: pinLon,
            price_per_period: price,
            deposit_amount: deposit || 0,
            ...(republishId ? { supersedes_listing_id: republishId } : {}),
            ...(mediaOrdered.length ? { media_urls: mediaOrdered, primary_image_url: primaryOut } : {}),
          }),
        30_000,
        editId ? t('create.savingRental') : t('create.publishingRental'),
      )
      try { if (draftKey) sessionStorage.removeItem(draftKey) } catch { /* ignore */ }
      navigate('/app/rentals?tab=active')
    } catch (err) {
      setError(err instanceof Error ? err.message : t('common.error'))
    } finally {
      setBusy(false)
    }
  }

  return (
    <div className="px-container-padding pt-4 pb-10 max-w-md mx-auto space-y-md">
      <div className="flex items-center gap-2">
        <button
          type="button"
          onClick={() => navigate(-1)}
          className="w-10 h-10 rounded-full flex items-center justify-center text-secondary"
          aria-label={t('create.back')}
        >
          <Icon name="arrow_back" size={22} />
        </button>
        <h1 className="headline text-h2 font-extrabold text-on-surface">
          {editId ? t('create.editRental') : republishId ? t('create.republish') : t('create.newRental')}
        </h1>
      </div>

      {templateId && !loadedTemplate ? (
        <div className="flex flex-col items-center justify-center gap-3 py-16 text-on-surface-variant">
          <Spinner size="md" />
          <p className="text-sm font-medium text-center px-4">
            {republishId ? t('create.loadingPast') : t('create.loadingListing')}
          </p>
        </div>
      ) : null}

      <form onSubmit={submit} className={`space-y-md ${templateId && !loadedTemplate ? 'hidden' : ''}`} noValidate>
        {!editId && <ListingPublishGuard scale="rental" />}
        <div className="space-y-2">
          <label className="block text-xs font-bold uppercase tracking-widest text-on-surface-variant">{t('create.title')}</label>
          <input
            value={title}
            onChange={(e) => setTitle(e.target.value)}
            placeholder={t('create.titlePlaceholderRental')}
            className={fieldClass}
            maxLength={120}
          />
        </div>

        <div className="space-y-2">
          <label className="block text-xs font-bold uppercase tracking-widest text-on-surface-variant">{t('create.category')}</label>
          <select
            value={category}
            onChange={(e) => setCategory(e.currentTarget.value)}
            className={fieldClass}
          >
            {CATEGORIES.map((c) => (
              <option key={c.value} value={c.value}>
                {c.emoji} {t(c.labelKey)}
              </option>
            ))}
          </select>
        </div>

        <div className="space-y-2">
          <label className="block text-xs font-bold uppercase tracking-widest text-on-surface-variant">{t('create.description')}</label>
          <textarea
            value={description}
            onChange={(e) => setDescription(e.target.value)}
            placeholder={t('create.descPlaceholderRental')}
            rows={4}
            className={`${fieldClass} resize-none`}
          />
        </div>

        <div className="grid grid-cols-2 gap-3">
          <div className="space-y-2">
            <label className="block text-xs font-bold uppercase tracking-widest text-on-surface-variant">{t('create.priceDayLabel')}</label>
            <input
              type="number"
              value={priceStr}
              min={0}
              step="any"
              onChange={(e) => setPriceStr(e.currentTarget.value)}
              className={fieldClass}
            />
          </div>
          <div className="space-y-2">
            <label className="block text-xs font-bold uppercase tracking-widest text-on-surface-variant">{t('create.depositLabel')}</label>
            <input
              type="number"
              value={depositStr}
              min={0}
              step="any"
              onChange={(e) => setDepositStr(e.currentTarget.value)}
              className={fieldClass}
            />
          </div>
        </div>

        {Number(depositStr) > 0 && (
          <div className="glass-panel rounded-card p-md space-y-3">
            <span className="text-xs font-bold uppercase tracking-widest text-on-surface-variant">
              {t('create.depositHowTitle')}
            </span>
            <label className="flex items-start gap-3 cursor-pointer">
              <input
                type="radio"
                name="deposit-accept"
                checked={!cashDepositAllowed}
                onChange={() => setCashDepositAllowed(false)}
                className="accent-secondary w-4 h-4 mt-0.5"
              />
              <span className="text-sm text-on-surface leading-snug">
                {t('create.depositCardOnly')}
              </span>
            </label>
            <label className="flex items-start gap-3 cursor-pointer">
              <input
                type="radio"
                name="deposit-accept"
                checked={cashDepositAllowed}
                onChange={() => setCashDepositAllowed(true)}
                className="accent-secondary w-4 h-4 mt-0.5"
              />
              <span className="text-sm text-on-surface leading-snug">
                {t('create.depositAllowCash')}
              </span>
            </label>
            <p className="text-[11px] text-on-surface-variant leading-relaxed">
              {cashDepositAllowed ? t('create.cashDepositHint') : t('create.depositCardOnlyHint')}
            </p>
          </div>
        )}

        <div className="glass-panel rounded-card p-md space-y-3">
          <label className="flex items-start gap-3 cursor-pointer">
            <input
              type="checkbox"
              checked={meetupExtraDocs}
              onChange={(e) => setMeetupExtraDocs(e.currentTarget.checked)}
              className="accent-secondary w-4 h-4 rounded-inner mt-0.5"
            />
            <span className="text-sm text-on-surface leading-snug">
              {t('create.meetupDocsOffer')}
            </span>
          </label>
          {meetupExtraDocs && (
            <input
              value={meetupExtraDocsNote}
              onChange={(e) => setMeetupExtraDocsNote(e.target.value.slice(0, 200))}
              placeholder={t('create.meetupDocsNote')}
              className={fieldClass}
              maxLength={200}
            />
          )}
          <p className="text-[11px] text-on-surface-variant leading-relaxed">
            {t('create.meetupDocsDisclaimer')}
          </p>
        </div>

        <div className="glass-panel rounded-card p-md space-y-3">
          <span className="text-xs font-bold uppercase tracking-widest text-on-surface-variant">{t('create.hourlyTitle')}</span>
          <label className="flex items-center gap-3 cursor-pointer">
            <input
              type="checkbox"
              checked={hourlyEnabled}
              onChange={(e) => setHourlyEnabled(e.currentTarget.checked)}
              className="accent-secondary w-4 h-4 rounded-inner"
            />
            <span className="text-sm text-on-surface">{t('create.hourlyOffer')}</span>
          </label>
          {hourlyEnabled && (
            <div className="space-y-2">
              <label className="block text-[11px] font-bold uppercase tracking-widest text-on-surface-variant">{t('create.hourlyRate')}</label>
              <input
                type="number"
                value={hourlyPriceStr}
                min={1}
                step="any"
                onChange={(e) => setHourlyPriceStr(e.currentTarget.value)}
                className={fieldClass}
              />
            </div>
          )}
        </div>

        <div className="space-y-2">
          <label className="block text-xs font-bold uppercase tracking-widest text-on-surface-variant">{t('create.address')}</label>
          <div className="space-y-2">
            <span className="block text-[11px] font-bold uppercase tracking-widest text-on-surface-variant">{t('create.city')}</span>
            <AddressSuggestInput
              value={city}
              onChange={setCity}
              cityPrefix=""
              placeholder={t('create.citySuggest')}
              inputClassName={fieldClass}
              onPick={(s) => {
                const parts = splitAddressFromGeocodeLabel(s.label)
                if (parts.city) setCity(parts.city)
                void applyCoordsFromMap(s.lat, s.lon)
              }}
              minChars={2}
            />
          </div>
          <div className="space-y-2">
            <span className="block text-[11px] font-bold uppercase tracking-widest text-on-surface-variant">{t('create.streetPlace')}</span>
            <AddressSuggestInput
              value={street}
              onChange={setStreet}
              cityPrefix={city}
              placeholder={t('create.streetPlaceholderRental')}
              inputClassName={fieldClass}
              onPick={(s) => {
                const parts = splitAddressFromGeocodeLabel(s.label)
                const nextCity = parts.city || city
                if (parts.city) setCity(parts.city)
                setStreet(stripLeadingCityRepeats(parts.street || s.label, nextCity))
                void applyCoordsFromMap(s.lat, s.lon)
              }}
              minChars={2}
            />
          </div>
          <div className="grid grid-cols-2 gap-3">
            <input
              value={house}
              onChange={(e) => setHouse(e.target.value)}
              placeholder={t('create.house')}
              className={fieldClass}
            />
            <input
              value={flat}
              onChange={(e) => setFlat(e.target.value)}
              placeholder={t('create.flatOptional')}
              className={fieldClass}
            />
          </div>
          <div className="grid grid-cols-2 gap-3">
            <input
              value={entrance}
              onChange={(e) => setEntrance(e.target.value)}
              placeholder={t('create.entranceOptional')}
              className={fieldClass}
            />
            <input
              value={floor}
              onChange={(e) => setFloor(e.target.value)}
              placeholder={t('create.floorOptional')}
              className={fieldClass}
            />
          </div>
          <input
            value={addressComment}
            onChange={(e) => setAddressComment(e.target.value)}
            placeholder={t('create.commentPlaceholder')}
            className={fieldClass}
          />
        </div>

        <div className="space-y-2">
          <label className="block text-xs font-bold uppercase tracking-widest text-on-surface-variant">{t('create.mapPoint')}</label>
          <p className="text-xs text-on-surface-variant -mt-1">
            {t('create.mapHintCoords')}
          </p>
          <MapPicker
            latitude={latitude}
            longitude={longitude}
            onChange={(lat, lng) => {
              void applyCoordsFromMap(lat, lng)
            }}
            tone="secondary"
          />
          <button
            type="button"
            onClick={() =>
              getCurrentMapPosition({ timeoutMs: 8000 }).then((p) => {
                if (p) void applyCoordsFromMap(p.latitude, p.longitude)
              })
            }
            className="w-full py-2 rounded-card text-xs font-bold uppercase tracking-widest text-secondary border border-secondary/30 bg-secondary/5 active:scale-[0.98]"
          >
            {t('create.useMyLocation')}
          </button>
        </div>

        <div className="glass-panel rounded-card p-md space-y-3">
          <span className="text-xs font-bold uppercase tracking-widest text-on-surface-variant">{t('create.transferMode')}</span>
          <div className="flex gap-2">
            {(['pickup', 'delivery', 'both'] as const).map((mode) => (
              <button
                key={mode}
                type="button"
                onClick={() => setDeliveryMode(mode)}
                className={`flex-1 py-2 rounded-card text-[11px] font-bold uppercase tracking-wider transition leading-tight ${
                  deliveryMode === mode
                    ? 'bg-primary text-on-primary'
                    : 'bg-surface-container-highest text-on-surface-variant'
                }`}
              >
                {mode === 'pickup' ? t('create.pickup') : mode === 'delivery' ? t('create.delivery') : t('create.bothModes')}
              </button>
            ))}
          </div>
          {(deliveryMode === 'delivery' || deliveryMode === 'both') && (
            <div className="space-y-3 pt-1">
              <div className="space-y-2">
                <label className="block text-[11px] font-bold uppercase tracking-widest text-on-surface-variant">
                  {t('create.deliveryCityFeeLabel')}
                </label>
                <input
                  type="number"
                  value={deliveryCityFeeStr}
                  min={0}
                  step="any"
                  onChange={(e) => setDeliveryCityFeeStr(e.currentTarget.value)}
                  className={fieldClass}
                />
              </div>
              <label className="flex items-center gap-3 cursor-pointer">
                <input
                  type="checkbox"
                  checked={outOfCityNegotiated}
                  onChange={(e) => setOutOfCityNegotiated(e.currentTarget.checked)}
                  className="accent-secondary w-4 h-4 rounded-inner"
                />
                <span className="text-sm text-on-surface">{t('create.outOfCity')}</span>
              </label>
            </div>
          )}
        </div>

        <div className="space-y-2">
          <label className="block text-xs font-bold uppercase tracking-widest text-on-surface-variant">
            {t('create.photosVideos')}
          </label>
          <p className="text-[11px] text-on-surface-variant -mt-1">
            {t('create.coverHint')}
          </p>
          {(existingMediaUrls.length > 0 || files.length > 0) && (
            <div className="flex gap-2 overflow-x-auto no-scrollbar pb-1">
              {existingMediaUrls.map((u, idx) => {
                const src = mediaSrcForDisplay(u)
                const isCover = coverSlot === idx
                return (
                  <div
                    key={`e-${u}-${idx}`}
                    className={`relative w-20 h-20 rounded-inner overflow-hidden shrink-0 border bg-surface-container-highest ${
                      isCover ? 'border-secondary ring-2 ring-secondary/50' : 'border-outline-variant/30'
                    }`}
                  >
                    {src ? <img src={src} alt="" className="w-full h-full object-cover" /> : null}
                    <button
                      type="button"
                      onClick={() => setCoverSlot(idx)}
                      className={`absolute bottom-1 left-1 px-1.5 py-0.5 rounded text-[9px] font-bold uppercase tracking-wide ${
                        isCover ? 'bg-secondary text-on-secondary' : 'bg-background/80 text-on-background'
                      }`}
                    >
                      {t('create.coverMain')}
                    </button>
                    <button
                      type="button"
                      onClick={() => setExistingMediaUrls((prev) => prev.filter((_, i) => i !== idx))}
                      className="absolute top-1 right-1 w-6 h-6 rounded-full bg-background/70 text-on-background flex items-center justify-center text-sm leading-none"
                      aria-label={t('create.deletePhoto')}
                    >
                      ×
                    </button>
                  </div>
                )
              })}
              {files.map((f, j) => {
                const idx = existingMediaUrls.length + j
                const isCover = coverSlot === idx
                const prev = filePreviewUrls[j]
                return (
                  <div
                    key={`f-${j}-${f.name}`}
                    className={`relative w-20 h-20 rounded-inner overflow-hidden shrink-0 border bg-surface-container-highest ${
                      isCover ? 'border-secondary ring-2 ring-secondary/50' : 'border-outline-variant/30'
                    }`}
                  >
                    {prev ? <img src={prev} alt="" className="w-full h-full object-cover" /> : null}
                    <button
                      type="button"
                      onClick={() => setCoverSlot(idx)}
                      className={`absolute bottom-1 left-1 px-1.5 py-0.5 rounded text-[9px] font-bold uppercase tracking-wide ${
                        isCover ? 'bg-secondary text-on-secondary' : 'bg-background/80 text-on-background'
                      }`}
                    >
                      {t('create.coverMain')}
                    </button>
                    <button
                      type="button"
                      onClick={() => setFiles((prev) => prev.filter((_, i) => i !== j))}
                      className="absolute top-1 right-1 w-6 h-6 rounded-full bg-background/70 text-on-background flex items-center justify-center text-sm leading-none"
                      aria-label={t('create.deleteFile')}
                    >
                      ×
                    </button>
                  </div>
                )
              })}
            </div>
          )}
          <label className="flex flex-col items-center justify-center gap-2 p-5 rounded-card border-2 border-dashed border-outline-variant/40 bg-surface-container-highest hover:border-secondary/40 cursor-pointer transition-colors">
            <Icon name="cloud_upload" size={32} className="text-secondary" />
            <span className="text-sm font-semibold text-on-surface">
              {files.length ? t('create.filesSelected', { count: files.length }) : t('create.chooseFiles')}
            </span>
            <input
              type="file"
              accept="image/*,video/*"
              multiple
              className="hidden"
              onChange={handleFiles}
            />
          </label>
        </div>

        {payout.ui}

        {error && (
          <div className="rounded-card border border-danger/30 bg-danger/10 p-3 text-sm text-danger">
            {error}
          </div>
        )}

        <GradientButton variant="cta" fullWidth disabled={busy} type="submit">
          {busy ? <Spinner size="xs" /> : (editId ? t('create.save') : republishId ? t('create.republishBtn') : t('create.publishRental'))}
        </GradientButton>
      </form>
    </div>
  )
}
