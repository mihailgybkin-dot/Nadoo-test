import { Canvas } from '@react-three/fiber'
import { Hero3DSceneContent } from './Hero3DSceneContent'
import { ScrollFriendlyOrbitControls } from './ScrollFriendlyOrbitControls'
import type { GameEquipped } from '../GameAvatar'

type Mood = 'idle' | 'happy' | 'like' | 'showoff'

type Props = {
  mascot: string
  equipped?: GameEquipped
  mood?: Mood
  compact?: boolean
  onError?: () => void
}

/** Камера как на макете: крупный план, только вращение вокруг оси Y. */
const STAGE = {
  position: [0, 1.02, 3.97] as [number, number, number],
  fov: 36,
  target: [0, 1.0, 0] as [number, number, number],
  distance: 3.97,
  polar: Math.PI / 2.12,
}

const COMPACT = {
  position: [0, 1.0, 4.6] as [number, number, number],
  fov: 40,
  target: [0, 0.95, 0] as [number, number, number],
  distance: 4.6,
  polar: Math.PI / 2.12,
}

export function HeroCanvas({ mascot, equipped, mood, compact, onError }: Props) {
  const cam = compact ? COMPACT : STAGE

  return (
    <Canvas
      className="!block !w-full !h-full"
      style={{ width: '100%', height: '100%' }}
      dpr={[1, Math.min(1.5, typeof window !== 'undefined' ? window.devicePixelRatio : 1)]}
      camera={{ position: cam.position, fov: cam.fov, near: 0.1, far: 100 }}
      gl={{ antialias: true, alpha: true, powerPreference: 'high-performance' }}
      onCreated={({ gl }) => {
        try {
          gl.setClearColor(0x000000, 0)
        } catch {
          onError?.()
        }
      }}
    >
      <Hero3DSceneContent mascot={mascot} equipped={equipped} mood={mood} />
      <ScrollFriendlyOrbitControls
        makeDefault
        enableZoom={false}
        enablePan={false}
        enableDamping
        dampingFactor={0.06}
        rotateSpeed={0.9}
        minDistance={cam.distance}
        maxDistance={cam.distance}
        minPolarAngle={cam.polar}
        maxPolarAngle={cam.polar}
        target={cam.target}
      />
    </Canvas>
  )
}
