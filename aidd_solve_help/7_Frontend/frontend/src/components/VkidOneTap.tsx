import { useEffect, useRef, useState } from 'react'
import { loadVkidSdk, getVkid } from '../lib/vkid'
import { useAuth } from '../auth'
import { useNavigate } from 'react-router-dom'
import { formatVkidWidgetError, initVkidConfig, loginWithVkPayload, VKID_APP_ID } from '../lib/vkidAuth'
import type { Scheme } from '@vkid/sdk'

type Props = {
  appId?: number
  scheme?: Scheme
  /** false — только одна чёрная кнопка «Войти с VK ID». */
  showAlternativeLogin?: boolean
}
export function VkidOneTap({ appId = VKID_APP_ID, scheme = 'dark' as Scheme, showAlternativeLogin = false }: Props) {
  const containerRef = useRef<HTMLDivElement | null>(null)
  const [error, setError] = useState<string>('')
  const { setAuth } = useAuth()
  const navigate = useNavigate()

  useEffect(() => {
    let cancelled = false
    let cleanup: (() => void) | null = null

    const run = async () => {
      setError('')
      await loadVkidSdk()
      if (cancelled) return

      const VKID = getVkid()
      if (!VKID) {
        setError('VK ID SDK не инициализировался')
        return
      }
      const container = containerRef.current
      if (!container) return

      await initVkidConfig(VKID, appId)
      if (cancelled) return

      const oneTap = new VKID.OneTap()
      const widget = oneTap
        .render({
          container,
          scheme,
          showAlternativeLogin,
          styles: { width: 310, height: 40 },
        })
        .on(VKID.WidgetEvents.ERROR, (e: unknown) => {
          console.warn('VK ID OneTap error', e)
          setError(formatVkidWidgetError(e))
        })
        .on(VKID.OneTapInternalEvents.LOGIN_SUCCESS, async (payload: any) => {
          try {
            const data = await loginWithVkPayload(VKID, payload)
            setAuth(data.access_token, undefined, data.refresh_token)
            navigate('/app/profile', { replace: true })
          } catch (e) {
            setError(e instanceof Error ? e.message : 'Ошибка VK ID')
          }
        })

      cleanup = () => {
        try {
          ;(widget as { destroy?: () => void })?.destroy?.()
        } catch {
          /* ignore */
        }
        container.innerHTML = ''
      }
    }

    run().catch((e) => {
      if (!cancelled) setError(e instanceof Error ? e.message : 'Ошибка VK ID')
    })

    return () => {
      cancelled = true
      cleanup?.()
    }
  }, [appId, scheme, showAlternativeLogin, setAuth, navigate])

  return (
    <div className="space-y-2">
      <div ref={containerRef} />
      {error && <div className="text-xs text-red-300">{error}</div>}
    </div>
  )
}

