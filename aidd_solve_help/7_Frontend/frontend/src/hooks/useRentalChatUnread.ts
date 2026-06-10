import { useCallback, useEffect, useState } from 'react'
import {
  countUnreadChatMessages,
  ensureRentalChatId,
  fetchUnreadNotifications,
} from '../lib/rentalChatUnread'

export function useRentalChatUnread(rentalListingId: string | undefined | null, enabled: boolean) {
  const [chatId, setChatId] = useState<string | null>(null)
  const [unread, setUnread] = useState(0)

  const refresh = useCallback(async () => {
    const lid = rentalListingId?.trim()
    if (!lid || !enabled) {
      setChatId(null)
      setUnread(0)
      return
    }
    try {
      const [cid, notifs] = await Promise.all([
        ensureRentalChatId(lid),
        fetchUnreadNotifications(),
      ])
      setChatId(cid)
      setUnread(cid ? countUnreadChatMessages(notifs, cid) : 0)
    } catch {
      /* ignore */
    }
  }, [rentalListingId, enabled])

  useEffect(() => {
    void refresh()
    if (!enabled || !rentalListingId?.trim()) return undefined
    const id = window.setInterval(() => void refresh(), 10_000)
    return () => window.clearInterval(id)
  }, [refresh, enabled, rentalListingId])

  return { chatId, unread, refresh }
}
