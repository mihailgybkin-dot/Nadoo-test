/**
 * Админ-панель сотрудников живёт на отдельном хосте. На app.nadoo.ru этот адрес нигде не показываем.
 * Локально: localStorage.setItem('nadoo-force-staff-host', '1') на http://localhost.
 */

/** Только для служебных писем сотрудникам — не выводить в UI пользовательского приложения. */
export const STAFF_LOGIN_ORIGIN = 'https://783t1ys1.nadoo.ru'

const STAFF_HOSTNAME = '783t1ys1.nadoo.ru'
const FORCE_STAFF_HOST_KEY = 'nadoo-force-staff-host'

function forcedLocally(): boolean {
  try {
    return localStorage.getItem(FORCE_STAFF_HOST_KEY) === '1'
  } catch {
    return false
  }
}

export function isStaffHost(): boolean {
  if (typeof window === 'undefined') return false
  const h = window.location.hostname.toLowerCase()
  return h === STAFF_HOSTNAME || (h === 'localhost' && forcedLocally())
}
