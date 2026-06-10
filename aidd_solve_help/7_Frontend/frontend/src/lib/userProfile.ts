import { api, resolveApiBaseUrl } from '../auth'

export type UserProfile = {
  id: string
  first_name: string
  last_name: string
  display_name: string
  /** Публичный URL (`/v1/uploads/…`) или data URL */
  avatar_url?: string | null
  /** not_verified | verified | oauth_google и др. */
  verification_status?: string
  verification_level?: number
  rating_avg?: number | null
  rating_count?: number
  child_mascot?: string | null
  gender?: string | null
}

/** Отображение загрузок API на том же хосте или с префиксом `VITE_API_BASE_URL` (Capacitor). */
export function mediaUrlForApp(pathOrUrl: string | null | undefined): string | null {
  if (!pathOrUrl?.trim()) return null
  const s = pathOrUrl.trim()
  if (s.startsWith('data:') || s.startsWith('http://') || s.startsWith('https://')) return s
  const base = resolveApiBaseUrl()
  if (s.startsWith('/v1/') && base) return `${base}${s}`
  return s
}

/**
 * Абсолютный URL для `<img src>` (прокси :3000 / Vite / Capacitor с отдельным API).
 * Для путей `/v1/uploads/…` подставляет origin или `VITE_API_BASE_URL`.
 */
export function resolveAvatarImgSrc(pathOrUrl: string | null | undefined): string | null {
  if (!pathOrUrl?.trim()) return null
  const s = pathOrUrl.trim()
  if (s.startsWith('data:') || s.startsWith('http://') || s.startsWith('https://')) return s
  if (s.startsWith('/v1/')) {
    const base = resolveApiBaseUrl().replace(/\/$/, '')
    if (base) return `${base}${s}`
    if (typeof window !== 'undefined') return `${window.location.origin}${s}`
    return s
  }
  return s
}

function heroImageUrl(mascot: string | null | undefined): string | null {
  const m = (mascot ?? '').trim().toLowerCase()
  if (!m || !/^[a-z_]+$/.test(m)) return null
  return `/heroes/${m}.png`
}

/** Инициалы для аватара без фото. */
/** Пользователь прошёл верификацию уровня 2 (профессиональный доступ). */
export function isVerificationVerified(
  status: string | null | undefined,
  level?: number | null,
): boolean {
  if ((level ?? 0) >= 2) return true
  return (status ?? '').toLowerCase() === 'verified'
}

export function profileInitials(p: Pick<UserProfile, 'first_name' | 'last_name' | 'display_name'>): string {
  const fn = (p.first_name ?? '').trim()
  const ln = (p.last_name ?? '').trim()
  if (fn || ln) return `${fn.charAt(0)}${ln.charAt(0)}`.toUpperCase() || '?'
  const dn = (p.display_name ?? '').trim()
  if (dn.length >= 2) return dn.slice(0, 2).toUpperCase()
  return dn.charAt(0).toUpperCase() || '?'
}

/** Стабильный цвет подложки аватара по id (как в карточках сделок). */
export function avatarHueFromUserId(id: string): string {
  let acc = 0
  for (let i = 0; i < id.length; i++) acc = (acc + id.charCodeAt(i) * (i + 1)) % 360
  return `hsl(${acc} 52% 42%)`
}

export function profileAvatarSrc(p: UserProfile): string | null {
  const raw = p.avatar_url?.trim()
  if (raw) return resolveAvatarImgSrc(raw)
  return heroImageUrl(p.child_mascot ?? undefined)
}

export async function fetchUserProfile(id: string): Promise<UserProfile | null> {
  try {
    return await api.get<UserProfile>(`/v1/users/${id}/profile`)
  } catch {
    return null
  }
}

function normalizeProfile(p: UserProfile): UserProfile {
  let rating_avg: number | null | undefined = p.rating_avg as unknown as number | null | undefined
  if (typeof rating_avg === 'string') {
    const n = parseFloat(rating_avg)
    rating_avg = Number.isFinite(n) ? n : null
  }
  return { ...p, rating_avg }
}

export async function fetchUserProfiles(ids: string[]): Promise<Record<string, UserProfile>> {
  const unique = [...new Set(ids.filter(Boolean))]
  const out: Record<string, UserProfile> = {}
  await Promise.all(
    unique.map(async (id) => {
      const p = await fetchUserProfile(id)
      if (p?.id) out[id] = normalizeProfile(p)
    }),
  )
  return out
}
