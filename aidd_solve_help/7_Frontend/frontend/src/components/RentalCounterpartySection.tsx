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
import { PublicUserInfoModal } from './PublicUserInfoModal'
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

/** Карточка второй стороны сделки + чат с бейджем. Профиль/отзывы — по тапу на блок. */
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
  const [infoOpen, setInfoOpen] = useState(false)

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
  const chatLabel = iAmLandlord ? t('rental.chatWithTenant') : t('rental.chatWithLandlord')

  const fallbackProfile: UserProfile = {
    id: peerId,
    first_name: '',
    last_name: '',
    display_name: roleLabel,
  }
  const p = profile ?? fallbackProfile
  const name = profile ? profileFullName(profile) : roleLabel
  const legalFio = (iAmLandlord ? deal.tenant_legal_fio : deal.landlord_legal_fio)?.trim() || ''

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

      <button
        type="button"
        onClick={() => setInfoOpen(true)}
        className="flex items-center gap-3 min-w-0 w-full text-left rounded-xl hover:bg-white/[0.03] active:scale-[0.99] transition-all p-1 -m-1"
      >
        <PublicUserAvatar profile={p} userId={peerId} />
        <div className="min-w-0 flex-1">
          <div className="font-body-lg text-body-lg text-on-surface font-semibold truncate">{name}</div>
          <div className="mt-1">
            <ProfileRatingInline avg={p.rating_avg} count={p.rating_count} />
          </div>
          {legalFio ? (
            <p className="text-[11px] text-on-surface mt-1.5 leading-snug">
              <span className="text-on-surface-variant">{t('rental.legalFioLabel')}: </span>
              <span className="font-semibold">{legalFio}</span>
            </p>
          ) : null}
          <p className="text-[10px] text-secondary mt-1 font-semibold">{t('profile.tapForReviews')}</p>
        </div>
        <Icon name="chevron_right" size={20} className="text-on-surface-variant/50 shrink-0" />
      </button>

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

      <PublicUserInfoModal
        open={infoOpen}
        onClose={() => setInfoOpen(false)}
        userId={peerId}
        roleLabel={roleLabel}
      />
    </section>
  )
}
