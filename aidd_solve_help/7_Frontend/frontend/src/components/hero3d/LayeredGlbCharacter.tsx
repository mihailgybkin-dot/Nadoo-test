import { useEffect, useRef, useState } from 'react'
import * as THREE from 'three'
import { useFrame, type ThreeEvent } from '@react-three/fiber'
import type { GameEquipped } from '../GameAvatar'
import {
  extractAccessoryMeshesFallback,
  frameObject,
  prepareSceneMeshes,
} from '../../lib/foxAccessoryMesh'
import {
  accessoryMeshCacheKey,
  getCachedAccessoryMeshes,
  setCachedAccessoryMeshes,
} from '../../lib/heroAccessoryMeshCache'
import { getCachedHeroGlb, loadHeroGlb } from '../../lib/heroGlbLoader'
import { getHeroAccessoryLayers, heroGlbPath } from '../../lib/hero3d'

type Mood = 'idle' | 'happy' | 'like' | 'showoff'

type Props = {
  mascot: string
  equipped?: GameEquipped
  mood?: Mood
  onAccessoriesApplied?: (layerCodes: string[]) => void
}

export function LayeredGlbCharacter({ mascot, equipped, mood = 'idle', onAccessoriesApplied }: Props) {
  const m = (mascot ?? 'fox').trim().toLowerCase()
  const basePath = heroGlbPath(m)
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

  const baseGltf = getCachedHeroGlb(basePath)

  useEffect(() => {
    if (getCachedHeroGlb(basePath)) return
    loadHeroGlb(basePath, undefined, 'high')
      .then(() => setAssetTick((x) => x + 1))
      .catch(() => {})
  }, [basePath])

  useEffect(() => {
    let cancelled = false
    const missing = layers.filter((l) => !getCachedHeroGlb(l.path))
    if (missing.length === 0) return

    void Promise.all(
      missing.map((l) => loadHeroGlb(l.path, undefined, 'high').catch(() => undefined)),
    ).then(() => {
      if (!cancelled) setAssetTick((x) => x + 1)
    })

    return () => {
      cancelled = true
    }
  }, [layerKey])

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
  }, [baseGltf, assetTick])

  const animations = baseGltf?.animations

  useEffect(() => {
    const accessories = accessoriesRef.current
    const baseSource = baseSourceRef.current
    if (!accessories || !baseSource) return

    while (accessories.children.length) {
      accessories.remove(accessories.children[0]!)
    }

    const applied: string[] = []

    for (const layer of layers) {
      const cacheKey = accessoryMeshCacheKey(m, layer.code, layer.path)
      const cachedMeshes = getCachedAccessoryMeshes(cacheKey)
      if (cachedMeshes?.length) {
        for (const mesh of cachedMeshes) accessories.add(mesh)
        applied.push(layer.code)
        continue
      }

      const outfitGltf = getCachedHeroGlb(layer.path)
      if (!outfitGltf) continue
      const outfit = outfitGltf.scene.clone(true)
      prepareSceneMeshes(outfit)
      const extras = extractAccessoryMeshesFallback(baseSource, outfit, layer.code)
      if (extras.length > 0) {
        setCachedAccessoryMeshes(cacheKey, extras)
        for (const mesh of extras) accessories.add(mesh)
        applied.push(layer.code)
      }
    }

    onAccessoriesApplied?.(applied)
  }, [layerKey, assetTick, m, onAccessoriesApplied])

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
