import { useMemo } from 'react'
import { heroImg } from '../lib/childProfile'

export type GameEquipped = Record<string, { item_id?: string; name?: string; slot?: string; code?: string }>

type Props = {
  mascot?: string | null
  equipped?: GameEquipped
  size?: 'compact' | 'large'
  mood?: 'idle' | 'happy' | 'like' | 'showoff'
  className?: string
  showLabels?: boolean
}

const SLOT_LABEL: Record<string, string> = {
  head: 'Голова',
  face: 'Лицо',
  body: 'Тело',
  feet: 'Ноги',
  back: 'Спина',
  accessory: 'Аксессуар',
}

const PALETTES = [
  ['#00ecec', '#7c3aed'],
  ['#f97316', '#facc15'],
  ['#22c55e', '#06b6d4'],
  ['#ec4899', '#8b5cf6'],
  ['#38bdf8', '#f43f5e'],
]

function paletteFor(text?: string): [string, string] {
  const s = text ?? ''
  const sum = Array.from(s).reduce((acc, ch) => acc + ch.charCodeAt(0), 0)
  return PALETTES[sum % PALETTES.length] as [string, string]
}

function hasSlot(equipped: GameEquipped | undefined, slot: string) {
  return equipped?.[slot]?.name || equipped?.[slot]?.item_id
}

export function GameAvatar({ mascot, equipped, size = 'large', mood = 'idle', className = '', showLabels = true }: Props) {
  const img = heroImg(mascot || 'fox')
  const slots = useMemo(() => Object.entries(equipped ?? {}).filter(([, v]) => v?.name), [equipped])
  const face = equipped?.face
  const head = equipped?.head
  const body = equipped?.body
  const feet = equipped?.feet
  const back = equipped?.back
  const accessory = equipped?.accessory
  const [bodyA, bodyB] = paletteFor(body?.name)
  const [headA, headB] = paletteFor(head?.name)
  const [feetA, feetB] = paletteFor(feet?.name)
  const [backA, backB] = paletteFor(back?.name)
  const isCompact = size === 'compact'

  return (
    <div className={`game-avatar-wrap ${isCompact ? 'is-compact' : ''} ${className}`}>
      <div className="game-avatar-floor" />
      <div className={`game-avatar-character mood-${mood}`}>
        {hasSlot(equipped, 'back') && (
          <div
            className="avatar-back"
            style={{ background: `linear-gradient(135deg, ${backA}, ${backB})` }}
            title={back?.name}
          />
        )}
        <div className="avatar-limb avatar-arm avatar-arm-left" />
        <div className="avatar-limb avatar-arm avatar-arm-right" />
        <div className="avatar-body">
          {img ? <img src={img} alt="" className="avatar-sprite" /> : <span className="text-6xl opacity-40">?</span>}
          {hasSlot(equipped, 'body') && (
            <div
              className="avatar-wear avatar-shirt"
              style={{ background: `linear-gradient(135deg, ${bodyA}, ${bodyB})` }}
              title={body?.name}
            />
          )}
          {hasSlot(equipped, 'head') && (
            <div
              className="avatar-wear avatar-hat"
              style={{ background: `linear-gradient(135deg, ${headA}, ${headB})` }}
              title={head?.name}
            />
          )}
          {hasSlot(equipped, 'face') && (
            <>
              <div className="avatar-glasses" title={face?.name}>
                <span />
                <span />
              </div>
              <div className="avatar-smile" />
            </>
          )}
          {hasSlot(equipped, 'feet') && (
            <>
              <div className="avatar-shoe avatar-shoe-left" style={{ background: `linear-gradient(90deg, ${feetA}, ${feetB})` }} />
              <div className="avatar-shoe avatar-shoe-right" style={{ background: `linear-gradient(90deg, ${feetA}, ${feetB})` }} />
            </>
          )}
          {hasSlot(equipped, 'accessory') && (
            <div className="avatar-accessory" title={accessory?.name}>
              N+
            </div>
          )}
        </div>
      </div>

      {showLabels && slots.length > 0 && (
        <div className="game-avatar-labels">
          {slots.map(([slot, item]) => (
            <span key={slot}>
              {SLOT_LABEL[slot] ?? slot}: {item.name}
            </span>
          ))}
        </div>
      )}

      <style>{`
        .game-avatar-wrap {
          position: relative;
          min-height: 360px;
          perspective: 900px;
          display: flex;
          align-items: flex-end;
          justify-content: center;
          overflow: hidden;
        }
        .game-avatar-wrap.is-compact {
          min-height: 230px;
        }
        .game-avatar-floor {
          position: absolute;
          left: 12%;
          right: 12%;
          bottom: 18px;
          height: 86px;
          border-radius: 50%;
          background: radial-gradient(ellipse at center, rgba(0, 236, 236, .34), rgba(124, 58, 237, .12) 45%, transparent 72%);
          transform: rotateX(68deg);
          filter: blur(.2px);
          animation: floor-pulse 2.6s ease-in-out infinite;
        }
        .game-avatar-character {
          position: relative;
          width: min(260px, 74vw);
          height: 310px;
          transform-style: preserve-3d;
          animation: avatar-walk-idle 1.25s ease-in-out infinite;
          transform-origin: 50% 88%;
        }
        .is-compact .game-avatar-character {
          width: 190px;
          height: 215px;
        }
        .avatar-body {
          position: absolute;
          inset: 0;
          display: flex;
          align-items: flex-end;
          justify-content: center;
          transform-style: preserve-3d;
          animation: torso-turn 3.8s ease-in-out infinite;
        }
        .avatar-sprite {
          position: absolute;
          z-index: 4;
          bottom: 16px;
          width: 100%;
          height: 94%;
          object-fit: contain;
          object-position: bottom center;
          filter: drop-shadow(0 22px 24px rgba(0, 0, 0, .36)) drop-shadow(0 0 18px rgba(0, 236, 236, .18));
          animation: sprite-breathe 1.8s ease-in-out infinite;
        }
        .avatar-back {
          position: absolute;
          z-index: 1;
          width: 48%;
          height: 46%;
          left: 26%;
          bottom: 74px;
          border-radius: 42% 42% 58% 58%;
          opacity: .82;
          transform: translateZ(-40px) rotateX(8deg);
          box-shadow: 0 16px 28px rgba(0, 0, 0, .25);
          animation: cape-wave 1.35s ease-in-out infinite;
        }
        .avatar-limb {
          position: absolute;
          z-index: 3;
          width: 34px;
          height: 100px;
          bottom: 98px;
          border-radius: 999px;
          background: linear-gradient(180deg, rgba(255,255,255,.28), rgba(0,236,236,.22));
          border: 1px solid rgba(255,255,255,.2);
          transform-origin: 50% 12%;
          backdrop-filter: blur(4px);
        }
        .avatar-arm-left {
          left: 34px;
          animation: arm-left-swing 1.25s ease-in-out infinite;
        }
        .avatar-arm-right {
          right: 34px;
          animation: arm-right-swing 1.25s ease-in-out infinite;
        }
        .mood-like .avatar-arm-right,
        .mood-showoff .avatar-arm-right {
          animation: arm-like 1.2s ease-in-out infinite;
        }
        .avatar-wear {
          position: absolute;
          z-index: 6;
          pointer-events: none;
        }
        .avatar-shirt {
          left: 31%;
          right: 31%;
          bottom: 74px;
          height: 78px;
          border-radius: 32% 32% 44% 44%;
          opacity: .86;
          border: 2px solid rgba(255,255,255,.34);
          box-shadow: inset 0 8px 20px rgba(255,255,255,.22), 0 10px 20px rgba(0,0,0,.16);
          transform: translateZ(24px);
        }
        .avatar-hat {
          left: 32%;
          right: 32%;
          top: 18px;
          height: 44px;
          border-radius: 48% 48% 18% 18%;
          border: 2px solid rgba(255,255,255,.35);
          box-shadow: 0 8px 18px rgba(0,0,0,.22);
          transform: translateZ(34px) rotate(-2deg);
          animation: hat-pop 1.9s ease-in-out infinite;
        }
        .avatar-glasses {
          position: absolute;
          z-index: 7;
          left: 34%;
          right: 34%;
          top: 92px;
          height: 22px;
          display: flex;
          align-items: center;
          justify-content: space-between;
          transform: translateZ(42px);
          animation: glasses-grin .7s ease-out;
        }
        .avatar-glasses span {
          width: 27px;
          height: 18px;
          border-radius: 999px;
          border: 4px solid #111827;
          background: rgba(0, 236, 236, .42);
          box-shadow: inset 0 0 10px rgba(255,255,255,.45);
        }
        .avatar-glasses:after {
          content: '';
          position: absolute;
          left: 40%;
          right: 40%;
          top: 9px;
          height: 4px;
          background: #111827;
          border-radius: 999px;
        }
        .avatar-smile {
          position: absolute;
          z-index: 7;
          left: 45%;
          top: 123px;
          width: 28px;
          height: 14px;
          border-bottom: 4px solid #111827;
          border-radius: 0 0 999px 999px;
          transform: translateZ(44px);
          animation: smile-pop .9s ease-in-out infinite;
        }
        .avatar-shoe {
          position: absolute;
          z-index: 7;
          bottom: 24px;
          width: 48px;
          height: 18px;
          border-radius: 999px 999px 40% 40%;
          box-shadow: 0 8px 16px rgba(0,0,0,.18);
        }
        .avatar-shoe-left {
          left: 35%;
          animation: shoe-left 1.25s ease-in-out infinite;
        }
        .avatar-shoe-right {
          right: 35%;
          animation: shoe-right 1.25s ease-in-out infinite;
        }
        .avatar-accessory {
          position: absolute;
          z-index: 8;
          right: 23%;
          top: 48%;
          width: 44px;
          height: 44px;
          border-radius: 16px;
          display: grid;
          place-items: center;
          background: linear-gradient(135deg, #facc15, #f97316);
          color: #24130a;
          font-weight: 900;
          border: 2px solid rgba(255,255,255,.5);
          transform: translateZ(52px);
          animation: accessory-spin 2.3s ease-in-out infinite;
        }
        .game-avatar-labels {
          position: absolute;
          left: 14px;
          right: 14px;
          bottom: 12px;
          z-index: 10;
          display: flex;
          flex-wrap: wrap;
          justify-content: center;
          gap: 6px;
        }
        .game-avatar-labels span {
          border-radius: 999px;
          padding: 3px 8px;
          font-size: 10px;
          font-weight: 800;
          color: rgb(var(--color-secondary, 0 236 236));
          background: rgba(0, 236, 236, .12);
          border: 1px solid rgba(0, 236, 236, .26);
        }
        .is-compact .avatar-arm-left { left: 24px; }
        .is-compact .avatar-arm-right { right: 24px; }
        .is-compact .avatar-shirt { bottom: 52px; height: 54px; }
        .is-compact .avatar-hat { top: 13px; height: 32px; }
        .is-compact .avatar-glasses { top: 64px; }
        .is-compact .avatar-smile { top: 88px; }
        .is-compact .avatar-shoe { bottom: 18px; width: 34px; height: 14px; }
        .is-compact .avatar-accessory { width: 34px; height: 34px; font-size: 12px; }
        @keyframes avatar-walk-idle {
          0%, 100% { transform: translateY(0) rotateX(0deg) rotateY(-7deg); }
          25% { transform: translateY(-8px) rotateX(2deg) rotateY(7deg); }
          50% { transform: translateY(0) rotateX(0deg) rotateY(8deg); }
          75% { transform: translateY(-6px) rotateX(-1deg) rotateY(-6deg); }
        }
        @keyframes torso-turn {
          0%, 100% { transform: rotateZ(-1deg) translateZ(0); }
          50% { transform: rotateZ(1.5deg) translateZ(18px); }
        }
        @keyframes sprite-breathe {
          0%, 100% { transform: scale(1); }
          50% { transform: scale(1.035); }
        }
        @keyframes arm-left-swing {
          0%, 100% { transform: rotate(22deg) translateZ(18px); }
          50% { transform: rotate(-18deg) translateZ(6px); }
        }
        @keyframes arm-right-swing {
          0%, 100% { transform: rotate(-22deg) translateZ(18px); }
          50% { transform: rotate(18deg) translateZ(6px); }
        }
        @keyframes arm-like {
          0%, 100% { transform: rotate(-86deg) translateY(-18px) translateZ(36px); }
          50% { transform: rotate(-108deg) translateY(-25px) translateZ(48px); }
        }
        @keyframes cape-wave {
          0%, 100% { transform: translateZ(-40px) rotateX(8deg) rotateY(-6deg); }
          50% { transform: translateZ(-46px) rotateX(12deg) rotateY(8deg); }
        }
        @keyframes floor-pulse {
          0%, 100% { opacity: .72; transform: rotateX(68deg) scale(.96); }
          50% { opacity: 1; transform: rotateX(68deg) scale(1.04); }
        }
        @keyframes hat-pop {
          0%, 100% { transform: translateZ(34px) translateY(0) rotate(-2deg); }
          50% { transform: translateZ(42px) translateY(-4px) rotate(2deg); }
        }
        @keyframes glasses-grin {
          from { opacity: 0; transform: translateZ(42px) scale(.72) rotate(-10deg); }
          to { opacity: 1; transform: translateZ(42px) scale(1) rotate(0); }
        }
        @keyframes smile-pop {
          0%, 100% { transform: translateZ(44px) scaleX(1); }
          50% { transform: translateZ(44px) scaleX(1.25); }
        }
        @keyframes shoe-left {
          0%, 100% { transform: translateX(-6px) translateZ(34px); }
          50% { transform: translateX(8px) translateZ(38px); }
        }
        @keyframes shoe-right {
          0%, 100% { transform: translateX(6px) translateZ(34px); }
          50% { transform: translateX(-8px) translateZ(38px); }
        }
        @keyframes accessory-spin {
          0%, 100% { transform: translateZ(52px) rotate(-5deg) scale(1); }
          50% { transform: translateZ(62px) rotate(8deg) scale(1.08); }
        }
      `}</style>
    </div>
  )
}
