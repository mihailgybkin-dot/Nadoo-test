import { useCallback, useRef, useState, type ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { Spinner } from '../ui/Spinner'

type Props = {
  children: ReactNode
  onRefresh: () => void | Promise<void>
}

/**
 * Обновление страницы:
 * — потянуть вниз у верхнего края (классический pull-to-refresh);
 * — внизу списка: свайп вверх (палец движется вверх), когда страница прокручена до конца.
 *
 * Работает поверх собственного scroll-контейнера. Использует Tailwind + Spinner из ui/.
 */
export default function PullToRefresh({ children, onRefresh }: Props) {
  const { t } = useTranslation()
  const [pullTop, setPullTop] = useState(0)
  const [pullBottom, setPullBottom] = useState(0)
  const [busy, setBusy] = useState(false)
  const [busyFrom, setBusyFrom] = useState<'top' | 'bottom' | null>(null)
  const startY = useRef<number | null>(null)
  const edgeRef = useRef<'top' | 'bottom' | null>(null)
  const scrollEl = useRef<HTMLDivElement>(null)

  const run = useCallback(
    async (from: 'top' | 'bottom') => {
      if (busy) return
      setBusy(true)
      setBusyFrom(from)
      try {
        await onRefresh()
      } finally {
        setBusy(false)
        setBusyFrom(null)
        setPullTop(0)
        setPullBottom(0)
      }
    },
    [busy, onRefresh],
  )

  const atBottom = (el: HTMLDivElement) =>
    el.scrollHeight - el.scrollTop - el.clientHeight <= 6

  const onTouchStart = (e: React.TouchEvent) => {
    if (busy) return
    const el = scrollEl.current
    if (!el) return
    const y = e.touches[0]?.clientY ?? null
    if (y == null) return
    startY.current = y
    if (el.scrollTop <= 0) edgeRef.current = 'top'
    else if (atBottom(el)) edgeRef.current = 'bottom'
    else edgeRef.current = null
  }

  const onTouchMove = (e: React.TouchEvent) => {
    if (startY.current == null || busy || edgeRef.current == null) return
    const el = scrollEl.current
    if (!el) return
    const y = e.touches[0]?.clientY ?? 0

    if (edgeRef.current === 'top') {
      if (el.scrollTop > 2) {
        edgeRef.current = null
        setPullTop(0)
        return
      }
      const dy = Math.max(0, y - startY.current)
      if (dy > 0) setPullTop(Math.min(dy * 0.45, 72))
    } else {
      if (!atBottom(el)) {
        edgeRef.current = null
        setPullBottom(0)
        return
      }
      const dy = Math.max(0, startY.current - y)
      if (dy > 0) setPullBottom(Math.min(dy * 0.45, 72))
    }
  }

  const onTouchEnd = () => {
    if (pullTop > 48) void run('top')
    else if (pullBottom > 48) void run('bottom')
    setPullTop(0)
    setPullBottom(0)
    startY.current = null
    edgeRef.current = null
  }

  const topVisible = pullTop > 0 || (busy && busyFrom === 'top')
  const bottomVisible = pullBottom > 0 || (busy && busyFrom === 'bottom')

  return (
    <div
      ref={scrollEl}
      className="flex-1 min-h-0 overflow-auto relative"
      style={{
        overscrollBehaviorY: 'contain',
        WebkitOverflowScrolling: 'touch',
      }}
      onTouchStart={onTouchStart}
      onTouchMove={onTouchMove}
      onTouchEnd={onTouchEnd}
      onTouchCancel={onTouchEnd}
    >
      <div
        className="overflow-hidden flex items-center justify-center"
        style={{
          height: topVisible ? Math.max(pullTop, busy && busyFrom === 'top' ? 40 : 0) : 0,
          transition: pullTop === 0 && !busy ? 'height 0.2s ease' : undefined,
        }}
      >
        {busy && busyFrom === 'top' ? (
          <Spinner size="sm" />
        ) : pullTop > 8 ? (
          <span className="text-xs text-on-surface-variant">{t('ui.pullToRefreshRelease')}</span>
        ) : null}
      </div>
      {children}
      <div
        className="overflow-hidden flex items-center justify-center"
        style={{
          height: bottomVisible ? Math.max(pullBottom, busy && busyFrom === 'bottom' ? 40 : 0) : 0,
          transition: pullBottom === 0 && !busy ? 'height 0.2s ease' : undefined,
        }}
      >
        {busy && busyFrom === 'bottom' ? (
          <Spinner size="sm" />
        ) : pullBottom > 8 ? (
          <span className="text-xs text-on-surface-variant">{t('ui.pullToRefreshRelease')}</span>
        ) : null}
      </div>
    </div>
  )
}
