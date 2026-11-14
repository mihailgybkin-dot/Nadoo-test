/**
 * Яндекс Метрика и Top.Mail.ru — только после согласия на аналитические cookie.
 * Ключ тот же, что на лендинге: nadoo_cookie_consent_v1 { v, analytics }.
 */

const CONSENT_KEY = 'nadoo_cookie_consent_v1'
const FIRST_DEAL_KEY = 'nadoo_goal_first_deal'

type AnalyticsProps = Record<string, string | number | boolean | undefined>

type YmFn = (id: number, method: string, ...args: unknown[]) => void

declare global {
  interface Window {
    ym?: YmFn
  }
}

let booted = false

function metrikaId(): number | null {
  const raw = (import.meta.env.VITE_METRIKA_ID as string | undefined)?.trim()
  if (!raw) return null
  const n = Number(raw)
  return Number.isFinite(n) && n > 0 ? n : null
}

function mailCounterId(): string {
  return (import.meta.env.VITE_MAILRU_COUNTER_ID as string | undefined)?.trim() || ''
}

export function analyticsConsentGranted(): boolean {
  try {
    const raw = localStorage.getItem(CONSENT_KEY)
    if (!raw) return false
    const parsed = JSON.parse(raw) as { v?: number; analytics?: boolean }
    return parsed?.v === 1 && parsed.analytics === true
  } catch {
    return false
  }
}

function loadMetrika(id: number): void {
  if (window.ym) return
  const w = window as Window & { ym?: YmFn & { a?: unknown[]; l?: number } }
  w.ym =
    w.ym ||
    function ymStub(...args: unknown[]) {
      ;(w.ym!.a = w.ym!.a || []).push(args)
    }
  w.ym.l = Date.now()
  const script = document.createElement('script')
  script.async = true
  script.src = 'https://mc.yandex.ru/metrika/tag.js'
  document.head.appendChild(script)
  w.ym(id, 'init', {
    clickmap: true,
    trackLinks: true,
    accurateTrackBounce: true,
  })
}

function loadMailCounter(id: string): void {
  if (document.getElementById('nadoo-mail-counter')) return
  const script = document.createElement('script')
  script.id = 'nadoo-mail-counter'
  script.async = true
  script.src = 'https://top-fwz1.mail.ru/js/code.js'
  script.onload = () => {
    const w = window as Window & { _tmr?: Array<Record<string, string>> }
    w._tmr = w._tmr || []
    w._tmr.push({ id, type: 'pageView', start: String(Date.now()) })
  }
  document.head.appendChild(script)
  const pixel = document.createElement('img')
  pixel.alt = ''
  pixel.width = 1
  pixel.height = 1
  pixel.src = `https://mytopf.com/counter?id=${encodeURIComponent(id)};js=na`
  pixel.style.position = 'absolute'
  pixel.style.left = '-9999px'
  document.body.appendChild(pixel)
}

function bootIfAllowed(): void {
  if (booted || !analyticsConsentGranted()) return
  const id = metrikaId()
  const mail = mailCounterId()
  if (!id && !mail) return
  booted = true
  if (id) loadMetrika(id)
  if (mail) loadMailCounter(mail)
}

export function initAnalytics(): void {
  bootIfAllowed()
  window.addEventListener('nadoo-cookie-consent', () => {
    bootIfAllowed()
  })
}

export function trackEvent(name: string, props?: AnalyticsProps): void {
  if (!analyticsConsentGranted()) return
  bootIfAllowed()
  const id = metrikaId()
  if (id && typeof window.ym === 'function') {
    window.ym(id, 'reachGoal', name, props ?? {})
  }
}

export function trackScreen(screen: string): void {
  trackEvent('screen_view', { screen })
}

export function trackRegistration(): void {
  trackEvent('registration')
}

export function trackListingView(kind: 'rental' | 'task', listingId: string): void {
  trackEvent('listing_view', { kind, listing_id: listingId })
}

export function trackBookingStart(): void {
  trackEvent('booking_start')
  try {
    if (!localStorage.getItem(FIRST_DEAL_KEY)) {
      localStorage.setItem(FIRST_DEAL_KEY, '1')
      trackEvent('first_deal')
    }
  } catch {
    /* ignore */
  }
}
