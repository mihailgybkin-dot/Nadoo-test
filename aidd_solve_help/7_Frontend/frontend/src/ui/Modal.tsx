import { useEffect, type ReactNode } from 'react'
import { createPortal } from 'react-dom'
import { Icon } from './Icon'

type Props = {
  open: boolean
  onClose: () => void
  title?: string
  children: ReactNode
  /** Не закрывать при клике на оверлей. */
  persistent?: boolean
  size?: 'sm' | 'md' | 'lg'
}

const SIZE_CLASS: Record<NonNullable<Props['size']>, string> = {
  sm: 'max-w-sm',
  md: 'max-w-md',
  lg: 'max-w-lg',
}

/** Лёгкий модал (Tailwind, без зависимостей): портал, оверлей, blur, ESC, scroll-lock. */
export function Modal({ open, onClose, title, children, persistent, size = 'sm' }: Props) {
  useEffect(() => {
    if (!open) return
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape' && !persistent) onClose()
    }
    document.addEventListener('keydown', onKey)
    const prevOverflow = document.body.style.overflow
    document.body.style.overflow = 'hidden'
    return () => {
      document.removeEventListener('keydown', onKey)
      document.body.style.overflow = prevOverflow
    }
  }, [open, onClose, persistent])

  if (!open) return null
  return createPortal(
    <div
      className="fixed inset-0 z-[1000] flex items-center justify-center p-4 bg-black/70 backdrop-blur-sm animate-fade-in"
      onClick={() => !persistent && onClose()}
    >
      <div
        className={`w-full ${SIZE_CLASS[size]} max-h-[90vh] overflow-y-auto rounded-2xl glass-panel shadow-2xl shadow-black/60 border border-white/10`}
        onClick={(e) => e.stopPropagation()}
      >
        {title && (
          <div className="flex items-center justify-between px-md py-md border-b border-white/5">
            <h3 className="headline text-lg font-bold text-on-surface">{title}</h3>
            <button
              type="button"
              onClick={onClose}
              aria-label="Закрыть"
              className="w-8 h-8 rounded-full flex items-center justify-center text-on-surface-variant hover:bg-white/5"
            >
              <Icon name="close" size={20} />
            </button>
          </div>
        )}
        <div className="p-md">{children}</div>
      </div>
    </div>,
    document.body,
  )
}
