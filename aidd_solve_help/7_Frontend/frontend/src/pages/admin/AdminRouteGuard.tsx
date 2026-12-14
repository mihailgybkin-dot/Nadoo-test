import type { ReactNode } from 'react'
import { Navigate, useLocation } from 'react-router-dom'
import { isStaffHost } from '../../lib/staffHost'
import { firstAllowedPath } from '../../lib/staffRoles'
import { useStaffAuthOptional } from '../../staff/StaffAuthContext'
import { Spinner } from '../../ui/Spinner'

/**
 * Доступ к разделу админ-панели: staff-сессия + раздел из /staff/auth/me.
 * Пользовательские роли ADMIN/CEO больше не открывают панель; вне staff-хоста — всегда в /app.
 */
export default function AdminRouteGuard({
  children,
  section,
}: {
  children: ReactNode
  /** Ключ раздела (dashboard, users, …). Без него проверяется только сессия. */
  section?: string
}) {
  const staff = useStaffAuthOptional()
  const location = useLocation()

  if (!isStaffHost() || !staff) {
    return <Navigate to="/app" replace />
  }
  if (!staff.ready) {
    return (
      <div className="staff-center">
        <Spinner size="lg" />
      </div>
    )
  }
  if (!staff.me) {
    return <Navigate to="/login" replace state={{ from: `${location.pathname}${location.search}` }} />
  }
  if (staff.me.password_change_required) {
    return <Navigate to="/set-password" replace />
  }
  if (section && !staff.hasSection(section)) {
    const fallback = firstAllowedPath(staff.me.sections)
    if (fallback && fallback !== location.pathname) {
      return <Navigate to={fallback} replace />
    }
    return (
      <div className="staff-empty">
        <p>Для вашей роли нет доступных разделов. Обратитесь к владельцу платформы.</p>
      </div>
    )
  }
  return <>{children}</>
}
