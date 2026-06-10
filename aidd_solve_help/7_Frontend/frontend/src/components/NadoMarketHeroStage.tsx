import type { GameEquipped } from './GameAvatar'
import { ChildHero3DScene } from './hero3d/ChildHero3DScene'

type Props = {
  mascot: string
  equipped?: GameEquipped
  className?: string
  mood?: 'idle' | 'happy' | 'like' | 'showoff'
}

export function NadoMarketHeroStage({ mascot, equipped, className = '', mood = 'idle' }: Props) {
  return (
    <div className={`relative w-full overflow-visible ${className}`}>
      <ChildHero3DScene
        mascot={mascot}
        equipped={equipped}
        mood={mood}
        variant="stage"
        className="w-full bg-transparent"
      />
    </div>
  )
}
