import { useEffect, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { api } from '../auth'
import { Modal } from '../ui/Modal'
import { Spinner } from '../ui/Spinner'
import { Icon } from '../ui/Icon'
import { fetchUserProfile, type UserProfile } from '../lib/userProfile'
import { PublicUserAvatar, ProfileRatingInline, profileFullName } from './PublicUserMini'

type PublicReview = {
  id: string
  author: string
  text: string
  rating: number
  date: string
  listing_title?: string
}

type Props = {
  open: boolean
  onClose: () => void
  userId: string | null | undefined
  roleLabel?: string
}

export function PublicUserInfoModal({ open, onClose, userId, roleLabel }: Props) {
  const { t } = useTranslation()
  const [profile, setProfile] = useState<UserProfile | null>(null)
  const [reviews, setReviews] = useState<PublicReview[]>([])
  const [loading, setLoading] = useState(false)
  const [err, setErr] = useState('')

  useEffect(() => {
    if (!open || !userId?.trim()) {
      setProfile(null)
      setReviews([])
      setErr('')
      return
    }
    let cancelled = false
    setLoading(true)
    setErr('')
    const id = userId.trim()
    Promise.all([
      fetchUserProfile(id),
      api
        .get<{ received?: PublicReview[] }>(`/v1/users/${id}/reviews`)
        .catch(() => ({ received: [] as PublicReview[] })),
    ])
      .then(([p, rev]) => {
        if (cancelled) return
        setProfile(p)
        setReviews(Array.isArray(rev?.received) ? rev.received : [])
      })
      .catch((e) => {
        if (cancelled) return
        setErr(e instanceof Error ? e.message : t('profile.loadFail'))
      })
      .finally(() => {
        if (!cancelled) setLoading(false)
      })
    return () => {
      cancelled = true
    }
  }, [open, userId, t])

  const name = profile ? profileFullName(profile) : roleLabel || t('profile.userFallback')

  return (
    <Modal open={open} onClose={onClose} title={t('profile.publicInfoTitle')} size="md">
      {loading ? (
        <div className="py-8 flex justify-center">
          <Spinner />
        </div>
      ) : err ? (
        <p className="text-sm text-red-300">{err}</p>
      ) : (
        <div className="space-y-4">
          <div className="flex items-center gap-3">
            {profile && userId ? (
              <PublicUserAvatar profile={profile} userId={userId} />
            ) : (
              <div className="h-10 w-10 rounded-full bg-surface-container-highest" />
            )}
            <div className="min-w-0 flex-1">
              <p className="text-base font-bold text-on-surface truncate">{name}</p>
              {roleLabel ? (
                <p className="text-[11px] text-on-surface-variant">{roleLabel}</p>
              ) : null}
              <div className="mt-1">
                <ProfileRatingInline avg={profile?.rating_avg} count={profile?.rating_count} />
              </div>
            </div>
          </div>

          <div>
            <h3 className="text-[11px] font-bold uppercase tracking-widest text-on-surface-variant mb-2">
              {t('profile.publicReviewsTitle')}
            </h3>
            {reviews.length === 0 ? (
              <p className="text-sm text-on-surface-variant">{t('profile.noReviews')}</p>
            ) : (
              <div className="max-h-72 overflow-y-auto space-y-2 pr-1">
                {reviews.map((r) => (
                  <div
                    key={r.id}
                    className="rounded-xl border border-outline-variant/30 bg-surface-container-highest/30 p-3 space-y-1"
                  >
                    <div className="flex items-center justify-between gap-2">
                      <p className="text-sm font-semibold text-on-surface truncate">{r.author}</p>
                      <div className="inline-flex gap-0.5 shrink-0">
                        {[1, 2, 3, 4, 5].map((s) => (
                          <Icon
                            key={s}
                            name={s <= r.rating ? 'star' : 'star_outline'}
                            size={12}
                            filled={s <= r.rating}
                            className={s <= r.rating ? 'text-amber-400' : 'text-on-surface-variant/35'}
                          />
                        ))}
                      </div>
                    </div>
                    {r.listing_title ? (
                      <p className="text-[11px] text-on-surface-variant truncate">{r.listing_title}</p>
                    ) : null}
                    {r.text?.trim() ? (
                      <p className="text-xs text-on-surface-variant leading-relaxed">{r.text}</p>
                    ) : null}
                    {r.date ? (
                      <p className="text-[10px] text-on-surface-variant/70">
                        {new Date(r.date).toLocaleDateString('ru-RU')}
                      </p>
                    ) : null}
                  </div>
                ))}
              </div>
            )}
          </div>
        </div>
      )}
    </Modal>
  )
}
