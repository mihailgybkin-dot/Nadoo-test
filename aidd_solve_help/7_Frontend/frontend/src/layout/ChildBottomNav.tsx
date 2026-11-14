import { useLocation, useNavigate } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { Icon } from '../ui/Icon'
import { cancelAccessoryHeroGlbLoads, releaseAccessoryGlbs } from '../lib/heroGlbLoader'

export default function ChildBottomNav() {
  const location = useLocation()
  const navigate = useNavigate()
  const { t } = useTranslation()
  const isActive = (path: string, exact?: boolean) =>
    exact ? location.pathname === path : location.pathname.startsWith(path)

  const NAV: { path: string; label: string; icon: string; exact?: boolean }[] = [
    { path: '/app/child', label: t('nav.cabinet'), icon: 'child_care', exact: true },
    { path: '/app/child/room', label: t('nav.room'), icon: 'cottage' },
    { path: '/app/nado-market', label: t('nav.market'), icon: 'storefront' },
    { path: '/app/child/wallet', label: t('nav.wallet'), icon: 'account_balance_wallet' },
    { path: '/app/profile', label: t('nav.profile'), icon: 'person' },
  ]

  const go = (path: string) => {
    if (location.pathname.startsWith('/app/nado-market') && path !== '/app/nado-market') {
      cancelAccessoryHeroGlbLoads()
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
            className={`flex flex-col items-center gap-1 px-1 min-w-0 transition-colors ${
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
