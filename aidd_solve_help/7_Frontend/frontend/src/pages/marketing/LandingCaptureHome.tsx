import { Icon } from '../../ui/Icon'
import { CaptureBottomNav, CaptureHeader } from './CaptureChrome'

const TASKS = [
  { title: 'Вынести мусор', price: '1 000 ₽', img: '/marketing/capture/trash.jpg' },
  { title: 'Починить розетку', price: '1 200 ₽', img: '/marketing/capture/socket.jpg' },
]

const RENTALS = [
  { title: 'ВАЗ 2101', price: '1 200 ₽/день', img: '/marketing/capture/vaz.jpg' },
  { title: 'Колонка JBL', price: '500 ₽/день', img: '/marketing/capture/jbl.jpg' },
]

function ListingCard({ title, price, img }: { title: string; price: string; img: string }) {
  return (
    <div className="w-[148px] shrink-0 overflow-hidden rounded-card border border-white/10 bg-surface-container-low/95 shadow-lg">
      <div className="relative h-[88px] bg-surface-container-high">
        <img src={img} alt="" className="h-full w-full object-cover" />
        <span className="absolute bottom-1.5 right-1.5 rounded-full bg-primary/90 px-2 py-0.5 text-[10px] font-bold text-white">
          {price}
        </span>
      </div>
      <p className="px-2 py-2 text-[11px] font-bold uppercase tracking-wide text-on-surface line-clamp-2">{title}</p>
    </div>
  )
}

/** Статичный экран главной для маркетингового скриншота (iPhone 17 Pro Max). */
export default function LandingCaptureHome() {
  return (
    <div
      className="relative mx-auto overflow-hidden bg-background text-on-background"
      style={{ width: 440, height: 956 }}
      data-capture-ready="home"
    >
      <CaptureHeader />

      <main
        className="absolute inset-0 flex flex-col"
        style={{ paddingTop: 56, paddingBottom: 'calc(80px + env(safe-area-inset-bottom, 0px))' }}
      >
        <div className="relative min-h-0 flex-1 overflow-hidden">
          <img
            src="/marketing/capture/map-bg.jpg"
            alt=""
            className="absolute inset-0 h-full w-full object-cover"
          />
          <div
            className="pointer-events-none absolute inset-0"
            style={{
              background:
                'linear-gradient(to top, rgba(12,14,23,0.92) 0%, rgba(12,14,23,0.45) 18%, rgba(12,14,23,0.10) 38%, rgba(12,14,23,0.00) 62%)',
            }}
          />

          <div className="relative z-20 mt-1 flex flex-col gap-2 px-4">
            <div className="glass-panel flex h-14 items-center gap-2 rounded-card px-4">
              <Icon name="search" size={20} className="shrink-0 text-on-surface-variant" />
              <span className="text-sm text-on-surface-variant/60">Поиск заданий, аренды...</span>
            </div>
            <div className="flex rounded-full border border-white/10 bg-surface-container-low/80 p-1 shadow-lg backdrop-blur-md">
              <span className="flex-[2] rounded-full bg-primary/20 py-3 text-center text-[11px] font-bold uppercase tracking-widest text-primary">
                Задания
              </span>
              <span className="flex-[2] rounded-full py-3 text-center text-[11px] font-bold uppercase tracking-widest text-on-surface">
                Аренда
              </span>
            </div>
          </div>

          <div className="absolute right-3 top-1/2 z-20 flex -translate-y-1/2 flex-col gap-2">
            {['add', 'remove', 'my_location'].map((icon) => (
              <span
                key={icon}
                className="flex h-11 w-11 items-center justify-center rounded-full border border-white/10 bg-surface-container-low/90 text-on-surface shadow-lg backdrop-blur-md"
              >
                <Icon name={icon} size={22} filled={icon === 'my_location'} />
              </span>
            ))}
          </div>
        </div>

        <div className="relative z-30 w-full shrink-0 space-y-2 px-0 pb-2 pt-2">
          <div>
            <h2 className="px-4 text-h2 font-headline font-bold text-white drop-shadow-md">Задания</h2>
            <div className="mt-2 flex gap-3 overflow-hidden px-4">
              {TASKS.map((t) => (
                <ListingCard key={t.title} {...t} />
              ))}
            </div>
          </div>
          <div>
            <h2 className="px-4 text-h2 font-headline font-bold text-white drop-shadow-md">Аренда</h2>
            <div className="mt-2 flex gap-3 overflow-hidden px-4">
              {RENTALS.map((r) => (
                <ListingCard key={r.title} {...r} />
              ))}
            </div>
          </div>
        </div>
      </main>

      <CaptureBottomNav active="home" />
    </div>
  )
}
