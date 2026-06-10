import { api } from '../auth'

type ChatRow = {
  id: string
  task_listing_id?: string | null
  responder_id?: string | null
}

export type AppNotificationRow = {
  id: string
  type: string
  payload_json: string
  read_at: string | null
}

function parsePayload(json: string): Record<string, unknown> {
  try {
    return JSON.parse(json || '{}') as Record<string, unknown>
  } catch {
    return {}
  }
}

export function countUnreadChatMessages(notifications: AppNotificationRow[], chatId: string): number {
  const cid = chatId.trim().toLowerCase()
  if (!cid) return 0
  return notifications.filter((n) => {
    if (n.read_at || n.type !== 'chat_message') return false
    const p = parsePayload(n.payload_json)
    const id = typeof p.chat_id === 'string' ? p.chat_id.trim().toLowerCase() : ''
    return id === cid
  }).length
}

export async function findTaskChatId(taskListingId: string, responderId: string): Promise<string | null> {
  const tid = taskListingId.trim()
  const rid = responderId.trim()
  if (!tid || !rid) return null
  const chats = await api.get<ChatRow[]>('/v1/chats').catch(() => [] as ChatRow[])
  const row = chats.find(
    (c) => (c.task_listing_id ?? '').trim() === tid && (c.responder_id ?? '').trim() === rid,
  )
  return row?.id?.trim() ?? null
}

export async function ensureTaskChatId(taskListingId: string, responderId: string): Promise<string | null> {
  const existing = await findTaskChatId(taskListingId, responderId)
  if (existing) return existing
  const created = await api
    .post<{ id?: string }>('/v1/chats', { task_listing_id: taskListingId, responder_id: responderId })
    .catch(() => null)
  return created?.id?.trim() ?? null
}

export async function fetchUnreadNotifications(): Promise<AppNotificationRow[]> {
  const rows = await api.get<AppNotificationRow[]>('/v1/notifications').catch(() => [])
  return Array.isArray(rows) ? rows.filter((n) => !n.read_at) : []
}

export async function markChatNotificationsRead(chatId: string): Promise<void> {
  const cid = chatId.trim().toLowerCase()
  if (!cid) return
  const rows = await fetchUnreadNotifications()
  const toRead = rows.filter((n) => {
    if (n.type !== 'chat_message') return false
    const p = parsePayload(n.payload_json)
    return typeof p.chat_id === 'string' && p.chat_id.trim().toLowerCase() === cid
  })
  await Promise.all(
    toRead.map((n) => api.patch(`/v1/notifications/${n.id}/read`, {}).catch(() => undefined)),
  )
}
