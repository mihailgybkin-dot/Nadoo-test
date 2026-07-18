import { useEffect, useRef } from 'react'
import { useNavigate } from 'react-router-dom'
import { useAuth } from '../auth'
import { isCapacitorNative } from '../lib/authStorage'
import { getVkid, loadVkidSdk } from '../lib/vkid'
import { initVkidConfig, loginWithVkPayload, VKID_APP_ID } from '../lib/vkidAuth'

/**
 * "Шторка" авторизации VK ID (FloatingOneTap).
 * Показывается только гостю (без токена) и только в web (не Capacitor native).
 */
export function VkidFloatingOneTap({
  appId = VKID_APP_ID,
  appName = 'Nadoo',
}: {
  appId?: number
  appName?: string
}) {
  const { token, setAuth } = useAuth()
  const navigate = useNavigate()
  const renderedRef = useRef(false)

  useEffect(() => {
    if (token) return
    if (typeof window === 'undefined') return
    if (isCapacitorNative()) return
    if (renderedRef.current) return

    let cancelled = false
    let floating: any | null = null

    const run = async () => {
      await loadVkidSdk()
      if (cancelled) return
      const VKID = getVkid()
      if (!VKID) return

      await initVkidConfig(VKID, appId)
      if (cancelled) return

      floating = new VKID.FloatingOneTap()
      renderedRef.current = true

      floating
        .render({
          scheme: 'dark',
          appName,
          showAlternativeLogin: false,
        })
        .on(VKID.WidgetEvents.ERROR, (e: unknown) => {
          console.warn('VK ID widget error', e)
        })
        .on(VKID.FloatingOneTapInternalEvents.LOGIN_SUCCESS, async (payload: any) => {
          try {
            const data = await loginWithVkPayload(VKID, payload)
            try {
              floating?.close?.()
            } catch {
              /* ignore */
            }
            setAuth(data.access_token, undefined, data.refresh_token)
            navigate('/app/profile', { replace: true })
          } catch (err) {
            console.error('VK ID login failed', err)
            window.alert(err instanceof Error ? err.message : 'Не удалось войти через VK ID')
          }
        })
    }

    run().catch(() => {})

    return () => {
      cancelled = true
      try {
        floating?.close?.()
      } catch {
        /* ignore */
      }
    }
  }, [token, setAuth, navigate, appId, appName])

  return null
}

