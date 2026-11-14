import { resolveApiBaseUrl } from '../auth'

/** Поля превью из API (snake_case и возможный camelCase от прокси/клиента). */
export type RentalPreviewFields = {
  primary_image_url?: string | null
  primaryImageUrl?: string | null
}

export type ListingPreviewFields = RentalPreviewFields & {
  media_urls?: string[] | null
}

export function rentalPreviewUrl(r: RentalPreviewFields): string | undefined {
  const u = r.primary_image_url ?? r.primaryImageUrl
  return u?.trim() ? u.trim() : undefined
}

/** primary_image_url, иначе первый подходящий URL из media_urls (как на бэкенде effectivePrimaryImageUrl). */
export function listingPreviewUrl(r: ListingPreviewFields): string | undefined {
  const direct = rentalPreviewUrl(r)
  if (direct) return direct
  const urls = r.media_urls
  if (!urls?.length) return undefined
  for (const u of urls) {
    const t = u?.trim()
    if (!t) continue
    if (t.toLowerCase().startsWith('data:image/')) return t
    if (t.startsWith('http://') || t.startsWith('https://')) return t
    if (t.startsWith('/v1/uploads/')) return t
  }
  return undefined
}

/**
 * Для <img src>: в production fetch API идёт на :8080, а относительный /v1/uploads/... иначе
 * резолвится с :3000 и может не совпасть с тем, откуда реально отдаётся файл.
 */
export function mediaSrcForDisplay(url: string | undefined | null): string | undefined {
  if (url == null || typeof url !== 'string') return undefined
  const u = url.trim()
  if (!u) return undefined
  if (u.startsWith('data:') || u.startsWith('http://') || u.startsWith('https://')) return u
  const base = resolveApiBaseUrl()
  if (base && u.startsWith('/v1/')) return `${base}${u}`
  return u
}

/** Максимум фото/видео в объявлении и на актах сделки. */
export const MAX_LISTING_MEDIA = 10

/**
 * Текст для карточки: настоящее описание, а не служебная строка «Категория: …».
 */
export function listingPublicBlurb(description?: string | null): string {
  if (!description) return ''
  const blocks = description.split(/\n\s*\n/).map((b) => b.trim()).filter(Boolean)
  const last = blocks[blocks.length - 1] ?? ''
  if (last && !/^Категория:\s/i.test(last)) {
    const line = last.split('\n').find((l) => l.trim() && !/^\S+:\s/.test(l.trim()))
    if (line?.trim()) return line.trim()
    if (!last.includes(':')) return last.split('\n')[0].trim()
  }
  const line = description.split('\n').find((l) => {
    const t = l.trim()
    return t && !/^\S+:\s/.test(t)
  })
  return line?.trim() ?? ''
}
function uploadStorageKey(u: string): string {
  const t = u.trim()
  const i = t.indexOf('/v1/uploads/')
  if (i >= 0) return t.slice(i)
  return t
}

/**
 * Ставит обложку первой в списке — тогда и старый бэкенд (только «первое фото»), и карточки по порядку
 * показывают выбранное главное изображение.
 */
export function mediaUrlsWithPrimaryFirst(urls: string[], primaryUrl: string | undefined): string[] {
  if (!urls.length) return urls
  const want = primaryUrl?.trim()
  let idx = 0
  if (want) {
    const key = uploadStorageKey(want)
    const found = urls.findIndex((u) => {
      const t = u?.trim()
      if (!t) return false
      return t === want || uploadStorageKey(t) === key
    })
    if (found >= 0) idx = found
  }
  if (idx <= 0) return [...urls]
  const chosen = urls[idx]
  return [chosen, ...urls.slice(0, idx), ...urls.slice(idx + 1)]
}
