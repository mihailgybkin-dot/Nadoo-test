import { useFrame } from '@react-three/fiber'
import { Center, useGLTF } from '@react-three/drei'
import { useEffect, useMemo, useRef } from 'react'
import * as THREE from 'three'
import { coinGlbPath } from '../../lib/coin3d'
import { GlbErrorBoundary } from '../hero3d/GlbErrorBoundary'

type Props = {
  coinId?: string | null
  compact?: boolean
  onError?: () => void
  onLoaded?: () => void
}

function CoinModelInner({ coinId, compact, onLoaded }: Props) {
  const path = useMemo(() => coinGlbPath(coinId), [coinId])
  const gltf = useGLTF(path)
  const groupRef = useRef<THREE.Group>(null)

  useEffect(() => {
    if (!gltf?.scene) return
    gltf.scene.traverse((obj) => {
      if ((obj as THREE.Mesh).isMesh) {
        const m = obj as THREE.Mesh
        m.castShadow = false
        m.receiveShadow = false
        if (Array.isArray(m.material)) {
          m.material.forEach((mat) => {
            mat.transparent = true
            mat.depthWrite = true
          })
        } else if (m.material) {
          m.material.transparent = true
          m.material.depthWrite = true
        }
      }
    })
    onLoaded?.()
  }, [gltf, onLoaded])

  useFrame((_, dt) => {
    const g = groupRef.current
    if (!g) return
    g.rotation.y += dt * (compact ? 0.9 : 0.7)
  })

  return (
    <group ref={groupRef} scale={compact ? 0.92 : 1}>
      <Center>
        <primitive object={gltf.scene} />
      </Center>
    </group>
  )
}

export function CoinModel({ onError, ...props }: Props) {
  const path = useMemo(() => coinGlbPath(props.coinId), [props.coinId])

  useEffect(() => {
    useGLTF.preload(path)
  }, [path])

  return (
    <GlbErrorBoundary onError={onError}>
      <CoinModelInner {...props} />
    </GlbErrorBoundary>
  )
}

