import type { GameEquipped } from '../components/GameAvatar'

export type NadoMarketMe = {
  child_features_enabled: boolean
  nadlik_balance: number
  preferred_coin?: string
  child_mascot?: string
  owned_item_ids: string[]
  equipped: Record<string, { item_id: string; name: string; slot: string; code?: string }>
}

export type NadoMarketItem = {
  id: string
  code: string
  name: string
  slot: string
  mascot: string
  price_nadliks: number
  price_display?: number
  coin_label?: string
}

type Cache = {
  items: NadoMarketItem[]
  me: NadoMarketMe
}

let session: Cache | null = null

export function getNadoMarketSession(): Cache | null {
  return session
}

export function setNadoMarketSession(items: NadoMarketItem[], me: NadoMarketMe) {
  session = { items, me }
}

export function patchNadoMarketEquipped(equipped: GameEquipped) {
  if (!session) return
  session = {
    ...session,
    me: { ...session.me, equipped: equipped as NadoMarketMe['equipped'] },
  }
}
