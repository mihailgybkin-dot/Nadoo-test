import { FoxGlbCharacter } from './FoxGlbCharacter'
import { GlbErrorBoundary } from './GlbErrorBoundary'
import type { GameEquipped } from '../GameAvatar'

type Mood = 'idle' | 'happy' | 'like' | 'showoff'

type Props = {
  equipped?: GameEquipped
  mood?: Mood
}

export function FoxHeroModel({ equipped, mood }: Props) {
  return (
    <GlbErrorBoundary>
      <FoxGlbCharacter equipped={equipped} mood={mood} />
    </GlbErrorBoundary>
  )
}
