import { useEffect, useState } from 'react'
import { analyticsConsentGranted } from '../lib/analytics'

const KEY = 'nadoo_cookie_consent_v1'

function save(analytics: boolean) {
  const next = { v: 1, necessary: true, analytics, marketing: false, ts: Date.now() }
  localStorage.setItem(KEY, JSON.stringify(next))
  window.dispatchEvent(new CustomEvent('nadoo-cookie-consent', { detail: next }))
}

/** Короткое согласие на аналитику. Не часть личного кабинета. */
export function AnalyticsConsent() {
  const [open, setOpen] = useState(false)

  useEffect(() => {
    setOpen(!analyticsConsentGranted() && !localStorage.getItem(KEY))
  }, [])

  if (!open) return null

  return (
    <div
      className="fixed bottom-3 left-3 right-3 z-[80] mx-auto max-w-lg rounded-2xl border border-white/15 bg-[#12141c]/95 p-4 text-sm text-white shadow-xl"
      role="dialog"
      aria-labelledby="nadoo-app-cookie-title"
    >
      <p id="nadoo-app-cookie-title" className="font-semibold mb-1">Cookie</p>
      <p className="text-white/80 text-xs mb-3">
        Обязательные cookie уже работают. Яндекс Метрика и Top.Mail.ru включаются только если вы разрешите аналитику.
      </p>
      <div className="flex gap-2">
        <button
          type="button"
          className="flex-1 rounded-xl bg-white/10 py-2 text-xs font-semibold"
          onClick={() => {
            save(false)
            setOpen(false)
          }}
        >
          Только необходимые
        </button>
        <button
          type="button"
          className="flex-1 rounded-xl bg-gradient-cta py-2 text-xs font-semibold"
          onClick={() => {
            save(true)
            setOpen(false)
          }}
        >
          Разрешить аналитику
        </button>
      </div>
    </div>
  )
}
