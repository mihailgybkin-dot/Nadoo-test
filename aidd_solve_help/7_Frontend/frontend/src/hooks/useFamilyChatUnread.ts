import { useCallback, useEffect, useState } from 'react'
import {
  countUnreadChatMessages,
  ensureFamilyChatId,
  fetchUnreadNotifications,
} from '../lib/familyChatUnread'

export function useFamilyChatUnread(childUserId: string | undefined | null, enabled: boolean) {
  const [chatId, setChatId] = useState<string | null>(null)
  const [unread, setUnread] = useState(0)

  const refresh = useCallback(async () => {
    const cid = childUserId?.trim()
    if (!cid || !enabled) {
      setChatId(null)
      setUnread(0)
      return
    }
    try {
      const [chat, notifs] = await Promise.all([
        ensureFamilyChatId(cid),
        fetchUnreadNotifications(),
      ])
      setChatId(chat)
      setUnread(chat ? countUnreadChatMessages(notifs, chat) : 0)
    } catch {
      /* ignore */
    }
  }, [childUserId, enabled])

  useEffect(() => {
    void refresh()
    if (!enabled || !childUserId?.trim()) return undefined
    const id = window.setInterval(() => void refresh(), 5000)
    return () => window.clearInterval(id)
  }, [refresh, enabled, childUserId])

  return { chatId, unread, refresh }
}
