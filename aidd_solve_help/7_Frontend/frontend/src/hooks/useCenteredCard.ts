import { useEffect, useState, type RefObject } from 'react'

/**
 * Индекс карточки, которая сейчас в центре горизонтального скролла.
 * rootMargin сужает зону наблюдения до средней полосы контейнера.
 */
export function useCenteredCard(rootRef: RefObject<HTMLElement | null>, itemCount: number): number {
  const [centerIndex, setCenterIndex] = useState(0)

  useEffect(() => {
    const root = rootRef.current
    if (!root || itemCount === 0) return
    const items = Array.from(root.querySelectorAll<HTMLElement>('[data-carousel-item]'))
    if (items.length === 0) return

    const pickNearest = () => {
      const rect = root.getBoundingClientRect()
      const mid = rect.left + rect.width / 2
      let best = 0
      let bestDist = Number.POSITIVE_INFINITY
      items.forEach((el, i) => {
        const r = el.getBoundingClientRect()
        const dist = Math.abs(r.left + r.width / 2 - mid)
        if (dist < bestDist) {
          bestDist = dist
          best = i
        }
      })
      setCenterIndex(best)
    }

    const observer = new IntersectionObserver(
      (entries) => {
        let best: { index: number; ratio: number } | null = null
        for (const entry of entries) {
          if (!entry.isIntersecting) continue
          const index = Number((entry.target as HTMLElement).dataset.carouselIndex)
          if (!Number.isFinite(index)) continue
          if (!best || entry.intersectionRatio > best.ratio) {
            best = { index, ratio: entry.intersectionRatio }
          }
        }
        if (best) setCenterIndex(best.index)
        else pickNearest()
      },
      { root, threshold: 0.6, rootMargin: '0px -35% 0px -35%' },
    )

    items.forEach((el) => observer.observe(el))
    pickNearest()
    return () => observer.disconnect()
  }, [rootRef, itemCount])

  return centerIndex
}
