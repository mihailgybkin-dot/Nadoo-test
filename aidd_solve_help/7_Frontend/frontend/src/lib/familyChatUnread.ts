import { api } from '../auth'
import {
  countUnreadChatMessages,
  fetchUnreadNotifications,
  markChatNotificationsRead,
} from './rentalChatUnread'

type ChatRow = {
  id: string
  family_parent_id?: string | null
  family_child_id?: string | null
}

export async function findFamilyChatId(peerUserId: string): Promise<string | null> {
  const peer = peerUserId.trim()
  if (!peer) return null
  const chats = await api.get<ChatRow[]>('/v1/chats').catch(() => [] as ChatRow[])
  const row = chats.find(
    (c) =>
      (c.family_parent_id ?? '').trim() === peer || (c.family_child_id ?? '').trim() === peer,
  )
  return row?.id?.trim() ?? null
}

export async function ensureFamilyChatId(peerUserId: string): Promise<string | null> {
  const existing = await findFamilyChatId(peerUserId)
  if (existing) return existing
  const created = await api
    .post<{ id?: string }>('/v1/chats', { family_peer_user_id: peerUserId })
    .catch(() => null)
  return created?.id?.trim() ?? null
}

export { countUnreadChatMessages, fetchUnreadNotifications, markChatNotificationsRead }
