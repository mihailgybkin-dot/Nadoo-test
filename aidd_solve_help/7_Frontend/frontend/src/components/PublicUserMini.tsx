import { useEffect, useState } from 'react'
import { Icon } from '../ui/Icon'
import type { UserProfile } from '../lib/userProfile'
import { avatarHueFromUserId, profileAvatarSrc, profileInitials } from '../lib/userProfile'

export function verificationBadgeProps(status: string | undefined): {
  icon: string
  filled?: boolean
  className: string
  title: string
} | null {
  const s = (status ?? '').trim().toLowerCase()
  if (s === 'verified') {
    return {
      icon: 'verified',
      filled: true,
      className: 'text-emerald-400',
      title: 'Верификация по документам',
    }
  }
  if (s === 'oauth_google') {
    return {
      icon: 'login',
      filled: true,
      className: 'text-sky-400',
      title: 'Вход через Google',
    }
  }
  if (s === 'not_verified' || !s) {
    return {
      icon: 'shield',
      filled: false,
      className: 'text-on-surface-variant/55',
      title: 'Профиль не верифицирован',
    }
  }
  return {
    icon: 'badge',
    filled: false,
    className: 'text-amber-400/90',
    title: s || (status?.trim() ?? 'Статус верификации'),
  }
}

function starIconForIndex(index1to5: number, avg: number): 'star' | 'star_half' | 'star_outline' {
  if (avg >= index1to5) return 'star'
  if (avg >= index1to5 - 0.5) return 'star_half'
  return 'star_outline'
}

export function ProfileRatingInline({
  avg,
  count,
}: {
  avg: number | string | null | undefined
  count: number | undefined
}) {
  const c = count ?? 0
  const numAvg = typeof avg === 'string' ? parseFloat(avg) : avg
  const has = c > 0 && numAvg != null && Number.isFinite(numAvg)
  if (!has) {
    return <span className="text-[10px] text-on-surface-variant/80">нет отзывов</span>
  }
  const a = Math.min(5, Math.max(0, Number(numAvg)))
  return (
    <div className="flex items-center gap-1 flex-wrap min-w-0">
      <div className="inline-flex gap-0 shrink-0">
        {[1, 2, 3, 4, 5].map((n) => {
          const name = starIconForIndex(n, a)
          const lit = name !== 'star_outline'
          return (
            <Icon
              key={n}
              name={name}
              size={11}
              filled={lit}
              className={lit ? 'text-amber-400' : 'text-on-surface-variant/35'}
            />
          )
        })}
      </div>
      <span className="text-[11px] font-bold text-on-surface tabular-nums">{a.toFixed(1)}</span>
      <span className="text-[10px] text-on-surface-variant whitespace-nowrap">({c})</span>
    </div>
  )
}

export function PublicUserAvatar({ profile, userId }: { profile: UserProfile; userId: string }) {
  const rawSrc = profileAvatarSrc(profile)
  const [imgBroken, setImgBroken] = useState(false)
  useEffect(() => {
    setImgBroken(false)
  }, [profile.avatar_url, userId])
  const src = imgBroken ? null : rawSrc
  const initials = profileInitials(profile)
  const bg = avatarHueFromUserId(userId)
  const vb = verificationBadgeProps(profile.verification_status)

  return (
    <div className="relative h-10 w-10 shrink-0">
      <div
        className="h-10 w-10 rounded-full overflow-hidden border border-outline-variant/40 flex items-center justify-center text-[11px] font-bold text-white shadow-inner"
        style={src ? undefined : { background: bg }}
      >
        {src ? (
          <img
            src={src}
            alt=""
            className="w-full h-full object-cover"
            onError={() => setImgBroken(true)}
          />
        ) : (
          initials
        )}
      </div>
      {vb ? (
        <span
          title={vb.title}
          className={`absolute -bottom-0.5 -right-0.5 flex h-[18px] w-[18px] items-center justify-center rounded-full bg-surface-container-highest border border-outline-variant/50 shadow-sm ${vb.className}`}
        >
          <Icon name={vb.icon} size={11} filled={vb.filled} />
        </span>
      ) : null}
    </div>
  )
}

/** Полное имя для строки списка (если есть имя/фамилия — показываем их). */
export function profileFullName(p: UserProfile): string {
  const fn = (p.first_name ?? '').trim()
  const ln = (p.last_name ?? '').trim()
  const combined = `${fn} ${ln}`.trim()
  if (combined) return combined
  return (p.display_name ?? '').trim() || 'Исполнитель'
}
