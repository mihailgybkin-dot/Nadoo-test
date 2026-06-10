import { useEffect, useMemo, useRef, useState } from 'react'
import { GameAvatar, type GameEquipped } from '../GameAvatar'
import { getCachedHeroGlb, loadHeroGlb, resetHeroGlb } from '../../lib/heroGlbLoader'
import { getHeroEquippedLoadKey, getHeroLoadPaths, heroGlbPath, heroHas3D } from '../../lib/hero3d'
import { HeroCanvas } from './HeroCanvas'
import { Spinner } from '../../ui/Spinner'

type Mood = 'idle' | 'happy' | 'like' | 'showoff'

type Props = {
  mascot?: string | null
  equipped?: GameEquipped
  mood?: Mood
  variant?: 'compact' | 'stage'
  className?: string
  allow2DFallback?: boolean
}

const STAGE_HEIGHT = 'h-[min(76.5dvh,1008px)] min-h-[min(45dvh,504px)]'
const COMPACT_HEIGHT = 'h-[198px]'

function HeroLoadOverlay({
  className,
  progress,
  error,
  onRetry,
  mascotLabel,
}: {
  className: string
  progress: number
  error: boolean
  onRetry: () => void
  mascotLabel: string
}) {
  return (
    <div className={`flex flex-col items-center justify-center gap-3 w-full ${className}`}>
      {error ? (
        <>
          <p className="text-sm text-red-300 text-center px-4">Не удалось загрузить героя</p>
          <button
            type="button"
            onClick={onRetry}
            className="text-xs font-bold text-primary px-4 py-2 rounded-full border border-primary/40"
          >
            Повторить
          </button>
        </>
      ) : (
        <>
          <Spinner />
          <p className="text-xs font-semibold text-on-surface-variant">
            Загрузка {mascotLabel} {progress}%
          </p>
          <p className="text-[10px] text-on-surface-variant/70">Первый раз может занять 1–2 мин</p>
        </>
      )}
    </div>
  )
}

export function ChildHero3DScene({
  mascot,
  equipped,
  mood = 'idle',
  variant = 'stage',
  className = '',
  allow2DFallback = true,
}: Props) {
  const [webglFailed, setWebglFailed] = useState(false)
  const [glbReady, setGlbReady] = useState(() => !!getCachedHeroGlb(heroGlbPath((mascot ?? 'fox').trim().toLowerCase())))
  const [glbError, setGlbError] = useState(false)
  const [progress, setProgress] = useState(0)
  const [retryKey, setRetryKey] = useState(0)

  const m = (mascot ?? 'fox').trim().toLowerCase()
  const compact = variant === 'compact'
  const boxHeight = compact ? COMPACT_HEIGHT : STAGE_HEIGHT
  const equippedKey = useMemo(
    () => getHeroEquippedLoadKey(m, equipped),
    [
      equipped?.face?.item_id,
      equipped?.face?.code,
      equipped?.head?.item_id,
      equipped?.head?.code,
      equipped?.back?.item_id,
      equipped?.back?.code,
      equipped?.accessory?.item_id,
      equipped?.accessory?.code,
    ],
  )
  const loadPaths = useMemo(() => getHeroLoadPaths(m, equipped), [m, equippedKey])
  const basePath = heroGlbPath(m)
  /** База грузится один раз на маскота; смена аксессуаров не блокирует UI. */
  const baseSessionKey = `${m}:${retryKey}`
  const lastSessionRef = useRef('')
  const loadGenRef = useRef(0)

  useEffect(() => {
    try {
      const c = document.createElement('canvas')
      if (!c.getContext('webgl') && !c.getContext('experimental-webgl')) {
        setWebglFailed(true)
      }
    } catch {
      setWebglFailed(true)
    }
  }, [])

  useEffect(() => {
    if (!heroHas3D(m)) return

    // Для быстрого первого рендера достаточно базы. Аксессуары докачиваются в фоне без блокировки UI.
    const baseCached = !!getCachedHeroGlb(basePath)

    if (lastSessionRef.current === baseSessionKey && baseCached) {
      setGlbError(false)
      setProgress(100)
      setGlbReady(true)
      return
    }

    if (lastSessionRef.current === baseSessionKey) {
      return
    }

    lastSessionRef.current = baseSessionKey
    const gen = ++loadGenRef.current

    if (!baseCached) {
      setGlbReady(false)
      setProgress(0)
    }
    setGlbError(false)

    const run = async () => {
      try {
        // 1) Ждём только базу (быстро показываем персонажа)
        if (!getCachedHeroGlb(basePath)) {
          await loadHeroGlb(basePath, (pct) => {
            if (loadGenRef.current !== gen) return
            setProgress(Math.min(99, Math.round(pct)))
          })
        }
        if (loadGenRef.current !== gen) return
        setProgress(100)
        setGlbReady(true)

        // 2) Аксессуары докачиваем в фоне (не блокируем рендер)
        for (const path of loadPaths) {
          if (loadGenRef.current !== gen) return
          if (getCachedHeroGlb(path)) continue
          try {
            await loadHeroGlb(path)
          } catch {
            /* ignore accessory errors */
          }
        }
      } catch {
        if (loadGenRef.current === gen) {
          setGlbError(true)
          setGlbReady(false)
        }
      }
    }

    void run()
  }, [m, baseSessionKey, basePath, loadPaths])

  if (!heroHas3D(m)) {
    return (
      <GameAvatar
        mascot={mascot}
        equipped={equipped}
        mood={mood}
        size={compact ? 'compact' : 'large'}
        showLabels={!compact}
        className={className}
      />
    )
  }

  if (webglFailed && allow2DFallback) {
    return (
      <GameAvatar
        mascot={mascot}
        equipped={equipped}
        mood={mood}
        size={compact ? 'compact' : 'large'}
        showLabels={!compact}
        className={className}
      />
    )
  }

  return (
    <div
      className={`relative w-full ${boxHeight} overflow-visible ${className}`}
      style={{ touchAction: 'none' }}
    >
      <div className={`absolute inset-0 w-full ${boxHeight}`}>
        {!glbReady || glbError ? (
          <HeroLoadOverlay
            className={boxHeight}
            progress={progress}
            error={glbError}
            onRetry={() => {
              lastSessionRef.current = ''
              loadGenRef.current += 1
              loadPaths.forEach((path) => resetHeroGlb(path))
              setGlbReady(false)
              setProgress(0)
              setRetryKey((k) => k + 1)
            }}
            mascotLabel={m === 'fox' ? 'лисички' : m === 'bear' ? 'Миши' : m === 'eagle' ? 'Орла' : 'героя'}
          />
        ) : (
          <HeroCanvas
            // Важно: не ремоунтим Canvas при смене аксессуара — иначе создаётся ощущение "перезагрузки персонажа".
            key={m}
            mascot={m}
            equipped={equipped}
            mood={mood}
            compact={compact}
            onError={() => setWebglFailed(true)}
          />
        )}
      </div>
      {!compact && glbReady && !glbError && (
        <p className="absolute bottom-2 left-0 right-0 z-10 text-center text-[10px] text-on-surface-variant/80 pointer-events-none">
          Крутите · нажмите на героя для анимации
        </p>
      )}
    </div>
  )
}
