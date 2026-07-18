import { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { api } from '../auth'

type Me = {
  verification_level?: number
  listings_remaining_this_month?: number
}

export function ListingPublishGuard() {
  const [me, setMe] = useState<Me | null>(null)
  const [subLoading, setSubLoading] = useState(false)
  const [subError, setSubError] = useState('')

  useEffect(() => {
    api.get<Me>('/v1/users/me').then(setMe).catch(() => setMe(null))
  }, [])

  if (!me) return null

  const level = me.verification_level ?? 1
  const remaining = me.listings_remaining_this_month

  if (level < 2) {
    return (
      <div className="glass-panel rounded-xl p-4 border border-warning/30 bg-warning/10 space-y-2">
        <p className="text-sm font-bold text-on-surface">Нужна верификация уровня 2</p>
        <p className="text-xs text-on-surface-variant leading-relaxed">
          Для публикации объявлений пройдите идентификацию: документ, email, оферта и согласие на ПЭП.
        </p>
        <Link to="/app/verification" className="inline-block text-sm font-bold text-primary">
          Пройти верификацию →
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
        setSubError(res?.message || 'Не удалось создать платёж')
      } catch (e) {
        setSubError(e instanceof Error ? e.message : 'Ошибка оплаты')
      } finally {
        setSubLoading(false)
      }
    }
    return (
      <div className="glass-panel rounded-xl p-4 border border-primary/30 bg-primary/10 space-y-2">
        <p className="text-sm font-bold text-on-surface">Лимит 10 объявлений в месяц исчерпан</p>
        <p className="text-xs text-on-surface-variant leading-relaxed">
          Оформите подписку уровня 3 — 199 ₽/мес через ЮKassa для публикации без лимита.
        </p>
        {subError && <p className="text-xs text-red-300">{subError}</p>}
        <button
          type="button"
          disabled={subLoading}
          onClick={() => void startSubscription()}
          className="text-sm font-bold text-primary disabled:opacity-50"
        >
          {subLoading ? 'Создаём платёж…' : 'Подключить подписку 199 ₽/мес →'}
        </button>
      </div>
    )
  }

  if (typeof remaining === 'number' && remaining > 0 && remaining < 999) {
    return (
      <p className="text-xs text-on-surface-variant">
        Осталось публикаций в этом месяце: <span className="font-bold text-on-surface">{remaining}</span> из 10
      </p>
    )
  }

  return null
}
