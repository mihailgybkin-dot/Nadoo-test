import { Navigate, useLocation } from 'react-router-dom'
import { useAuth } from '../auth'
import { useMeProfile } from '../hooks/useMeProfile'
import { Spinner } from '../ui/Spinner'

const ADULT_ONLY_PREFIXES = [
  '/app/tasks',
  '/app/rentals',
  '/app/create',
  '/app/map',
  '/app/deals',
  '/app/listings',
  '/app/family',
  '/app/ceo',
]

const CHILD_HOME = '/app/child'
const CHILD_ONBOARDING = '/app/child/onboarding'

function isAdultOnlyPath(pathname: string): boolean {
  if (pathname === '/app') return true
  return ADULT_ONLY_PREFIXES.some((p) => pathname === p || pathname.startsWith(`${p}/`))
}

type Props = { children: React.ReactNode }

/** Перенаправляет детей (<16) в детский кабинет; взрослых — из /app/child. */
export default function ChildRouteGuard({ children }: Props) {
  const { token } = useAuth()
  const location = useLocation()
  const { profile, loading, isChild, childOnboardingDone } = useMeProfile()

  if (!token) return <>{children}</>

  if (loading && !profile) {
    return (
      <div className="flex-1 flex items-center justify-center py-20">
        <Spinner />
      </div>
    )
  }

  const path = location.pathname
  const authPath = path.startsWith('/app/auth/')
  const onboarding = path.startsWith(CHILD_ONBOARDING)
  const heroCoin = path === '/app/hero' || path === '/app/coin'

  if (isChild) {
    if (authPath || onboarding || heroCoin) return <>{children}</>
    if (path === '/app/wallet' || path.startsWith('/app/wallet/')) {
      return <Navigate to="/app/child/wallet" replace />
    }
    if (path === '/app/profile/reviews' || path.startsWith('/app/verification')) {
      return <Navigate to={CHILD_HOME} replace />
    }
    if (!childOnboardingDone && !onboarding) {
      return <Navigate to={CHILD_ONBOARDING} replace />
    }
    if (isAdultOnlyPath(path)) {
      return <Navigate to={CHILD_HOME} replace />
    }
    return <>{children}</>
  }

  if (path.startsWith('/app/child')) {
    return <Navigate to="/app/profile" replace />
  }

  return <>{children}</>
}
