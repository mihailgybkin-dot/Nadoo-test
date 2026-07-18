import * as VKID from '@vkid/sdk'

let vkidSdkPromise: Promise<void> | null = null

/** SDK подключён через npm (сборка Vite), без внешнего CDN. */
export function loadVkidSdk(): Promise<void> {
  if (vkidSdkPromise) return vkidSdkPromise
  vkidSdkPromise = Promise.resolve()
  return vkidSdkPromise
}

export function getVkid(): typeof VKID | null {
  return VKID ?? null
}
