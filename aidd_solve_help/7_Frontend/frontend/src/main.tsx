import '@mantine/core/styles.css'
import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { BrowserRouter } from 'react-router-dom'
import { MantineProvider, localStorageColorSchemeManager } from '@mantine/core'
import App from './App'
import './index.css'
import './theme/useThemeMode'
import './i18n'
import { initAnalytics } from './lib/analytics'
import { bindUiSoundUnlock } from './lib/uiSounds'
import './fonts'
import { initObservability } from './lib/observability'
import { isEmptyPromiseRejection } from './lib/promiseRejection'
import { isExternalMapGlError } from './lib/mapGlErrors'

initObservability()
initAnalytics()
bindUiSoundUnlock()

const colorSchemeManager = localStorageColorSchemeManager({ key: 'nadoo-color-scheme' })

function installFetchDebugWrap() {
  if (typeof window === 'undefined') return
  if (typeof window.fetch !== 'function') return
  const w = window as unknown as { __nadoo_fetch_wrapped__?: boolean }
  if (w.__nadoo_fetch_wrapped__) return
  w.__nadoo_fetch_wrapped__ = true

  const originalFetch = window.fetch.bind(window)
  window.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
    let url = ''
    try {
      if (typeof input === 'string') url = input
      else if (input instanceof URL) url = input.toString()
      else url = (input as Request).url || ''
    } catch {
      /* ignore */
    }

    try {
      return await originalFetch(input, init)
    } catch (e) {
      // VK ID SDK: телеметрия может блокироваться (AdBlock/Brave/прокси). Это не должно ломать приложение.
      if (url.includes('https://id.vk.ru/stat_events_vkid_sdk')) {
        return new Response('{}', {
          status: 200,
          headers: { 'Content-Type': 'application/json; charset=utf-8' },
        })
      }
      const base = typeof window !== 'undefined' ? window.location.origin : ''
      const msg = e instanceof Error ? e.message : String(e)
      const err = new Error(`Failed to fetch: ${url || '<unknown url>'}\nOrigin: ${base}\n${msg}`)
      ;(err as unknown as { cause?: unknown }).cause = e
      throw err
    }
  }) as typeof window.fetch
}

function installFatalOverlay() {
  if (typeof window === 'undefined') return
  const id = '__nadoo_fatal_overlay__'
  const show = (title: string, detail: string) => {
    let el = document.getElementById(id)
    if (!el) {
      el = document.createElement('div')
      el.id = id
      el.style.position = 'fixed'
      el.style.inset = '0'
      el.style.zIndex = '2147483647'
      el.style.background = 'rgba(10,12,18,0.92)'
      el.style.color = '#e9ecef'
      el.style.fontFamily = 'ui-sans-serif, system-ui, -apple-system, Segoe UI, Roboto, Arial'
      el.style.padding = '20px'
      el.style.overflow = 'auto'
      document.body.appendChild(el)
    }
    el.innerHTML = `
      <div style="max-width:820px;margin:0 auto;">
        <div style="font-size:18px;font-weight:800;margin-bottom:10px;">${title}</div>
        <div style="font-size:13px;opacity:0.85;white-space:pre-wrap;line-height:1.45;">${detail
          .replace(/&/g, '&amp;')
          .replace(/</g, '&lt;')
          .replace(/>/g, '&gt;')}</div>
        <div style="margin-top:16px;display:flex;gap:10px;flex-wrap:wrap;">
          <button id="__nadoo_reload__" style="padding:10px 14px;border-radius:10px;border:1px solid rgba(255,255,255,0.15);background:#07fbb4;color:#003825;font-weight:800;cursor:pointer;">Перезагрузить</button>
          <button id="__nadoo_close__" style="padding:10px 14px;border-radius:10px;border:1px solid rgba(255,255,255,0.15);background:rgba(255,255,255,0.06);color:#e9ecef;font-weight:800;cursor:pointer;">Закрыть</button>
        </div>
      </div>
    `
    document.getElementById('__nadoo_reload__')?.addEventListener('click', () => window.location.reload())
    document.getElementById('__nadoo_close__')?.addEventListener('click', () => el?.remove())
  }

  window.addEventListener('error', (ev) => {
    const err = ev.error instanceof Error ? ev.error : null
    const msg = err?.message || String(ev.message || '')
    if (/plugin is not implemented/i.test(msg) || /not implemented on (android|ios)/i.test(msg)) {
      ev.preventDefault()
      console.warn('[nadoo] ignored Capacitor plugin error:', msg)
      return
    }
    if (isExternalMapGlError(msg, String(ev.filename || ''), err?.stack || '')) {
      ev.preventDefault()
      return
    }
    const detail = err?.stack || err?.message || String(ev.message || 'Unknown error')
    show('Ошибка в приложении', detail)
  })
  window.addEventListener('unhandledrejection', (ev) => {
    const r = (ev as PromiseRejectionEvent).reason
    if (isEmptyPromiseRejection(r)) {
      ev.preventDefault()
      return
    }
    const message = r instanceof Error ? r.message : String(r)
    const stack = r instanceof Error ? r.stack ?? '' : ''
    // Capacitor: плагин не в APK / web — не показываем fatal overlay (ломает модерацию RuStore).
    if (/plugin is not implemented/i.test(message) || /not implemented on (android|ios)/i.test(message)) {
      ev.preventDefault()
      console.warn('[nadoo] ignored Capacitor plugin rejection:', message)
      return
    }
    // 2GIS MapGL: сеть, стиль, невалидный ключ — карта деградирует локально, не весь экран.
    if (isExternalMapGlError(message, '', stack)) {
      ev.preventDefault()
      return
    }
    const msg = r instanceof Error ? (r.stack || r.message) : String(r)
    show('Необработанная ошибка (Promise)', msg)
  })
}

installFetchDebugWrap()
installFatalOverlay()

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <MantineProvider colorSchemeManager={colorSchemeManager} defaultColorScheme="dark">
      <BrowserRouter>
        <App />
      </BrowserRouter>
    </MantineProvider>
  </StrictMode>,
)
