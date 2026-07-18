import { useEffect, useMemo, useRef, useState } from 'react'
import * as THREE from 'three'
import { useFrame, type ThreeEvent } from '@react-three/fiber'
import type { GameEquipped } from '../GameAvatar'
import { extractAccessoryMeshesFallback, frameObject, prepareSceneMeshes } from '../../lib/foxAccessoryMesh'
import { getCachedHeroGlb } from '../../lib/heroGlbLoader'
import {
  getFoxAccessoryLayers,
  heroFoxBasePath,
} from '../../lib/hero3d'

type Mood = 'idle' | 'happy' | 'like' | 'showoff'

type Props = {
  equipped?: GameEquipped
  mood?: Mood
}

export function FoxGlbCharacter({ equipped, mood = 'idle' }: Props) {
  const baseGltf = getCachedHeroGlb(heroFoxBasePath())
  const layerKey = JSON.stringify(getFoxAccessoryLayers(equipped).map((l) => l.code))
  const groupRef = useRef<THREE.Group>(null)
  const mixerRef = useRef<THREE.AnimationMixer | null>(null)
  const actionRef = useRef<THREE.AnimationAction | null>(null)
  const [playing, setPlaying] = useState(mood === 'happy' || mood === 'showoff')

  const model = useMemo(() => {
    if (!baseGltf) return null

    const baseSource = baseGltf.scene
    const root = new THREE.Group()
    const base = baseSource.clone(true)
    prepareSceneMeshes(base)

    for (const layer of getFoxAccessoryLayers(equipped)) {
      const outfitGltf = getCachedHeroGlb(layer.path)
      if (!outfitGltf) continue
      const outfit = outfitGltf.scene.clone(true)
      prepareSceneMeshes(outfit)
      const extras = extractAccessoryMeshesFallback(baseSource, outfit, layer.code)
      for (const mesh of extras) root.add(mesh)
    }

    root.add(base)
    frameObject(root)
    return root
  }, [baseGltf, layerKey, equipped])

  const animations = baseGltf?.animations

  useEffect(() => {
    mixerRef.current?.stopAllAction()
    mixerRef.current = null
    actionRef.current = null
    if (!model || !animations?.length) return

    const mixer = new THREE.AnimationMixer(model)
    mixerRef.current = mixer
    const action = mixer.clipAction(animations[0])
    action.loop = THREE.LoopRepeat
    action.clampWhenFinished = false
    actionRef.current = action

    return () => {
      mixer.stopAllAction()
      mixerRef.current = null
      actionRef.current = null
    }
  }, [model, animations])

  useEffect(() => {
    if (mood === 'happy' || mood === 'showoff') setPlaying(true)
  }, [mood])

  useEffect(() => {
    const action = actionRef.current
    const mixer = mixerRef.current
    if (!action || !mixer) return

    if (playing) {
      action.reset()
      action.fadeIn(0.2)
      action.play()
    } else {
      action.fadeOut(0.25)
      const t = window.setTimeout(() => {
        action.stop()
        mixer.stopAllAction()
      }, 260)
      return () => window.clearTimeout(t)
    }
  }, [playing])

  useFrame((_, delta) => {
    if (playing && mixerRef.current) {
      mixerRef.current.update(delta)
    }
  })

  const toggle = (e: ThreeEvent<MouseEvent>) => {
    e.stopPropagation()
    setPlaying((p) => !p)
  }

  if (!model) return null

  return (
    <group ref={groupRef}>
      <primitive object={model} />
      <mesh position={[0, 1.0, 0.15]} onClick={toggle}>
        <sphereGeometry args={[1.25, 20, 20]} />
        <meshBasicMaterial transparent opacity={0} depthWrite={false} />
      </mesh>
    </group>
  )
}
