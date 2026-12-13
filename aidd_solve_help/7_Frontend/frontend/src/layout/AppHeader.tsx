import { Link } from 'react-router-dom'
import { useAuth } from '../auth'
import NotificationBell from './NotificationBellNew'

/**
 * Верхний бар (h-12): Nadoo (бренд) — bell.
 * Личный кабинет — в нижней навигации.
 */
export default function AppHeader() {
  const { token } = useAuth()

  return (
    <header className="fixed top-0 left-0 right-0 z-40 flex justify-between items-center px-4 h-12 bg-surface/90 border-b border-white/5 shadow-md shadow-black/10 font-inter tracking-tight">
      <span aria-hidden className="w-8 h-8" />

      <Link
        to="/app"
        className="text-[18px] font-black bg-gradient-to-r from-primary to-secondary bg-clip-text text-transparent select-none headline"
      >
        Nadoo
      </Link>

      {token ? (
        <NotificationBell />
      ) : (
        <span aria-hidden className="w-8 h-8" />
      )}
    </header>
  )
}
