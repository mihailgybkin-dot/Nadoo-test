import { Icon } from '../../ui/Icon'
import { CaptureBottomNav, CaptureHeader } from './CaptureChrome'

function QuickAction({ icon, label }: { icon: string; label: string }) {
  return (
    <div className="flex flex-col items-center gap-2">
      <span className="flex h-14 w-14 items-center justify-center rounded-full border border-primary/20 bg-surface-container-low/80 text-primary shadow-lg">
        <Icon name={icon} size={26} weight={300} />
      </span>
      <span className="text-[10px] font-bold uppercase tracking-widest text-on-surface-variant">{label}</span>
    </div>
  )
}

/** Статичный экран кошелька для маркетингового скриншота (iPhone 17 Pro Max). */
export default function LandingCaptureWallet() {
  return (
    <div
      className="relative mx-auto overflow-hidden bg-background text-on-background"
      style={{ width: 440, height: 956 }}
      data-capture-ready="wallet"
    >
      <CaptureHeader />

      <main
        className="absolute inset-0 overflow-y-auto"
        style={{ paddingTop: 56, paddingBottom: 'calc(80px + env(safe-area-inset-bottom, 0px))' }}
      >
        <div className="mx-auto w-full max-w-md space-y-6 px-4 pb-8 pt-4">
          <section className="relative overflow-hidden rounded-sheet border border-white/10 bg-gradient-cta p-6 text-white shadow-cta">
            <p className="mb-1 text-sm text-white/80">Доступный баланс</p>
            <h2 className="headline mb-3 text-[34px] font-extrabold leading-none">2 190 ₽</h2>
            <div className="flex items-center justify-between rounded-card border border-white/5 bg-black/20 p-3 backdrop-blur-md">
              <span className="text-sm text-white/90">Заморожено в сделках</span>
              <span className="text-sm font-bold">2 600 ₽</span>
            </div>
            <p className="mt-2 text-xs text-white/60">
              Всего на счёте: <span className="font-semibold text-white">4 790 ₽</span>
            </p>
          </section>

          <section className="flex justify-center gap-10 py-2">
            <QuickAction icon="arrow_downward" label="Пополнить" />
            <QuickAction icon="account_balance" label="Вывести" />
          </section>

          <section className="grid grid-cols-2 gap-3">
            <div className="glass-panel flex items-center justify-between rounded-card p-4">
              <div className="flex min-w-0 items-center gap-2">
                <span className="flex h-9 w-9 shrink-0 items-center justify-center rounded-inner border border-secondary/20 bg-secondary/10 text-secondary">
                  <Icon name="trending_up" size={18} />
                </span>
                <span className="truncate text-xs font-bold text-on-surface">Доход / месяц</span>
              </div>
              <span className="whitespace-nowrap text-sm font-extrabold text-secondary">0 ₽</span>
            </div>
            <div className="glass-panel flex items-center justify-between rounded-card p-4">
              <div className="flex min-w-0 items-center gap-2">
                <span className="flex h-9 w-9 shrink-0 items-center justify-center rounded-inner border border-tertiary/20 bg-tertiary/10 text-tertiary">
                  <Icon name="trending_down" size={18} />
                </span>
                <span className="truncate text-xs font-bold text-on-surface">Расход / месяц</span>
              </div>
              <span className="whitespace-nowrap text-sm font-extrabold text-tertiary">2 200 ₽</span>
            </div>
          </section>

          <section className="glass-panel rounded-card p-4">
            <div className="flex items-center justify-between">
              <div className="flex items-center gap-3">
                <span className="flex h-10 w-10 items-center justify-center rounded-inner border border-white/5 bg-surface-container-highest text-on-surface-variant">
                  <Icon name="lock" size={20} />
                </span>
                <div>
                  <p className="text-sm font-bold text-on-surface">Заморожено</p>
                  <p className="text-[11px] text-on-surface-variant">2 позиций</p>
                </div>
              </div>
              <span className="text-base font-extrabold text-on-surface">2 600 ₽</span>
            </div>
            <div className="mt-4 space-y-2 border-t border-white/5 pt-4">
              {[
                { title: 'Вынести мусор', amount: '-1 000 ₽' },
                { title: 'Починить розетку', amount: '-1 200 ₽' },
              ].map((row) => (
                <div key={row.title} className="flex items-start justify-between gap-3 rounded-inner p-2">
                  <div className="min-w-0">
                    <p className="text-xs font-semibold text-on-surface">{row.title}</p>
                    <p className="text-[10px] text-primary">Открыть объявление →</p>
                  </div>
                  <span className="text-xs font-bold text-tertiary">{row.amount}</span>
                </div>
              ))}
            </div>
          </section>

          <section>
            <h3 className="mb-3 text-lg font-bold text-on-surface">История операций</h3>
            <div className="mb-4 flex gap-2">
              <span className="rounded-full bg-primary/20 px-4 py-2 text-xs font-bold text-primary">Все</span>
              <span className="rounded-full bg-surface-container-highest px-4 py-2 text-xs font-bold text-on-surface-variant">Доходы</span>
              <span className="rounded-full bg-surface-container-highest px-4 py-2 text-xs font-bold text-on-surface-variant">Расходы</span>
            </div>
          </section>
        </div>
      </main>

      <CaptureBottomNav active="wallet" />
    </div>
  )
}
