import { useState, useEffect, useCallback, useMemo, useRef } from 'react'
import { Link, useNavigate, useSearchParams } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { api, type ApiRequestError } from '../auth'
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
import { mediaSrcForDisplay, mediaUrlsWithPrimaryFirst, MAX_LISTING_MEDIA } from '../lib/rentalPreviewUrl'
import { submitPaygineAutoPost } from '../lib/paygineAutoPost'
import { taskPayQuote } from '../lib/paygineEconomics'
import { isNspkQrPayloadUrl, nspkQrImageUrl } from '../lib/sbpPayUrl'
import {
  payMethodFromPrimaryWallet,
  type WalletPrimaryCardDto,
} from '../lib/walletPrimaryPayMethod'

const CATEGORIES = [
  { value: 'repair', emoji: '🔨', labelKey: 'categories.repair' },
  { value: 'driver', emoji: '🚗', labelKey: 'categories.driver' },
  { value: 'cleaning', emoji: '🧹', labelKey: 'categories.cleaning' },
  { value: 'moving', emoji: '📦', labelKey: 'categories.moving' },
  { value: 'it', emoji: '💻', labelKey: 'task.catIT' },
  { value: 'elderly', emoji: '👴', labelKey: 'categories.elderly' },
  { value: 'garden', emoji: '🌿', labelKey: 'categories.garden' },
  { value: 'other', emoji: '📋', labelKey: 'categories.other' },
]

const fieldClass =
  'w-full bg-surface-container-highest text-on-surface border border-outline-variant/40 rounded-card px-3 py-3 text-sm placeholder:text-on-surface-variant/50 focus:outline-none focus:ring-2 focus:ring-primary/40 focus:border-primary'

type EditTaskPayload = {
  id: string
  customer_id: string
  description: string
  latitude: number
  longitude: number
  reward_amount: number
  media_urls?: string[] | null
  primary_image_url?: string | null
  due_at?: string | null
  child_friendly?: boolean
  min_age?: number | null
}

function parseField(description: string, key: string): string {
  const m = description.match(new RegExp(`(^|\\n)${key}: ([^\\n]+)`))
  return (m?.[2] ?? '').trim()
}

function cleanUserDescription(description: string): string {
  return (description || '')
    .replace(/^Название: .+\n/gm, '')
    .replace(/^Категория: .+\n/gm, '')
    .replace(/^Режим: .+\n/gm, '')
    .replace(/^Город: .+\n/gm, '')
    .replace(/^Адрес: .+\n/gm, '')
    .replace(/^Дом: .+\n/gm, '')
    .replace(/^Квартира: .+\n/gm, '')
    .replace(/^Подъезд: .+\n/gm, '')
    .replace(/^Этаж: .+\n/gm, '')
    .replace(/^Домофон: .+\n/gm, '')
    .replace(/^Когда: .+\n/gm, '')
    .replace(/^Комментарий к адресу: .+\n/gm, '')
    .trim()
}

export default function CreateTask({ editId = null }: { editId?: string | null }) {
  const { t: tr } = useTranslation()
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
  const [assignmentMode, setAssignmentMode] = useState<'first' | 'choose'>('first')
  const [rewardStr, setRewardStr] = useState<string>('500')
  /** Как в аренде: по умолчанию карта; СБП — явным выбором. */
  const [payMethod, setPayMethod] = useState<'sbp' | 'card'>('card')
  const [primaryCardLast4, setPrimaryCardLast4] = useState<string | null>(null)
  const [sbpQrUrl, setSbpQrUrl] = useState<string | null>(null)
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
  /** Индекс главного фото: сначала existingMediaUrls, затем новые files */
  const [coverSlot, setCoverSlot] = useState(0)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const [loadedEdit, setLoadedEdit] = useState(false)
  const payout = usePayoutMethodPicker({
    required: !editId,
    onError: (msg) => setError(msg),
  })

  useEffect(() => {
    let cancelled = false
    ;(async () => {
      try {
        const [c, cardsRes] = await Promise.all([
          api.get<WalletPrimaryCardDto>('/v1/wallet/card'),
          api.get<{ cards?: Array<{ kind?: string; last4?: string; is_primary?: boolean }> }>('/v1/wallet/cards')
            .catch(() => ({ cards: [] as Array<{ kind?: string; last4?: string; is_primary?: boolean }> })),
        ])
        if (cancelled) return
        const cardRows = (cardsRes?.cards ?? []).filter((x) => (x.kind ?? 'card') !== 'sbp')
        const primaryCard = cardRows.find((x) => x.is_primary) ?? cardRows[0]
        const next = payMethodFromPrimaryWallet(c, primaryCard?.last4)
        setPrimaryCardLast4(next.cardLast4)
        setPayMethod(next.payMethod)
      } catch {
        if (!cancelled) {
          setPrimaryCardLast4(null)
          setPayMethod('sbp')
        }
      }
    })()
    return () => {
      cancelled = true
    }
  }, [])

  const draftKey = useMemo(() => {
    if (editId) return `nadoo_draft_edit_task_${editId}`
    if (republishId) return `nadoo_draft_republish_task_${republishId}`
    return 'nadoo_draft_create_task_v1'
  }, [editId, republishId])
  const persistDraft = useCallback(() => {
    try {
      const payload = {
        title,
        description,
        category,
        assignmentMode,
        rewardStr,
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
    description,
    assignmentMode,
    draftKey,
    entrance,
    flat,
    floor,
    house,
    latitude,
    longitude,
    rewardStr,
    street,
    title,
  ])

  useEffect(() => {
    if (templateId) return
    try {
      const raw = sessionStorage.getItem(draftKey)
      if (!raw) return
      const d = JSON.parse(raw) as Partial<Record<string, unknown>>
      if (typeof d.title === 'string') setTitle(d.title)
      if (typeof d.description === 'string') setDescription(d.description)
      if (typeof d.category === 'string') setCategory(d.category)
      if (typeof d.assignmentMode === 'string' && (d.assignmentMode === 'first' || d.assignmentMode === 'choose')) {
        setAssignmentMode(d.assignmentMode)
      }
      if (typeof d.rewardStr === 'string') setRewardStr(d.rewardStr)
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
  }, [templateId, draftKey])

  // Черновик живёт пока не обновили страницу (F5) / не закрыли вкладку.
  useEffect(() => {
    const clear = () => {
      try { sessionStorage.removeItem(draftKey) } catch { /* ignore */ }
    }
    window.addEventListener('beforeunload', clear)
    return () => window.removeEventListener('beforeunload', clear)
  }, [draftKey])

  useEffect(() => {
    if (!templateId) return
    if (loadedEdit) return
    void (async () => {
      try {
        const t = await api.get<EditTaskPayload>(`/v1/task-listings/${templateId}`)
        const title0 = parseField(t.description, 'Название')
        const category0 = parseField(t.description, 'Категория') || 'other'
        const mode0 = parseField(t.description, 'Режим')
        const city0 = parseField(t.description, 'Город')
        const addr0 = parseField(t.description, 'Адрес')
        const comment0 = parseField(t.description, 'Комментарий к адресу')
        const house0 = parseField(t.description, 'Дом')
        const flat0 = parseField(t.description, 'Квартира')
        const entrance0 = parseField(t.description, 'Подъезд')
        const floor0 = parseField(t.description, 'Этаж')
        setTitle(title0)
        setCategory(CATEGORIES.some((c) => c.value === category0) ? category0 : 'other')
        if (mode0 === 'choose' || mode0 === 'first') setAssignmentMode(mode0)
        setCity(city0)
        // На входе address был собран как строка; кладём в street как «основную строку», пользователь при желании уточнит поля.
        setStreet(addr0)
        if (house0) setHouse(house0)
        if (flat0) setFlat(flat0)
        if (entrance0) setEntrance(entrance0)
        if (floor0) setFloor(floor0)
        setAddressComment(comment0 === '—' ? '' : comment0)
        setDescription(cleanUserDescription(t.description))
        setRewardStr(String(t.reward_amount ?? 0))
        setLatitude(Number(t.latitude))
        setLongitude(Number(t.longitude))
        let urls = Array.isArray(t.media_urls) ? t.media_urls.filter(Boolean) : []
        const primary = (t.primary_image_url ?? '').trim()
        if (primary && urls.length > 0) {
          urls = mediaUrlsWithPrimaryFirst(urls, primary)
        }
        setExistingMediaUrls(urls)
        setCoverSlot(0)
      } catch (e) {
        setError(
          e instanceof Error
            ? e.message
            : republishId
              ? tr('create.loadRepublishFail')
              : tr('create.loadTaskEditFail'),
        )
      } finally {
        setLoadedEdit(true)
      }
    })()
  }, [templateId, loadedEdit, republishId])

  useEffect(() => {
    const id = window.setTimeout(persistDraft, 300)
    return () => window.clearTimeout(id)
  }, [persistDraft])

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
      /* ignore */
    }
  }, [])

  useEffect(() => {
    if (templateId) return
    void (async () => {
      const pos = await getCurrentMapPosition({ timeoutMs: 8000 })
      if (pos && !addressPinnedRef.current) {
        void applyCoordsFromMap(pos.latitude, pos.longitude, { fromGps: true })
      }
    })()
  }, [templateId, applyCoordsFromMap])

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
    // чтобы можно было выбрать те же файлы повторно
    e.currentTarget.value = ''
  }

  const withTimeout = async <T,>(p: Promise<T>, ms: number, label: string): Promise<T> => {
    let id: ReturnType<typeof setTimeout> | null = null
    try {
      return await Promise.race([
        p,
        new Promise<T>((_, rej) => {
          id = setTimeout(() => rej(new Error(tr('create.timeout', { label }))), ms)
        }),
      ])
    } finally {
      if (id) clearTimeout(id)
    }
  }

  const submit = async (e: React.FormEvent) => {
    e.preventDefault()
    if (!title.trim() || !description.trim()) {
      setError(tr('create.fillTitleDescTask'))
      return
    }
    const reward = Number(rewardStr)
    if (!Number.isFinite(reward) || reward <= 0) {
      setError(tr('create.rewardRequired'))
      return
    }
    setError(null)
    setSbpQrUrl(null)
    setBusy(true)
    try {
      if (!(await payout.ensurePrimary())) {
        return
      }
      if (payMethod === 'card' && !primaryCardLast4) {
        setError(tr('rental.payCardNeedBind'))
        return
      }
      if (!editId) {
        const charge = taskPayQuote(reward, payMethod === 'card')
        const net = Math.round(reward * 0.9)
        const feeOk = window.confirm(
          `С карты/СБП будет списано около ${charge.toLocaleString('ru-RU')} ₽ (вознаграждение + комиссия платформы и банка). Исполнитель получит около ${net.toLocaleString('ru-RU')} ₽. Опубликовать задание?`,
        )
        if (!feeOk) {
          setBusy(false)
          return
        }
      }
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
            tr('create.uploadingFile'),
          )
          if (up && up.url) media_urls.push(up.url)
        } catch (uErr) {
          /* медиа — не блокирующее: показываем как warning, продолжаем без него */
          uploadErrors.push(uErr instanceof Error ? uErr.message : String(uErr))
          console.warn('Upload skipped:', uErr)
        }
      }
      if (files.length > 0 && media_urls.length === prevMediaCount) {
        const extra = uploadErrors.length ? ` (${uploadErrors[0]})` : ''
        setError(`${tr('create.uploadMediaFail')}${extra}`)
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
      const addressFull = [city.trim(), tail].filter(Boolean).join(', ').trim()
      const addr = addressFull || '—'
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
        /* текущий пин */
      }
      const mergedDescription =
        `Название: ${title.trim()}\nКатегория: ${category}\nРежим: ${assignmentMode}\nГород: ${city.trim() || '—'}\nАдрес: ${addr}\nКомментарий к адресу: ${addressComment.trim() || '—'}\n\n${description.trim()}`
      if (editId) {
        await withTimeout(
          api.patch(`/v1/task-listings/${editId}`, {
            description: mergedDescription,
            latitude: pinLat,
            longitude: pinLon,
            reward_amount: reward,
            media_urls: mediaOrdered,
            ...(mediaOrdered.length ? { primary_image_url: primaryOut } : {}),
          }),
          30_000,
          tr('create.updatingTask'),
        )
      } else {
        const created = await withTimeout(
          api.post<{
            confirmation_url?: string
            paygine_auto_post?: { action?: string; fields?: Record<string, string> }
            charged?: boolean
          }>('/v1/task-listings', {
            description: mergedDescription,
            latitude: pinLat,
            longitude: pinLon,
            reward_amount: reward,
            pay_method: payMethod,
            ...(mediaOrdered.length ? { media_urls: mediaOrdered, primary_image_url: primaryOut } : {}),
          }),
          30_000,
          tr('create.publishingTask'),
        )
        try { sessionStorage.removeItem(draftKey) } catch { /* ignore */ }
        if (created?.charged) {
          navigate('/app/tasks?tab=mine')
          return
        }
        if (submitPaygineAutoPost(created?.paygine_auto_post)) {
          return
        }
        if (created?.confirmation_url) {
          if (isNspkQrPayloadUrl(created.confirmation_url)) {
            setSbpQrUrl(created.confirmation_url)
            return
          }
          window.location.href = created.confirmation_url
          return
        }
      }
      try { sessionStorage.removeItem(draftKey) } catch { /* ignore */ }
      navigate('/app/tasks?tab=mine')
    } catch (err) {
      const e2 = err as ApiRequestError
      setError(e2 instanceof Error ? e2.message : (editId ? tr('create.updateTaskFail') : tr('create.createTaskFail')))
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
          className="w-10 h-10 rounded-full flex items-center justify-center text-primary"
          aria-label={tr('create.back')}
        >
          <Icon name="arrow_back" size={22} />
        </button>
        <h1 className="headline text-h2 font-extrabold text-on-surface">
          {editId ? tr('create.editTask') : republishId ? tr('create.republish') : tr('create.newTask')}
        </h1>
      </div>

      {templateId && !loadedEdit ? (
        <div className="flex flex-col items-center justify-center gap-3 py-16 text-on-surface-variant">
          <Spinner size="md" />
          <p className="text-sm font-medium text-center px-4">
            {republishId ? tr('create.loadingPast') : tr('create.loadingTask')}
          </p>
        </div>
      ) : null}

      <form onSubmit={submit} className={`space-y-md ${templateId && !loadedEdit ? 'hidden' : ''}`}>
        {!editId && <ListingPublishGuard />}
        <div className="space-y-2">
          <label className="block text-xs font-bold uppercase tracking-widest text-on-surface-variant">{tr('create.title')}</label>
          <input
            value={title}
            onChange={(e) => setTitle(e.target.value)}
            placeholder={tr('create.titlePlaceholderTask')}
            className={fieldClass}
            maxLength={120}
          />
        </div>

        <div className="space-y-2">
          <label className="block text-xs font-bold uppercase tracking-widest text-on-surface-variant">{tr('create.category')}</label>
          <select value={category} onChange={(e) => setCategory(e.currentTarget.value)} className={fieldClass}>
            {CATEGORIES.map((c) => (
              <option key={c.value} value={c.value}>
                {c.emoji} {tr(c.labelKey)}
              </option>
            ))}
          </select>
        </div>

        <div className="glass-panel rounded-card p-md space-y-3">
          <span className="text-xs font-bold uppercase tracking-widest text-on-surface-variant">{tr('create.assignmentMode')}</span>
          <div className="flex gap-2">
            <button
              type="button"
              onClick={() => setAssignmentMode('first')}
              className={`flex-1 py-2 rounded-card text-[11px] font-bold uppercase tracking-wider transition leading-tight ${
                assignmentMode === 'first'
                  ? 'bg-primary text-on-primary'
                  : 'bg-surface-container-highest text-on-surface-variant'
              }`}
            >
              {tr('create.modeFirstBtn')}
            </button>
            <button
              type="button"
              onClick={() => setAssignmentMode('choose')}
              className={`flex-1 py-2 rounded-card text-[11px] font-bold uppercase tracking-wider transition leading-tight ${
                assignmentMode === 'choose'
                  ? 'bg-primary text-on-primary'
                  : 'bg-surface-container-highest text-on-surface-variant'
              }`}
            >
              {tr('create.modeSelectBtn')}
            </button>
          </div>
          <p className="text-[11px] text-on-surface-variant leading-relaxed">
            {assignmentMode === 'first'
              ? tr('create.modeFirst')
              : tr('create.modeSelect')}
          </p>
        </div>

        <div className="space-y-2">
          <label className="block text-xs font-bold uppercase tracking-widest text-on-surface-variant">{tr('create.description')}</label>
          <textarea
            value={description}
            onChange={(e) => setDescription(e.target.value)}
            placeholder={tr('create.descPlaceholderTask')}
            rows={4}
            className={`${fieldClass} resize-none`}
          />
        </div>

        <div className="grid grid-cols-2 gap-3">
          <div className="space-y-2">
            <label className="block text-xs font-bold uppercase tracking-widest text-on-surface-variant">{tr('create.rewardLabel')}</label>
            <input
              type="number"
              value={rewardStr}
              min={0}
              step={50}
              onChange={(e) => setRewardStr(e.currentTarget.value)}
              className={fieldClass}
            />
          </div>
        </div>
        {!editId && (
          <PayChoice
            reward={Number(String(rewardStr).replace(',', '.')) || 0}
            payMethod={payMethod}
            onChange={setPayMethod}
            quote={taskPayQuote}
            cardLast4={primaryCardLast4}
          />
        )}

        <div className="space-y-2">
          <label className="block text-xs font-bold uppercase tracking-widest text-on-surface-variant">{tr('create.address')}</label>
          <div className="space-y-2">
            <span className="block text-[11px] font-bold uppercase tracking-widest text-on-surface-variant">{tr('create.city')}</span>
            <AddressSuggestInput
              value={city}
              onChange={setCity}
              cityPrefix=""
              placeholder={tr('create.citySuggest')}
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
            <span className="block text-[11px] font-bold uppercase tracking-widest text-on-surface-variant">{tr('create.streetPlace')}</span>
            <AddressSuggestInput
              value={street}
              onChange={setStreet}
              cityPrefix={city}
              placeholder={tr('create.streetPlaceholderTask')}
              inputClassName={fieldClass}
              onPick={(s) => {
                const parts = splitAddressFromGeocodeLabel(s.label)
                if (parts.city) setCity(parts.city)
                setStreet(parts.street || s.label)
                void applyCoordsFromMap(s.lat, s.lon)
              }}
              minChars={2}
            />
          </div>
          <div className="grid grid-cols-2 gap-3">
            <input
              value={house}
              onChange={(e) => setHouse(e.target.value)}
              placeholder={tr('create.house')}
              className={fieldClass}
            />
            <input
              value={flat}
              onChange={(e) => setFlat(e.target.value)}
              placeholder={tr('create.flatOptional')}
              className={fieldClass}
            />
          </div>
          <div className="grid grid-cols-2 gap-3">
            <input
              value={entrance}
              onChange={(e) => setEntrance(e.target.value)}
              placeholder={tr('create.entranceOptional')}
              className={fieldClass}
            />
            <input
              value={floor}
              onChange={(e) => setFloor(e.target.value)}
              placeholder={tr('create.floorOptional')}
              className={fieldClass}
            />
          </div>
          <input
            value={addressComment}
            onChange={(e) => setAddressComment(e.target.value)}
            placeholder={tr('create.commentPlaceholder')}
            className={fieldClass}
          />
        </div>

        <div className="space-y-2">
          <label className="block text-xs font-bold uppercase tracking-widest text-on-surface-variant">{tr('create.mapPoint')}</label>
          <p className="text-xs text-on-surface-variant -mt-1">{tr('create.mapHint')}</p>
          <MapPicker
            latitude={latitude}
            longitude={longitude}
            onChange={(lat, lng) => {
              void applyCoordsFromMap(lat, lng)
            }}
            tone="primary"
          />
          <button
            type="button"
            onClick={() =>
              getCurrentMapPosition({ timeoutMs: 8000 }).then((p) => {
                if (p) void applyCoordsFromMap(p.latitude, p.longitude)
              })
            }
            className="w-full py-2 rounded-card text-xs font-bold uppercase tracking-widest text-primary border border-primary/30 bg-primary/5 active:scale-[0.98]"
          >
            {tr('create.useMyLocation')}
          </button>
        </div>

        <div className="space-y-2">
          <label className="block text-xs font-bold uppercase tracking-widest text-on-surface-variant">{tr('create.photosVideos')}</label>
          <p className="text-[11px] text-on-surface-variant -mt-1">
            {tr('create.coverHint')}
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
                      isCover ? 'border-primary ring-2 ring-primary/50' : 'border-outline-variant/30'
                    }`}
                  >
                    {src ? <img src={src} alt="" className="w-full h-full object-cover" /> : null}
                    <button
                      type="button"
                      onClick={() => setCoverSlot(idx)}
                      className={`absolute bottom-1 left-1 px-1.5 py-0.5 rounded text-[9px] font-bold uppercase tracking-wide ${
                        isCover ? 'bg-primary text-on-primary' : 'bg-background/80 text-on-background'
                      }`}
                    >
                      {tr('create.coverMain')}
                    </button>
                    <button
                      type="button"
                      onClick={() => setExistingMediaUrls((prev) => prev.filter((_, i) => i !== idx))}
                      className="absolute top-1 right-1 w-6 h-6 rounded-full bg-background/70 text-on-background flex items-center justify-center text-sm leading-none"
                      aria-label={tr('create.deletePhoto')}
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
                      isCover ? 'border-primary ring-2 ring-primary/50' : 'border-outline-variant/30'
                    }`}
                  >
                    {prev ? <img src={prev} alt="" className="w-full h-full object-cover" /> : null}
                    <button
                      type="button"
                      onClick={() => setCoverSlot(idx)}
                      className={`absolute bottom-1 left-1 px-1.5 py-0.5 rounded text-[9px] font-bold uppercase tracking-wide ${
                        isCover ? 'bg-primary text-on-primary' : 'bg-background/80 text-on-background'
                      }`}
                    >
                      {tr('create.coverMain')}
                    </button>
                    <button
                      type="button"
                      onClick={() => setFiles((prev) => prev.filter((_, i) => i !== j))}
                      className="absolute top-1 right-1 w-6 h-6 rounded-full bg-background/70 text-on-background flex items-center justify-center text-sm leading-none"
                      aria-label={tr('create.deleteFile')}
                    >
                      ×
                    </button>
                  </div>
                )
              })}
            </div>
          )}
          <label className="flex flex-col items-center justify-center gap-2 p-5 rounded-card border-2 border-dashed border-outline-variant/40 bg-surface-container-highest hover:border-primary/40 cursor-pointer transition-colors">
            <Icon name="cloud_upload" size={32} className="text-primary" />
            <span className="text-sm font-semibold text-on-surface">
              {existingMediaUrls.length + files.length
                ? tr('create.filesSelected', { count: existingMediaUrls.length + files.length })
                : tr('create.chooseFiles')}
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

        {sbpQrUrl && (
          <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/60 p-4">
            <div className="w-full max-w-sm rounded-2xl bg-surface-container-highest p-5 space-y-4 shadow-xl">
              <h2 className="text-lg font-extrabold text-on-surface">Оплата СБП</h2>
              <p className="text-sm text-on-surface-variant leading-relaxed">
                Отсканируйте QR в приложении банка. Это не страница карты — вы выбрали СБП.
              </p>
              <img
                src={nspkQrImageUrl(sbpQrUrl)}
                alt="QR СБП"
                className="mx-auto w-[280px] h-[280px] rounded-lg bg-white p-2"
              />
              <button
                type="button"
                className="w-full py-3 rounded-card text-sm font-bold bg-primary text-on-primary"
                onClick={() => {
                  setSbpQrUrl(null)
                  navigate('/app/tasks?tab=mine')
                }}
              >
                Готово — к моим заданиям
              </button>
              <button
                type="button"
                className="w-full py-2 text-xs font-bold text-on-surface-variant"
                onClick={() => setSbpQrUrl(null)}
              >
                Закрыть
              </button>
            </div>
          </div>
        )}

        {error && (
          <div className="rounded-card border border-danger/30 bg-danger/10 p-3 text-sm text-danger">
            {error}
          </div>
        )}

        <GradientButton variant="cta" fullWidth disabled={busy || (!!templateId && !loadedEdit)} type="submit">
          {busy ? <Spinner size="xs" /> : (editId ? tr('create.saveChanges') : tr('create.publishTask'))}
        </GradientButton>
      </form>
    </div>
  )
}

function PayChoice({
  reward,
  payMethod,
  onChange: _onChange,
  quote,
  cardLast4,
}: {
  reward: number
  payMethod: 'sbp' | 'card'
  onChange: (m: 'sbp' | 'card') => void
  quote: (amount: number, card: boolean) => number
  cardLast4: string | null
}) {
  const sbp = quote(reward, false)
  const card = quote(reward, true)
  return (
    <div className="space-y-2">
      <p className="text-xs text-on-surface-variant leading-relaxed">
        Исполнитель получит {Math.round(reward * 0.9).toLocaleString('ru-RU')} ₽. В сумме уже комиссия банка и налог.
        {cardLast4
          ? ` Спишем с карты ····${cardLast4}.`
          : ' По карте нужна привязка в кошельке; СБП — отдельный выбор ниже.'}
      </p>
      {payMethod === 'card' ? (
        <div className="space-y-2">
          <div className="flex items-center gap-3 rounded-xl border border-secondary/50 p-3">
            <span className="w-4 h-4 rounded-full border-2 border-secondary flex items-center justify-center shrink-0">
              <span className="w-2 h-2 rounded-full bg-secondary" />
            </span>
            <span className="text-sm font-bold">
              Карта — {card.toLocaleString('ru-RU')} ₽
              {cardLast4 ? ` ····${cardLast4}` : ''}
            </span>
          </div>
          {!cardLast4 && (
            <Link
              to="/app/wallet"
              className="inline-flex w-full items-center justify-center rounded-xl border border-secondary/40 bg-secondary/10 px-3 py-2.5 text-sm font-bold text-secondary"
            >
              Привязать способ оплаты
            </Link>
          )}
        </div>
      ) : (
        <div className="flex items-center gap-3 rounded-xl border border-secondary/50 p-3">
          <span className="w-4 h-4 rounded-full border-2 border-secondary flex items-center justify-center shrink-0">
            <span className="w-2 h-2 rounded-full bg-secondary" />
          </span>
          <span className="text-sm font-bold">СБП — {sbp.toLocaleString('ru-RU')} ₽</span>
        </div>
      )}
    </div>
  )
}
