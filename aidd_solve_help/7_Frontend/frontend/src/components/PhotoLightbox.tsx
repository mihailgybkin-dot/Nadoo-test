import { useCallback, useEffect, useRef, useState } from 'react'
import { createPortal } from 'react-dom'
import { mediaSrcForDisplay } from '../lib/rentalPreviewUrl'

type Props = {
  urls: string[]
  index: number
  alt?: string
  onClose: () => void
  onIndexChange: (index: number) => void
}

/** Полноэкранный просмотр: тяни пальцем/мышью — кадр едет за жестом. */
export function PhotoLightbox({ urls, index, alt = 'Фото', onClose, onIndexChange }: Props) {
  const safeIndex = Math.min(Math.max(0, index), Math.max(0, urls.length - 1))
  const hasPrev = safeIndex > 0
  const hasNext = safeIndex < urls.length - 1
  const count = urls.length

  const viewportRef = useRef<HTMLDivElement | null>(null)
  const [dragPx, setDragPx] = useState(0)
  const [dragging, setDragging] = useState(false)
  const startRef = useRef<{ x: number; y: number; width: number; pointerId: number } | null>(null)
  const axisRef = useRef<'h' | 'v' | null>(null)

  const goPrev = useCallback(() => {
    if (hasPrev) onIndexChange(safeIndex - 1)
  }, [hasPrev, onIndexChange, safeIndex])

  const goNext = useCallback(() => {
    if (hasNext) onIndexChange(safeIndex + 1)
  }, [hasNext, onIndexChange, safeIndex])

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose()
      else if (e.key === 'ArrowLeft') goPrev()
      else if (e.key === 'ArrowRight') goNext()
    }
    window.addEventListener('keydown', onKey)
    const prevOverflow = document.body.style.overflow
    document.body.style.overflow = 'hidden'
    return () => {
      window.removeEventListener('keydown', onKey)
      document.body.style.overflow = prevOverflow
    }
  }, [onClose, goPrev, goNext])

  useEffect(() => {
    if (!dragging) setDragPx(0)
  }, [safeIndex, dragging])

  const finishDrag = (clientX: number) => {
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
    const threshold = Math.min(120, Math.max(1, start.width) * 0.2)
    let next = safeIndex
    if (dx < -threshold && hasNext) next = safeIndex + 1
    else if (dx > threshold && hasPrev) next = safeIndex - 1
    setDragPx(0)
    if (next !== safeIndex) onIndexChange(next)
  }

  const onPointerDown = (e: React.PointerEvent) => {
    if (count <= 1) return
    if (e.button !== 0 && e.pointerType === 'mouse') return
    const target = e.target as HTMLElement | null
    if (target?.closest('button')) return
    const width = viewportRef.current?.clientWidth ?? 1
    startRef.current = { x: e.clientX, y: e.clientY, width, pointerId: e.pointerId }
    axisRef.current = null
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
    if (!hasPrev && o > 0) o *= 0.32
    if (!hasNext && o < 0) o *= 0.32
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

  if (!urls[safeIndex] && count === 0) return null

  return createPortal(
    <div
      className="fixed inset-0 z-[9999] flex flex-col bg-black/95"
      role="dialog"
      aria-modal="true"
      aria-label="Просмотр фото"
      onClick={onClose}
    >
      <div className="flex items-center justify-between px-4 py-3 shrink-0 safe-area-top">
        <span className="text-sm text-white/80">
          {urls.length > 1 ? `${safeIndex + 1} / ${urls.length}` : alt}
        </span>
        <button
          type="button"
          onClick={(e) => {
            e.stopPropagation()
            onClose()
          }}
          className="flex h-10 w-10 items-center justify-center rounded-full bg-white/15 text-white text-2xl leading-none hover:bg-white/25 active:scale-95"
          aria-label="Закрыть"
        >
          ×
        </button>
      </div>

      <div
        ref={viewportRef}
        className={`relative flex flex-1 items-center justify-center min-h-0 overflow-hidden ${
          count > 1 ? (dragging ? 'cursor-grabbing' : 'cursor-grab') : ''
        }`}
        style={{ touchAction: 'pan-y' }}
        onClick={(e) => e.stopPropagation()}
        onPointerDown={onPointerDown}
        onPointerMove={onPointerMove}
        onPointerUp={onPointerUp}
        onPointerCancel={onPointerUp}
      >
        {hasPrev && (
          <button
            type="button"
            onClick={goPrev}
            className="absolute left-2 z-10 flex h-11 w-11 items-center justify-center rounded-full bg-black/50 text-white text-xl hover:bg-black/70 active:scale-95"
            aria-label="Предыдущее фото"
          >
            ‹
          </button>
        )}
        <div
          className="flex h-full w-full items-center"
          style={{
            transform: `translate3d(calc(${-safeIndex * 100}% + ${dragPx}px), 0, 0)`,
            transition: dragging ? 'none' : 'transform 320ms cubic-bezier(0.22, 1, 0.36, 1)',
            willChange: 'transform',
          }}
        >
          {urls.map((u, i) => (
            <div key={`${u}-${i}`} className="flex h-full w-full shrink-0 grow-0 basis-full items-center justify-center px-2">
              <img
                src={mediaSrcForDisplay(u) ?? u}
                alt={`${alt} ${i + 1}`}
                className="max-h-[calc(100dvh-8rem)] max-w-full object-contain select-none pointer-events-none"
                draggable={false}
              />
            </div>
          ))}
        </div>
        {hasNext && (
          <button
            type="button"
            onClick={goNext}
            className="absolute right-2 z-10 flex h-11 w-11 items-center justify-center rounded-full bg-black/50 text-white text-xl hover:bg-black/70 active:scale-95"
            aria-label="Следующее фото"
          >
            ›
          </button>
        )}
      </div>

      {urls.length > 1 && (
        <div
          className="flex gap-2 overflow-x-auto px-4 py-3 shrink-0 justify-center safe-area-bottom"
          onClick={(e) => e.stopPropagation()}
        >
          {urls.map((u, i) => (
            <button
              key={`${u}-${i}`}
              type="button"
              onClick={() => onIndexChange(i)}
              className={`shrink-0 h-14 w-14 rounded-lg overflow-hidden border-2 ${
                i === safeIndex ? 'border-primary' : 'border-white/20 opacity-70'
              }`}
            >
              <img
                src={mediaSrcForDisplay(u) ?? u}
                alt=""
                className="h-full w-full object-cover"
              />
            </button>
          ))}
        </div>
      )}
    </div>,
    document.body,
  )
}
