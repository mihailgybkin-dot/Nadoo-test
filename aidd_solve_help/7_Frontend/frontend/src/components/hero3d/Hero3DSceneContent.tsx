import { LayeredGlbCharacter } from './LayeredGlbCharacter'
import type { GameEquipped } from '../GameAvatar'

type Mood = 'idle' | 'happy' | 'like' | 'showoff'

type Props = {
  mascot: string
  equipped?: GameEquipped
  mood?: Mood
}

/** Герой без Bounds — иначе камера сбрасывается вдаль после зума. */
export function Hero3DSceneContent({ mascot, equipped, mood = 'idle' }: Props) {
  const m = (mascot ?? 'fox').trim().toLowerCase()
  return (
    <>
      <ambientLight intensity={0.85} />
      <directionalLight position={[4, 6, 5]} intensity={1.15} />
      <directionalLight position={[-3, 3, -2]} intensity={0.45} color="#c4b5fd" />
      <pointLight position={[0, 2, 3]} intensity={0.35} color="#00ecec" />
      <LayeredGlbCharacter mascot={m} equipped={equipped} mood={mood} />
    </>
  )
}
