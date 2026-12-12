import { heroCombinedPathForMascot, heroGlbPath } from './hero3d'
import { hydrateHeroGlbCache, loadHeroGlb, preloadHeroGlbs, type HeroGlbPriority } from './heroGlbLoader'

export function warmupHeroBase(mascot: string, priority: HeroGlbPriority = 'high'): void {
  const path = heroGlbPath(mascot.trim().toLowerCase())
  hydrateHeroGlbCache([path])
  preloadHeroGlbs([path], priority)
}

export function warmupHeroAssets(mascot: string, itemCodes: string[] = [], priority: HeroGlbPriority = 'low'): void {
  const m = mascot.trim().toLowerCase()
  const paths = new Set<string>([heroGlbPath(m)])
  for (const code of itemCodes) {
    const p = heroCombinedPathForMascot(m, code)
    if (p) paths.add(p)
  }
  const list = [...paths]
  hydrateHeroGlbCache(list)
  preloadHeroGlbs(list, priority)
}

export function warmupHeroAccessory(mascot: string, code: string): void {
  const p = heroCombinedPathForMascot(mascot, code)
  if (!p) return
  hydrateHeroGlbCache([p])
  void loadHeroGlb(p, undefined, 'high').catch(() => {})
}
