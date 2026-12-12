import { useParams, useNavigate, useSearchParams } from 'react-router-dom'
import { useCallback, useEffect, useRef, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { api } from '../auth'
import { markChatNotificationsRead } from '../lib/rentalChatUnread'
import { fetchUserProfiles } from '../lib/userProfile'
import { usePoll } from '../hooks/usePoll'
import { Icon } from '../ui/Icon'
import { Spinner } from '../ui/Spinner'
import { useAppLanguage } from '../i18n/useAppLanguage'

type Message = {
  id: string
  body: string
  sender_id: string
  sent_at: string
  sender_role?: string
  display_as?: string
}
type UserMe = { id: string }
type ChatSummary = {
  id: string
  peer_display_name?: string
  task_listing_id?: string | null
  support_needed?: boolean
  chat_kind?: string
  linked_deal_id?: string | null
}

function formatTime(iso: string, locale: string): string {
  const d = new Date(iso)
  if (!Number.isFinite(d.getTime())) return iso
  const loc =
    locale === 'be' ? 'be-BY' : locale === 'ky' ? 'ky-KG' : locale === 'kk' ? 'kk-KZ' : 'ru-RU'
  return d.toLocaleTimeString(loc, { hour: '2-digit', minute: '2-digit' })
}

function mergeMessages(prev: Message[], incoming: Message[]): Message[] {
  if (incoming.length === 0) return prev
  const byId = new Map<string, Message>()
  for (const m of prev) byId.set(m.id, m)
  for (const m of incoming) byId.set(m.id, m)
  return Array.from(byId.values()).sort((a, b) => a.sent_at.localeCompare(b.sent_at))
}

export default function ChatRoom() {
  const { t } = useTranslation()
  const { language } = useAppLanguage()
  const { chatId } = useParams<{ chatId: string }>()
  const [searchParams] = useSearchParams()
  const isReadOnly = searchParams.get('readonly') === '1'
  const navigate = useNavigate()
  const [messages, setMessages] = useState<Message[]>([])
  const [me, setMe] = useState<UserMe | null>(null)
  const [summary, setSummary] = useState<ChatSummary | null>(null)
  const [names, setNames] = useState<Record<string, string>>({})
  const [body, setBody] = useState('')
  const [loading, setLoading] = useState(true)
  const [sending, setSending] = useState(false)
  const [summoning, setSummoning] = useState(false)
  const [summonMsg, setSummonMsg] = useState('')
  const messagesEndRef = useRef<HTMLDivElement>(null)
  const lastSentAtRef = useRef<string | null>(null)

  useEffect(() => {
    api.get<UserMe>('/v1/users/me').then(setMe).catch(() => {})
  }, [])

  const pollMessages = useCallback(async () => {
    if (!chatId) return
    const after = lastSentAtRef.current
    const url = after
      ? `/v1/chats/${chatId}/messages?after=${encodeURIComponent(after)}`
      : `/v1/chats/${chatId}/messages`
    const msgs = await api.get<Message[]>(url).catch(() => [] as Message[])
    const list = Array.isArray(msgs) ? msgs : []
    if (list.length === 0) return
    setMessages((prev) => {
      const merged = after ? mergeMessages(prev, list) : list
      const last = merged[merged.length - 1]
      if (last?.sent_at) lastSentAtRef.current = last.sent_at
      return merged
    })
    const ids = [...new Set(list.map((m) => m.sender_id))]
    const prof = await fetchUserProfiles(ids)
    const nm: Record<string, string> = {}
    Object.values(prof).forEach((p) => {
      nm[p.id] = p.display_name
    })
    setNames((prev) => ({ ...prev, ...nm }))
  }, [chatId])

  useEffect(() => {
    if (!chatId) return
    void markChatNotificationsRead(chatId)
    setLoading(true)
    lastSentAtRef.current = null
    Promise.all([
      api.get<ChatSummary>(`/v1/chats/${chatId}`).catch(() => null),
      api.get<Message[]>(`/v1/chats/${chatId}/messages`).catch(() => []),
    ])
      .then(async ([sum, msgs]) => {
        setSummary(sum && sum.id ? sum : null)
        const list = Array.isArray(msgs) ? msgs : []
        setMessages(list)
        if (list.length > 0) lastSentAtRef.current = list[list.length - 1].sent_at
        const ids = [...new Set(list.map((m) => m.sender_id))]
        const prof = await fetchUserProfiles(ids)
        const nm: Record<string, string> = {}
        Object.values(prof).forEach((p) => {
          nm[p.id] = p.display_name
        })
        setNames(nm)
      })
      .finally(() => setLoading(false))
  }, [chatId])

  usePoll(() => {
    if (!chatId || loading) return
    void pollMessages()
  }, 3000, !!chatId && !loading)

  useEffect(() => {
    messagesEndRef.current?.scrollIntoView({ behavior: 'smooth' })
  }, [messages])

  const send = async (e: React.FormEvent) => {
    e.preventDefault()
    if (!chatId || !body.trim() || sending) return
    setSending(true)
    try {
      const m = await api.post<Message>(`/v1/chats/${chatId}/messages`, { body: body.trim() })
      setMessages((prev) => mergeMessages(prev, [m]))
      if (m.sent_at) lastSentAtRef.current = m.sent_at
      setBody('')
    } catch {
      /* ignore */
    } finally {
      setSending(false)
    }
  }

  const summonSupport = async () => {
    if (!chatId || summoning) return
    setSummoning(true)
    setSummonMsg('')
    try {
      const body = summary?.linked_deal_id ? { deal_id: summary.linked_deal_id } : {}
      await api.post(`/v1/chats/${chatId}/summon-support`, body)
      setSummonMsg('Поддержка подключится в этом чате')
      setSummary((s) => (s ? { ...s, support_needed: true } : s))
      lastSentAtRef.current = null
      await pollMessages()
    } catch {
      setSummonMsg('Не удалось позвать поддержку')
    } finally {
      setSummoning(false)
    }
  }

  const title =
    summary?.chat_kind === 'support'
      ? 'Поддержка Nadoo'
      : summary?.peer_display_name?.trim()
        ? summary.peer_display_name
        : summary?.task_listing_id
          ? t('chats.taskChat')
          : t('chats.title')

  return (
    <div className="flex flex-col h-[calc(100dvh-64px-80px)]">
      <div className="flex items-center justify-between px-md py-sm border-b border-white/5 bg-surface/80 backdrop-blur-md sticky top-0 z-20">
        <button
          type="button"
          onClick={() => navigate(-1)}
          className="w-9 h-9 rounded-full flex items-center justify-center text-secondary hover:bg-white/5"
          aria-label={t('chats.back')}
        >
          <Icon name="arrow_back" size={22} />
        </button>
        <h1 className="headline text-base font-bold text-on-surface line-clamp-1 px-2">{title}</h1>
        {summary?.chat_kind !== 'support' ? (
          <button
            type="button"
            disabled={summoning || !!summary?.support_needed}
            onClick={() => void summonSupport()}
            className="text-[10px] font-bold uppercase tracking-tight text-primary disabled:opacity-40 px-1 max-w-[4.5rem] text-right leading-tight"
            title="Позвать поддержку"
          >
            {summary?.support_needed ? 'Поддержка' : summoning ? '…' : 'Позвать'}
          </button>
        ) : (
          <span aria-hidden className="w-9 h-9" />
        )}
      </div>
      {summonMsg ? (
        <p className="px-md py-1 text-[11px] text-on-surface-variant border-b border-white/5">{summonMsg}</p>
      ) : null}

      <div className="flex-1 overflow-y-auto px-md py-3 space-y-3 chat-scroll">
        {loading ? (
          <div className="py-10 flex justify-center"><Spinner /></div>
        ) : messages.length === 0 ? (
          <div className="text-center py-10 text-sm text-on-surface-variant">
            {t('chats.emptyMessages')}
          </div>
        ) : (
          messages.map((m) => {
            const isSupport = m.sender_role === 'support' || m.display_as === 'Поддержка Nadoo'
            const isSystem = m.sender_role === 'system'
            const isMine = !isSupport && !isSystem && m.sender_id === me?.id
            const label = isSupport
              ? 'Поддержка Nadoo'
              : isSystem
                ? 'Система'
                : names[m.sender_id] ?? t('common.user')
            if (isSystem) {
              return (
                <div key={m.id} className="flex justify-center px-4">
                  <p className="text-[11px] text-center text-on-surface-variant/90 bg-surface-container-high/80 rounded-lg px-3 py-1.5 max-w-[90%]">
                    {m.body}
                  </p>
                </div>
              )
            }
            return (
              <div
                key={m.id}
                className={`flex items-end gap-2 ${isMine ? 'flex-row-reverse' : ''}`}
              >
                {!isMine && (
                  <div
                    className={`w-8 h-8 rounded-full text-xs font-bold flex items-center justify-center shrink-0 border ${
                      isSupport
                        ? 'bg-primary/20 text-primary border-primary/30'
                        : 'bg-surface-container-highest text-on-surface-variant border-white/10'
                    }`}
                  >
                    {isSupport ? 'N' : label.trim().charAt(0).toUpperCase() || '?'}
                  </div>
                )}
                <div className="max-w-[78%]">
                  {!isMine && (
                    <p className={`text-[11px] mb-0.5 ml-1 ${isSupport ? 'text-primary font-semibold' : 'text-on-surface-variant'}`}>
                      {label}
                    </p>
                  )}
                  <div
                    className={`px-3 py-2 shadow-md ${
                      isMine
                        ? 'bg-secondary/15 border border-secondary/30 rounded-2xl rounded-br-sm text-on-surface'
                        : isSupport
                          ? 'bg-primary/10 border border-primary/25 rounded-2xl rounded-bl-sm text-on-surface'
                          : 'glass-panel rounded-2xl rounded-bl-sm text-on-surface'
                    }`}
                  >
                    <p className="text-sm whitespace-pre-wrap break-words">{m.body}</p>
                  </div>
                  <p className={`text-[10px] text-on-surface-variant/70 mt-0.5 ${isMine ? 'text-right' : 'text-left'}`}>
                    {formatTime(m.sent_at, language)}
                  </p>
                </div>
              </div>
            )
          })
        )}
        <div ref={messagesEndRef} />
      </div>

      {!isReadOnly && (
      <form
        onSubmit={send}
        className="border-t border-white/5 bg-surface/80 backdrop-blur-md p-2 sticky bottom-0"
      >
        <div className="flex items-center gap-2">
          <input
            value={body}
            onChange={(e) => setBody(e.target.value)}
            placeholder={t('chats.placeholder')}
            className="flex-1 bg-surface-container-highest text-on-surface border border-white/10 rounded-full px-4 py-2.5 text-sm focus:outline-none focus:ring-2 focus:ring-primary/30 focus:border-primary"
            onKeyDown={(e) => {
              if (e.key === 'Enter' && !e.shiftKey) send(e as unknown as React.FormEvent)
            }}
          />
          <button
            type="submit"
            disabled={!body.trim() || sending}
            aria-label={t('chats.send')}
            className={`w-10 h-10 rounded-full flex items-center justify-center transition-colors shrink-0 ${
              body.trim()
                ? 'bg-gradient-cta shadow-cta text-white'
                : 'bg-surface-container-highest text-on-surface-variant'
            }`}
          >
            <Icon name="send" size={18} filled />
          </button>
        </div>
      </form>
      )}
    </div>
  )
}
