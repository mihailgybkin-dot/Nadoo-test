/** Герои с 3D-сценой (фаза A: лисичка). */

import { staticAssetPath } from './staticAssets'

export const HEROES_3D_READY = new Set(['fox', 'bear', 'eagle'])

export const FOX_ITEM_CODES = {
  glasses: 'fox_nexus_visor',
  mask: 'fox_neon_mask',
  crown: 'fox_neural_crown',
  wings: 'fox_cyber_wings',
  helmet: 'fox_neon_helmet',
  sword: 'fox_pulse_blade',
  backpack: 'fox_circuit_backpack',
} as const

export const BEAR_ITEM_CODES = {
  mask: 'bear_neon_mask',
  helmet: 'bear_aurora_helmet',
  backpack: 'bear_flux_backpack',
  hammer: 'bear_neon_warhammer',
} as const

export type BearItemCode = (typeof BEAR_ITEM_CODES)[keyof typeof BEAR_ITEM_CODES]

export const EAGLE_ITEM_CODES = {
  goggles: 'eagle_cosmic_visor',
  helmet: 'eagle_hawk_helmet',
  armor: 'eagle_neon_exosuit',
  harvester: 'eagle_arc_harvester',
} as const

export type EagleItemCode = (typeof EAGLE_ITEM_CODES)[keyof typeof EAGLE_ITEM_CODES]

/** @deprecated use FOX_ITEM_CODES.glasses */
export const FOX_GLASSES_ITEM_CODE = FOX_ITEM_CODES.glasses

export type FoxItemCode = (typeof FOX_ITEM_CODES)[keyof typeof FOX_ITEM_CODES]

export type EquippedMap = Record<string, { item_id?: string; name?: string; slot?: string; code?: string }>

/** Объединённые GLB из Blender (персонаж + аксессуар, одна поза). */
const FOX_COMBINED_GLB: Record<FoxItemCode, string> = {
  [FOX_ITEM_CODES.glasses]: '/models/heroes/fox-with-glasses.glb',
  [FOX_ITEM_CODES.mask]: '/models/heroes/fox-with-mask.glb',
  [FOX_ITEM_CODES.crown]: '/models/heroes/fox-with-crown.glb',
  [FOX_ITEM_CODES.wings]: '/models/heroes/fox-with-wings.glb',
  [FOX_ITEM_CODES.helmet]: '/models/heroes/fox-with-helmet.glb',
  [FOX_ITEM_CODES.sword]: '/models/heroes/fox-with-sword.glb',
  [FOX_ITEM_CODES.backpack]: '/models/heroes/fox-with-backpack.glb',
}

const BEAR_COMBINED_GLB: Record<BearItemCode, string> = {
  [BEAR_ITEM_CODES.mask]: '/models/heroes/bear-with-mask.glb',
  [BEAR_ITEM_CODES.helmet]: '/models/heroes/bear-with-helmet.glb',
  [BEAR_ITEM_CODES.backpack]: '/models/heroes/bear-with-backpack.glb',
  [BEAR_ITEM_CODES.hammer]: '/models/heroes/bear-with-hammer.glb',
}

const EAGLE_COMBINED_GLB: Record<EagleItemCode, string> = {
  [EAGLE_ITEM_CODES.goggles]: '/models/heroes/eagle-with-goggles.glb',
  [EAGLE_ITEM_CODES.helmet]: '/models/heroes/eagle-with-helmet.glb',
  [EAGLE_ITEM_CODES.armor]: '/models/heroes/eagle-with-armor.glb',
  [EAGLE_ITEM_CODES.harvester]: '/models/heroes/eagle-with-harvester.glb',
}

export function heroHas3D(mascot?: string | null): boolean {
  const m = (mascot ?? 'fox').trim().toLowerCase()
  return HEROES_3D_READY.has(m)
}

export function heroGlbPath(mascot: string): string {
  return staticAssetPath(`/models/heroes/${mascot.trim().toLowerCase()}.glb`)
}

export function heroFoxBasePath(): string {
  return heroGlbPath('fox')
}

export function heroCombinedPath(code: string): string | null {
  const c = code.trim().toLowerCase() as FoxItemCode
  const path = FOX_COMBINED_GLB[c]
  return path ? staticAssetPath(path) : null
}

export function heroCombinedPathForMascot(mascot: string, code: string): string | null {
  const m = mascot.trim().toLowerCase()
  const c = code.trim().toLowerCase()
  if (m === 'fox') return heroCombinedPath(c)
  if (m === 'bear') {
    const path = BEAR_COMBINED_GLB[c as BearItemCode]
    return path ? staticAssetPath(path) : null
  }
  if (m === 'eagle') {
    const path = EAGLE_COMBINED_GLB[c as EagleItemCode]
    return path ? staticAssetPath(path) : null
  }
  return null
}

export function heroMarketPreviewPath(code: string): string {
  const c = code.trim().toLowerCase()
  if (c === FOX_ITEM_CODES.mask) return '/market/fox-mask-preview.png'
  if (c === FOX_ITEM_CODES.crown) return '/market/fox-crown-preview.png'
  if (c === FOX_ITEM_CODES.wings) return '/market/fox-wings-preview.png'
  if (c === FOX_ITEM_CODES.helmet) return '/market/fox-helmet-preview.png'
  if (c === FOX_ITEM_CODES.sword) return '/market/fox-sword-preview.png'
  if (c === FOX_ITEM_CODES.backpack) return '/market/fox-backpack-preview.png'
  return '/market/fox-glasses-preview.png'
}

export function heroMarketPreviewPathForMascot(mascot: string, code: string): string {
  const m = (mascot ?? 'fox').trim().toLowerCase()
  const c = (code ?? '').trim().toLowerCase()
  if (m === 'bear') {
    if (c === BEAR_ITEM_CODES.mask) return '/market/bear-mask-preview.png'
    if (c === BEAR_ITEM_CODES.helmet) return '/market/bear-helmet-preview.png'
    if (c === BEAR_ITEM_CODES.backpack) return '/market/bear-backpack-preview.png'
    if (c === BEAR_ITEM_CODES.hammer) return '/market/bear-hammer-preview.png'
  }
  if (m === 'eagle') {
    if (c === EAGLE_ITEM_CODES.goggles) return '/market/eagle-goggles-preview.png'
    if (c === EAGLE_ITEM_CODES.helmet) return '/market/eagle-helmet-preview.png'
    if (c === EAGLE_ITEM_CODES.armor) return '/market/eagle-armor-preview.png'
    if (c === EAGLE_ITEM_CODES.harvester) return '/market/eagle-harvester-preview.png'
  }
  return heroMarketPreviewPath(c)
}

function equippedCode(entry?: EquippedMap[string]): string {
  return (entry?.code ?? '').trim().toLowerCase()
}

export function getHeroEquippedLoadKey(mascot: string, equipped?: EquippedMap): string {
  const m = mascot.trim().toLowerCase()
  if (m === 'fox') return getFoxEquippedLoadKey(equipped)
  const codes = [
    equippedCode(equipped?.face),
    equippedCode(equipped?.head),
    equippedCode(equipped?.back),
    equippedCode(equipped?.accessory),
    equippedCode(equipped?.body),
    equippedCode(equipped?.feet),
  ].filter(Boolean)
  return codes.join('|') || 'base'
}

export function getHeroLoadPaths(mascot: string, equipped?: EquippedMap): string[] {
  const m = mascot.trim().toLowerCase()
  return [
    heroGlbPath(m),
    ...getHeroAccessoryLayers(m, equipped).map((layer) => layer.path),
  ]
}

export function heroPrimaryGlbPath(mascot: string, equipped?: EquippedMap): string {
  const m = mascot.trim().toLowerCase()
  const pick = (slot?: EquippedMap[string]) => {
    const code = equippedCode(slot)
    return code ? heroCombinedPathForMascot(m, code) : null
  }
  const combined =
    pick(equipped?.face)
    ?? pick(equipped?.head)
    ?? pick(equipped?.back)
    ?? pick(equipped?.accessory)
    ?? pick(equipped?.body)
    ?? pick(equipped?.feet)
  return combined ?? heroGlbPath(m)
}

function resolveFaceCode(equipped?: EquippedMap): FoxItemCode | null {
  const faceCode = equippedCode(equipped?.face)
  if (faceCode === FOX_ITEM_CODES.glasses || faceCode === FOX_ITEM_CODES.mask) {
    return faceCode as FoxItemCode
  }
  const name = equipped?.face?.name?.toLowerCase() ?? ''
  if (name.includes('очки') || name.includes('visor') || name.includes('nexus')) {
    return FOX_ITEM_CODES.glasses
  }
  if (name.includes('маск')) return FOX_ITEM_CODES.mask
  return null
}

function resolveHeadCode(equipped?: EquippedMap): FoxItemCode | null {
  const code = equippedCode(equipped?.head)
  if (code === FOX_ITEM_CODES.crown) return FOX_ITEM_CODES.crown
  if (code === FOX_ITEM_CODES.helmet) return FOX_ITEM_CODES.helmet
  const name = equipped?.head?.name?.toLowerCase() ?? ''
  if (name.includes('корон')) return FOX_ITEM_CODES.crown
  if (name.includes('шлем') || name.includes('helmet')) return FOX_ITEM_CODES.helmet
  return null
}

function resolveBackCode(equipped?: EquippedMap): FoxItemCode | null {
  const code = equippedCode(equipped?.back)
  if (code === FOX_ITEM_CODES.wings) return FOX_ITEM_CODES.wings
  if (code === FOX_ITEM_CODES.backpack) return FOX_ITEM_CODES.backpack
  const name = equipped?.back?.name?.toLowerCase() ?? ''
  if (name.includes('крыл')) return FOX_ITEM_CODES.wings
  if (name.includes('рюкз') || name.includes('backpack') || name.includes('quit')) return FOX_ITEM_CODES.backpack
  return null
}

function resolveAccessoryCode(equipped?: EquippedMap): FoxItemCode | null {
  const code = equippedCode(equipped?.accessory)
  if (code === FOX_ITEM_CODES.sword) return FOX_ITEM_CODES.sword
  const name = equipped?.accessory?.name?.toLowerCase() ?? ''
  if (name.includes('меч') || name.includes('blade') || name.includes('pulse')) return FOX_ITEM_CODES.sword
  return null
}

/** Аксессуары по слотам (лицо — один; голова, спина и accessory дополняют). */
export function getFoxEquippedAccessoryCodes(equipped?: EquippedMap): FoxItemCode[] {
  const codes: FoxItemCode[] = []
  const face = resolveFaceCode(equipped)
  const head = resolveHeadCode(equipped)
  const back = resolveBackCode(equipped)
  const accessory = resolveAccessoryCode(equipped)
  if (face) codes.push(face)
  if (head) codes.push(head)
  if (back) codes.push(back)
  if (accessory) codes.push(accessory)
  return codes
}

/** Стабильный ключ экипировки (без лишних перезагрузок GLB). */
export function getFoxEquippedLoadKey(equipped?: EquippedMap): string {
  return getFoxEquippedAccessoryCodes(equipped).join('|') || 'base'
}

/** Только база + Blender-сборки надетых слотов (без дублирования). */
export function getFoxHeroLoadPaths(equipped?: EquippedMap): string[] {
  const paths = [heroFoxBasePath()]
  for (const code of getFoxEquippedAccessoryCodes(equipped)) {
    const p = heroCombinedPath(code)
    if (p) paths.push(p)
  }
  return paths
}

export type FoxAccessoryLayer = { code: FoxItemCode; path: string }

export function getFoxAccessoryLayers(equipped?: EquippedMap): FoxAccessoryLayer[] {
  return getFoxEquippedAccessoryCodes(equipped)
    .map((code) => {
      const path = heroCombinedPath(code)
      return path ? { code, path } : null
    })
    .filter((x): x is FoxAccessoryLayer => x != null)
}

export type HeroAccessoryLayer = { code: string; path: string }

function slotCodes(equipped?: EquippedMap): string[] {
  const codes = [
    equippedCode(equipped?.face),
    equippedCode(equipped?.head),
    equippedCode(equipped?.back),
    equippedCode(equipped?.body),
    equippedCode(equipped?.feet),
    equippedCode(equipped?.accessory),
  ].filter(Boolean)
  return [...new Set(codes)]
}

export function getHeroAccessoryLayers(mascot: string, equipped?: EquippedMap): HeroAccessoryLayer[] {
  const m = mascot.trim().toLowerCase()
  // Сначала по коду предмета (примерка/экипировка) — надёжно для всех героев.
  const fromCodes = slotCodes(equipped)
    .map((code) => {
      const path = heroCombinedPathForMascot(m, code)
      return path ? { code, path } : null
    })
    .filter((x): x is HeroAccessoryLayer => x != null)
  if (fromCodes.length > 0) return fromCodes
  if (m === 'fox') return getFoxAccessoryLayers(equipped)
  return []
}

/** Слияние купленной экипировки и примерки в маркете. */
export function mergeEquippedForDisplay(
  owned?: EquippedMap,
  preview?: EquippedMap,
): EquippedMap {
  const out: EquippedMap = { ...(owned ?? {}) }
  if (!preview) return out
  for (const [slot, entry] of Object.entries(preview)) {
    if (entry == null || (!entry.item_id && !entry.name && !entry.code)) {
      delete out[slot]
    } else {
      out[slot] = entry
    }
  }
  return out
}

/** @deprecated */
export function resolveFoxHeroCombinedPath(equipped?: EquippedMap): string {
  const codes = getFoxEquippedAccessoryCodes(equipped)
  if (codes.length === 0) return heroFoxBasePath()
  return heroCombinedPath(codes[0]) ?? heroFoxBasePath()
}
