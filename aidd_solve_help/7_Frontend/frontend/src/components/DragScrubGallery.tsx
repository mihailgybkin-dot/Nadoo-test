import {
  useCallback,
  useEffect,
  useRef,
  useState,
  type CSSProperties,
  type ReactNode,
} from 'react'

export type DragScrubMedia = {
  url: string
  isVideo?: boolean
}

type Props = {
  items: DragScrubMedia[]
  index: number
  onIndexChange: (index: number) => void
  className?: string
  /** cover — аренда; contain — задания с тёмным фоном */
  objectFit?: 'cover' | 'contain'
  emptyFallback?: ReactNode
  topOverlay?: ReactNode
  showArrows?: boolean
  showDots?: boolean
  prevLabel?: string
  nextLabel?: string
  slideLabel?: (n: number) => string
  /** Градиент снизу под контент карточки */
  bottomFade?: boolean
}

/**
 * Галерея «в руке»: зажал палец/мышь — кадр едет за жестом, отпустил — мягко к ближайшему фото.
 */
export function DragScrubGallery({
  items,
  index,
  onIndexChange,
  className = '',
  objectFit = 'cover',
  emptyFallback,
  topOverlay,
  showArrows = true,
  showDots = true,
  prevLabel = 'Предыдущее фото',
  nextLabel = 'Следующее фото',
  slideLabel = (n) => `Слайд ${n}`,
  bottomFade = true,
}: Props) {
  const viewportRef = useRef<HTMLDivElement | null>(null)
  const [dragPx, setDragPx] = useState(0)
  const [dragging, setDragging] = useState(false)
  const startRef = useRef<{
    x: number
    y: number
    width: number
    pointerId: number
  } | null>(null)
  const axisRef = useRef<'h' | 'v' | null>(null)
  const dragPxRef = useRef(0)

  const count = items.length
  const safeIndex = count === 0 ? 0 : Math.min(Math.max(0, index), count - 1)

  useEffect(() => {
    dragPxRef.current = dragPx
  }, [dragPx])

  useEffect(() => {
    if (!dragging) setDragPx(0)
  }, [safeIndex, dragging])

  const finishDrag = useCallback(
    (clientX: number) => {
      const start = startRef.current
      startRef.current = null
      const axis = axisRef.current
      axisRef.current = null
      setDragging(false)

      if (!start || axis !== 'h' || count <= 1) {
        setDragPx(0)
        return
      }
      const dx = clientX - start.x
      const w = Math.max(1, start.width)
      const threshold = Math.min(120, w * 0.2)
      let next = safeIndex
      if (dx < -threshold && safeIndex < count - 1) next = safeIndex + 1
      else if (dx > threshold && safeIndex > 0) next = safeIndex - 1
      setDragPx(0)
      if (next !== safeIndex) onIndexChange(next)
    },
    [count, onIndexChange, safeIndex],
  )

  const onPointerDown = (e: React.PointerEvent) => {
    if (count <= 1) return
    if (e.button !== 0 && e.pointerType === 'mouse') return
    const target = e.target as HTMLElement | null
    if (target?.closest('button, a, video')) return
    const width = viewportRef.current?.clientWidth ?? 1
    startRef.current = { x: e.clientX, y: e.clientY, width, pointerId: e.pointerId }
    axisRef.current = null
    dragPxRef.current = 0
    setDragPx(0)
    setDragging(true)
    try {
      viewportRef.current?.setPointerCapture(e.pointerId)
    } catch {
      /* ignore */
    }
  }

  const onPointerMove = (e: React.PointerEvent) => {
    const start = startRef.current
    if (!start || start.pointerId !== e.pointerId) return
    const dx = e.clientX - start.x
    const dy = e.clientY - start.y
    if (!axisRef.current) {
      if (Math.abs(dx) < 8 && Math.abs(dy) < 8) return
      axisRef.current = Math.abs(dx) >= Math.abs(dy) ? 'h' : 'v'
      if (axisRef.current === 'v') {
        // Вертикальный скролл страницы — отпускаем жест галереи
        startRef.current = null
        setDragging(false)
        setDragPx(0)
        try {
          viewportRef.current?.releasePointerCapture(e.pointerId)
        } catch {
          /* ignore */
        }
        return
      }
    }
    if (axisRef.current !== 'h') return
    e.preventDefault()
    let o = dx
    // Резина на краях
    if (safeIndex === 0 && o > 0) o *= 0.32
    if (safeIndex === count - 1 && o < 0) o *= 0.32
    dragPxRef.current = o
    setDragPx(o)
  }

  const onPointerUp = (e: React.PointerEvent) => {
    if (!startRef.current || startRef.current.pointerId !== e.pointerId) return
    finishDrag(e.clientX)
    try {
      viewportRef.current?.releasePointerCapture(e.pointerId)
    } catch {
      /* ignore */
    }
  }

  const goPrev = () => {
    if (safeIndex > 0) onIndexChange(safeIndex - 1)
    else if (count > 1) onIndexChange(count - 1)
  }
  const goNext = () => {
    if (safeIndex < count - 1) onIndexChange(safeIndex + 1)
    else if (count > 1) onIndexChange(0)
  }

  const fitClass = objectFit === 'contain' ? 'object-contain bg-black/70' : 'object-cover object-center'
  const trackStyle: CSSProperties = {
    transform: `translate3d(calc(${-safeIndex * 100}% + ${dragPx}px), 0, 0)`,
    transition: dragging ? 'none' : 'transform 320ms cubic-bezier(0.22, 1, 0.36, 1)',
    willChange: 'transform',
  }

  return (
    <section className={`relative w-full overflow-hidden bg-surface-container-low ${className}`}>
      <div
        ref={viewportRef}
        className={`relative h-full w-full touch-pan-y select-none ${
          count > 1 ? (dragging ? 'cursor-grabbing' : 'cursor-grab') : ''
        }`}
        style={{ touchAction: count > 1 ? 'pan-y' : 'auto' }}
        onPointerDown={onPointerDown}
        onPointerMove={onPointerMove}
        onPointerUp={onPointerUp}
        onPointerCancel={onPointerUp}
      >
        {count === 0 ? (
          <div className="h-full w-full flex items-center justify-center">{emptyFallback}</div>
        ) : (
          <div className="flex h-full w-full" style={trackStyle}>
            {items.map((item, i) => (
              <div key={`${item.url}-${i}`} className="relative h-full w-full shrink-0 grow-0 basis-full">
                {item.isVideo ? (
                  <video
                    src={item.url}
                    controls={i === safeIndex && !dragging}
                    playsInline
                    preload={Math.abs(i - safeIndex) <= 1 ? 'metadata' : 'none'}
                    className={`h-full w-full ${fitClass}`}
                    draggable={false}
                  />
                ) : (
                  <img
                    src={item.url}
                    alt=""
                    draggable={false}
                    className={`h-full w-full pointer-events-none ${fitClass}`}
                  />
                )}
              </div>
            ))}
          </div>
        )}
        {bottomFade && (
          <div className="pointer-events-none absolute inset-0 bg-gradient-to-t from-background via-transparent to-transparent" />
        )}
      </div>

      {topOverlay}

      {count > 1 && showArrows && (
        <>
          <button
            type="button"
            aria-label={prevLabel}
            onClick={goPrev}
            className="absolute left-3 top-1/2 z-10 -translate-y-1/2 w-10 h-10 rounded-full bg-surface/55 backdrop-blur border border-white/10 text-on-surface flex items-center justify-center"
          >
            ‹
          </button>
          <button
            type="button"
            aria-label={nextLabel}
            onClick={goNext}
            className="absolute right-3 top-1/2 z-10 -translate-y-1/2 w-10 h-10 rounded-full bg-surface/55 backdrop-blur border border-white/10 text-on-surface flex items-center justify-center"
          >
            ›
          </button>
        </>
      )}

      {count > 1 && showDots && (
        <div className="absolute bottom-3 left-0 right-0 z-10 flex justify-center gap-1.5 pointer-events-auto">
          {items.slice(0, 12).map((_, i) => (
            <button
              key={i}
              type="button"
              aria-label={slideLabel(i + 1)}
              onClick={() => onIndexChange(i)}
              className={`h-1.5 rounded-full transition-all ${
                i === safeIndex ? 'w-6 bg-white/90' : 'w-2 bg-white/35'
              }`}
            />
          ))}
        </div>
      )}
    </section>
  )
}
