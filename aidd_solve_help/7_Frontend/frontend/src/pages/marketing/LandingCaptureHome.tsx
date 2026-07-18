import { Icon } from '../../ui/Icon'
import { CaptureBottomNav, CaptureHeader } from './CaptureChrome'
import { CAPTURE_H, CAPTURE_W, ListingCard, MapBackdrop } from './captureShared'

const TASKS = [
  { title: 'Вынести мусор', price: '1 000 ₽' },
  { title: 'Починить розетку', price: '1 200 ₽' },
]

const RENTALS = [
  { title: 'Перфоратор Bosch', price: '500 ₽/день' },
  { title: 'Велосипед', price: '400 ₽/день' },
]

/** Статичный экран главной (карта) для скриншота RuStore. */
export default function LandingCaptureHome() {
  return (
    <div
      className="relative mx-auto overflow-hidden bg-background text-on-background"
      style={{ width: CAPTURE_W, height: CAPTURE_H }}
      data-capture-ready="home"
    >
      <CaptureHeader large />
      <main className="absolute inset-0 flex flex-col" style={{ paddingTop: 120, paddingBottom: 200 }}>
        <div className="relative min-h-0 flex-1 overflow-hidden">
          <MapBackdrop />
          <div
            className="pointer-events-none absolute inset-0"
            style={{
              background:
                'linear-gradient(to top, rgba(12,14,23,0.92) 0%, rgba(12,14,23,0.45) 18%, rgba(12,14,23,0.10) 38%, rgba(12,14,23,0.00) 62%)',
            }}
          />
          <div className="relative z-20 mt-2 flex flex-col gap-4 px-8">
            <div className="glass-panel flex h-24 items-center gap-4 rounded-[28px] px-6">
              <Icon name="search" size={32} className="shrink-0 text-on-surface-variant" />
              <span className="text-2xl text-on-surface-variant/60">Поиск заданий, аренды...</span>
            </div>
            <div className="flex rounded-full border border-white/10 bg-surface-container-low/80 p-1.5 shadow-lg backdrop-blur-md">
              <span className="flex-[2] rounded-full bg-primary/20 py-5 text-center text-xl font-bold uppercase tracking-widest text-primary">
                Задания
              </span>
              <span className="flex-[2] rounded-full py-5 text-center text-xl font-bold uppercase tracking-widest text-on-surface">
                Аренда
              </span>
            </div>
          </div>
          <div className="absolute right-6 top-1/2 z-20 flex -translate-y-1/2 flex-col gap-4">
            {['add', 'remove', 'my_location'].map((icon) => (
              <span
                key={icon}
                className="flex h-20 w-20 items-center justify-center rounded-full border border-white/10 bg-surface-container-low/90 text-on-surface shadow-lg backdrop-blur-md"
              >
                <Icon name={icon} size={36} filled={icon === 'my_location'} />
              </span>
            ))}
          </div>
        </div>
        <div className="relative z-30 w-full shrink-0 space-y-6 pb-4 pt-4">
          <div>
            <h2 className="px-8 text-4xl font-headline font-bold text-white drop-shadow-md">Задание</h2>
            <div className="mt-4 flex gap-5 overflow-hidden px-8">
              {TASKS.map((t) => (
                <ListingCard key={t.title} {...t} tone="primary" />
              ))}
            </div>
          </div>
          <div>
            <h2 className="px-8 text-4xl font-headline font-bold text-white drop-shadow-md">Аренда</h2>
            <div className="mt-4 flex gap-5 overflow-hidden px-8">
              {RENTALS.map((r) => (
                <ListingCard key={r.title} {...r} tone="secondary" />
              ))}
            </div>
          </div>
        </div>
      </main>
      <CaptureBottomNav active="home" large />
    </div>
  )
}
