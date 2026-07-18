import { Icon } from '../../ui/Icon'
import { CaptureBottomNav, CaptureHeader } from './CaptureChrome'
import { CAPTURE_H, CAPTURE_W, ListingCard } from './captureShared'

const RENTALS = [
  { title: 'Перфоратор Bosch', price: '500 ₽/день' },
  { title: 'Велосипед горный', price: '400 ₽/день' },
  { title: 'Колонка JBL', price: '300 ₽/день' },
  { title: 'Лестница 3 м', price: '200 ₽/день' },
]

/** Статичный экран аренды для скриншота RuStore. */
export default function LandingCaptureRental() {
  return (
    <div
      className="relative mx-auto overflow-hidden bg-background text-on-background"
      style={{ width: CAPTURE_W, height: CAPTURE_H }}
      data-capture-ready="rental"
    >
      <CaptureHeader large />
      <main className="absolute inset-0 overflow-hidden" style={{ paddingTop: 120, paddingBottom: 200 }}>
        <div className="px-8">
          <h1 className="headline text-5xl font-black text-on-surface">Аренда вещей</h1>
          <p className="mt-3 text-2xl text-on-surface-variant">Берите инструмент и технику у соседей</p>
          <div className="glass-panel mt-8 flex h-20 items-center gap-4 rounded-[28px] px-6">
            <Icon name="search" size={32} className="text-on-surface-variant" />
            <span className="text-2xl text-on-surface-variant/70">Поиск: дрель, велосипед, авто…</span>
          </div>
        </div>
        <div className="mt-10 flex gap-6 overflow-hidden px-8">
          {RENTALS.map((r) => (
            <ListingCard key={r.title} {...r} tone="secondary" />
          ))}
        </div>
        <div className="mt-10 px-8">
          <div className="glass-panel rounded-[32px] border border-secondary/20 p-8">
            <div className="flex items-start justify-between gap-6">
              <div>
                <p className="text-lg font-bold text-secondary">Популярное рядом</p>
                <h2 className="headline mt-2 text-4xl font-black text-on-surface">Перфоратор Bosch</h2>
                <p className="mt-3 text-xl text-on-surface-variant">Залог 2 000 ₽ · почасовая 150 ₽</p>
              </div>
              <span className="rounded-full bg-secondary/20 px-6 py-3 text-2xl font-extrabold text-secondary">
                500 ₽/день
              </span>
            </div>
          </div>
        </div>
      </main>
      <CaptureBottomNav active="rentals" large />
    </div>
  )
}
