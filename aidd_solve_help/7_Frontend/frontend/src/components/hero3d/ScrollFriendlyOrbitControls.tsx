import { useEffect, useRef } from 'react'
import { OrbitControls } from '@react-three/drei'
import type { OrbitControls as OrbitControlsImpl } from 'three-stdlib'

type Props = React.ComponentProps<typeof OrbitControls>

/**
 * На мобильных: вертикальный свайп прокручивает страницу, горизонтальный — крутит героя.
 */
export function ScrollFriendlyOrbitControls(props: Props) {
  const controlsRef = useRef<OrbitControlsImpl>(null)
  const modeRef = useRef<'undecided' | 'scroll' | 'rotate'>('undecided')
  const startRef = useRef({ x: 0, y: 0 })

  useEffect(() => {
    const controls = controlsRef.current
    if (!controls) return
    const el = controls.domElement
    if (!el) return

    const onTouchStart = (e: TouchEvent) => {
      if (e.touches.length !== 1) return
      const t = e.touches[0]!
      startRef.current = { x: t.clientX, y: t.clientY }
      modeRef.current = 'undecided'
      controls.enabled = true
    }

    const onTouchMove = (e: TouchEvent) => {
      if (e.touches.length !== 1) return
      const t = e.touches[0]!
      const dx = Math.abs(t.clientX - startRef.current.x)
      const dy = Math.abs(t.clientY - startRef.current.y)

      if (modeRef.current === 'undecided' && (dx > 10 || dy > 10)) {
        modeRef.current = dx > dy * 1.15 ? 'rotate' : 'scroll'
      }

      if (modeRef.current === 'scroll') {
        controls.enabled = false
        return
      }

      if (modeRef.current === 'rotate') {
        controls.enabled = true
      }
    }

    const onTouchEnd = () => {
      modeRef.current = 'undecided'
      controls.enabled = true
    }

    el.addEventListener('touchstart', onTouchStart, { passive: true })
    el.addEventListener('touchmove', onTouchMove, { passive: true })
    el.addEventListener('touchend', onTouchEnd, { passive: true })
    el.addEventListener('touchcancel', onTouchEnd, { passive: true })

    return () => {
      el.removeEventListener('touchstart', onTouchStart)
      el.removeEventListener('touchmove', onTouchMove)
      el.removeEventListener('touchend', onTouchEnd)
      el.removeEventListener('touchcancel', onTouchEnd)
    }
  }, [])

  return <OrbitControls ref={controlsRef} {...props} />
}
