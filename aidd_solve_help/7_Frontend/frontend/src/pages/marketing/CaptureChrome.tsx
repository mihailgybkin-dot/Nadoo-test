import { Icon } from '../../ui/Icon'

export function CaptureHeader() {
  return (
    <header className="absolute top-0 left-0 right-0 z-40 flex h-14 items-center justify-between border-b border-white/5 bg-surface/90 px-4 font-inter tracking-tight shadow-xl shadow-black/20">
      <span className="flex h-8 w-8 items-center justify-center overflow-hidden rounded-full border border-white/15 bg-surface-container-highest">
        <Icon name="person" size={18} filled className="text-primary" />
      </span>
      <span className="headline bg-gradient-to-r from-primary to-secondary bg-clip-text text-[20px] font-black text-transparent">
        Nadoo
      </span>
      <span className="flex h-8 w-8 items-center justify-center">
        <Icon name="notifications" size={20} className="text-primary" />
      </span>
    </header>
  )
}

export function CaptureBottomNav({ active }: { active: 'home' | 'wallet' }) {
  const items = [
    { key: 'home', label: 'Главная', icon: 'home' },
    { key: 'tasks', label: 'Задания', icon: 'assignment' },
    { key: 'create', label: 'N+', icon: 'add' },
    { key: 'rentals', label: 'Аренда', icon: 'layers' },
    { key: 'wallet', label: 'Кошелёк', icon: 'account_balance_wallet' },
  ] as const

  return (
    <nav
      className="absolute bottom-0 left-0 right-0 z-40 flex h-20 items-center justify-around rounded-t-2xl border-t border-white/5 bg-surface/95 px-1 pt-3 shadow-nav-top"
      style={{ paddingBottom: 'max(env(safe-area-inset-bottom, 0px), 12px)' }}
    >
      {items.map((item) => {
        if (item.key === 'create') {
          return (
            <span
              key={item.key}
              className="flex h-14 w-14 shrink-0 -mt-6 items-center justify-center rounded-2xl border border-secondary/40 bg-gradient-emerald shadow-[0_0_22px_rgba(0,236,236,0.4)]"
            >
              <span className="headline flex items-center text-[26px] font-black leading-none tracking-tighter">
                N<span className="ml-0.5 text-[18px] font-bold opacity-90">+</span>
              </span>
            </span>
          )
        }
        const isActive = item.key === active
        return (
          <span
            key={item.key}
            className={`flex flex-col items-center gap-1 px-2 ${isActive ? 'text-secondary' : 'text-on-surface-variant/60'}`}
          >
            <Icon name={item.icon} size={22} filled={isActive} className={isActive ? 'icon-fill' : ''} />
            <span className="font-inter text-[10px] font-bold uppercase tracking-widest">{item.label}</span>
          </span>
        )
      })}
    </nav>
  )
}
