import {
  forwardRef,
  useCallback,
  useEffect,
  useRef,
  useState,
  type CSSProperties,
  type ReactNode,
} from 'react'
import { Link } from 'react-router-dom'
import { readBoolPref } from '../lib/notificationPrefs'
import { playUiTick, setUiSoundsEnabled, UI_SOUNDS_KEY } from '../lib/uiSounds'

export type ListingCarouselItem = {
  id: string
  href: string
  kind: string
  lat?: number
  lng?: number
  node: ReactNode
}

type Props = {
  items: ListingCarouselItem[]
  showSoundToggle?: boolean
  onActiveChange?: (item: ListingCarouselItem, index: number) => void
}

const CARD_WIDTH = 240
const CARD_GAP = 12
const CARD_STEP = CARD_WIDTH + CARD_GAP

function prefersReducedMotion(): boolean {
  return typeof window !== 'undefined' && window.matchMedia?.('(prefers-reduced-motion: reduce)').matches === true
}

/**
 * Горизонтальная карусель объявлений «в руке» (как DragScrubGallery):
 * карточка едет за пальцем/мышью с мягкой «резиной» на краях —
 * работает и когда объявление одно, и при свайпе между несколькими.
 */
export const ListingCarousel = forwardRef<HTMLDivElement, Props>(function ListingCarousel(
  { items, showSoundToggle = false, onActiveChange },
  ref,
) {
  const viewportRef = useRef<HTMLDivElement | null>(null)
  const [activeIndex, setActiveIndex] = useState(0)
  const [dragPx, setDragPx] = useState(0)
  const [dragging, setDragging] = useState(false)
  const [soundsOn, setSoundsOn] = useState(() => readBoolPref(UI_SOUNDS_KEY, true))
  const [reduced, setReduced] = useState(prefersReducedMotion)

  const startRef = useRef<{ x: number; y: number; pointerId: number; t: number } | null>(null)
  const axisRef = useRef<'h' | 'v' | null>(null)
  const didDragRef = useRef(false)
  const dragResetTimerRef = useRef<number | null>(null)
  const onActiveChangeRef = useRef(onActiveChange)
  onActiveChangeRef.current = onActiveChange

  const count = items.length
  const safeIndex = count === 0 ? 0 : Math.min(Math.max(0, activeIndex), count - 1)

  useEffect(() => {
    if (activeIndex !== safeIndex) setActiveIndex(safeIndex)
  }, [activeIndex, safeIndex])

  useEffect(() => {
    const mq = window.matchMedia('(prefers-reduced-motion: reduce)')
    const onChange = () => setReduced(mq.matches)
    mq.addEventListener?.('change', onChange)
    return () => mq.removeEventListener?.('change', onChange)
  }, [])

  useEffect(() => {
    return () => {
      if (dragResetTimerRef.current != null) window.clearTimeout(dragResetTimerRef.current)
    }
  }, [])

  const selectIndex = useCallback(
    (next: number) => {
      if (count === 0) return
      const clamped = Math.min(Math.max(0, next), count - 1)
      if (clamped === safeIndex) return
      setActiveIndex(clamped)
      if (!reduced) playUiTick()
      const item = items[clamped]
      if (item) onActiveChangeRef.current?.(item, clamped)
    },
    [count, items, reduced, safeIndex],
  )

  const setViewport = (node: HTMLDivElement | null) => {
    viewportRef.current = node
    if (typeof ref === 'function') ref(node)
    else if (ref) ref.current = node
  }

  const finishDrag = useCallback(
    (clientX: number, pointerId: number) => {
      const start = startRef.current
      const axis = axisRef.current
      startRef.current = null
      axisRef.current = null
      setDragging(false)
      setDragPx(0)

      if (axis === 'h') {
        try {
          if (viewportRef.current?.hasPointerCapture(pointerId)) {
            viewportRef.current.releasePointerCapture(pointerId)
          }
        } catch {
          /* ignore */
        }
      }

      if (start && axis === 'h' && count > 1) {
        const dx = clientX - start.x
        const dt = Math.max(1, performance.now() - start.t)
        const vx = dx / dt
        const threshold = Math.min(90, CARD_STEP * 0.25)
        if ((dx < -threshold || (vx < -0.35 && dx < -20)) && safeIndex < count - 1) {
          selectIndex(safeIndex + 1)
        } else if ((dx > threshold || (vx > 0.35 && dx > 20)) && safeIndex > 0) {
          selectIndex(safeIndex - 1)
        }
      }

      if (didDragRef.current) {
        if (dragResetTimerRef.current != null) window.clearTimeout(dragResetTimerRef.current)
        dragResetTimerRef.current = window.setTimeout(() => {
          didDragRef.current = false
          dragResetTimerRef.current = null
        }, 60)
      }
    },
    [count, safeIndex, selectIndex],
  )

  const onPointerDown = (e: React.PointerEvent<HTMLDivElement>) => {
    if (count === 0) return
    if (e.button !== 0 && e.pointerType === 'mouse') return
    const target = e.target as HTMLElement | null
    if (target?.closest('button, input, textarea, select')) return
    startRef.current = { x: e.clientX, y: e.clientY, pointerId: e.pointerId, t: performance.now() }
    axisRef.current = null
    didDragRef.current = false
  }

  const onPointerMove = (e: React.PointerEvent<HTMLDivElement>) => {
    const start = startRef.current
    if (!start || start.pointerId !== e.pointerId) return
    const dx = e.clientX - start.x
    const dy = e.clientY - start.y
    if (!axisRef.current) {
      if (Math.abs(dx) < 6 && Math.abs(dy) < 6) return
      if (Math.abs(dx) >= Math.abs(dy)) {
        axisRef.current = 'h'
        didDragRef.current = true
        setDragging(true)
        try {
          viewportRef.current?.setPointerCapture(e.pointerId)
        } catch {
          /* ignore */
        }
      } else {
        axisRef.current = 'v'
        startRef.current = null
        return
      }
    }
    if (axisRef.current !== 'h') return
    e.preventDefault()

    let offset = dx
    if (count === 1) {
      // Одно объявление — ощутимый мягкий ход в обе стороны и возврат в центр
      offset = Math.sign(dx) * Math.min(130, Math.abs(dx) * 0.48)
    } else if ((safeIndex === 0 && dx > 0) || (safeIndex === count - 1 && dx < 0)) {
      // Резина на краях ленты
      offset = Math.sign(dx) * Math.min(120, Math.abs(dx) * 0.34)
    }
    setDragPx(offset)
  }

  const onPointerUp = (e: React.PointerEvent<HTMLDivElement>) => {
    if (!startRef.current || startRef.current.pointerId !== e.pointerId) return
    finishDrag(e.clientX, e.pointerId)
  }

  const onClickCapture = (e: React.MouseEvent<HTMLDivElement>) => {
    if (!didDragRef.current) return
    e.preventDefault()
    e.stopPropagation()
    didDragRef.current = false
  }

  const trackStyle: CSSProperties = {
    transform: `translate3d(calc(${-safeIndex * CARD_STEP}px + ${dragPx}px), 0, 0)`,
    transition: dragging || reduced ? 'none' : 'transform 340ms cubic-bezier(0.22, 1, 0.36, 1)',
  }

  return (
    <div>
      {showSoundToggle ? (
        <div className="px-container-padding flex justify-end pb-1">
          <button
            type="button"
            className="text-[11px] text-white/80 underline-offset-2 hover:underline"
            aria-pressed={soundsOn && !reduced}
            onClick={() => {
              const next = !soundsOn
              setUiSoundsEnabled(next)
              setSoundsOn(next)
            }}
          >
            Звуки интерфейса: {soundsOn && !reduced ? 'вкл' : 'выкл'}
          </button>
        </div>
      ) : null}
      <div
        ref={setViewport}
        className={`listing-carousel no-scrollbar ${dragging ? 'cursor-grabbing' : count > 0 ? 'cursor-grab' : ''}`}
        onPointerDown={onPointerDown}
        onPointerMove={onPointerMove}
        onPointerUp={onPointerUp}
        onPointerCancel={onPointerUp}
        onClickCapture={onClickCapture}
        onDragStart={(e) => e.preventDefault()}
      >
        <div className="listing-carousel__track" style={trackStyle}>
          {items.map((item, index) => {
            const centered = index === safeIndex
            return (
              <Link
                key={item.id}
                to={item.href}
                draggable={false}
                data-carousel-item
                data-carousel-index={index}
                data-kind={item.kind}
                {...(item.lat != null && item.lng != null
                  ? { 'data-lat': String(item.lat), 'data-lng': String(item.lng) }
                  : {})}
                className={
                  'listing-carousel__card bg-surface-container-low/95 rounded-2xl p-3 border border-white/10 shadow-xl text-left' +
                  (centered && !reduced ? ' is-center' : '')
                }
                onFocus={() => selectIndex(index)}
              >
                {item.node}
              </Link>
            )
          })}
        </div>
      </div>
    </div>
  )
})
