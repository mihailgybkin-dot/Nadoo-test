import type { CSSProperties } from 'react'

/**
 * Material Symbols Outlined: глиф рисуется именем `name` как text-content.
 * `filled` — переключает FILL 0/1 (по умолчанию outlined).
 * `weight` — толщина (100..700), `size` — пиксели.
 */
export type IconProps = {
  name: string
  filled?: boolean
  weight?: 100 | 200 | 300 | 400 | 500 | 600 | 700
  size?: number
  className?: string
  style?: CSSProperties
  'aria-label'?: string
}

export function Icon({
  name,
  filled = false,
  weight = 400,
  size,
  className = '',
  style,
  'aria-label': ariaLabel,
}: IconProps) {
  const variation = `'FILL' ${filled ? 1 : 0}, 'wght' ${weight}, 'GRAD' 0, 'opsz' ${size ?? 24}`
  return (
    <span
      className={`material-symbols-outlined ${className}`}
      aria-hidden={ariaLabel ? undefined : true}
      aria-label={ariaLabel}
      style={{ fontVariationSettings: variation, fontSize: size, lineHeight: 1, ...style }}
    >
      {name}
    </span>
  )
}
