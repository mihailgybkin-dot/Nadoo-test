import { lazy, type ComponentType, type LazyExoticComponent } from 'react'

const RELOAD_KEY = 'nadoo_chunk_reload'

function isChunkLoadError(err: unknown): boolean {
  const msg = err instanceof Error ? err.message : String(err ?? '')
  return /Failed to fetch dynamically imported module|Importing a module script failed|Loading chunk [\d]+ failed|error loading dynamically imported module/i.test(
    msg,
  )
}

/**
 * lazy() с авто-перезагрузкой после деплоя (старые хэши чанков 404).
 */
export function lazyWithRetry<T extends ComponentType<any>>(
  factory: () => Promise<{ default: T }>,
): LazyExoticComponent<T> {
  return lazy(async () => {
    try {
      const mod = await factory()
      try {
        sessionStorage.removeItem(RELOAD_KEY)
      } catch {
        /* ignore */
      }
      return mod
    } catch (err) {
      if (isChunkLoadError(err)) {
        try {
          if (!sessionStorage.getItem(RELOAD_KEY)) {
            sessionStorage.setItem(RELOAD_KEY, '1')
            window.location.reload()
            return await new Promise<{ default: T }>(() => {
              /* wait for reload */
            })
          }
          sessionStorage.removeItem(RELOAD_KEY)
        } catch {
          /* ignore */
        }
      }
      throw err
    }
  })
}
