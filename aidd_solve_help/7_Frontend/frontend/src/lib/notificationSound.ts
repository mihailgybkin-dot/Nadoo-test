/** Короткие свои сигналы. Не копия системных звуков телефона: свои ноты и огибающая. */
function tone(
  ctx: AudioContext,
  freq: number,
  at: number,
  dur: number,
  peak: number,
  type: OscillatorType = 'sine',
) {
  const o = ctx.createOscillator()
  const g = ctx.createGain()
  o.type = type
  o.frequency.setValueAtTime(freq, at)
  g.gain.setValueAtTime(0.0001, at)
  g.gain.exponentialRampToValueAtTime(Math.max(peak, 0.0002), at + Math.min(0.018, dur * 0.25))
  g.gain.exponentialRampToValueAtTime(0.0001, at + dur)
  o.connect(g)
  g.connect(ctx.destination)
  o.start(at)
  o.stop(at + dur + 0.03)
}

function freshContext(): AudioContext | null {
  const Ctx = window.AudioContext || (window as unknown as { webkitAudioContext?: typeof AudioContext }).webkitAudioContext
  if (!Ctx) return null
  return new Ctx()
}

/** Мягкий двухнотный сигнал о новом уведомлении. */
export function playNotificationChime(): void {
  if (typeof window === 'undefined') return
  try {
    const ctx = freshContext()
    if (!ctx) return
    const t = ctx.currentTime
    tone(ctx, 523.25, t, 0.22, 0.06)
    tone(ctx, 659.25, t + 0.09, 0.28, 0.05)
    tone(ctx, 783.99, t + 0.18, 0.34, 0.045)
    window.setTimeout(() => void ctx.close().catch(() => {}), 700)
  } catch {
    /* ignore */
  }
}

/** Короткий щелчок кнопки. */
export function playUiTap(): void {
  if (typeof window === 'undefined') return
  try {
    const ctx = freshContext()
    if (!ctx) return
    const t = ctx.currentTime
    tone(ctx, 988, t, 0.07, 0.04, 'triangle')
    tone(ctx, 1480, t, 0.045, 0.018, 'sine')
    window.setTimeout(() => void ctx.close().catch(() => {}), 200)
  } catch {
    /* ignore */
  }
}
