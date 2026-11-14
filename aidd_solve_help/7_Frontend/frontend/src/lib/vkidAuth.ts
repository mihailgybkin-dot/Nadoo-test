import { api } from '../auth'
import { isCapacitorNative } from './authStorage'
import { clearVkidPkceVerifier, ensureVkidPkce, getVkidPkceVerifier } from './vkidPkce'

export const VKID_APP_ID = Number(import.meta.env.VITE_VKID_APP_ID || 54668706)

const VKID_STATE_KEY = 'nadoo_vkid_state'

/** Канонический redirect — должен 1-в-1 совпадать с «Доверенный Redirect URL» в кабинете VK ID. */
export function vkidRedirectUrl(): string {
  const fromEnv = (import.meta.env.VITE_VKID_REDIRECT_URL as string | undefined)?.trim()
  if (fromEnv) return fromEnv.endsWith('/') ? fromEnv : `${fromEnv}/`
  // В проде всегда app.nadoo.ru — иначе origin с www/nadoo.ru/capacitor ломает виджет («Ошибка загрузки»).
  if (import.meta.env.PROD || isCapacitorNative()) {
    return 'https://app.nadoo.ru/'
  }
  if (typeof window === 'undefined') return 'https://app.nadoo.ru/'
  return `${window.location.origin}/`
}

function randomState(): string {
  const chars = 'abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789_-'
  const arr = new Uint8Array(40)
  crypto.getRandomValues(arr)
  let out = ''
  for (const b of arr) out += chars[b % chars.length]
  return out
}

function storeState(state: string): void {
  try {
    localStorage.setItem(VKID_STATE_KEY, state)
  } catch {
    try {
      sessionStorage.setItem(VKID_STATE_KEY, state)
    } catch {
      /* ignore */
    }
  }
}

function readState(): string {
  try {
    return localStorage.getItem(VKID_STATE_KEY) || sessionStorage.getItem(VKID_STATE_KEY) || ''
  } catch {
    return ''
  }
}

export function formatVkidWidgetError(e: unknown): string {
  if (e instanceof Error && e.message.trim()) return e.message
  if (e && typeof e === 'object') {
    const o = e as { message?: unknown; error?: unknown; error_description?: unknown; code?: unknown }
    const msg = [o.message, o.error_description, o.error]
      .map((x) => (typeof x === 'string' ? x.trim() : ''))
      .find(Boolean)
    if (msg) {
      if (/redirect_url|redirect url|redirect_uri/i.test(msg)) {
        return `VK ID: неверный redirect URL. В кабинете VK ID должен быть ровно: ${vkidRedirectUrl()}`
      }
      return msg
    }
    if (o.code != null) return `Ошибка VK ID (код ${String(o.code)})`
  }
  const raw = String(e ?? '')
  if (/ошибка загрузки/i.test(raw)) {
    return `VK ID не загрузился. Проверьте в кабинете VK ID доверенный Redirect URL: ${vkidRedirectUrl()} и базовый домен app.nadoo.ru`
  }
  return raw.trim() || 'Ошибка VK ID'
}

export async function initVkidConfig(VKID: any, appId: number = VKID_APP_ID): Promise<void> {
  // Новый verifier на каждый показ виджета (требования VK ID PKCE).
  clearVkidPkceVerifier()
  const { challenge } = await ensureVkidPkce()
  const state = randomState()
  storeState(state)

  const redirectUrl = vkidRedirectUrl()
  VKID.Config.init({
    app: appId,
    redirectUrl,
    state,
    // Обмен code на бэкенде → передаём codeChallenge (не codeVerifier).
    codeChallenge: challenge,
    responseMode: VKID.ConfigResponseMode.Callback,
    // Базовые права + email. phone убран: без разрешения в кабинете виджет часто даёт «Ошибка загрузки».
    scope: 'email',
  })
}

export type VkPlatformTokens = {
  access_token: string
  refresh_token?: string
}

function humanizeVkidError(e: unknown): string {
  const raw = e instanceof Error ? e.message : String(e ?? '')
  if (/failed to fetch|networkerror|load failed/i.test(raw)) {
    return 'Нет связи с сервером. Проверьте интернет и попробуйте снова.'
  }
  if (raw.trim()) return raw
  return 'Не удалось войти через VK ID'
}

/**
 * Обмен code на JWT платформы.
 * Сначала SDK.exchangeCode + /auth/vk (работает для публичного приложения без service_token),
 * иначе серверный /vk/exchange (конфиденциальное приложение).
 * Код одноразовый — второй путь только если первый не дошёл до успешного обмена у VK.
 */
export async function loginWithVkPayload(
  VKID: any,
  payload: { code?: string; device_id?: string; state?: string },
): Promise<VkPlatformTokens> {
  const code = payload?.code
  const deviceId = payload?.device_id
  if (!code || !deviceId) throw new Error('VK ID не вернул code/device_id')

  const codeVerifier = getVkidPkceVerifier()
  if (!codeVerifier) {
    throw new Error('Сессия VK ID истекла. Обновите страницу и попробуйте снова.')
  }

  const expectedState = readState()
  if (payload.state && expectedState && payload.state !== expectedState) {
    throw new Error('Сессия VK ID повреждена. Обновите страницу и войдите снова.')
  }

  const finish = (data: VkPlatformTokens) => {
    clearVkidPkceVerifier()
    try {
      localStorage.removeItem(VKID_STATE_KEY)
      sessionStorage.removeItem(VKID_STATE_KEY)
    } catch {
      /* ignore */
    }
    if (!data?.access_token) throw new Error('Не удалось войти')
    return data
  }

  let sdkError: unknown
  if (VKID?.Auth?.exchangeCode) {
    try {
      const tokens = await VKID.Auth.exchangeCode(code, deviceId, codeVerifier)
      const vkAccess = tokens?.access_token as string | undefined
      if (vkAccess) {
        const data = await api.post<VkPlatformTokens>('/v1/auth/vk', { access_token: vkAccess })
        return finish(data)
      }
    } catch (e) {
      sdkError = e
      // Если VK уже принял code, повторный серверный обмен бесполезен.
      const raw = e instanceof Error ? e.message : String(e ?? '')
      if (/invalid_grant|invalid code|code.*(used|expired|invalid)|code_verifier|code_challenge/i.test(raw)) {
        clearVkidPkceVerifier()
        throw new Error(humanizeVkidError(e))
      }
    }
  }

  try {
    const data = await api.post<VkPlatformTokens>('/v1/auth/vk/exchange', {
      code,
      device_id: deviceId,
      state: payload?.state ?? expectedState ?? '',
      redirect_uri: vkidRedirectUrl(),
      code_verifier: codeVerifier,
    })
    return finish(data)
  } catch (backendError) {
    clearVkidPkceVerifier()
    throw new Error(humanizeVkidError(sdkError || backendError))
  }
}
