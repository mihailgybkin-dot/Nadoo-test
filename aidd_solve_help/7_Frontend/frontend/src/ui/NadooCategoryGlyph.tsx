import { NADOO } from '../theme/nadooTokens'

/** Компактная «буква в градиенте» — стиль Nadoo для категорий (не emoji). */
const TASK_LABEL: Record<string, string> = {
  repair: 'Р',
  driver: 'В',
  cleaning: 'У',
  moving: 'П',
  it: 'IT',
  elderly: 'У',
  garden: 'С',
  other: '…',
}
const RENTAL_LABEL: Record<string, string> = {
  tools: 'И',
  car: 'А',
  moto: 'М',
  electronics: 'Э',
  home: 'Д',
  baby: 'М',
  medical: '+',
  sport: 'С',
  other: '…',
}

type Props = {
  category: string
  kind: 'task' | 'rental'
  size?: number
  className?: string
}

export function NadooCategoryGlyph({ category, kind, size = 40, className = '' }: Props) {
  const map = kind === 'task' ? TASK_LABEL : RENTAL_LABEL
  const label = map[category] ?? '?'
  const fontSize =
    label.length <= 1 ? size * 0.38 : label.length === 2 ? size * 0.32 : size * 0.26
  const grad =
    kind === 'task'
      ? `linear-gradient(135deg, ${NADOO.forest} 0%, ${NADOO.mint} 100%)`
      : `linear-gradient(135deg, ${NADOO.mapRental} 0%, ${NADOO.violet} 100%)`

  return (
    <div
      className={`flex items-center justify-center shrink-0 font-black text-white shadow-lg border border-white/15 ${className}`.trim()}
      style={{
        width: size,
        height: size,
        borderRadius: Math.max(10, size * 0.28),
        background: grad,
        fontSize,
      }}
      aria-hidden
    >
      {label}
    </div>
  )
}
