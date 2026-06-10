import type { ComponentPropsWithoutRef, ElementType, ReactNode } from 'react'

type GlassCardOwnProps<T extends ElementType> = {
  as?: T
  children?: ReactNode
  glow?: 'cyan' | 'purple' | 'none'
  className?: string
}

export type GlassCardProps<T extends ElementType> = GlassCardOwnProps<T> &
  Omit<ComponentPropsWithoutRef<T>, keyof GlassCardOwnProps<T>>

/** Стеклянная карточка: blur + полупрозрачный фон + 1px белая обводка. */
export function GlassCard<T extends ElementType = 'div'>({
  as,
  glow = 'none',
  className = '',
  children,
  // className можно переопределить при необходимости, но по умолчанию радиус = card (как на Home карточках)
  ...rest
}: GlassCardProps<T>) {
  const Component = (as ?? 'div') as ElementType
  const glowClass = glow === 'cyan' ? 'glow-cyan' : glow === 'purple' ? 'glow-purple' : ''
  return (
    <Component
      {...(rest as Record<string, unknown>)}
      className={`glass-panel ${glowClass} rounded-card ${className}`.trim()}
    >
      {children}
    </Component>
  )
}
