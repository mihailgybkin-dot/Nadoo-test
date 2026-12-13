import { useEffect, useState } from 'react'
import { isCapacitorNative } from '../lib/authStorage'

/** Фон сплэша под новую тёмную иконку N+. */
export const WELCOME_BG = '#0a0f14'

const STORAGE_KEY = 'nadoo_welcome_shown'
const MIN_MS = 1700
const MAX_MS = 2400
const EXIT_MS = 380

type Phase = 'show' | 'exit' | 'gone'

/**
 * Холодный старт на Android/iOS: бренд N+ / приветствие.
 * Native splash (solid turquoise) → этот overlay → приложение. На web не показываем.
 */
export default function BrandWelcome() {
  if (!isCapacitorNative()) return null
  return <BrandWelcomeNative />
}

function BrandWelcomeNative() {
  const [phase, setPhase] = useState<Phase>(() => {
    try {
      if (sessionStorage.getItem(STORAGE_KEY) === '1') return 'gone'
    } catch {
      /* ignore */
    }
    return 'show'
  })

  useEffect(() => {
    let cancelled = false
    try {
      if (sessionStorage.getItem(STORAGE_KEY) === '1') return
    } catch {
      /* ignore */
    }

    let exitTimer: number | undefined
    let finished = false

    const finish = () => {
      if (finished || cancelled) return
      finished = true
      setPhase('exit')
      exitTimer = window.setTimeout(() => {
        if (cancelled) return
        try {
          sessionStorage.setItem(STORAGE_KEY, '1')
        } catch {
          /* ignore */
        }
        setPhase('gone')
      }, EXIT_MS)
    }

    const minTimer = window.setTimeout(finish, MIN_MS)
    const hardTimer = window.setTimeout(finish, MAX_MS)

    void (async () => {
      try {
        const splashId = '@capacitor/splash-screen'
        const mod = (await import(/* @vite-ignore */ splashId).catch(() => null)) as {
          SplashScreen?: { hide: (opts: { fadeOutDuration: number }) => Promise<void> }
        } | null
        if (mod?.SplashScreen) {
          window.setTimeout(() => {
            void mod.SplashScreen!.hide({ fadeOutDuration: 180 }).catch(() => {})
          }, 120)
        }
      } catch {
        /* ignore */
      }
    })()

    return () => {
      cancelled = true
      window.clearTimeout(minTimer)
      window.clearTimeout(hardTimer)
      if (exitTimer) window.clearTimeout(exitTimer)
    }
  }, [])

  if (phase === 'gone') return null

  return (
    <div
      className={`nadoo-welcome ${phase === 'exit' ? 'nadoo-welcome--exit' : ''}`}
      style={{ background: WELCOME_BG }}
      aria-hidden
    >
      <div className="nadoo-welcome__mark">
        <img
          className="nadoo-welcome__icon"
          src="/brand/nplus.png?v=20261212b"
          alt=""
          width={160}
          height={160}
          draggable={false}
        />
        <span className="nadoo-welcome__shine" />
      </div>
      <p className="nadoo-welcome__tagline">
        Добро пожаловать в Nadoo - Аренда, Задания и Семейные поручения
      </p>
    </div>
  )
}
