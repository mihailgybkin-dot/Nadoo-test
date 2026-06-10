import { useFrame } from '@react-three/fiber'
import { Center, useGLTF } from '@react-three/drei'
import { useEffect, useMemo, useRef } from 'react'
import * as THREE from 'three'
import { coinGlbPath } from '../../lib/coin3d'

type Props = {
  coinId?: string | null
  compact?: boolean
}

export function CoinModel({ coinId, compact }: Props) {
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
  }, [gltf])

  useFrame((_, dt) => {
    const g = groupRef.current
    if (!g) return
    g.rotation.y += dt * (compact ? 0.9 : 0.7)
  })

  return (
    <group ref={groupRef}>
      <Center>
        <primitive object={gltf.scene} />
      </Center>
    </group>
  )
}

useGLTF.preload('/models/coins/nadlik.glb')
useGLTF.preload('/models/coins/nadocoin.glb')
useGLTF.preload('/models/coins/nador.glb')

