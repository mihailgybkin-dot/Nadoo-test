import { useEffect, useMemo, useRef, useState } from 'react'
import { GameAvatar, type GameEquipped } from '../GameAvatar'
import {
  clearHeroGlbCache,
  getCachedHeroGlb,
  loadHeroGlb,
} from '../../lib/heroGlbLoader'
import { getHeroEquippedLoadKey, getHeroLoadPaths, heroGlbPath, heroHas3D } from '../../lib/hero3d'
import { HeroCanvas } from './HeroCanvas'
import { Spinner } from '../../ui/Spinner'
import { webGlBlocked } from '../../lib/webglGuard'

type Mood = 'idle' | 'happy' | 'like' | 'showoff'

type Props = {
  mascot?: string | null
  equipped?: GameEquipped
  mood?: Mood
  variant?: 'compact' | 'stage'
  className?: string
  allow2DFallback?: boolean
}

const STAGE_HEIGHT = 'h-[min(50dvh,520px)] min-h-[240px]'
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
          <p className="text-[10px] text-on-surface-variant/80 text-center px-6">
            Нажмите «Повторить» — сбросим кэш и загрузим заново
          </p>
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
          <p className="text-[10px] text-on-surface-variant/70">Первый раз может занять до минуты — дальше мгновенно</p>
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
  const m = (mascot ?? 'fox').trim().toLowerCase()
  const compact = variant === 'compact'
  const boxHeight = compact ? COMPACT_HEIGHT : STAGE_HEIGHT
  const basePath = heroGlbPath(m)
  const [webglFailed, setWebglFailed] = useState(() => webGlBlocked())
  const [glbReady, setGlbReady] = useState(() => !!getCachedHeroGlb(basePath))
  const [glbError, setGlbError] = useState(false)
  const [progress, setProgress] = useState(() => (getCachedHeroGlb(basePath) ? 100 : 0))
  const [retryKey, setRetryKey] = useState(0)
  const loadGenRef = useRef(0)

  const equippedKey = useMemo(
    () => getHeroEquippedLoadKey(m, equipped),
    [
      equipped?.face?.item_id,
      equipped?.face?.code,
      equipped?.head?.item_id,
      equipped?.head?.code,
      equipped?.back?.item_id,
      equipped?.back?.code,
      equipped?.body?.item_id,
      equipped?.body?.code,
      equipped?.feet?.item_id,
      equipped?.feet?.code,
      equipped?.accessory?.item_id,
      equipped?.accessory?.code,
    ],
  )
  const accessoryPaths = useMemo(() => {
    const paths = getHeroLoadPaths(m, equipped)
    return paths.filter((p) => p !== basePath)
  }, [m, equippedKey, basePath])

  useEffect(() => {
    if (webGlBlocked()) {
      setWebglFailed(true)
      return
    }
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
    if (webGlBlocked() || !heroHas3D(m)) return

    const gen = ++loadGenRef.current
    const baseCached = !!getCachedHeroGlb(basePath)

    if (!baseCached) {
      setGlbReady(false)
      setProgress(0)
    }
    setGlbError(false)

    const run = async () => {
      try {
        if (!getCachedHeroGlb(basePath)) {
          await loadHeroGlb(basePath, (pct) => {
            if (loadGenRef.current !== gen) return
            setProgress(Math.min(99, Math.round(pct)))
          }, 'high')
        }
        if (loadGenRef.current !== gen) return
        setProgress(100)
        setGlbReady(true)
      } catch (err) {
        if (loadGenRef.current !== gen) return
        // Отмена при уходе из маркета — сразу пробуем ещё раз, не застреваем на 0%.
        const aborted = err instanceof DOMException && err.name === 'AbortError'
        if (aborted) {
          window.setTimeout(() => {
            if (loadGenRef.current === gen) setRetryKey((k) => k + 1)
          }, 50)
          return
        }
        setGlbError(true)
        setGlbReady(false)
      }
    }

    void run()
  }, [m, basePath, retryKey])

  useEffect(() => {
    if (!glbReady || accessoryPaths.length === 0) return
    void Promise.all(
      accessoryPaths
        .filter((path) => !getCachedHeroGlb(path))
        .map((path) => loadHeroGlb(path, undefined, 'high').catch(() => undefined)),
    )
  }, [glbReady, accessoryPaths])

  if (webGlBlocked() || !heroHas3D(m)) {
    return (
      <GameAvatar
        mascot={mascot}
        equipped={equipped}
        mood={mood}
        size={compact ? 'compact' : 'large'}
        showLabels={false}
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
        showLabels={false}
        className={className}
      />
    )
  }

  const handleRetry = () => {
    loadGenRef.current += 1
    const paths = [basePath, ...accessoryPaths]
    void Promise.all(paths.map((path) => clearHeroGlbCache(path))).finally(() => {
      setGlbError(false)
      setGlbReady(false)
      setProgress(0)
      setRetryKey((k) => k + 1)
    })
  }

  return (
    <div
      className={`relative w-full ${boxHeight} overflow-visible ${className}`}
      style={{ touchAction: 'pan-y' }}
    >
      <div className={`absolute inset-0 w-full ${boxHeight}`}>
        {!glbReady || glbError ? (
          <HeroLoadOverlay
            className={boxHeight}
            progress={progress}
            error={glbError}
            onRetry={handleRetry}
            mascotLabel={m === 'fox' ? 'лисички' : m === 'bear' ? 'Миши' : m === 'eagle' ? 'Орла' : 'героя'}
          />
        ) : (
          <HeroCanvas
            key={m}
            mascot={m}
            equipped={equipped}
            mood={mood}
            compact={compact}
            onError={() => setWebglFailed(true)}
          />
        )}
      </div>
    </div>
  )
}
