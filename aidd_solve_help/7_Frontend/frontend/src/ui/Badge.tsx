import type { ReactNode } from 'react'

type Tone = 'success' | 'warning' | 'danger' | 'info' | 'neutral' | 'primary'

const TONE_CLASS: Record<Tone, string> = {
  success: 'bg-secondary/10 text-secondary border-secondary/20',
  warning: 'bg-tertiary/10 text-tertiary border-tertiary/20',
  danger: 'bg-red-500/10 text-red-400 border-red-500/20',
  info: 'bg-primary/15 text-primary border-primary/30',
  primary: 'bg-primary/15 text-primary border-primary/30',
  neutral: 'bg-surface-container-highest text-on-surface-variant border-white/5',
}

export function Badge({
  children,
  tone = 'neutral',
  className = '',
}: {
  children: ReactNode
  tone?: Tone
  className?: string
}) {
  return (
    <span
      className={[
        'inline-flex items-center gap-1 px-sm py-1 rounded-full border',
        'text-[10px] font-bold uppercase tracking-widest whitespace-nowrap',
        TONE_CLASS[tone],
        className,
      ]
        .filter(Boolean)
        .join(' ')}
    >
      {children}
    </span>
  )
}
