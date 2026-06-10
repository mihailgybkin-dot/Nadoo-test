import { useEffect, useState, type ReactNode } from 'react'
import { Navigate } from 'react-router-dom'
import { useAuth } from '../../auth'
import { fetchCurrentRole, isAdminRole } from '../../lib/adminApi'
import { Spinner } from '../../ui/Spinner'

export default function AdminRouteGuard({
  children,
  requireFullAdmin = false,
}: {
  children: ReactNode
  requireFullAdmin?: boolean
}) {
  const { token } = useAuth()
  const [role, setRole] = useState<string | null>(null)
  const [loading, setLoading] = useState(true)

  useEffect(() => {
    if (!token) {
      setLoading(false)
      return
    }
    fetchCurrentRole()
      .then((r) => setRole(r))
      .catch(() => setRole('USER'))
      .finally(() => setLoading(false))
  }, [token])

  if (!token) {
    return <Navigate to="/app/auth/register-request" replace />
  }
  if (loading) {
    return (
      <div className="flex justify-center py-16">
        <Spinner size="lg" />
      </div>
    )
  }
  if (!isAdminRole(role)) {
    return <Navigate to="/app/profile" replace />
  }
  if (requireFullAdmin && role !== 'ADMIN') {
    return <Navigate to="/app/admin" replace />
  }
  return <>{children}</>
}
