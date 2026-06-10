import type { ComponentPropsWithoutRef, ElementType, ReactNode } from 'react'
import { playUiTap } from '../lib/notificationSound'

type Variant = 'cta' | 'soft' | 'ghost' | 'danger'
type Size = 'sm' | 'md' | 'lg'

type Own<T extends ElementType> = {
  as?: T
  variant?: Variant
  size?: Size
  fullWidth?: boolean
  leftIcon?: ReactNode
  rightIcon?: ReactNode
  children?: ReactNode
  className?: string
  disabled?: boolean
}

export type GradientButtonProps<T extends ElementType> = Own<T> &
  Omit<ComponentPropsWithoutRef<T>, keyof Own<T>>

const SIZE_CLASS: Record<Size, string> = {
  sm: 'px-md py-sm text-xs',
  md: 'px-lg py-3 text-sm',
  lg: 'px-lg py-4 text-base',
}

/** Брендовая кнопка из макетов Stitch: cta = градиент purple→blue + glow. */
export function GradientButton<T extends ElementType = 'button'>({
  as,
  variant = 'cta',
  size = 'md',
  fullWidth = false,
  leftIcon,
  rightIcon,
  children,
  className = '',
  disabled,
  ...rest
}: GradientButtonProps<T>) {
  const Component = (as ?? 'button') as ElementType
  const baseColor = (() => {
    switch (variant) {
      case 'cta':
        return 'bg-gradient-cta shadow-cta text-white border border-white/10 hover:opacity-95'
      case 'soft':
        return 'bg-primary/15 text-primary border border-primary/25 hover:bg-primary/25'
      case 'ghost':
        return 'bg-surface-container-highest text-on-surface border border-white/5 hover:bg-white/5'
      case 'danger':
        return 'bg-red-500/10 text-red-400 border border-red-500/20 hover:bg-red-500/20'
    }
  })()

  const Tag = Component as 'button'
  // eslint-disable-next-line @typescript-eslint/no-explicit-any
  const userOnClick = (rest as any).onClick as ((e: unknown) => void) | undefined
  return (
    <Tag
      {...(rest as Record<string, unknown>)}
      onClick={(e: unknown) => {
        try { playUiTap() } catch { /* ignore */ }
        userOnClick?.(e)
      }}
      disabled={disabled as boolean | undefined}
      className={[
        'inline-flex items-center justify-center gap-2 rounded-card font-bold tracking-tight',
        'transition-all active:scale-[0.97] disabled:opacity-50 disabled:cursor-not-allowed disabled:active:scale-100',
        SIZE_CLASS[size],
        baseColor,
        fullWidth ? 'w-full' : '',
        className,
      ]
        .filter(Boolean)
        .join(' ')}
    >
      {leftIcon}
      {children}
      {rightIcon}
    </Tag>
  )
}
