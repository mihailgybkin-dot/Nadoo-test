import { useEffect, useRef, type PointerEvent } from 'react'
import { resolveApiBaseUrl, useAuth } from '../auth'
import { useMeProfile } from '../hooks/useMeProfile'
import { staticAssetPath } from '../lib/staticAssets'
import { startChildRoom } from '../gameRoom/roomWorld'
import { webGlBlocked } from '../lib/webglGuard'

function roomWsUrl(): string {
  const base = resolveApiBaseUrl()
  if (!base) {
    const proto = window.location.protocol === 'https:' ? 'wss' : 'ws'
    return `${proto}://${window.location.host}/v1/rooms`
  }
  const url = new URL(base, window.location.href)
  const proto = url.protocol === 'https:' ? 'wss' : 'ws'
  return `${proto}://${url.host}/v1/rooms`
}

function heroKind(mascot?: string | null): string {
  const id = (mascot ?? 'fox').trim().toLowerCase()
  return id === 'bear' || id === 'eagle' ? id : 'fox'
}

export default function ChildRoom() {
  const rootRef = useRef<HTMLDivElement>(null)
  const keysRef = useRef<Record<string, boolean>>({})
  const { token } = useAuth()
  const { profile, isChild, loading } = useMeProfile()

  useEffect(() => {
    const root = rootRef.current
    if (!root || !token || loading || !isChild || webGlBlocked()) return
    const handle = startChildRoom(root, {
      modelUrl: (file) => staticAssetPath(`/models/room/${file}`),
      wsUrl: roomWsUrl(),
      token,
      character: heroKind(profile?.child_mascot),
    })
    keysRef.current = handle.keys
    return () => {
      keysRef.current = {}
      handle.destroy()
    }
  }, [token, loading, isChild, profile?.child_mascot])

  const hold = (code: string) => ({
    onPointerDown: (event: PointerEvent<HTMLButtonElement>) => {
      event.preventDefault()
      event.currentTarget.setPointerCapture(event.pointerId)
      keysRef.current[code] = true
    },
    onPointerUp: () => {
      keysRef.current[code] = false
    },
    onPointerCancel: () => {
      keysRef.current[code] = false
    },
  })

  const steer = (event: PointerEvent<HTMLDivElement>) => {
    const rect = event.currentTarget.getBoundingClientRect()
    const x = ((event.clientX - rect.left) / rect.width) * 2 - 1
    const y = ((event.clientY - rect.top) / rect.height) * 2 - 1
    const keys = keysRef.current
    keys.KeyA = x < -0.35
    keys.KeyD = x > 0.35
    keys.KeyW = y < -0.35
    keys.KeyS = y > 0.35
  }

  const releaseSteer = () => {
    const keys = keysRef.current
    keys.KeyA = false
    keys.KeyD = false
    keys.KeyW = false
    keys.KeyS = false
  }

  if (!isChild && !loading) return null

  if (webGlBlocked()) {
    return (
      <div className="flex flex-1 items-center justify-center px-6 text-center text-sm text-on-surface">
        На этом телефоне комната в 3D не открывается. Кабинет и задания работают.
      </div>
    )
  }

  return (
    <div
      ref={rootRef}
      id="child-room"
      className="relative flex-1 min-h-0 h-full overflow-hidden bg-[#9ec7ea] select-none"
      style={{ touchAction: 'none' }}
    >
      <style>{`
        #child-room button.on {
          background: #0f766e;
          color: #fff;
        }
      `}</style>
      <div id="stage" className="absolute inset-0" />
      <div
        id="load"
        className="absolute inset-0 z-20 grid place-items-center bg-black/35 px-6 text-center text-white text-sm font-semibold"
      >
        Загрузка комнаты…
      </div>
      <div className="absolute top-2 left-2 right-2 z-10 pointer-events-none flex flex-col gap-1">
        <p id="goal" className="text-xs font-bold text-slate-900 bg-white/80 rounded-xl px-3 py-2">
          Шаг 1 из 6. Найди листик, солнышко и ракушку.
        </p>
        <p id="near" className="text-[11px] text-slate-800 bg-white/70 rounded-lg px-3 py-1 min-h-[1.25rem]" />
        <p id="room" className="text-[11px] text-slate-700">Комната подключается…</p>
      </div>
      <div className="absolute left-3 bottom-3 z-10 flex flex-col gap-2">
        <div
          className="w-28 h-28 rounded-full bg-white/55 border border-white/80"
          onPointerDown={(event) => {
            event.currentTarget.setPointerCapture(event.pointerId)
            steer(event)
          }}
          onPointerMove={(event) => {
            if (event.currentTarget.hasPointerCapture(event.pointerId)) steer(event)
          }}
          onPointerUp={releaseSteer}
          onPointerCancel={releaseSteer}
          aria-label="Ходить"
        />
        <div className="flex gap-1">
          <button type="button" data-character="fox" className="on rounded-full bg-white/80 text-[10px] font-bold px-2 py-1">Лиса</button>
          <button type="button" data-character="bear" className="rounded-full bg-white/80 text-[10px] font-bold px-2 py-1">Миша</button>
          <button type="button" data-character="eagle" className="rounded-full bg-white/80 text-[10px] font-bold px-2 py-1">Орёл</button>
        </div>
      </div>
      <div className="absolute right-3 bottom-3 z-10 flex flex-col items-end gap-2">
        <button type="button" data-emote="wave" className="rounded-full bg-white/80 text-[10px] font-bold px-3 py-1">Помахать</button>
        <button type="button" data-emote="bow" className="rounded-full bg-white/80 text-[10px] font-bold px-3 py-1">Поклон</button>
        <button type="button" data-emote="dance" className="rounded-full bg-white/80 text-[10px] font-bold px-3 py-1">Танец</button>
        <div className="flex gap-2">
          <button type="button" className="w-14 h-14 rounded-full bg-white/85 text-[11px] font-bold" {...hold('KeyE')}>
            Дело
          </button>
          <button type="button" className="w-14 h-14 rounded-full bg-white/85 text-[11px] font-bold" {...hold('ShiftLeft')}>
            Бег
          </button>
          <button type="button" className="w-14 h-14 rounded-full bg-teal-700 text-white text-[11px] font-bold" {...hold('Space')}>
            Прыжок
          </button>
        </div>
      </div>
    </div>
  )
}
