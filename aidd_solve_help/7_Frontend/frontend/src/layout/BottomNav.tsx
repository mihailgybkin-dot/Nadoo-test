import { Link, useLocation } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { Icon } from '../ui/Icon'

/**
 * Нижний бар (h-20). Центральная кнопка — знак бренда, поднята вверх (-mt-6).
 * На мелких экранах падинг по бокам сжат до px-1.
 */
export default function BottomNav() {
  const location = useLocation()
  const { t } = useTranslation()
  const isActive = (path: string, exact?: boolean) =>
    exact ? location.pathname === path : location.pathname.startsWith(path)

  const NAV: {
    path: string
    label: string
    icon?: string
    imgSrc?: string
    exact?: boolean
  }[] = [
    { path: '/app', label: t('nav.home'), imgSrc: '/icons/nav-home.png', exact: true },
    { path: '/app/tasks', label: t('nav.tasks'), imgSrc: '/icons/nav-tasks.png' },
    { path: '/app/create', label: t('nav.createAria'), icon: 'add' },
    { path: '/app/rentals', label: t('nav.rentals'), imgSrc: '/icons/nav-rentals.png' },
    { path: '/app/profile', label: t('nav.cabinet'), imgSrc: '/icons/nav-cabinet.png' },
  ]

  return (
    <nav
      className="fixed bottom-0 left-0 right-0 z-40 flex justify-around items-center px-1 h-20 pt-3 bg-surface/95 rounded-t-2xl border-t border-white/5 shadow-nav-top pb-safe"
      style={{ paddingBottom: 'max(env(safe-area-inset-bottom, 0px), 12px)' }}
    >
      {NAV.map((item) => {
        const active = isActive(item.path, item.exact)
        const isCreate = item.path === '/app/create'
        if (isCreate) {
          return (
            <Link
              key={item.path}
              to={item.path}
              aria-label={t('nav.createAria')}
              className="w-14 h-14 -mt-6 shrink-0 rounded-2xl overflow-hidden flex items-center justify-center active:scale-95 transition-transform shadow-[0_0_14px_rgba(0,236,236,0.22)]"
            >
              <img
                src="/brand/nav-create.png?v=20261212c"
                alt=""
                width={56}
                height={56}
                className="w-full h-full object-contain"
                draggable={false}
              />
            </Link>
          )
        }
        return (
          <Link
            key={item.path}
            to={item.path}
            aria-label={item.label}
            className={`flex flex-col items-center gap-1 px-2 transition-colors ${
              active ? 'text-secondary' : 'text-on-surface-variant/60 hover:text-on-surface'
            }`}
          >
            {item.imgSrc ? (
              <img
                src={item.imgSrc}
                alt=""
                width={28}
                height={28}
                className={`w-7 h-7 object-contain transition-opacity ${active ? 'opacity-100' : 'opacity-70'}`}
                draggable={false}
              />
            ) : (
              <Icon name={item.icon!} size={22} filled={active} className={active ? 'icon-fill' : ''} />
            )}
            <span className="text-[10px] font-bold font-inter uppercase tracking-widest">
              {item.label}
            </span>
          </Link>
        )
      })}
    </nav>
  )
}
