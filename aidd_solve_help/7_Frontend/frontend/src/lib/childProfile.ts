/** Иконки героев и монет (семейный / детский кабинет). */

import { staticAssetPath } from './staticAssets'

export const HERO_IMG: Record<string, string> = {
  fox: staticAssetPath('/heroes/fox.png'),
  bear: staticAssetPath('/heroes/bear.png'),
  eagle: staticAssetPath('/heroes/eagle.png'),
}

export const COIN_IMG: Record<string, string> = {
  nadlik: staticAssetPath('/coins/nadlik.png'),
  nadocoin: staticAssetPath('/coins/nadocoin.png'),
  nador: staticAssetPath('/coins/nador.png'),
}

export type MeProfile = {
  id?: string
  date_of_birth?: string | null
  parent_id?: string | null
  child_mascot?: string | null
  preferred_coin?: string | null
  child_public_id?: string | null
  child_account_mode?: boolean
  child_onboarding_complete?: boolean
  child_profile_features?: boolean
  child_card_link_requested?: boolean
  child_card_parent_approved?: boolean
  child_payout_bound?: boolean
  child_payout_type?: string
  wallet_card_title?: string
  wallet_card_last4?: string
  balance_rub?: string | number
  nadlik_balance?: number
  first_name?: string
  last_name?: string
}

export function calcAgeFromDob(dob?: string | null): number | null {
  if (!dob?.trim()) return null
  const b = new Date(dob)
  if (Number.isNaN(b.getTime())) return null
  const n = new Date()
  let a = n.getFullYear() - b.getFullYear()
  const m = n.getMonth() - b.getMonth()
  if (m < 0 || (m === 0 && n.getDate() < b.getDate())) a--
  return a
}

/** Порог детского кабинета (единая возрастная модель: <14 — только детский кабинет). */
export const CHILD_ACCOUNT_MAX_AGE = 14

export function isChildAgeFromDob(dob?: string | null): boolean {
  const age = calcAgeFromDob(dob)
  return age !== null && age < CHILD_ACCOUNT_MAX_AGE
}

/** Детский маршрут: exclusive child account или ребёнок <14 с child_public_id. */
export function isChildUserProfile(p: MeProfile | null | undefined): boolean {
  if (!p) return false
  if (p.child_account_mode) return true
  return !!(p.child_public_id?.trim() && isChildAgeFromDob(p.date_of_birth))
}

/** Шаги онбординга ребёнка (родитель + герой + монетка). Карта выплаты — опционально. */
export function isChildOnboardingStepsDone(p: MeProfile | null | undefined): boolean {
  if (!p) return false
  if (!isChildUserProfile(p)) return true
  return !!(p.parent_id?.trim() && p.child_mascot?.trim() && p.preferred_coin?.trim())
}

/** Куда вести ребёнка после логина/регистрации: сразу в кабинет, если онбординг уже пройден. */
export function childLandingPath(p: MeProfile | null | undefined): string {
  if (!p) return '/app/child/onboarding'
  if (p.child_onboarding_complete || isChildOnboardingStepsDone(p)) return '/app/child'
  return '/app/child/onboarding'
}

/** @deprecated используйте isChildAgeFromDob (порог унифицирован до 14 лет). */
export const isUnder16FromDob = isChildAgeFromDob

export function coinImg(coinId?: string | null): string {
  const id = (coinId ?? 'nadlik').trim().toLowerCase()
  return COIN_IMG[id] ?? COIN_IMG.nadlik
}

export function heroImg(mascot?: string | null): string | null {
  if (!mascot?.trim()) return null
  return HERO_IMG[mascot.trim().toLowerCase()] ?? null
}

export const COIN_NAMES: Record<string, string> = {
  nadlik: 'Надлик',
  nadocoin: 'Надокойн',
  nador: 'Надор',
}

export const HERO_NAMES: Record<string, string> = {
  fox: 'Лисичка',
  bear: 'Миша',
  eagle: 'Орёл',
}

export function coinName(coinId?: string | null): string {
  const id = (coinId ?? 'nadlik').trim().toLowerCase()
  return COIN_NAMES[id] ?? COIN_NAMES.nadlik
}

export function heroName(mascot?: string | null): string {
  if (!mascot?.trim()) return 'Не выбран'
  return HERO_NAMES[mascot.trim().toLowerCase()] ?? mascot
}
