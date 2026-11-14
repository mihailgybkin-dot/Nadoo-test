import { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { api } from '../auth'
import { Icon } from '../ui/Icon'
import { Spinner } from '../ui/Spinner'

type Review = { id: string; author: string; text: string; rating: number; date: string; listing_title?: string }
type ReviewsApiResponse = {
  left: Array<{ id: string; author: string; text: string; rating: number; date: string; listing_title?: string }>
  received: Array<{ id: string; author: string; text: string; rating: number; date: string; listing_title?: string }>
}

function StarRating({ rating }: { rating: number }) {
  return (
    <div className="inline-flex gap-0.5">
      {[1, 2, 3, 4, 5].map((s) => (
        <Icon
          key={s}
          name={s <= rating ? 'star' : 'star_outline'}
          size={14}
          filled={s <= rating}
          className={s <= rating ? 'text-tertiary-fixed-dim' : 'text-on-surface-variant/40'}
          style={{ color: s <= rating ? '#ffd966' : 'rgba(170,170,183,0.4)' }}
        />
      ))}
    </div>
  )
}

function ReviewCard({ review, showTarget }: { review: Review; showTarget?: boolean }) {
  const { t } = useTranslation()
  return (
    <div className="border-b border-white/5 last:border-0 px-md py-3">
      <div className="flex items-start justify-between mb-1">
        <div className="flex items-center gap-2 min-w-0">
          <div className="w-8 h-8 rounded-full bg-gradient-cta flex items-center justify-center text-white text-xs font-bold shrink-0">
            {review.author[0]?.toUpperCase() || '?'}
          </div>
          <div className="min-w-0">
            <p className="text-sm font-semibold text-on-surface line-clamp-1">
              {showTarget ? t('reviews.forTarget', { author: review.author }) : review.author}
            </p>
            {review.listing_title && (
              <p className="text-[11px] text-on-surface-variant line-clamp-1">{review.listing_title}</p>
            )}
            <p className="text-[10px] text-on-surface-variant/70">
              {new Date(review.date).toLocaleDateString('ru-RU')}
            </p>
          </div>
        </div>
        <StarRating rating={review.rating} />
      </div>
      <p className="text-xs text-on-surface-variant pl-10 leading-relaxed">{review.text}</p>
    </div>
  )
}

export default function ProfileReviews() {
  const { t } = useTranslation()
  const [tab, setTab] = useState<'received' | 'left'>('received')
  const [received, setReceived] = useState<Review[]>([])
  const [left, setLeft] = useState<Review[]>([])
  const [loading, setLoading] = useState(true)
  const [err, setErr] = useState('')

  useEffect(() => {
    api
      .get<ReviewsApiResponse>('/v1/users/me/reviews')
      .then((data) => {
        const mapRow = (r: ReviewsApiResponse['left'][0]): Review => ({
          id: r.id,
          author: r.author,
          text: r.text ?? '',
          rating: r.rating,
          date: r.date,
          listing_title: r.listing_title,
        })
        setLeft((data.left ?? []).map(mapRow))
        setReceived((data.received ?? []).map(mapRow))
        setErr('')
      })
      .catch((e: Error) => setErr(e.message))
      .finally(() => setLoading(false))
  }, [])

  const list = tab === 'received' ? received : left

  return (
    <div className="px-container-padding pt-2 pb-8 max-w-md mx-auto w-full">
      <div className="flex items-center gap-2 mb-4">
        <Link
          to="/app/profile"
          className="w-10 h-10 rounded-full flex items-center justify-center text-primary"
          aria-label={t('reviews.backAria')}
        >
          <Icon name="arrow_back" size={22} />
        </Link>
        <h1 className="headline text-h2 font-extrabold text-on-surface">{t('reviews.title')}</h1>
      </div>

      <div className="glass-panel rounded-card overflow-hidden">
        <div className="flex border-b border-white/5">
          {(['received', 'left'] as const).map((tabKey) => (
            <button
              key={tabKey}
              type="button"
              onClick={() => setTab(tabKey)}
              className={`flex-1 py-3 text-xs font-bold uppercase tracking-widest transition-colors ${
                tab === tabKey
                  ? 'text-secondary border-b-2 border-secondary'
                  : 'text-on-surface-variant hover:text-on-surface'
              }`}
            >
              {tabKey === 'received'
                ? t('reviews.tabReceived', { count: received.length })
                : t('reviews.tabLeft', { count: left.length })}
            </button>
          ))}
        </div>
        {loading ? (
          <div className="py-8 flex justify-center">
            <Spinner size="sm" />
          </div>
        ) : err ? (
          <p className="text-sm text-red-400 px-md py-6 text-center">{err}</p>
        ) : list.length === 0 ? (
          <p className="text-sm text-on-surface-variant px-md py-6 text-center">
            {tab === 'received' ? t('reviews.emptyReceived') : t('reviews.emptyLeft')}
          </p>
        ) : (
          list.map((r) => <ReviewCard key={r.id} review={r} showTarget={tab === 'left'} />)
        )}
      </div>
    </div>
  )
}
