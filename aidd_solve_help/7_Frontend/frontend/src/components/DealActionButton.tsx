import type { ButtonHTMLAttributes, ReactNode } from 'react'

export type DealActionTone = 'cta' | 'green' | 'blue' | 'orange' | 'ghost' | 'warn' | 'danger'

type Props = {
  tone?: DealActionTone
  loading?: boolean
  children: ReactNode
} & Omit<ButtonHTMLAttributes<HTMLButtonElement>, 'children'>

/** Единый вид кнопок в сделках: форма одна, цвет задаёт tone. */
export function DealActionButton({
  tone = 'cta',
  loading = false,
  disabled,
  className,
  children,
  type = 'button',
  ...rest
}: Props) {
  const cls = ['deal-action', `deal-action-${tone}`, className].filter(Boolean).join(' ')
  return (
    <button type={type} className={cls} disabled={disabled || loading} {...rest}>
      {loading ? '...' : children}
    </button>
  )
}
