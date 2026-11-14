import { useEffect, useRef, useState } from 'react'
import * as THREE from 'three'
import { useFrame, type ThreeEvent } from '@react-three/fiber'
import type { GameEquipped } from '../GameAvatar'
import {
  extractAccessoryMeshesFallback,
  frameObject,
  frameObjectToBaseScale,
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

/**
 * Blender-экспорт — это целый GLB «герой + аксессуар».
 * Примерка: показываем этот combined GLB целиком.
 * Несколько слотов: база + попытка вырезать меши; если вырезать нечего —
 * fallback на последний combined (чтобы каждый «надеть» всё равно менял модель).
 */
export function LayeredGlbCharacter({ mascot, equipped, mood = 'idle', onAccessoriesApplied }: Props) {
  const m = (mascot ?? 'fox').trim().toLowerCase()
  const basePath = heroGlbPath(m)
  const layers = getHeroAccessoryLayers(m, equipped)
  const layerKey = JSON.stringify(layers.map((l) => `${l.code}:${l.path}`))
  const groupRef = useRef<THREE.Group>(null)
  const rootRef = useRef<THREE.Group | null>(null)
  const baseSourceRef = useRef<THREE.Object3D | null>(null)
  const bodyRef = useRef<THREE.Object3D | null>(null)
  const accessoriesRef = useRef<THREE.Group | null>(null)
  const mixerRef = useRef<THREE.AnimationMixer | null>(null)
  const actionRef = useRef<THREE.AnimationAction | null>(null)
  const modeRef = useRef<'base' | 'combined'>('base')
  const [playing, setPlaying] = useState(mood === 'happy' || mood === 'showoff')
  const [assetTick, setAssetTick] = useState(0)
  const [rootObj, setRootObj] = useState<THREE.Group | null>(null)
  const [animPath, setAnimPath] = useState(basePath)

  const neededPaths = layers.length > 0 ? [basePath, ...layers.map((l) => l.path)] : [basePath]

  useEffect(() => {
    let cancelled = false
    const missing = neededPaths.filter((p) => !getCachedHeroGlb(p))
    if (missing.length === 0) {
      setAssetTick((x) => x + 1)
      return
    }
    void Promise.all(missing.map((p) => loadHeroGlb(p, undefined, 'high').catch(() => undefined))).then(() => {
      if (!cancelled) setAssetTick((x) => x + 1)
    })
    return () => {
      cancelled = true
    }
  }, [layerKey, basePath])

  useEffect(() => {
    let cancelled = false
    const poll = window.setInterval(() => {
      if (cancelled) return
      if (neededPaths.every((p) => !!getCachedHeroGlb(p))) {
        window.clearInterval(poll)
        setAssetTick((x) => x + 1)
      }
    }, 100)
    const stop = window.setTimeout(() => window.clearInterval(poll), 60_000)
    return () => {
      cancelled = true
      window.clearInterval(poll)
      window.clearTimeout(stop)
    }
  }, [layerKey, basePath])

  useEffect(() => {
    const ensureRoot = () => {
      if (rootRef.current && accessoriesRef.current) return rootRef.current
      const root = new THREE.Group()
      const accessories = new THREE.Group()
      accessories.name = 'accessories'
      root.add(accessories)
      rootRef.current = root
      accessoriesRef.current = accessories
      setRootObj(root)
      return root
    }

    const clearBody = (root: THREE.Group) => {
      if (bodyRef.current) {
        root.remove(bodyRef.current)
        bodyRef.current = null
      }
    }

    const clearAccessories = () => {
      const accessories = accessoriesRef.current
      if (!accessories) return
      while (accessories.children.length) {
        accessories.remove(accessories.children[0]!)
      }
    }

    const mountFullScene = (path: string, codeHint: string) => {
      const gltf = getCachedHeroGlb(path)
      if (!gltf) return false
      const root = ensureRoot()
      clearBody(root)
      clearAccessories()
      const scene = gltf.scene.clone(true)
      prepareSceneMeshes(scene)
      const baseGltf = getCachedHeroGlb(basePath)
      if (baseGltf) {
        frameObjectToBaseScale(scene, baseGltf.scene)
      } else {
        frameObject(scene)
      }
      bodyRef.current = scene
      root.add(scene)
      baseSourceRef.current = gltf.scene
      modeRef.current = 'combined'
      setAnimPath(path)
      onAccessoriesApplied?.([codeHint])
      return true
    }

    const mountBasePlusLayers = (): boolean => {
      const baseGltf = getCachedHeroGlb(basePath)
      if (!baseGltf) return false

      const root = ensureRoot()
      clearBody(root)
      clearAccessories()

      const baseSource = baseGltf.scene
      baseSourceRef.current = baseSource
      const base = baseSource.clone(true)
      prepareSceneMeshes(base)
      frameObject(base)
      bodyRef.current = base
      root.add(base)
      modeRef.current = 'base'
      setAnimPath(basePath)

      if (layers.length === 0) {
        onAccessoriesApplied?.([])
        return true
      }

      // Один слот: Blender-сборка целиком — самый надёжный путь примерки.
      if (layers.length === 1) {
        return mountFullScene(layers[0]!.path, layers[0]!.code)
      }

      const applied: string[] = []
      let anyMissing = false

      for (const layer of layers) {
        const cacheKey = accessoryMeshCacheKey(m, layer.code, layer.path)
        let meshes = getCachedAccessoryMeshes(cacheKey)
        if (!meshes?.length) {
          const outfitGltf = getCachedHeroGlb(layer.path)
          if (!outfitGltf) {
            anyMissing = true
            continue
          }
          const outfit = outfitGltf.scene.clone(true)
          prepareSceneMeshes(outfit)
          const extras = extractAccessoryMeshesFallback(baseSource, outfit, layer.code)
          if (extras.length > 0) {
            setCachedAccessoryMeshes(cacheKey, extras)
            meshes = extras
          }
        }
        if (meshes?.length) {
          // Меши в мировых координатах Blender; база уже frameObject — приводим к тому же масштабу.
          const s = base.scale.x
          const ox = base.position.x
          const oy = base.position.y
          const oz = base.position.z
          for (const mesh of meshes) {
            const placed = mesh.clone(true)
            placed.position.set(
              mesh.position.x * s + ox,
              mesh.position.y * s + oy,
              mesh.position.z * s + oz,
            )
            placed.scale.multiplyScalar(s)
            accessoriesRef.current!.add(placed)
          }
          applied.push(layer.code)
        }
      }

      // Ни один меш не вырезался — показываем последний combined целиком (примерка всё равно видна).
      if (applied.length === 0) {
        const last = layers[layers.length - 1]!
        return mountFullScene(last.path, last.code)
      }

      onAccessoriesApplied?.(applied)
      if (anyMissing) {
        // догрузится в следующем тике
      }
      return true
    }

    mountBasePlusLayers()
  }, [layerKey, assetTick, m, basePath, onAccessoriesApplied])

  const animations = getCachedHeroGlb(animPath)?.animations

  useEffect(() => {
    mixerRef.current?.stopAllAction()
    mixerRef.current = null
    actionRef.current = null
    const root = bodyRef.current ?? rootRef.current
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
  }, [rootObj, animations, animPath, assetTick])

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
