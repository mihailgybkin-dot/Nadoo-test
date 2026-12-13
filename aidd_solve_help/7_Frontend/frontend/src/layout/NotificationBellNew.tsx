import { useCallback, useEffect, useRef, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { api } from '../auth'
import { playNotificationChime } from '../lib/notificationSound'
import { Spinner } from '../ui/Spinner'

type AppNotificationRow = {
  id: string
  type: string
  title: string
  body: string
  payload_json: string
  read_at: string | null
  created_at: string
}

function parsePayload(json: string): Record<string, unknown> {
  try {
    return JSON.parse(json || '{}') as Record<string, unknown>
  } catch {
    return {}
  }
}

function hrefFromPayload(payload: Record<string, unknown>): string | null {
  const path = payload.path
  if (typeof path === 'string' && path.startsWith('/app/')) return path
  const incidentId = payload.incident_id
  if (typeof incidentId === 'string' && incidentId.length > 0) {
    return `/app/admin/inbox/${incidentId}`
  }
  const securityEventId = payload.security_event_id
  if (typeof securityEventId === 'string' && securityEventId.length > 0) {
    return `/app/admin/security/${securityEventId}`
  }
  const reportId = payload.report_id
  if (typeof reportId === 'string' && reportId.length > 0) return `/app/admin/errors/${reportId}`
  const chatId = payload.chat_id
  if (typeof chatId === 'string' && chatId.length > 0) return `/app/chats/${chatId}`
  const dealId = payload.deal_id
  if (typeof dealId === 'string' && dealId.length > 0) {
    const rentalId = payload.rental_listing_id
    if (typeof rentalId === 'string' && rentalId.length > 0) return `/app/rentals/active/${dealId}`
    return `/app/deals/${dealId}`
  }
  const taskId = payload.task_listing_id
  if (typeof taskId === 'string' && taskId.length > 0) return `/app/tasks/${taskId}`
  const bindChild = payload.bind_child_card_id
  if (typeof bindChild === 'string' && bindChild.length > 0) {
    return `/app/family?bindChild=${encodeURIComponent(bindChild)}`
  }
  const childTaskId = payload.child_task_id
  if (typeof childTaskId === 'string' && childTaskId.length > 0) return `/app/family`
  const extReq = payload.child_external_task_request_id
  if (typeof extReq === 'string' && extReq.length > 0) return `/app/family`
  return null
}

function dedupeNotifications(rows: AppNotificationRow[]): AppNotificationRow[] {
  const byKey = new Map<string, AppNotificationRow>()
  for (const n of rows) {
    const k = `${n.type}|${n.title}|${n.body}|${n.payload_json}`
    if (!byKey.has(k)) byKey.set(k, n)
  }
  return [...byKey.values()].sort((a, b) => (a.created_at < b.created_at ? 1 : -1))
}

export default function NotificationBell() {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const [opened, setOpened] = useState(false)
  const [unread, setUnread] = useState(0)
  const [items, setItems] = useState<AppNotificationRow[]>([])
  const [loadingList, setLoadingList] = useState(false)
  const prevUnread = useRef<number | null>(null)
  const dropdownRef = useRef<HTMLDivElement>(null)
  const triggerRef = useRef<HTMLButtonElement>(null)

  const refreshUnread = useCallback(() => {
    api
      .get<{ count: number }>('/v1/notifications/unread-count')
      .then((r) => {
        const c = typeof r.count === 'number' ? r.count : 0
        if (prevUnread.current !== null && c > prevUnread.current) playNotificationChime()
        prevUnread.current = c
        setUnread(c)
      })
      .catch(() => {})
  }, [])

  useEffect(() => {
    refreshUnread()
    const id = window.setInterval(refreshUnread, 10_000)
    return () => window.clearInterval(id)
  }, [refreshUnread])

  useEffect(() => {
    const onFocus = () => refreshUnread()
    window.addEventListener('focus', onFocus)
    return () => window.removeEventListener('focus', onFocus)
  }, [refreshUnread])

  const loadList = useCallback(() => {
    setLoadingList(true)
    api
      .get<AppNotificationRow[]>('/v1/notifications')
      .then((rows) => setItems(dedupeNotifications(Array.isArray(rows) ? rows : [])))
      .catch(() => setItems([]))
      .finally(() => setLoadingList(false))
  }, [])

  useEffect(() => {
    if (opened) {
      loadList()
      refreshUnread()
    }
  }, [opened, loadList, refreshUnread])

  useEffect(() => {
    if (!opened) return
    const id = window.setInterval(() => {
      loadList()
      refreshUnread()
    }, 10_000)
    return () => window.clearInterval(id)
  }, [opened, loadList, refreshUnread])

  useEffect(() => {
    if (!opened) return
    const handler = (e: MouseEvent) => {
      const target = e.target as Node
      if (
        dropdownRef.current && !dropdownRef.current.contains(target) &&
        triggerRef.current && !triggerRef.current.contains(target)
      ) {
        setOpened(false)
      }
    }
    document.addEventListener('mousedown', handler)
    return () => document.removeEventListener('mousedown', handler)
  }, [opened])

  const onPick = async (n: AppNotificationRow) => {
    const href = hrefFromPayload(parsePayload(n.payload_json))
    if (!n.read_at) {
      try {
        await api.patch(`/v1/notifications/${n.id}/read`)
      } catch {
        /* ignore */
      }
      setItems((prev) => prev.map((x) => (x.id === n.id ? { ...x, read_at: new Date().toISOString() } : x)))
      refreshUnread()
    }
    setOpened(false)
    if (href) navigate(href)
  }

  const markAllRead = async () => {
    try {
      await api.post('/v1/notifications/read-all', {})
    } catch {
      /* ignore */
    }
    const now = new Date().toISOString()
    setItems((prev) => prev.map((x) => ({ ...x, read_at: x.read_at ?? now })))
    refreshUnread()
  }

  return (
    <div className="relative">
      <button
        ref={triggerRef}
        type="button"
        aria-label={t('notifications.title')}
        onClick={() => setOpened((o) => !o)}
        className="relative w-10 h-10 rounded-inner flex items-center justify-center hover:opacity-90 transition-opacity"
      >
        <img
          src="/icons/nav-notifications.png"
          alt=""
          width={32}
          height={32}
          className="w-8 h-8 object-contain"
          draggable={false}
        />
        {unread > 0 && (
          <span className="absolute -top-0.5 -right-0.5 min-w-[18px] h-[18px] px-1 rounded-full bg-tertiary text-on-surface text-[10px] font-bold leading-[18px] text-center pointer-events-none">
            {unread > 99 ? '99+' : unread}
          </span>
        )}
      </button>

      {opened && (
        <div
          ref={dropdownRef}
          className="absolute right-0 mt-2 w-[340px] max-w-[calc(100vw-24px)] glass-panel rounded-card overflow-hidden shadow-2xl shadow-black/40 z-50 animate-fade-in"
        >
          <div className="flex items-center justify-between px-md py-sm border-b border-white/5">
            <span className="text-sm font-bold text-on-surface headline">{t('notifications.title')}</span>
            {items.some((n) => !n.read_at) && (
              <button
                type="button"
                onClick={() => void markAllRead()}
                className="text-xs font-semibold text-primary hover:opacity-80 transition-opacity"
              >
                {t('notifications.markAll')}
              </button>
            )}
          </div>
          {loadingList ? (
            <div className="py-8 flex justify-center">
              <Spinner size="sm" />
            </div>
          ) : items.length === 0 ? (
            <div className="px-md py-lg text-sm text-on-surface-variant">{t('notifications.empty')}</div>
          ) : (
            <div className="max-h-[360px] overflow-y-auto no-scrollbar">
              {items.map((n) => {
                const payload = parsePayload(n.payload_json)
                const href = hrefFromPayload(payload)
                const unreadRow = !n.read_at
                const toChat = typeof payload.chat_id === 'string' && payload.chat_id.length > 0
                return (
                  <button
                    key={n.id}
                    type="button"
                    onClick={() => void onPick(n)}
                    className={`w-full text-left px-md py-3 border-b border-white/5 last:border-0 transition-colors ${
                      unreadRow ? 'bg-primary/5 hover:bg-primary/10' : 'hover:bg-white/5'
                    }`}
                  >
                    <p className={`text-sm line-clamp-2 ${unreadRow ? 'font-bold text-on-surface' : 'font-medium text-on-surface'}`}>
                      {n.title}
                    </p>
                    <p className="text-xs text-on-surface-variant line-clamp-3 mt-1">{n.body}</p>
                    {href && (
                      <p className="text-xs text-primary mt-1.5 font-semibold">
                        {toChat ? t('notifications.openChat') : t('notifications.go')}
                      </p>
                    )}
                  </button>
                )
              })}
            </div>
          )}
        </div>
      )}
    </div>
  )
}
