import { Icon } from '../../ui/Icon'
import { staticAssetPath } from '../../lib/staticAssets'

const NADLIK_ICON = staticAssetPath('/brand/nadlik.svg')

export function CaptureHeader({ large = false }: { large?: boolean }) {
  const h = large ? 'h-[120px]' : 'h-14'
  const logo = large ? 'text-[48px]' : 'text-[20px]'
  const icon = large ? 36 : 18
  const pad = large ? 'px-8' : 'px-4'
  return (
    <header
      className={`absolute top-0 left-0 right-0 z-40 flex ${h} items-center justify-between border-b border-white/5 bg-surface/90 ${pad} font-inter tracking-tight shadow-xl shadow-black/20`}
    >
      <span
        className={`flex items-center justify-center overflow-hidden rounded-full border border-white/15 bg-surface-container-highest ${
          large ? 'h-16 w-16' : 'h-8 w-8'
        }`}
      >
        <Icon name="person" size={icon} filled className="text-primary" />
      </span>
      <span className={`headline bg-gradient-to-r from-primary to-secondary bg-clip-text font-black text-transparent ${logo}`}>
        Nadoo
      </span>
      <span className={`flex items-center justify-center ${large ? 'h-16 w-16' : 'h-8 w-8'}`}>
        <Icon name="notifications" size={large ? 40 : 20} className="text-primary" />
      </span>
    </header>
  )
}

export function CaptureBottomNav({
  active,
  large = false,
}: {
  active: 'home' | 'tasks' | 'rentals' | 'wallet'
  large?: boolean
}) {
  const items = [
    { key: 'home', label: 'Главная', icon: 'home' },
    { key: 'tasks', label: 'Задание', icon: 'assignment' },
    { key: 'create', label: 'N+', icon: 'add' },
    { key: 'rentals', label: 'Аренда', icon: 'layers' },
    { key: 'wallet', label: 'Кошелёк', icon: 'account_balance_wallet' },
  ] as const

  const navH = large ? 'h-[200px]' : 'h-20'
  const iconSize = large ? 40 : 22
  const labelClass = large ? 'text-lg' : 'text-[10px]'
  const createSize = large ? 'h-24 w-24 text-[44px]' : 'h-14 w-14 text-[26px]'

  return (
    <nav
      className={`absolute bottom-0 left-0 right-0 z-40 flex ${navH} items-center justify-around rounded-t-[32px] border-t border-white/5 bg-surface/95 px-2 pt-4 shadow-nav-top`}
      style={{ paddingBottom: large ? 24 : 'max(env(safe-area-inset-bottom, 0px), 12px)' }}
    >
      {items.map((item) => {
        if (item.key === 'create') {
          return (
            <span
              key={item.key}
              className={`flex ${createSize} shrink-0 -mt-8 items-center justify-center rounded-[28px] border border-secondary/40 bg-gradient-emerald shadow-[0_0_22px_rgba(0,236,236,0.4)]`}
            >
              <span className="headline flex items-center font-black leading-none tracking-tighter">
                N<span className="ml-1 text-[0.65em] font-bold opacity-90">+</span>
              </span>
            </span>
          )
        }
        const isActive = item.key === active
        return (
          <span
            key={item.key}
            className={`flex flex-col items-center gap-2 px-3 ${isActive ? 'text-secondary' : 'text-on-surface-variant/60'}`}
          >
            {item.key === 'tasks' ? (
              <img
                src={NADLIK_ICON}
                alt=""
                width={iconSize}
                height={iconSize}
                className="object-contain"
                style={{ width: iconSize, height: iconSize }}
              />
            ) : (
              <Icon name={item.icon} size={iconSize} filled={isActive} className={isActive ? 'icon-fill' : ''} />
            )}
            <span className={`font-inter font-bold uppercase tracking-widest ${labelClass}`}>{item.label}</span>
          </span>
        )
      })}
    </nav>
  )
}
