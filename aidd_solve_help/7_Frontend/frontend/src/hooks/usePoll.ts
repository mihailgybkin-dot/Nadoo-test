import { useEffect, useRef } from 'react'

/** Периодический опрос + при возврате фокуса на вкладку. */
export function usePoll(callback: () => void, intervalMs: number, enabled = true) {
  const cbRef = useRef(callback)
  cbRef.current = callback

  useEffect(() => {
    if (!enabled || intervalMs <= 0) return
    const tick = () => cbRef.current()
    tick()
    const id = window.setInterval(tick, intervalMs)
    const onFocus = () => tick()
    window.addEventListener('focus', onFocus)
    return () => {
      window.clearInterval(id)
      window.removeEventListener('focus', onFocus)
    }
  }, [enabled, intervalMs])
}
