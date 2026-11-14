import { readBoolPref, writeBoolPref } from './notificationPrefs'
import { playUiTap } from './notificationSound'

export const UI_SOUNDS_KEY = 'nadoo_ui_sounds'

let unlocked = false
let lastPlayedAt = 0

function reducedMotion(): boolean {
  return window.matchMedia?.('(prefers-reduced-motion: reduce)').matches === true
}

export function uiSoundsEnabled(): boolean {
  if (reducedMotion()) return false
  return readBoolPref(UI_SOUNDS_KEY, true)
}

export function setUiSoundsEnabled(on: boolean): void {
  writeBoolPref(UI_SOUNDS_KEY, on)
}

/** AudioContext только после первого жеста — иначе браузер запрещает звук. */
export function bindUiSoundUnlock(): void {
  if (typeof window === 'undefined') return
  const unlock = () => {
    unlocked = true
  }
  window.addEventListener('pointerdown', unlock, { once: true, passive: true })
  window.addEventListener('keydown', unlock, { once: true })
}

export function playUiTick(): void {
  if (!uiSoundsEnabled() || !unlocked) return
  const now = performance.now()
  if (now - lastPlayedAt < 80) return
  lastPlayedAt = now
  playUiTap()
  try {
    navigator.vibrate?.(5)
  } catch {
    /* iOS без Vibration API */
  }
}
