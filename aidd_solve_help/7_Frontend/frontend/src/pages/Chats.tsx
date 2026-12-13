import { useCallback, useEffect, useMemo, useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { api } from '../auth'
import { usePoll } from '../hooks/usePoll'
import { pollIntervals } from '../lib/pollIntervals'
import { mediaSrcForDisplay } from '../lib/rentalPreviewUrl'
import { Icon } from '../ui/Icon'

type Chat = {
  id: string
  rental_listing_id?: string
  task_listing_id?: string
  responder_id?: string
  family_parent_id?: string
  peer_display_name?: string
  peer_avatar_url?: string
  chat_kind?: string
  support_needed?: boolean
  support_requester_id?: string
}

function isSupportChat(c: Chat): boolean {
  if (c.chat_kind === 'support') return true
  return (
    !!c.support_requester_id &&
    !c.rental_listing_id &&
    !c.task_listing_id
  )
}

/** Один чат на объявление аренды / пару задание+исполнитель — без дублей в списке. */
function dedupeDealChats(chats: Chat[]): Chat[] {
  const seen = new Set<string>()
  const out: Chat[] = []
  for (const c of chats) {
    const key = c.rental_listing_id
      ? `r:${c.rental_listing_id}`
      : c.task_listing_id
        ? `t:${c.task_listing_id}:${c.responder_id ?? ''}`
        : c.family_parent_id
          ? `f:${c.id}`
          : c.id
    if (seen.has(key)) continue
    seen.add(key)
    out.push(c)
  }
  return out
}

export default function Chats() {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const [chats, setChats] = useState<Chat[]>([])
  const [loading, setLoading] = useState(true)
  const [ready, setReady] = useState(false)
  const [supportBusy, setSupportBusy] = useState(false)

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

  const otherChats = useMemo(
    () => dedupeDealChats(chats.filter((c) => !isSupportChat(c))),
    [chats],
  )

  const openSupport = async () => {
    if (supportBusy) return
    setSupportBusy(true)
    try {
      const res = await api.post<{ id?: string; chat_id?: string }>('/v1/chats/support', {})
      const id = res?.id ?? res?.chat_id
      if (id) navigate(`/app/chats/${id}`)
    } catch {
      /* ignore */
    } finally {
      setSupportBusy(false)
    }
  }

  return (
    <div className="w-full px-container-padding pt-4 pb-6 space-y-md">
      <div className="flex items-center gap-3">
        <button
          type="button"
          onClick={() => navigate('/app/profile')}
          className="glass-panel rounded-full px-3 py-1.5 flex items-center gap-1.5 text-xs font-semibold text-on-surface hover:bg-white/5 active:scale-[0.98]"
        >
          <Icon name="arrow_back" size={16} />
          <span>{t('rental.back')}</span>
        </button>
        <h1 className="headline text-xl font-extrabold text-on-surface tracking-tight">{t('profile.chats')}</h1>
      </div>

      <section className="space-y-2">
        <label className="text-[10px] font-black uppercase tracking-widest text-on-surface-variant/60 ml-1">
          Поддержка
        </label>
        <button
          type="button"
          disabled={supportBusy}
          onClick={() => void openSupport()}
          className="w-full glass-panel rounded-xl p-3 flex items-center gap-3 border border-secondary/40 text-left hover:bg-secondary/10 active:scale-[0.99] transition-all disabled:opacity-50"
        >
          <div className="w-10 h-10 rounded-full bg-secondary/20 text-secondary flex items-center justify-center shrink-0">
            <Icon name="support_agent" size={22} />
          </div>
          <div className="flex-1 min-w-0">
            <p className="text-sm font-bold text-on-surface">Написать в поддержку</p>
            <p className="text-[10px] text-on-surface-variant uppercase tracking-wide">
              Вопрос вне сделки
            </p>
          </div>
          <Icon name="chevron_right" size={18} className="text-secondary shrink-0" />
        </button>
      </section>

      <section className="space-y-2">
        <label className="text-[10px] font-black uppercase tracking-widest text-on-surface-variant/60 ml-1">
          Чаты по сделкам
        </label>
        {loading ? (
          <div className="glass-panel rounded-xl p-md text-sm text-on-surface-variant text-center">
            {t('profile.loadingShort')}
          </div>
        ) : otherChats.length === 0 ? (
          <div className="glass-panel rounded-xl p-md text-center">
            <Icon name="chat_bubble_outline" size={36} className="text-on-surface-variant/40 mx-auto mb-2" />
            <p className="text-sm text-on-surface-variant">{t('chats.empty')}</p>
          </div>
        ) : (
          <div className="space-y-2">
            {otherChats.map((c) => {
              const avatarSrc = mediaSrcForDisplay(c.peer_avatar_url)
              return (
                <Link
                  key={c.id}
                  to={`/app/chats/${c.id}`}
                  className="glass-panel glow-purple rounded-xl p-3 flex items-center gap-3 hover:bg-white/[0.05] transition-colors"
                >
                  <div className="w-10 h-10 rounded-full bg-gradient-cta flex items-center justify-center text-white text-sm font-bold shrink-0 overflow-hidden">
                    {avatarSrc ? (
                      <img src={avatarSrc} alt="" className="w-full h-full object-cover" />
                    ) : (
                      (c.peer_display_name?.trim() || c.id)[0]?.toUpperCase() || '?'
                    )}
                  </div>
                  <div className="flex-1 min-w-0">
                    <p className="text-sm font-bold text-on-surface line-clamp-1">
                      {c.peer_display_name?.trim()
                        ? c.peer_display_name
                        : `${t('chats.chat')} ${c.id.slice(0, 8)}…`}
                    </p>
                    <p className="text-[10px] text-on-surface-variant uppercase tracking-wide">
                      {c.task_listing_id
                        ? t('chats.byTask')
                        : c.rental_listing_id
                          ? t('chats.byRental')
                          : t('chats.chat')}
                    </p>
                  </div>
                  <Icon name="chevron_right" size={18} className="text-on-surface-variant shrink-0" />
                </Link>
              )
            })}
          </div>
        )}
      </section>
    </div>
  )
}
