import { useCallback, useEffect } from 'react'
import { createPortal } from 'react-dom'
import { mediaSrcForDisplay } from '../lib/rentalPreviewUrl'

type Props = {
  urls: string[]
  index: number
  alt?: string
  onClose: () => void
  onIndexChange: (index: number) => void
}

export function PhotoLightbox({ urls, index, alt = 'Фото', onClose, onIndexChange }: Props) {
  const safeIndex = Math.min(Math.max(0, index), Math.max(0, urls.length - 1))
  const hasPrev = safeIndex > 0
  const hasNext = safeIndex < urls.length - 1
  const currentUrl = urls[safeIndex]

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

  if (!currentUrl) return null

  const src = mediaSrcForDisplay(currentUrl) ?? currentUrl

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
        className="relative flex flex-1 items-center justify-center px-2 min-h-0"
        onClick={(e) => e.stopPropagation()}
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
        <img
          src={src}
          alt={`${alt} ${safeIndex + 1}`}
          className="max-h-[calc(100dvh-8rem)] max-w-full object-contain select-none"
          draggable={false}
        />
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
