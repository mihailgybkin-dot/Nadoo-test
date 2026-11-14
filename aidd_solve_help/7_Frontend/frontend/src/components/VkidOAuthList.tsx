import { useEffect, useRef, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { useAuth } from '../auth'
import { isCapacitorNative } from '../lib/authStorage'
import { getVkid, loadVkidSdk } from '../lib/vkid'
import { formatVkidWidgetError, initVkidConfig, loginWithVkPayload, VKID_APP_ID } from '../lib/vkidAuth'
import type { OAuthName, Scheme } from '@vkid/sdk'

type Props = {
  appId?: number
  scheme?: Scheme
  oauthList?: OAuthName[]
}

export function VkidOAuthList({
  appId = VKID_APP_ID,
  scheme = 'dark' as Scheme,
  oauthList,
}: Props) {
  const containerRef = useRef<HTMLDivElement | null>(null)
  const [error, setError] = useState('')
  const { setAuth } = useAuth()
  const navigate = useNavigate()

  useEffect(() => {
    let cancelled = false
    let cleanup: (() => void) | null = null

    const run = async () => {
      setError('')
      if (isCapacitorNative()) {
        setError('В приложении войдите по email. VK ID доступен в веб-версии app.nadoo.ru')
        return
      }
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

      // SDK: OAuthName.VK === 'vk' (не 'vkid') — иначе виджет часто падает с «Ошибка загрузки».
      const providers = oauthList?.length
        ? oauthList
        : ([VKID.OAuthName?.VK || 'vk'] as OAuthName[])

      const oAuth = new VKID.OAuthList()
      const widget = oAuth
        .render({
          container,
          scheme,
          oauthList: providers,
        })
        .on(VKID.WidgetEvents.ERROR, (e: unknown) => {
          console.warn('VK ID OAuthList error', e)
          setError(formatVkidWidgetError(e))
        })
        .on(VKID.OAuthListInternalEvents.LOGIN_SUCCESS, async (payload: { code?: string; device_id?: string; state?: string }) => {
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
  }, [appId, scheme, oauthList, setAuth, navigate])

  return (
    <div className="space-y-2">
      <div ref={containerRef} className="flex justify-center" />
      {error && <div className="text-xs text-red-300 text-center">{error}</div>}
    </div>
  )
}
