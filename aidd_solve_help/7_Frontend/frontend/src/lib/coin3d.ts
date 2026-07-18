import { staticAssetPath } from './staticAssets'

export const COIN_GLB: Record<string, string> = {
  nadlik: '/models/coins/nadlik.glb',
  nadocoin: '/models/coins/nadocoin.glb',
  nador: '/models/coins/nador.glb',
}

export function coinGlbPath(coinId?: string | null): string {
  const id = (coinId ?? 'nadlik').trim().toLowerCase()
  return staticAssetPath(COIN_GLB[id] ?? COIN_GLB.nadlik)
}

