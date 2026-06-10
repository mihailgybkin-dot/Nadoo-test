import { useCallback, useEffect, useState } from 'react'
import { api, useAuth } from '../auth'
import type { MeProfile } from '../lib/childProfile'

export function useMeProfile() {
  const { token } = useAuth()
  const [profile, setProfile] = useState<MeProfile | null>(null)
  const [loading, setLoading] = useState(!!token)

  const fetchProfile = useCallback((showLoading: boolean) => {
    if (!token) {
      setProfile(null)
      setLoading(false)
      return Promise.resolve()
    }
    if (showLoading) setLoading(true)
    return api
      .get<MeProfile>('/v1/users/me')
      .then((p) => setProfile(p))
      .catch(() => setProfile(null))
      .finally(() => {
        if (showLoading) setLoading(false)
      })
  }, [token])

  const reload = useCallback(() => fetchProfile(true), [fetchProfile])
  const reloadSilent = useCallback(() => fetchProfile(false), [fetchProfile])

  useEffect(() => {
    void fetchProfile(true)
  }, [fetchProfile])

  return { profile, loading, reload, reloadSilent, isChild: !!profile?.child_account_mode }
}
