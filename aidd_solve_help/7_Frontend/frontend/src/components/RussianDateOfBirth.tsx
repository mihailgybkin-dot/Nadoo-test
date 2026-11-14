import { useEffect, useMemo, useState } from 'react'
import { useTranslation } from 'react-i18next'

type DateParts = { day: string; month: string; year: string }

type Props = {
  value: string
  onChange: (isoDate: string) => void
  className?: string
  required?: boolean
}

function daysInMonth(year: number, month: number): number {
  if (!year || !month) return 31
  return new Date(year, month, 0).getDate()
}

function parseIso(value: string): DateParts {
  if (!value?.trim()) return { day: '', month: '', year: '' }
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(value.trim())
  if (!m) return { day: '', month: '', year: '' }
  return {
    year: m[1],
    month: String(Number(m[2])),
    day: String(Number(m[3])),
  }
}

function partsToIso(parts: DateParts): string {
  const { day, month, year } = parts
  if (!day || !month || !year) return ''
  const d = Number(day)
  const mo = Number(month)
  const y = Number(year)
  if (!Number.isFinite(d) || !Number.isFinite(mo) || !Number.isFinite(y)) return ''
  if (mo < 1 || mo > 12 || y < 1900 || y > 2100) return ''
  const maxD = daysInMonth(y, mo)
  const dd = Math.min(Math.max(1, d), maxD)
  return `${y}-${String(mo).padStart(2, '0')}-${String(dd).padStart(2, '0')}`
}

/** Значение ISO yyyy-mm-dd; UI: день / месяц / год по-русски. */
export function RussianDateOfBirth({ value, onChange, className = '', required }: Props) {
  const { t } = useTranslation()
  const [parts, setParts] = useState<DateParts>(() => parseIso(value))

  const monthNames = useMemo(
    () =>
      Array.from({ length: 12 }, (_, i) => t(`ui.month${i + 1}` as 'ui.month1')),
    [t],
  )

  useEffect(() => {
    setParts((prev) => (partsToIso(prev) === value ? prev : parseIso(value)))
  }, [value])

  const currentYear = new Date().getFullYear()
  const years = useMemo(() => {
    const out: number[] = []
    for (let y = currentYear; y >= currentYear - 80; y--) out.push(y)
    return out
  }, [currentYear])

  const update = (patch: Partial<DateParts>) => {
    setParts((prev) => {
      const next = { ...prev, ...patch }
      if (next.year && next.month && next.day) {
        const maxD = daysInMonth(Number(next.year), Number(next.month))
        if (Number(next.day) > maxD) next.day = String(maxD)
      }
      onChange(partsToIso(next))
      return next
    })
  }

  const maxDay =
    parts.year && parts.month ? daysInMonth(Number(parts.year), Number(parts.month)) : 31

  const selectClass =
    'w-full min-h-[44px] cursor-pointer bg-surface-container-highest text-on-surface border border-white/10 rounded-lg px-3 py-3 text-sm focus:outline-none focus:ring-2 focus:ring-primary/50 focus:border-primary'

  return (
    <div className={className}>
      <div className="grid grid-cols-3 gap-2">
        <div>
          <label className="text-xs text-on-surface-variant block mb-1">{t('ui.dobDay')}</label>
          <select
            required={required}
            className={selectClass}
            value={parts.day}
            onChange={(e) => update({ day: e.target.value })}
          >
            <option value="">—</option>
            {Array.from({ length: maxDay }, (_, i) => i + 1).map((d) => (
              <option key={d} value={String(d)}>
                {d}
              </option>
            ))}
          </select>
        </div>
        <div>
          <label className="text-xs text-on-surface-variant block mb-1">{t('ui.dobMonth')}</label>
          <select
            required={required}
            className={selectClass}
            value={parts.month}
            onChange={(e) => update({ month: e.target.value })}
          >
            <option value="">—</option>
            {monthNames.map((name, i) => (
              <option key={name} value={String(i + 1)}>
                {name}
              </option>
            ))}
          </select>
        </div>
        <div>
          <label className="text-xs text-on-surface-variant block mb-1">{t('ui.dobYear')}</label>
          <select
            required={required}
            className={selectClass}
            value={parts.year}
            onChange={(e) => update({ year: e.target.value })}
          >
            <option value="">—</option>
            {years.map((y) => (
              <option key={y} value={String(y)}>
                {y}
              </option>
            ))}
          </select>
        </div>
      </div>
    </div>
  )
}
