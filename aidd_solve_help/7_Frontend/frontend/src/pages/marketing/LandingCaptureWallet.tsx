import { Icon } from '../../ui/Icon'
import { CaptureBottomNav, CaptureHeader } from './CaptureChrome'
import { CAPTURE_H, CAPTURE_W } from './captureShared'

function QuickAction({ icon, label }: { icon: string; label: string }) {
  return (
    <div className="flex flex-col items-center gap-3">
      <span className="flex h-28 w-28 items-center justify-center rounded-full border border-primary/20 bg-surface-container-low/80 text-primary shadow-lg">
        <Icon name={icon} size={48} weight={300} />
      </span>
      <span className="text-lg font-bold uppercase tracking-widest text-on-surface-variant">{label}</span>
    </div>
  )
}

/** Статичный экран кошелька для скриншота RuStore. */
export default function LandingCaptureWallet() {
  return (
    <div
      className="relative mx-auto overflow-hidden bg-background text-on-background"
      style={{ width: CAPTURE_W, height: CAPTURE_H }}
      data-capture-ready="wallet"
    >
      <CaptureHeader large />
      <main className="absolute inset-0 overflow-y-auto" style={{ paddingTop: 120, paddingBottom: 200 }}>
        <div className="mx-auto w-full space-y-8 px-8 pb-8 pt-4">
          <section className="relative overflow-hidden rounded-[40px] border border-white/10 bg-gradient-cta p-10 text-white shadow-cta">
            <p className="mb-2 text-2xl text-white/80">Доступный баланс</p>
            <h2 className="headline mb-4 text-[72px] font-extrabold leading-none">2 190 ₽</h2>
            <div className="flex items-center justify-between rounded-[24px] border border-white/5 bg-black/20 p-5 backdrop-blur-md">
              <span className="text-2xl text-white/90">Заморожено в сделках</span>
              <span className="text-2xl font-bold">2 600 ₽</span>
            </div>
            <p className="mt-3 text-xl text-white/60">
              Всего на счёте: <span className="font-semibold text-white">4 790 ₽</span>
            </p>
          </section>

          <section className="flex justify-center gap-16 py-4">
            <QuickAction icon="arrow_downward" label="Пополнить" />
            <QuickAction icon="account_balance" label="Вывести" />
          </section>

          <section className="grid grid-cols-2 gap-5">
            <div className="glass-panel flex items-center justify-between rounded-[24px] p-6">
              <div className="flex min-w-0 items-center gap-3">
                <span className="flex h-14 w-14 shrink-0 items-center justify-center rounded-2xl border border-secondary/20 bg-secondary/10 text-secondary">
                  <Icon name="trending_up" size={28} />
                </span>
                <span className="text-xl font-bold text-on-surface">Доход</span>
              </div>
              <span className="text-2xl font-extrabold text-secondary">0 ₽</span>
            </div>
            <div className="glass-panel flex items-center justify-between rounded-[24px] p-6">
              <div className="flex min-w-0 items-center gap-3">
                <span className="flex h-14 w-14 shrink-0 items-center justify-center rounded-2xl border border-tertiary/20 bg-tertiary/10 text-tertiary">
                  <Icon name="trending_down" size={28} />
                </span>
                <span className="text-xl font-bold text-on-surface">Расход</span>
              </div>
              <span className="text-2xl font-extrabold text-tertiary">2 200 ₽</span>
            </div>
          </section>

          <section className="glass-panel rounded-[28px] p-6">
            <div className="flex items-center justify-between">
              <div className="flex items-center gap-4">
                <span className="flex h-16 w-16 items-center justify-center rounded-2xl border border-white/5 bg-surface-container-highest text-on-surface-variant">
                  <Icon name="lock" size={32} />
                </span>
                <div>
                  <p className="text-2xl font-bold text-on-surface">Заморожено</p>
                  <p className="text-lg text-on-surface-variant">2 сделки</p>
                </div>
              </div>
              <span className="text-3xl font-extrabold text-on-surface">2 600 ₽</span>
            </div>
          </section>

          <section>
            <h3 className="text-3xl font-bold text-on-surface">История операций</h3>
            <div className="mt-5 flex gap-3">
              <span className="rounded-full bg-primary/20 px-6 py-3 text-xl font-bold text-primary">Все</span>
              <span className="rounded-full bg-surface-container-highest px-6 py-3 text-xl font-bold text-on-surface-variant">Доходы</span>
              <span className="rounded-full bg-surface-container-highest px-6 py-3 text-xl font-bold text-on-surface-variant">Расходы</span>
            </div>
          </section>
        </div>
      </main>
      <CaptureBottomNav active="wallet" large />
    </div>
  )
}
