import { GLTFLoader, type GLTF } from 'three/examples/jsm/loaders/GLTFLoader.js'

const cache = new Map<string, GLTF>()
const inflight = new Map<string, Promise<GLTF>>()

export function getCachedHeroGlb(url: string): GLTF | undefined {
  return cache.get(url)
}

export function resetHeroGlb(url: string) {
  cache.delete(url)
  inflight.delete(url)
}

export function loadHeroGlb(url: string, onProgress?: (percent: number) => void): Promise<GLTF> {
  const cached = cache.get(url)
  if (cached) {
    onProgress?.(100)
    return Promise.resolve(cached)
  }

  const pending = inflight.get(url)
  if (pending) return pending

  const promise = new Promise<GLTF>((resolve, reject) => {
    const loader = new GLTFLoader()
    loader.load(
      url,
      (gltf) => {
        gltf.scene.updateMatrixWorld(true)
        cache.set(url, gltf)
        inflight.delete(url)
        onProgress?.(100)
        resolve(gltf)
      },
      (xhr) => {
        if (!onProgress) return
        if (xhr.lengthComputable) {
          onProgress(Math.min(99, Math.round((xhr.loaded / xhr.total) * 100)))
        } else if (xhr.loaded > 0) {
          onProgress(Math.min(95, Math.round(xhr.loaded / (480 * 1024))))
        }
      },
      (err) => {
        inflight.delete(url)
        reject(err instanceof Error ? err : new Error('GLB load failed'))
      },
    )
  })

  inflight.set(url, promise)
  return promise
}
