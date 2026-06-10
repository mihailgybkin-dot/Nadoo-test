import { useCallback, useEffect, useState } from 'react'
import { useLocation } from 'react-router-dom'
import { api } from '../auth'
import type { GameEquipped } from '../components/GameAvatar'

type MarketMe = { equipped?: GameEquipped }

/** Экипировка из Nadoo Маркета — та же, что на витрине маркета. */
export function useNadoMarketEquipped() {
  const location = useLocation()
  const [equipped, setEquipped] = useState<GameEquipped>({})
  const [loading, setLoading] = useState(true)

  const reload = useCallback(() => {
    setLoading(true)
    return api
      .get<MarketMe>('/v1/nado-market/me')
      .then((m) => setEquipped(m?.equipped ?? {}))
      .catch(() => setEquipped({}))
      .finally(() => setLoading(false))
  }, [])

  useEffect(() => {
    void reload()
  }, [reload, location.pathname])

  useEffect(() => {
    const onVis = () => {
      if (document.visibilityState === 'visible') void reload()
    }
    document.addEventListener('visibilitychange', onVis)
    return () => document.removeEventListener('visibilitychange', onVis)
  }, [reload])

  return { equipped, loading, reload }
}
