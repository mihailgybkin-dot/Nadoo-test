import { useEffect, useRef, useState } from 'react'
import * as THREE from 'three'
import { useFrame, type ThreeEvent } from '@react-three/fiber'
import type { GameEquipped } from '../GameAvatar'
import { extractAccessoryMeshes, frameObject, prepareSceneMeshes } from '../../lib/foxAccessoryMesh'
import { getCachedHeroGlb, loadHeroGlb } from '../../lib/heroGlbLoader'
import { getHeroAccessoryLayers, heroGlbPath } from '../../lib/hero3d'

type Mood = 'idle' | 'happy' | 'like' | 'showoff'

type Props = {
  mascot: string
  equipped?: GameEquipped
  mood?: Mood
}

/**
 * Рендер персонажа как "база + накладки".
 * Важно: смена аксессуаров НЕ требует перезагрузки базы; докачиваем только нужные GLB.
 */
export function LayeredGlbCharacter({ mascot, equipped, mood = 'idle' }: Props) {
  const m = (mascot ?? 'fox').trim().toLowerCase()
  const basePath = heroGlbPath(m)
  const baseGltf = getCachedHeroGlb(basePath)
  const layers = getHeroAccessoryLayers(m, equipped)
  const layerKey = JSON.stringify(layers.map((l) => l.code))
  const groupRef = useRef<THREE.Group>(null)
  const rootRef = useRef<THREE.Group | null>(null)
  const baseSourceRef = useRef<THREE.Object3D | null>(null)
  const accessoriesRef = useRef<THREE.Group | null>(null)
  const mixerRef = useRef<THREE.AnimationMixer | null>(null)
  const actionRef = useRef<THREE.AnimationAction | null>(null)
  const [playing, setPlaying] = useState(mood === 'happy' || mood === 'showoff')
  const [assetTick, setAssetTick] = useState(0)
  const [rootObj, setRootObj] = useState<THREE.Group | null>(null)

  // Подгружаем базу максимально рано.
  useEffect(() => {
    if (getCachedHeroGlb(basePath)) return
    loadHeroGlb(basePath).then(() => setAssetTick((x) => x + 1)).catch(() => {})
  }, [basePath])

  // Докачиваем аксессуары в фоне; UI при этом уже может показать базу.
  useEffect(() => {
    let cancelled = false
    ;(async () => {
      for (const l of layers) {
        if (cancelled) return
        if (getCachedHeroGlb(l.path)) continue
        try {
          await loadHeroGlb(l.path)
          if (!cancelled) setAssetTick((x) => x + 1)
        } catch {
          /* ignore accessory load error */
        }
      }
    })()
    return () => {
      cancelled = true
    }
  }, [layerKey])

  // Создаём базовую сцену ровно один раз на базовый GLB.
  useEffect(() => {
    if (!baseGltf) return
    if (rootRef.current && baseSourceRef.current) return

    const baseSource = baseGltf.scene
    baseSourceRef.current = baseSource

    const root = new THREE.Group()
    const accessories = new THREE.Group()
    accessories.name = 'accessories'

    const base = baseSource.clone(true)
    prepareSceneMeshes(base)

    root.add(accessories)
    root.add(base)
    frameObject(root)

    rootRef.current = root
    accessoriesRef.current = accessories
    setRootObj(root)
  }, [baseGltf])

  const animations = baseGltf?.animations

  // Обновляем аксессуары без пересоздания root/base (чтобы не было "перезагрузки").
  useEffect(() => {
    const root = rootRef.current
    const accessories = accessoriesRef.current
    const baseSource = baseSourceRef.current
    if (!root || !accessories || !baseSource) return

    // Чистим прошлые аксессуары
    while (accessories.children.length) {
      accessories.remove(accessories.children[0]!)
    }

    for (const layer of layers) {
      const outfitGltf = getCachedHeroGlb(layer.path)
      if (!outfitGltf) continue
      const outfit = outfitGltf.scene.clone(true)
      prepareSceneMeshes(outfit)
      const extras = extractAccessoryMeshes(baseSource, outfit, layer.code)
      for (const mesh of extras) accessories.add(mesh)
    }
  }, [layerKey, assetTick])

  useEffect(() => {
    mixerRef.current?.stopAllAction()
    mixerRef.current = null
    actionRef.current = null
    const root = rootRef.current
    if (!root || !animations?.length) return

    const mixer = new THREE.AnimationMixer(root)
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
  }, [rootObj, animations])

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

  if (!rootObj) return null

  return (
    <group ref={groupRef}>
      <primitive object={rootObj} />
      <mesh position={[0, 1.0, 0.15]} onClick={toggle}>
        <sphereGeometry args={[1.25, 20, 20]} />
        <meshBasicMaterial transparent opacity={0} depthWrite={false} />
      </mesh>
    </group>
  )
}

