import { useEffect, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { Icon } from '../ui/Icon'
import { useRentalChatUnread } from '../hooks/useRentalChatUnread'
import { fetchUserProfile, type UserProfile } from '../lib/userProfile'
import { ensureRentalChatId, markChatNotificationsRead } from '../lib/rentalChatUnread'
import {
  PublicUserAvatar,
  ProfileRatingInline,
  profileFullName,
} from './PublicUserMini'
import type { RentalHandoverDeal } from './RentalHandoverPanel'

function normUuid(s: string | null | undefined): string {
  return (s ?? '').trim().toLowerCase().replace(/-/g, '')
}

function sameUser(a: string | null | undefined, b: string | null | undefined): boolean {
  const x = normUuid(a)
  const y = normUuid(b)
  return x.length >= 32 && y.length >= 32 && x === y
}

type Props = {
  deal: RentalHandoverDeal
  meId: string | null
  /** Если в сделке нет rental_listing_id — id объявления с карточки. */
  listingId?: string
  variant?: 'card' | 'page'
}

/** Карточка второй стороны сделки (как блок арендодателя на странице объявления) + чат с бейджем. */
export function RentalCounterpartySection({ deal, meId, listingId: listingIdProp, variant = 'card' }: Props) {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const compact = variant === 'card'
  const iAmLandlord = sameUser(meId, deal.landlord_id)
  const iAmTenant = sameUser(meId, deal.tenant_id)
  const peerId = iAmLandlord ? deal.tenant_id?.trim() : iAmTenant ? deal.landlord_id?.trim() : ''
  const listingId = (deal.rental_listing_id ?? listingIdProp ?? '').trim()
  const show = !!(peerId && listingId && (iAmLandlord || iAmTenant))
  const { chatId, unread, refresh } = useRentalChatUnread(listingId, show)

  const [profile, setProfile] = useState<UserProfile | null>(null)

  useEffect(() => {
    if (!peerId) {
      setProfile(null)
      return
    }
    let cancelled = false
    void fetchUserProfile(peerId).then((p) => {
      if (!cancelled) setProfile(p)
    })
    return () => {
      cancelled = true
    }
  }, [peerId])

  if (!show || !peerId) return null

  const roleLabel = iAmLandlord ? t('rental.tenant') : t('rental.landlord')
  const subtitle = iAmLandlord ? t('rental.tenantBooked') : t('rental.ownerOfListing')
  const chatLabel = iAmLandlord ? t('rental.chatWithTenant') : t('rental.chatWithLandlord')

  const fallbackProfile: UserProfile = {
    id: peerId,
    first_name: '',
    last_name: '',
    display_name: roleLabel,
  }
  const p = profile ?? fallbackProfile
  const name = profile ? profileFullName(profile) : roleLabel

  const openChat = async () => {
    if (!listingId) return
    try {
      const id = chatId ?? (await ensureRentalChatId(listingId))
      if (!id) return
      await markChatNotificationsRead(id)
      void refresh()
      navigate(`/app/chats/${id}`)
    } catch {
      /* ignore */
    }
  }

  return (
    <section
      className={`glass-panel rounded-card glow-cyan border border-outline-variant/30 flex flex-col gap-3 ${
        compact ? 'p-3' : 'p-md'
      }`}
      onClick={(e) => e.stopPropagation()}
    >
      <div className="text-[10px] font-bold uppercase tracking-widest text-on-surface-variant">{roleLabel}</div>

      <div className="flex items-center justify-between gap-3 min-w-0">
        <div className="flex items-center gap-3 min-w-0 flex-1">
          <PublicUserAvatar profile={p} userId={peerId} />
          <div className="min-w-0 flex-1">
            <div className="font-body-lg text-body-lg text-on-surface font-semibold truncate">{name}</div>
            <div className="font-label-sm text-[11px] text-on-surface-variant flex items-center gap-1 mt-0.5">
              <Icon name="task_alt" size={14} className="text-secondary shrink-0" />
              <span className="truncate">{subtitle}</span>
            </div>
            <div className="mt-1">
              <ProfileRatingInline avg={p.rating_avg} count={p.rating_count} />
            </div>
          </div>
        </div>

        <button
          type="button"
          aria-label={chatLabel}
          onClick={(e) => {
            e.stopPropagation()
            void openChat()
          }}
          className="relative shrink-0 w-10 h-10 rounded-full bg-surface-container-highest/30 border border-outline-variant/30 hover:bg-surface-container-highest transition-colors flex items-center justify-center text-on-surface"
        >
          <span className="material-symbols-outlined text-[20px]">chat_bubble</span>
          {unread > 0 ? (
            <span className="absolute -top-1 -right-1 min-w-[18px] h-[18px] px-1 rounded-full bg-red-500 text-white text-[10px] font-bold flex items-center justify-center border-2 border-surface">
              {unread > 99 ? '99+' : unread}
            </span>
          ) : null}
        </button>
      </div>

      <button
        type="button"
        onClick={(e) => {
          e.stopPropagation()
          void openChat()
        }}
        className="w-full py-2.5 rounded-lg border border-secondary/30 bg-secondary/10 text-secondary font-label-sm text-[11px] uppercase tracking-widest flex items-center justify-center gap-2 hover:bg-secondary/20 transition-all"
      >
        <Icon name="chat_bubble" size={18} />
        <span>{chatLabel}</span>
        {unread > 0 ? (
          <span className="min-w-[20px] h-5 px-1.5 rounded-full bg-red-500 text-white text-[10px] font-bold inline-flex items-center justify-center">
            {unread > 99 ? '99+' : unread}
          </span>
        ) : null}
      </button>
    </section>
  )
}
