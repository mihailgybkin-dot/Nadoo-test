import { GLTFLoader, type GLTF } from 'three/examples/jsm/loaders/GLTFLoader.js'
import { heroGlbPath } from './hero3d'

export type HeroGlbPriority = 'low' | 'high'

const memory = new Map<string, GLTF>()
const inflight = new Map<string, Promise<GLTF>>()
const abortControllers = new Map<string, AbortController>()
const IDB_NAME = 'nadoo-hero-glb-v1'
const IDB_STORE = 'files'
const MIN_GLB_BYTES = 4096

function isMobileDevice(): boolean {
  if (typeof navigator === 'undefined') return false
  return /Android|iPhone|iPad|iPod|Mobile/i.test(navigator.userAgent)
}

/** На телефоне раньше стояло 1 — из‑за этого примерка и warmup блокировали друг друга. */
const MAX_CONCURRENT = isMobileDevice() ? 3 : 4
let activeLoads = 0
type Waiter = { url: string; start: () => void; priority: number; reject: (err: Error) => void }
const waitQueue: Waiter[] = []

const hydratedUrls = new Set<string>()

function priorityScore(p: HeroGlbPriority): number {
  return p === 'high' ? 100 : 0
}

function runNextQueued() {
  while (activeLoads < MAX_CONCURRENT && waitQueue.length > 0) {
    waitQueue.sort((a, b) => b.priority - a.priority)
    const next = waitQueue.shift()
    next?.start()
  }
}

function rejectWaiters(reason: string, predicate?: (url: string) => boolean) {
  const err = new DOMException(reason, 'AbortError')
  const keep: Waiter[] = []
  for (const w of waitQueue.splice(0, waitQueue.length)) {
    if (predicate && !predicate(w.url)) {
      keep.push(w)
      continue
    }
    try {
      w.reject(err)
    } catch {
      /* ignore */
    }
  }
  waitQueue.push(...keep)
  if (keep.length) runNextQueued()
}

function withConcurrency<T>(url: string, fn: () => Promise<T>, priority: HeroGlbPriority = 'low'): Promise<T> {
  const score = priorityScore(priority)
  return new Promise((resolve, reject) => {
    const start = () => {
      activeLoads += 1
      fn()
        .then(resolve, reject)
        .finally(() => {
          activeLoads -= 1
          runNextQueued()
        })
    }
    if (activeLoads < MAX_CONCURRENT) start()
    else waitQueue.push({ url, start, priority: score, reject })
  })
}

function openIdb(): Promise<IDBDatabase> {
  return new Promise((resolve, reject) => {
    if (typeof indexedDB === 'undefined') {
      reject(new Error('indexedDB unavailable'))
      return
    }
    const req = indexedDB.open(IDB_NAME, 1)
    req.onupgradeneeded = () => {
      req.result.createObjectStore(IDB_STORE)
    }
    req.onsuccess = () => resolve(req.result)
    req.onerror = () => reject(req.error ?? new Error('idb open failed'))
  })
}

async function readIdb(url: string): Promise<ArrayBuffer | null> {
  try {
    const db = await openIdb()
    return await new Promise((resolve, reject) => {
      const tx = db.transaction(IDB_STORE, 'readonly')
      const req = tx.objectStore(IDB_STORE).get(url)
      req.onsuccess = () => resolve((req.result as ArrayBuffer | undefined) ?? null)
      req.onerror = () => reject(req.error)
    })
  } catch {
    return null
  }
}

async function deleteIdb(url: string): Promise<void> {
  try {
    const db = await openIdb()
    await new Promise<void>((resolve, reject) => {
      const tx = db.transaction(IDB_STORE, 'readwrite')
      tx.objectStore(IDB_STORE).delete(url)
      tx.oncomplete = () => resolve()
      tx.onerror = () => reject(tx.error)
    })
  } catch {
    /* ignore */
  }
}

async function writeIdb(url: string, data: ArrayBuffer): Promise<void> {
  if (data.byteLength < MIN_GLB_BYTES) return
  try {
    const db = await openIdb()
    await new Promise<void>((resolve, reject) => {
      const tx = db.transaction(IDB_STORE, 'readwrite')
      tx.objectStore(IDB_STORE).put(data, url)
      tx.oncomplete = () => resolve()
      tx.onerror = () => reject(tx.error)
    })
  } catch {
    /* ignore */
  }
}

function resolveGlbUrl(url: string): string {
  if (url.startsWith('http://') || url.startsWith('https://')) return url
  if (typeof window !== 'undefined') {
    return new URL(url, window.location.origin).href
  }
  return url
}

function abortInflight(url: string) {
  abortControllers.get(url)?.abort()
  abortControllers.delete(url)
  inflight.delete(url)
}

async function fetchArrayBuffer(
  url: string,
  onProgress?: (percent: number) => void,
  signal?: AbortSignal,
): Promise<ArrayBuffer> {
  const res = await fetch(resolveGlbUrl(url), { signal })
  if (!res.ok) throw new Error(`GLB fetch failed: ${res.status}`)
  const len = Number(res.headers.get('content-length') ?? 0)
  if (!res.body || !len) {
    const buf = await res.arrayBuffer()
    if (buf.byteLength < MIN_GLB_BYTES) throw new Error('GLB too small')
    onProgress?.(100)
    return buf
  }
  const reader = res.body.getReader()
  const chunks: Uint8Array[] = []
  let loaded = 0
  for (;;) {
    const { done, value } = await reader.read()
    if (done) break
    if (signal?.aborted) {
      reader.cancel().catch(() => {})
      throw new DOMException('Aborted', 'AbortError')
    }
    chunks.push(value)
    loaded += value.byteLength
    onProgress?.(Math.min(99, Math.round((loaded / len) * 100)))
  }
  onProgress?.(100)
  const out = new Uint8Array(loaded)
  let offset = 0
  for (const c of chunks) {
    out.set(c, offset)
    offset += c.byteLength
  }
  if (out.byteLength < MIN_GLB_BYTES) throw new Error('GLB download incomplete')
  return out.buffer
}

function parseGlb(buffer: ArrayBuffer, url: string): Promise<GLTF> {
  if (buffer.byteLength < MIN_GLB_BYTES) {
    return Promise.reject(new Error('GLB buffer too small'))
  }
  return new Promise((resolve, reject) => {
    const loader = new GLTFLoader()
    const basePath = url.includes('/') ? url.slice(0, url.lastIndexOf('/') + 1) : '/'
    loader.parse(
      buffer,
      basePath,
      (gltf) => {
        gltf.scene.updateMatrixWorld(true)
        resolve(gltf)
      },
      (err) => reject(err instanceof Error ? err : new Error('GLB parse failed')),
    )
  })
}

async function loadFromIdbOrNull(url: string): Promise<GLTF | null> {
  const fromIdb = await readIdb(url)
  if (!fromIdb) return null
  try {
    return await parseGlb(fromIdb, url)
  } catch {
    await deleteIdb(url)
    return null
  }
}

export function getCachedHeroGlb(url: string): GLTF | undefined {
  return memory.get(url)
}

export function resetHeroGlb(url: string) {
  memory.delete(url)
  abortInflight(url)
}

export async function clearHeroGlbCache(url: string): Promise<void> {
  resetHeroGlb(url)
  hydratedUrls.delete(url)
  await deleteIdb(url)
}

/** Освобождаем память: оставляем только базу героя (важно при выходе из маркета на телефоне). */
export function releaseAccessoryGlbs(mascot: string): void {
  const base = heroGlbPath(mascot.trim().toLowerCase())
  // Не трогаем waitQueue целиком — иначе «зависают» промисы базы на 0%.
  // Отменяем только аксессуары (и их очередь обработает cancelAccessoryHeroGlbLoads).
  for (const url of [...memory.keys()]) {
    if (url !== base) memory.delete(url)
  }
  for (const url of [...inflight.keys()]) {
    if (url !== base) abortInflight(url)
  }
}

/** Отменяет только загрузки аксессуаров, база героя продолжает грузиться / остаётся в кэше. */
export function cancelAccessoryHeroGlbLoads(mascot?: string): void {
  const bases = new Set<string>()
  if (mascot) {
    bases.add(heroGlbPath(mascot.trim().toLowerCase()))
  } else {
    for (const m of ['fox', 'bear', 'eagle']) bases.add(heroGlbPath(m))
  }
  rejectWaiters('Accessory loads cancelled', (url) => !bases.has(url))
  for (const url of [...inflight.keys()]) {
    if (!bases.has(url)) abortInflight(url)
  }
}

export function cancelAllHeroGlbLoads(): void {
  rejectWaiters('All hero GLB loads cancelled')
  for (const url of [...inflight.keys()]) {
    abortInflight(url)
  }
}

export function hydrateHeroGlbCache(urls: string[]): void {
  if (typeof indexedDB === 'undefined') return
  for (const url of urls) {
    if (!url || memory.has(url) || hydratedUrls.has(url)) continue
    hydratedUrls.add(url)
    void loadFromIdbOrNull(url).then((gltf) => {
      if (gltf && !memory.has(url)) memory.set(url, gltf)
    })
  }
}

async function loadHeroGlbInner(
  url: string,
  onProgress?: (percent: number) => void,
  signal?: AbortSignal,
): Promise<GLTF> {
  const again = memory.get(url)
  if (again) {
    onProgress?.(100)
    return again
  }

  const fromIdb = await loadFromIdbOrNull(url)
  if (fromIdb) {
    memory.set(url, fromIdb)
    onProgress?.(100)
    return fromIdb
  }

  if (signal?.aborted) throw new DOMException('Aborted', 'AbortError')

  const buffer = await fetchArrayBuffer(url, onProgress, signal)
  const gltf = await parseGlb(buffer, url)
  memory.set(url, gltf)
  void writeIdb(url, buffer)
  onProgress?.(100)
  return gltf
}

export function loadHeroGlb(
  url: string,
  onProgress?: (percent: number) => void,
  priority: HeroGlbPriority = 'low',
): Promise<GLTF> {
  const cached = memory.get(url)
  if (cached) {
    onProgress?.(100)
    return Promise.resolve(cached)
  }

  const pending = inflight.get(url)
  if (pending) return pending

  const controller = new AbortController()
  abortControllers.set(url, controller)

  const promise = withConcurrency(
    url,
    () => loadHeroGlbInner(url, onProgress, controller.signal),
    priority,
  )

  inflight.set(url, promise)
  return promise
    .catch((err) => {
      if (err instanceof DOMException && err.name === 'AbortError') {
        throw err
      }
      throw err
    })
    .finally(() => {
      abortControllers.delete(url)
      inflight.delete(url)
    })
}

export function preloadHeroGlbs(paths: string[], priority: HeroGlbPriority = 'low'): void {
  const unique = [...new Set(paths.filter(Boolean))]
  hydrateHeroGlbCache(unique)
  for (const path of unique) {
    if (!memory.has(path)) void loadHeroGlb(path, undefined, priority).catch(() => {})
  }
}
