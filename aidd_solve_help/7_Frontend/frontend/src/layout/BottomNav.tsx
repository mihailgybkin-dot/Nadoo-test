import { Link, useLocation } from 'react-router-dom'
import { Icon } from '../ui/Icon'
import { staticAssetPath } from '../lib/staticAssets'

const NADLIK_ICON = staticAssetPath('/brand/nadlik.svg')

const NAV: { path: string; label: string; icon: string; exact?: boolean; brandIcon?: boolean }[] = [
  { path: '/app',         label: 'Главная',  icon: 'home',                        exact: true  },
  { path: '/app/tasks',   label: 'Задание',  icon: 'assignment', brandIcon: true               },
  { path: '/app/create',  label: 'N+',       icon: 'add'                                       },
  { path: '/app/rentals', label: 'Аренда',   icon: 'layers'                                    },
  { path: '/app/wallet',  label: 'Кошелёк',  icon: 'account_balance_wallet'                    },
]

/**
 * Нижний бар (h-20). Центральная кнопка N+ — FAB c градиентом, поднята вверх,
 * как в макетах stitch_nadoo. На мелких экранах падинг по бокам сжат до px-1.
 */
export default function BottomNav() {
  const location = useLocation()
  const isActive = (path: string, exact?: boolean) =>
    exact ? location.pathname === path : location.pathname.startsWith(path)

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
              aria-label="Создать"
              className="w-14 h-14 -mt-6 shrink-0 rounded-2xl bg-gradient-emerald shadow-[0_0_22px_rgba(0,236,236,0.4)] border border-secondary/40 flex items-center justify-center text-on-secondary active:scale-95 transition-transform"
            >
              <span className="headline text-[26px] font-black tracking-tighter flex items-center leading-none">
                N
                <span className="text-[18px] font-bold ml-0.5 opacity-90">+</span>
              </span>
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
            {item.brandIcon ? (
              <img
                src={NADLIK_ICON}
                alt=""
                width={22}
                height={22}
                className={`w-[22px] h-[22px] object-contain ${active ? 'opacity-100' : 'opacity-70'}`}
              />
            ) : (
              <Icon name={item.icon} size={22} filled={active} className={active ? 'icon-fill' : ''} />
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
