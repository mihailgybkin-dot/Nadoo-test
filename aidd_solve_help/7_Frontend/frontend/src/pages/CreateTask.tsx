import { useState, useEffect, useCallback, useMemo } from 'react'
import { useNavigate, useSearchParams } from 'react-router-dom'
import { api, type ApiRequestError } from '../auth'
import { Icon } from '../ui/Icon'
import { GradientButton } from '../ui/GradientButton'
import { Spinner } from '../ui/Spinner'
import { ListingPublishGuard } from '../components/ListingPublishGuard'
import { getCurrentMapPosition } from '../lib/nativeGeo'
import { MapPicker } from '../components/map/MapPicker'
import { AddressSuggestInput } from '../components/AddressSuggestInput'
import { parseGeocodeItems, splitAddressFromGeocodeLabel } from '../lib/geocode2gis'
import { mediaSrcForDisplay, mediaUrlsWithPrimaryFirst } from '../lib/rentalPreviewUrl'
import { ensureWalletBalanceAtLeast } from '../lib/walletGuard'

const CATEGORIES = [
  { value: 'repair', emoji: '🔨', label: 'Ремонт' },
  { value: 'driver', emoji: '🚗', label: 'Водитель' },
  { value: 'cleaning', emoji: '🧹', label: 'Уборка' },
  { value: 'moving', emoji: '📦', label: 'Переезд' },
  { value: 'it', emoji: '💻', label: 'IT' },
  { value: 'elderly', emoji: '👴', label: 'Уход' },
  { value: 'garden', emoji: '🌿', label: 'Сад' },
  { value: 'other', emoji: '📋', label: 'Другое' },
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
              ? 'Не удалось загрузить объявление для повторной публикации'
              : 'Не удалось загрузить задание для редактирования',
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

  useEffect(() => {
    if (templateId) return
    void (async () => {
      const pos = await getCurrentMapPosition({ timeoutMs: 8000 })
      if (pos) {
        // Важно: не просто выставить координаты, а ещё и подтянуть адрес reverse-geocode,
        // иначе пользователю кажется, что «адрес не прогрузился».
        void applyCoordsFromMap(pos.latitude, pos.longitude)
      }
    })()
  }, [templateId])

  const applyCoordsFromMap = useCallback(async (lat: number, lng: number) => {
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
      const cap = Math.max(0, 6 - existingMediaUrls.length)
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
          id = setTimeout(() => rej(new Error(`Таймаут: ${label}`)), ms)
        }),
      ])
    } finally {
      if (id) clearTimeout(id)
    }
  }

  const submit = async (e: React.FormEvent) => {
    e.preventDefault()
    if (!title.trim() || !description.trim()) {
      setError('Заполните название и описание задания')
      return
    }
    const reward = Number(rewardStr)
    if (!Number.isFinite(reward) || reward <= 0) {
      setError('Укажите награду больше 0 ₽')
      return
    }
    setError(null)
    setBusy(true)
    try {
      if (!editId) {
        await ensureWalletBalanceAtLeast(reward, 'опубликовать задание')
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
            'загрузка файла',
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
        setError(`Не удалось загрузить фото/видео${extra}`)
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
      const mergedDescription =
        `Название: ${title.trim()}\nКатегория: ${category}\nРежим: ${assignmentMode}\nГород: ${city.trim() || '—'}\nАдрес: ${addr}\nКомментарий к адресу: ${addressComment.trim() || '—'}\n\n${description.trim()}`
      if (editId) {
        await withTimeout(
          api.patch(`/v1/task-listings/${editId}`, {
            description: mergedDescription,
            latitude,
            longitude,
            reward_amount: reward,
            media_urls: mediaOrdered,
            ...(mediaOrdered.length ? { primary_image_url: primaryOut } : {}),
          }),
          30_000,
          'обновление задания',
        )
      } else {
        await withTimeout(
          api.post('/v1/task-listings', {
            description: mergedDescription,
            latitude,
            longitude,
            reward_amount: reward,
            ...(mediaOrdered.length ? { media_urls: mediaOrdered, primary_image_url: primaryOut } : {}),
          }),
          30_000,
          'публикация задания',
        )
      }
      try { sessionStorage.removeItem(draftKey) } catch { /* ignore */ }
      navigate('/app/tasks?tab=mine')
    } catch (err) {
      const e2 = err as ApiRequestError
      setError(e2 instanceof Error ? e2.message : (editId ? 'Не удалось обновить задание' : 'Не удалось создать задание'))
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
          aria-label="Назад"
        >
          <Icon name="arrow_back" size={22} />
        </button>
        <h1 className="headline text-h2 font-extrabold text-on-surface">
          {editId ? 'Редактирование задания' : republishId ? 'Повторная публикация' : 'Новое задание'}
        </h1>
      </div>

      {templateId && !loadedEdit ? (
        <div className="flex flex-col items-center justify-center gap-3 py-16 text-on-surface-variant">
          <Spinner size="md" />
          <p className="text-sm font-medium text-center px-4">
            {republishId ? 'Подгружаем данные прошлого объявления…' : 'Загрузка задания…'}
          </p>
        </div>
      ) : null}

      <form onSubmit={submit} className={`space-y-md ${templateId && !loadedEdit ? 'hidden' : ''}`}>
        {!editId && <ListingPublishGuard />}
        <div className="space-y-2">
          <label className="block text-xs font-bold uppercase tracking-widest text-on-surface-variant">Название</label>
          <input
            value={title}
            onChange={(e) => setTitle(e.target.value)}
            placeholder="Например: Помочь со сборкой шкафа"
            className={fieldClass}
            maxLength={120}
          />
        </div>

        <div className="space-y-2">
          <label className="block text-xs font-bold uppercase tracking-widest text-on-surface-variant">Категория</label>
          <select value={category} onChange={(e) => setCategory(e.currentTarget.value)} className={fieldClass}>
            {CATEGORIES.map((c) => (
              <option key={c.value} value={c.value}>
                {c.emoji} {c.label}
              </option>
            ))}
          </select>
        </div>

        <div className="glass-panel rounded-card p-md space-y-3">
          <span className="text-xs font-bold uppercase tracking-widest text-on-surface-variant">Назначение исполнителя</span>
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
              Первый откликнувшийся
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
              Выбрать исполнителя
            </button>
          </div>
          <p className="text-[11px] text-on-surface-variant leading-relaxed">
            {assignmentMode === 'first'
              ? 'Сделка создаётся сразу для первого откликнувшегося.'
              : 'Исполнители откликаются, вы выбираете одного в списке откликов.'}
          </p>
        </div>

        <div className="space-y-2">
          <label className="block text-xs font-bold uppercase tracking-widest text-on-surface-variant">Описание</label>
          <textarea
            value={description}
            onChange={(e) => setDescription(e.target.value)}
            placeholder="Что нужно сделать, когда, что важно учесть..."
            rows={4}
            className={`${fieldClass} resize-none`}
          />
        </div>

        <div className="grid grid-cols-2 gap-3">
          <div className="space-y-2">
            <label className="block text-xs font-bold uppercase tracking-widest text-on-surface-variant">Награда, ₽</label>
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

        <div className="space-y-2">
          <label className="block text-xs font-bold uppercase tracking-widest text-on-surface-variant">Адрес</label>
          <div className="space-y-2">
            <span className="block text-[11px] font-bold uppercase tracking-widest text-on-surface-variant">Город</span>
            <AddressSuggestInput
              value={city}
              onChange={setCity}
              cityPrefix=""
              placeholder="Начните ввод — подсказки из 2GIS"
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
            <span className="block text-[11px] font-bold uppercase tracking-widest text-on-surface-variant">Улица и место</span>
            <AddressSuggestInput
              value={street}
              onChange={setStreet}
              cityPrefix={city}
              placeholder="Улица, ориентир…"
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
              placeholder="Дом"
              className={fieldClass}
            />
            <input
              value={flat}
              onChange={(e) => setFlat(e.target.value)}
              placeholder="Квартира (необязательно)"
              className={fieldClass}
            />
          </div>
          <div className="grid grid-cols-2 gap-3">
            <input
              value={entrance}
              onChange={(e) => setEntrance(e.target.value)}
              placeholder="Подъезд (необязательно)"
              className={fieldClass}
            />
            <input
              value={floor}
              onChange={(e) => setFloor(e.target.value)}
              placeholder="Этаж (необязательно)"
              className={fieldClass}
            />
          </div>
          <input
            value={addressComment}
            onChange={(e) => setAddressComment(e.target.value)}
            placeholder="Комментарий (домофон, ориентир…)"
            className={fieldClass}
          />
        </div>

        <div className="space-y-2">
          <label className="block text-xs font-bold uppercase tracking-widest text-on-surface-variant">Точка на карте</label>
          <p className="text-xs text-on-surface-variant -mt-1">Нажмите на карту, чтобы уточнить место; адрес подставится из геокодера.</p>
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
            Использовать моё местоположение
          </button>
        </div>

        <div className="space-y-2">
          <label className="block text-xs font-bold uppercase tracking-widest text-on-surface-variant">Фото / видео (до 6)</label>
          <p className="text-[11px] text-on-surface-variant -mt-1">
            Нажмите «Главная» на миниатюре, чтобы выбрать обложку объявления.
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
                      Главная
                    </button>
                    <button
                      type="button"
                      onClick={() => setExistingMediaUrls((prev) => prev.filter((_, i) => i !== idx))}
                      className="absolute top-1 right-1 w-6 h-6 rounded-full bg-background/70 text-on-background flex items-center justify-center text-sm leading-none"
                      aria-label="Удалить фото"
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
                      Главная
                    </button>
                    <button
                      type="button"
                      onClick={() => setFiles((prev) => prev.filter((_, i) => i !== j))}
                      className="absolute top-1 right-1 w-6 h-6 rounded-full bg-background/70 text-on-background flex items-center justify-center text-sm leading-none"
                      aria-label="Удалить файл"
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
                ? `${existingMediaUrls.length + files.length} файл(ов) выбрано`
                : 'Выбрать файлы'}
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

        {error && (
          <div className="rounded-card border border-danger/30 bg-danger/10 p-3 text-sm text-danger">
            {error}
          </div>
        )}

        <GradientButton variant="cta" fullWidth disabled={busy || (!!templateId && !loadedEdit)} type="submit">
          {busy ? <Spinner size="xs" /> : (editId ? 'Сохранить изменения' : 'Опубликовать задание')}
        </GradientButton>
      </form>
    </div>
  )
}
