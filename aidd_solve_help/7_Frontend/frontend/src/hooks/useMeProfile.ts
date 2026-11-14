import {
  createContext,
  createElement,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useState,
  type ReactNode,
} from 'react'
import { api, useAuth } from '../auth'
import type { MeProfile } from '../lib/childProfile'
import { isChildOnboardingStepsDone, isChildUserProfile } from '../lib/childProfile'

type MeProfileContextValue = {
  profile: MeProfile | null
  loading: boolean
  reload: () => Promise<void>
  reloadSilent: () => Promise<void>
  /** Синхронно обновить кэш (после /users/me или PATCH), чтобы гард не откатил навигацию. */
  setProfile: (p: MeProfile | null) => void
  isChild: boolean
  childOnboardingDone: boolean
}

const MeProfileContext = createContext<MeProfileContextValue | null>(null)

export function MeProfileProvider({ children }: { children: ReactNode }) {
  const { token } = useAuth()
  const [profile, setProfile] = useState<MeProfile | null>(null)
  const [loading, setLoading] = useState(!!token)

  const fetchProfile = useCallback(
    (showLoading: boolean) => {
      if (!token) {
        setProfile(null)
        setLoading(false)
        return Promise.resolve()
      }
      if (showLoading) setLoading(true)
      return api
        .get<MeProfile>('/v1/users/me')
        .then((p) => setProfile(p))
        .catch(() => {
          /* На нестабильной сети сохраняем последний успешный профиль. */
        })
        .finally(() => {
          if (showLoading) setLoading(false)
        })
    },
    [token],
  )

  const reload = useCallback(() => fetchProfile(true), [fetchProfile])
  const reloadSilent = useCallback(() => fetchProfile(false), [fetchProfile])

  useEffect(() => {
    void fetchProfile(true)
  }, [fetchProfile])

  const value = useMemo<MeProfileContextValue>(
    () => ({
      profile,
      loading,
      reload,
      reloadSilent,
      setProfile,
      isChild: isChildUserProfile(profile),
      childOnboardingDone:
        !!profile?.child_onboarding_complete || isChildOnboardingStepsDone(profile),
    }),
    [profile, loading, reload, reloadSilent],
  )

  return createElement(MeProfileContext.Provider, { value }, children)
}

export function useMeProfile(): MeProfileContextValue {
  const ctx = useContext(MeProfileContext)
  if (!ctx) {
    throw new Error('useMeProfile must be used within MeProfileProvider')
  }
  return ctx
}
