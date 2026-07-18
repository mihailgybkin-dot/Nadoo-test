import { useLocation, useNavigate } from 'react-router-dom'
import { Icon } from '../ui/Icon'
import { cancelAllHeroGlbLoads, releaseAccessoryGlbs } from '../lib/heroGlbLoader'

const NAV: { path: string; label: string; icon: string; exact?: boolean }[] = [
  { path: '/app/child', label: 'Кабинет', icon: 'child_care', exact: true },
  { path: '/app/nado-market', label: 'Маркет', icon: 'storefront' },
  { path: '/app/child/wallet', label: 'Кошелёк', icon: 'account_balance_wallet' },
]

export default function ChildBottomNav() {
  const location = useLocation()
  const navigate = useNavigate()
  const isActive = (path: string, exact?: boolean) =>
    exact ? location.pathname === path : location.pathname.startsWith(path)

  const go = (path: string) => {
    if (location.pathname.startsWith('/app/nado-market') && path !== '/app/nado-market') {
      cancelAllHeroGlbLoads()
      releaseAccessoryGlbs('fox')
      releaseAccessoryGlbs('bear')
      releaseAccessoryGlbs('eagle')
    }
    if (location.pathname !== path) navigate(path)
  }

  return (
    <nav
      className="fixed bottom-0 left-0 right-0 z-40 flex justify-around items-center px-2 h-20 pt-3 bg-surface/95 rounded-t-2xl border-t border-white/5 shadow-nav-top pb-safe"
      style={{ paddingBottom: 'max(env(safe-area-inset-bottom, 0px), 12px)' }}
    >
      {NAV.map((item) => {
        const active = isActive(item.path, item.exact)
        return (
          <button
            key={item.path}
            type="button"
            aria-label={item.label}
            onClick={() => go(item.path)}
            className={`flex flex-col items-center gap-1 px-3 transition-colors ${
              active ? 'text-secondary' : 'text-on-surface-variant/60 hover:text-on-surface'
            }`}
          >
            <Icon name={item.icon} size={22} filled={active} className={active ? 'icon-fill' : ''} />
            <span className="text-[10px] font-bold font-inter uppercase tracking-widest">{item.label}</span>
          </button>
        )
      })}
    </nav>
  )
}
