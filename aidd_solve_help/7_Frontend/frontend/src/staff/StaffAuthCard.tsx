import type { ReactNode } from 'react'
import { useThemeMode } from '../theme/useThemeMode'
import { Icon } from '../ui/Icon'

/** Центрированная карточка для входа / смены пароля (без шапки и меню панели). */
export function StaffAuthCard({
  title,
  subtitle,
  children,
}: {
  title: string
  subtitle?: string
  children: ReactNode
}) {
  const { isDark, toggle } = useThemeMode()
  return (
    <div className="staff-auth">
      <button
        type="button"
        className="staff-icon-btn staff-auth__theme"
        onClick={toggle}
        aria-label={isDark ? 'Светлая тема' : 'Тёмная тема'}
        title={isDark ? 'Светлая тема' : 'Тёмная тема'}
      >
        <Icon name={isDark ? 'light_mode' : 'dark_mode'} size={20} />
      </button>
      <div className="staff-auth__card">
        <div className="staff-brand staff-brand--center">
          <span className="staff-brand__mark">N</span>
          <span className="staff-brand__name">Nadoo · Админ-панель</span>
        </div>
        <h1 className="staff-auth__title">{title}</h1>
        {subtitle && <p className="staff-auth__subtitle">{subtitle}</p>}
        {children}
      </div>
    </div>
  )
}
