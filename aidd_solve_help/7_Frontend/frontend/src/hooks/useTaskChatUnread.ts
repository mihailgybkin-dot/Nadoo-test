import { useCallback, useEffect, useState } from 'react'
import {
  countUnreadChatMessages,
  ensureTaskChatId,
  fetchUnreadNotifications,
} from '../lib/taskChatUnread'

export function useTaskChatUnread(
  taskListingId: string | undefined | null,
  responderId: string | undefined | null,
  enabled: boolean,
) {
  const [chatId, setChatId] = useState<string | null>(null)
  const [unread, setUnread] = useState(0)

  const refresh = useCallback(async () => {
    const tid = taskListingId?.trim()
    const rid = responderId?.trim()
    if (!tid || !rid || !enabled) {
      setChatId(null)
      setUnread(0)
      return
    }
    try {
      const [cid, notifs] = await Promise.all([
        ensureTaskChatId(tid, rid),
        fetchUnreadNotifications(),
      ])
      setChatId(cid)
      setUnread(cid ? countUnreadChatMessages(notifs, cid) : 0)
    } catch {
      /* ignore */
    }
  }, [taskListingId, responderId, enabled])

  useEffect(() => {
    void refresh()
    if (!enabled || !taskListingId?.trim() || !responderId?.trim()) return undefined
    const id = window.setInterval(() => void refresh(), 10_000)
    return () => window.clearInterval(id)
  }, [refresh, enabled, taskListingId, responderId])

  return { chatId, unread, refresh }
}
