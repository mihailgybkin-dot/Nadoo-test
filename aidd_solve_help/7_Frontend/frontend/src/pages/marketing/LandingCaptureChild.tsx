import { Icon } from '../../ui/Icon'
import { CaptureHeader } from './CaptureChrome'
import { CAPTURE_H, CAPTURE_W } from './captureShared'

const TASKS = [
  { title: 'Убрать комнату', reward: '+120 надликов', done: false },
  { title: 'Сделать уроки по математике', reward: '+80 надликов', done: true },
  { title: 'Помыть посуду', reward: '+50 надликов', done: false },
]

/** Статичный детский кабинет для скриншота RuStore. */
export default function LandingCaptureChild() {
  return (
    <div
      className="relative mx-auto overflow-hidden bg-background text-on-background"
      style={{ width: CAPTURE_W, height: CAPTURE_H }}
      data-capture-ready="child"
    >
      <CaptureHeader large />
      <main className="absolute inset-0 overflow-hidden" style={{ paddingTop: 120, paddingBottom: 80 }}>
        <div className="px-8">
          <p className="text-xl font-bold uppercase tracking-[0.2em] text-primary">Детский кабинет</p>
          <h1 className="headline mt-2 text-5xl font-black text-on-surface">Привет, Миша!</h1>
          <div className="mt-8 flex items-center gap-6">
            <div className="flex h-40 w-40 items-center justify-center rounded-[32px] border border-primary/30 bg-primary/10 text-7xl">
              🦊
            </div>
            <div>
              <p className="text-2xl text-on-surface-variant">Твой герой</p>
              <p className="headline text-4xl font-black text-on-surface">Лисичка</p>
              <p className="mt-2 text-3xl font-extrabold text-secondary">1 240 надликов</p>
            </div>
          </div>
        </div>
        <div className="mt-10 space-y-5 px-8">
          <h2 className="text-3xl font-bold text-on-surface">Задания на сегодня</h2>
          {TASKS.map((t) => (
            <div key={t.title} className="glass-panel flex items-center gap-5 rounded-[28px] p-6">
              <span
                className={`flex h-14 w-14 shrink-0 items-center justify-center rounded-full ${
                  t.done ? 'bg-secondary/20 text-secondary' : 'bg-surface-container-highest text-on-surface-variant'
                }`}
              >
                <Icon name={t.done ? 'check_circle' : 'radio_button_unchecked'} size={32} filled={t.done} />
              </span>
              <div className="min-w-0 flex-1">
                <h3 className={`text-2xl font-bold ${t.done ? 'text-on-surface-variant line-through' : 'text-on-surface'}`}>
                  {t.title}
                </h3>
                <p className="mt-1 text-xl font-bold text-primary">{t.reward}</p>
              </div>
            </div>
          ))}
        </div>
        <div className="mt-10 px-8">
          <div className="rounded-[32px] bg-gradient-cta p-8 text-white shadow-cta">
            <p className="text-xl text-white/80">Семейная награда</p>
            <p className="headline mt-2 text-4xl font-black">Поход в кино в субботу</p>
            <p className="mt-3 text-lg text-white/70">Родитель подтвердит после выполнения заданий</p>
          </div>
        </div>
      </main>
    </div>
  )
}
