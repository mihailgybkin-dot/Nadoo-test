/**
 * Метаданные задания в конце поля description (как в CreateTask).
 */

export function parseTaskAssignmentMode(description: string): string | null {
  const d = (description || '').replace(/\r\n/g, '\n').replace(/\r/g, '\n')
  let m = d.match(/\nРежим:\s*(\w+)/i)
  if (!m) m = d.match(/^Режим:\s*(\w+)/im)
  return m?.[1]?.toLowerCase() ?? null
}

/** Устойчивое определение режима «выбор исполнителя», даже при сбое строкового парсинга. */
export function isChooseAssignmentDescription(description: string): boolean {
  if (parseTaskAssignmentMode(description) === 'choose') return true
  const d = (description || '').replace(/\r\n/g, '\n').replace(/\r/g, '\n')
  if (/\n\s*режим\s*:\s*choose\b/i.test(d) || /^\s*режим\s*:\s*choose\b/im.test(d)) return true
  return /режим\s*:\s*choose\b/i.test(d)
}

/**
 * Заказчик должен видеть выбор исполнителя: либо явный «Режим: choose» в описании,
 * либо статус после отклика (бэкенд выставляет pending_selection — источник правды при расхождении парсера).
 */
export function shouldShowCustomerExecutorChoice(description: string, listingStatus?: string | null): boolean {
  const st = (listingStatus ?? '').trim().toLowerCase()
  if (st === 'pending_selection') return true
  return isChooseAssignmentDescription(description)
}

/** Таймер выбора исполнителя (мм:сс). */
export function formatExecutorSelectionCountdown(iso: string | null | undefined, nowMs: number): string | null {
  if (!iso?.trim()) return null
  const end = Date.parse(iso.trim())
  if (!Number.isFinite(end)) return null
  const left = Math.max(0, end - nowMs)
  const sec = Math.ceil(left / 1000)
  const m = Math.floor(sec / 60)
  const s = sec % 60
  return `${m}:${String(s).padStart(2, '0')}`
}
