import { useCallback, useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { api } from '../auth'
import { usePoll } from '../hooks/usePoll'
import { pollIntervals } from '../lib/pollIntervals'
import { Icon } from '../ui/Icon'

type Chat = {
  id: string
  rental_listing_id?: string
  task_listing_id?: string
  responder_id?: string
  peer_display_name?: string
}

export default function Chats() {
  const { t } = useTranslation()
  const [chats, setChats] = useState<Chat[]>([])
  const [loading, setLoading] = useState(true)
  const [ready, setReady] = useState(false)

  const loadChats = useCallback(() => {
    api
      .get<Chat[]>('/v1/chats')
      .catch(() => [])
      .then((r: Chat[] | undefined) => setChats(Array.isArray(r) ? r : []))
      .finally(() => {
        setLoading(false)
        setReady(true)
      })
  }, [])

  useEffect(() => {
    setLoading(true)
    setReady(false)
    loadChats()
  }, [loadChats])

  usePoll(loadChats, pollIntervals.chatsMs, ready)

  return (
    <div className="px-container-padding pt-4 pb-6 max-w-md mx-auto space-y-md">
      <h1 className="headline text-2xl font-extrabold text-on-surface tracking-tight">{t('profile.chats')}</h1>

      {loading ? (
        <div className="glass-panel rounded-xl p-md text-sm text-on-surface-variant text-center">
          {t('profile.loadingShort')}
        </div>
      ) : chats.length === 0 ? (
        <div className="glass-panel rounded-xl p-md text-center">
          <Icon name="chat_bubble_outline" size={36} className="text-on-surface-variant/40 mx-auto mb-2" />
          <p className="text-sm text-on-surface-variant">
            {t('chats.empty')}
          </p>
        </div>
      ) : (
        <div className="space-y-2">
          {chats.map((c) => (
            <Link
              key={c.id}
              to={`/app/chats/${c.id}`}
              className="glass-panel glow-purple rounded-xl p-md flex items-center gap-3 hover:bg-white/[0.05] transition-colors"
            >
              <div className="w-11 h-11 rounded-full bg-gradient-cta flex items-center justify-center text-white text-base font-bold shrink-0">
                {(c.peer_display_name?.trim() || c.id)[0]?.toUpperCase() || '?'}
              </div>
              <div className="flex-1 min-w-0">
                <p className="text-sm font-bold text-on-surface line-clamp-1">
                  {c.peer_display_name?.trim() ? c.peer_display_name : `${t('chats.chat')} ${c.id.slice(0, 8)}…`}
                </p>
                <p className="text-[11px] text-on-surface-variant uppercase tracking-wide">
                  {c.task_listing_id
                    ? t('chats.byTask')
                    : c.rental_listing_id
                      ? t('chats.byRental')
                      : t('chats.chat')}
                </p>
              </div>
              <Icon name="chevron_right" size={20} className="text-on-surface-variant" />
            </Link>
          ))}
        </div>
      )}
    </div>
  )
}
