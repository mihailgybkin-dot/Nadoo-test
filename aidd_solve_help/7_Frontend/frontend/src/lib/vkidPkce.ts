const VKID_PKCE_KEY = 'nadoo_vkid_pkce'

function storage(): Storage {
  try {
    return localStorage
  } catch {
    return sessionStorage
  }
}

function randomVerifier(): string {
  const chars = 'abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789_-'
  const arr = new Uint8Array(64)
  crypto.getRandomValues(arr)
  let out = ''
  for (const b of arr) out += chars[b % chars.length]
  return out
}

async function sha256Base64Url(input: string): Promise<string> {
  const data = new TextEncoder().encode(input)
  const digest = await crypto.subtle.digest('SHA-256', data)
  const bytes = new Uint8Array(digest)
  let binary = ''
  for (const b of bytes) binary += String.fromCharCode(b)
  return btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '')
}

/** PKCE: challenge в VK Config, verifier в localStorage (переживает редирект). */
export async function ensureVkidPkce(): Promise<{ verifier: string; challenge: string }> {
  const store = storage()
  let verifier = store.getItem(VKID_PKCE_KEY)
  if (!verifier) {
    try {
      verifier = sessionStorage.getItem(VKID_PKCE_KEY) || ''
    } catch {
      verifier = ''
    }
  }
  if (!verifier) {
    verifier = randomVerifier()
    store.setItem(VKID_PKCE_KEY, verifier)
  }
  const challenge = await sha256Base64Url(verifier)
  return { verifier, challenge }
}

export function getVkidPkceVerifier(): string {
  try {
    return storage().getItem(VKID_PKCE_KEY) || sessionStorage.getItem(VKID_PKCE_KEY) || ''
  } catch {
    return ''
  }
}

export function clearVkidPkceVerifier(): void {
  try {
    storage().removeItem(VKID_PKCE_KEY)
  } catch {
    /* ignore */
  }
  try {
    sessionStorage.removeItem(VKID_PKCE_KEY)
  } catch {
    /* ignore */
  }
}
