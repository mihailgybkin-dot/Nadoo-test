import { Link, useNavigate } from 'react-router-dom'
import { useAuth } from '../auth'
import { Icon } from '../ui/Icon'
import NotificationBell from './NotificationBellNew'

/**
 * Верхний бар (h-14): аватар (профиль) — Nadoo (бренд) — bell.
 * Прозрачное стекло поверх контента (blur), как в макетах stitch_nadoo.
 */
export default function AppHeader() {
  const { token } = useAuth()
  const navigate = useNavigate()

  const goProfile = () => navigate(token ? '/app/profile' : '/app/auth/register-request')

  return (
    <header className="fixed top-0 left-0 right-0 z-40 flex justify-between items-center px-4 h-14 bg-surface/90 border-b border-white/5 shadow-xl shadow-black/20 font-inter tracking-tight">
      <button
        type="button"
        onClick={goProfile}
        aria-label={token ? 'Личный кабинет' : 'Войти'}
        className="flex items-center justify-center w-8 h-8 rounded-full border border-white/15 bg-surface-container-highest hover:border-primary/40 transition-colors overflow-hidden"
      >
        <Icon name="person" size={18} filled className="text-primary" />
      </button>

      <Link
        to="/app"
        className="text-[20px] font-black bg-gradient-to-r from-primary to-secondary bg-clip-text text-transparent select-none headline"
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
