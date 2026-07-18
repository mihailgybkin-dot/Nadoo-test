import type * as THREE from 'three'

const cache = new Map<string, THREE.Object3D[]>()

export function getCachedAccessoryMeshes(key: string): THREE.Object3D[] | undefined {
  const hit = cache.get(key)
  if (!hit) return undefined
  return hit.map((m) => m.clone(true))
}

export function setCachedAccessoryMeshes(key: string, meshes: THREE.Object3D[]) {
  cache.set(
    key,
    meshes.map((m) => m.clone(true)),
  )
}

export function accessoryMeshCacheKey(mascot: string, code: string, path: string): string {
  return `${mascot}:${code}:${path}`
}
