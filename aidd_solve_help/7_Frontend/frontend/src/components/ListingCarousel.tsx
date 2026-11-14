import { forwardRef, useEffect, useRef, useState, type ReactNode } from 'react'
import { Link } from 'react-router-dom'
import { useCenteredCard } from '../hooks/useCenteredCard'
import { readBoolPref } from '../lib/notificationPrefs'
import { playUiTick, setUiSoundsEnabled, UI_SOUNDS_KEY } from '../lib/uiSounds'

export type ListingCarouselItem = {
  id: string
  href: string
  kind: string
  lat?: number
  lng?: number
  node: ReactNode
}

type Props = {
  items: ListingCarouselItem[]
  showSoundToggle?: boolean
}

function prefersReducedMotion(): boolean {
  return typeof window !== 'undefined' && window.matchMedia?.('(prefers-reduced-motion: reduce)').matches === true
}

export const ListingCarousel = forwardRef<HTMLDivElement, Props>(function ListingCarousel(
  { items, showSoundToggle = false },
  ref,
) {
  const scrollerRef = useRef<HTMLDivElement | null>(null)
  const centerIndex = useCenteredCard(scrollerRef, items.length)
  const prevCenter = useRef<number | null>(null)
  const [soundsOn, setSoundsOn] = useState(() => readBoolPref(UI_SOUNDS_KEY, true))
  const [reduced, setReduced] = useState(prefersReducedMotion)

  useEffect(() => {
    const mq = window.matchMedia('(prefers-reduced-motion: reduce)')
    const onChange = () => setReduced(mq.matches)
    mq.addEventListener?.('change', onChange)
    return () => mq.removeEventListener?.('change', onChange)
  }, [])

  useEffect(() => {
    if (prevCenter.current === null) {
      prevCenter.current = centerIndex
      return
    }
    if (prevCenter.current !== centerIndex) {
      prevCenter.current = centerIndex
      if (!reduced) playUiTick()
    }
  }, [centerIndex, reduced])

  const setScroller = (node: HTMLDivElement | null) => {
    scrollerRef.current = node
    if (typeof ref === 'function') ref(node)
    else if (ref) ref.current = node
  }

  return (
    <div>
      {showSoundToggle ? (
        <div className="px-container-padding flex justify-end pb-1">
          <button
            type="button"
            className="text-[11px] text-white/80 underline-offset-2 hover:underline"
            aria-pressed={soundsOn && !reduced}
            onClick={() => {
              const next = !soundsOn
              setUiSoundsEnabled(next)
              setSoundsOn(next)
            }}
          >
            Звуки интерфейса: {soundsOn && !reduced ? 'вкл' : 'выкл'}
          </button>
        </div>
      ) : null}
      <div ref={setScroller} className="listing-carousel no-scrollbar">
        {items.map((item, index) => {
          const centered = index === centerIndex
          return (
            <Link
              key={item.id}
              to={item.href}
              data-carousel-item
              data-carousel-index={index}
              data-kind={item.kind}
              {...(item.lat != null && item.lng != null
                ? { 'data-lat': String(item.lat), 'data-lng': String(item.lng) }
                : {})}
              className={
                'listing-carousel__card bg-surface-container-low/95 rounded-2xl p-3 border border-white/10 shadow-xl text-left' +
                (centered && !reduced ? ' is-center' : '')
              }
              onFocus={(e) => {
                e.currentTarget.scrollIntoView({
                  inline: 'center',
                  block: 'nearest',
                  behavior: reduced ? 'auto' : 'smooth',
                })
              }}
            >
              {item.node}
            </Link>
          )
        })}
      </div>
    </div>
  )
})
