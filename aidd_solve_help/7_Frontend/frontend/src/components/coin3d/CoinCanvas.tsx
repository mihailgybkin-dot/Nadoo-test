import { Canvas } from '@react-three/fiber'
import { Suspense, useMemo } from 'react'
import { CoinModel } from './CoinModel'

type Props = {
  coinId?: string | null
  className?: string
  compact?: boolean
}

export function CoinCanvas({ coinId, className = '', compact }: Props) {
  const dpr = useMemo(() => (compact ? [1, 1.5] : [1, 2]) as [number, number], [compact])

  return (
    <div className={className}>
      <Canvas
        dpr={dpr}
        gl={{ alpha: true, antialias: true, powerPreference: 'high-performance' }}
        camera={{ position: [0, 0.05, 2.15], fov: 45 }}
        onCreated={({ gl }) => {
          gl.setClearColor(0x000000, 0)
        }}
      >
        <ambientLight intensity={0.9} />
        <directionalLight position={[2.5, 4, 2]} intensity={1.1} />
        <directionalLight position={[-2.5, 1.5, -2]} intensity={0.35} color="#c4b5fd" />
        <Suspense fallback={null}>
          <CoinModel coinId={coinId} compact={compact} />
        </Suspense>
      </Canvas>
    </div>
  )
}

