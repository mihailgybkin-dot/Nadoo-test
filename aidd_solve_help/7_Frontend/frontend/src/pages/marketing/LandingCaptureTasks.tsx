import { Icon } from '../../ui/Icon'
import { CaptureBottomNav, CaptureHeader } from './CaptureChrome'
import { CAPTURE_H, CAPTURE_W } from './captureShared'

const TASKS = [
  { title: 'Вынести мусор', price: '1 000 ₽', cat: 'Уборка' },
  { title: 'Починить розетку', price: '1 200 ₽', cat: 'Ремонт' },
  { title: 'Собрать мебель', price: '2 500 ₽', cat: 'Ремонт' },
  { title: 'Настроить Wi‑Fi', price: '800 ₽', cat: 'IT' },
]

/** Статичный экран заданий для скриншота RuStore. */
export default function LandingCaptureTasks() {
  return (
    <div
      className="relative mx-auto overflow-hidden bg-background text-on-background"
      style={{ width: CAPTURE_W, height: CAPTURE_H }}
      data-capture-ready="tasks"
    >
      <CaptureHeader large />
      <main className="absolute inset-0 overflow-hidden" style={{ paddingTop: 120, paddingBottom: 200 }}>
        <div className="px-8">
          <h1 className="headline text-5xl font-black text-on-surface">Задания рядом</h1>
          <p className="mt-3 text-2xl text-on-surface-variant">Выполняйте поручения и получайте оплату</p>
          <div className="mt-8 flex flex-wrap gap-3">
            {['Все', 'Ремонт', 'Уборка', 'IT'].map((label, i) => (
              <span
                key={label}
                className={`rounded-full px-6 py-3 text-lg font-bold ${
                  i === 0 ? 'bg-primary/20 text-primary' : 'bg-surface-container-highest text-on-surface-variant'
                }`}
              >
                {label}
              </span>
            ))}
          </div>
        </div>
        <div className="mt-10 space-y-5 px-8">
          {TASKS.map((t) => (
            <div key={t.title} className="glass-panel flex items-center gap-5 rounded-[28px] p-5">
              <div className="flex h-28 w-28 shrink-0 items-center justify-center rounded-2xl bg-primary/15 text-primary">
                <Icon name="assignment" size={48} />
              </div>
              <div className="min-w-0 flex-1">
                <p className="text-lg font-bold text-primary">{t.cat}</p>
                <h2 className="headline text-3xl font-black text-on-surface">{t.title}</h2>
                <p className="mt-2 text-2xl font-extrabold text-secondary">{t.price}</p>
              </div>
              <Icon name="chevron_right" size={36} className="shrink-0 text-on-surface-variant" />
            </div>
          ))}
        </div>
      </main>
      <CaptureBottomNav active="tasks" large />
    </div>
  )
}
