import { useEffect, useState } from 'react'
import { coinImg } from '../../lib/childProfile'
import { webGlBlocked } from '../../lib/webglGuard'
import { Spinner } from '../../ui/Spinner'
import { CoinCanvas } from './CoinCanvas'

type Props = {
  coinId?: string | null
  className?: string
}

/** Крупная 3D-монета с PNG-запасным вариантом (страница выбора монеты, кошелёк). */
export function CoinShowcase({ coinId, className = 'w-full h-[min(42dvh,300px)]' }: Props) {
  const [webglFailed, setWebglFailed] = useState(() => webGlBlocked())
  const [loading, setLoading] = useState(() => !webGlBlocked())

  useEffect(() => {
    if (webGlBlocked()) {
      setWebglFailed(true)
      setLoading(false)
      return
    }
    setWebglFailed(false)
    setLoading(true)
    try {
      const c = document.createElement('canvas')
      if (!c.getContext('webgl') && !c.getContext('experimental-webgl')) {
        setWebglFailed(true)
      }
    } catch {
      setWebglFailed(true)
    }
  }, [coinId])

  if (webglFailed) {
    return (
      <img
        src={coinImg(coinId)}
        alt=""
        className={`object-contain drop-shadow-[0_10px_40px_rgba(255,81,250,0.35)] ${className}`}
        draggable={false}
      />
    )
  }

  return (
    <div className={`relative ${className}`}>
      {loading && (
        <div className="absolute inset-0 z-10 flex items-center justify-center pointer-events-none">
          <Spinner />
        </div>
      )}
      <CoinCanvas
        coinId={coinId}
        className="w-full h-full"
        onError={() => setWebglFailed(true)}
        onLoaded={() => setLoading(false)}
      />
    </div>
  )
}
