import { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { api } from '../auth'

type DisciplineScale = {
  blocked?: boolean
  blocked_until?: string
  month_count?: number
  month_limit?: number
}

type Me = {
  verification_level?: number
  listings_remaining_this_month?: number
  discipline?: {
    task?: DisciplineScale
    rental?: DisciplineScale
  }
}

/** scale: task — публикация заданий; rental — объявления аренды. */
export function ListingPublishGuard({ scale = 'task' }: { scale?: 'task' | 'rental' }) {
  const { t } = useTranslation()
  const [me, setMe] = useState<Me | null>(null)
  const [subLoading, setSubLoading] = useState(false)
  const [subError, setSubError] = useState('')

  useEffect(() => {
    api.get<Me>('/v1/users/me').then(setMe).catch(() => setMe(null))
  }, [])

  if (!me) return null

  const level = me.verification_level ?? 1
  const remaining = me.listings_remaining_this_month
  const disc = scale === 'rental' ? me.discipline?.rental : me.discipline?.task
  if (disc?.blocked) {
    const until = disc.blocked_until
      ? new Date(disc.blocked_until).toLocaleString()
      : ''
    return (
      <div className="glass-panel rounded-xl p-4 border border-warning/30 bg-warning/10 space-y-2">
        <p className="text-sm font-bold text-on-surface">{t('profile.disciplineTitle')}</p>
        <p className="text-xs text-on-surface-variant leading-relaxed">
          {until
            ? t('profile.disciplineBlockedUntil', { date: until })
            : t('profile.disciplineHint')}
        </p>
        <Link to="/app/profile" className="inline-block text-sm font-bold text-primary">
          {t('profile.disciplineTitle')}
        </Link>
      </div>
    )
  }

  if (level < 2) {
    return (
      <div className="glass-panel rounded-xl p-4 border border-warning/30 bg-warning/10 space-y-2">
        <p className="text-sm font-bold text-on-surface">{t('rental.level2Title')}</p>
        <p className="text-xs text-on-surface-variant leading-relaxed">{t('rental.level2Required')}</p>
        <Link to="/app/verification" className="inline-block text-sm font-bold text-primary">
          {t('rental.goVerification')}
        </Link>
      </div>
    )
  }

  if (remaining === 0) {
    const startSubscription = async () => {
      setSubLoading(true)
      setSubError('')
      try {
        const res = await api.post<{ confirmation_url?: string; message?: string; error?: string }>(
          '/v1/subscriptions/legal/start',
          {},
        )
        if (res?.confirmation_url) {
          window.location.href = res.confirmation_url
          return
        }
        setSubError(res?.message || t('rental.paymentCreateFail'))
      } catch (e) {
        setSubError(e instanceof Error ? e.message : t('rental.paymentError'))
      } finally {
        setSubLoading(false)
      }
    }
    return (
      <div className="glass-panel rounded-xl p-4 border border-primary/30 bg-primary/10 space-y-2">
        <p className="text-sm font-bold text-on-surface">{t('rental.monthlyLimitTitle')}</p>
        <p className="text-xs text-on-surface-variant leading-relaxed">{t('rental.monthlyLimitHint')}</p>
        {subError && <p className="text-xs text-red-300">{subError}</p>}
        <button
          type="button"
          disabled={subLoading}
          onClick={() => void startSubscription()}
          className="text-sm font-bold text-primary disabled:opacity-50"
        >
          {subLoading ? t('rental.subscriptionLoading') : t('rental.subscriptionBtn')}
        </button>
      </div>
    )
  }

  if (typeof remaining === 'number' && remaining > 0 && remaining < 999) {
    return (
      <p className="text-xs text-on-surface-variant">
        {t('rental.publicationsRemaining', { remaining: String(remaining) })}
      </p>
    )
  }

  return null
}
