import { useEffect } from 'react'
import { Icon } from '../ui/Icon'
import { landingAppUrl } from '../lib/landingAppUrl'
import { landingScreenshots, type LandingScreenshotKey } from '../lib/landingScreenshots'

const storeLinks = {
  appStore: '#',
  googlePlay: '#',
}

const scenarios = [
  {
    icon: 'construction',
    title: 'Задание → инструмент → деньги',
    text: 'Нашли задачу рядом? Возьмите дрель или лестницу в аренду в Nadoo — не покупайте на один раз. Сделали — заработали.',
  },
  {
    icon: 'inventory_2',
    title: 'Сдайте вещи в аренду',
    text: 'Велосипед, инструмент, техника — пусть приносят деньги, пока лежат без дела.',
  },
  {
    icon: 'school',
    title: 'Задания для ребёнка',
    text: 'Уроки, дом, ответственность — ребёнок отчитывается, вы подтверждаете, он получает надлики и награду.',
  },
]

const steps = [
  ['Регистрация', 'Быстрый вход по телефону и понятный профиль для каждого сценария.'],
  ['Объявление или задание', 'Создайте аренду вещи, задачу рядом или семейное поручение ребёнку.'],
  ['Чат и сделка', 'Договоритесь внутри приложения: карта, чат, детали и подтверждения под рукой.'],
  ['Награда', 'Выполнили работу, сдали вещь или подтвердили детское задание — получили результат.'],
]

const showcaseScreens: { title: string; tag: string; shot: LandingScreenshotKey }[] = [
  { title: 'Карта', tag: 'рядом', shot: 'map' },
  { title: 'Аренда', tag: 'дрель · 500 ₽', shot: 'rental' },
  { title: 'Задания', tag: '+2 000 ₽', shot: 'tasks' },
  { title: 'Семья', tag: '+500 надликов', shot: 'family' },
  { title: 'Маркет', tag: 'герои и монетки', shot: 'market' },
]

function StoreBadge({
  type,
  href,
}: {
  type: 'apple' | 'google'
  href: string
}) {
  return (
    <a
      href={href}
      aria-label={type === 'apple' ? 'Скачать в App Store' : 'Скачать в Google Play'}
      className="flex min-h-[56px] items-center gap-3 rounded-2xl border border-white/10 bg-black px-4 py-3 shadow-cta transition hover:-translate-y-0.5 hover:border-white/25"
    >
      <Icon name={type === 'apple' ? 'phone_iphone' : 'play_arrow'} size={28} filled className="text-white" />
      <span className="leading-tight">
        <span className="block text-[10px] font-bold uppercase tracking-[0.18em] text-white/60">
          {type === 'apple' ? 'Download on the' : 'Get it on'}
        </span>
        <span className="headline block text-lg font-extrabold text-white">
          {type === 'apple' ? 'App Store' : 'Google Play'}
        </span>
      </span>
    </a>
  )
}

function QrPlaceholder({ label }: { label: string }) {
  return (
    <div className="glass-panel rounded-3xl p-3">
      <div
        className="h-28 w-28 rounded-2xl border border-white/15"
        style={{
          backgroundColor: 'rgba(255,255,255,0.9)',
          backgroundImage:
            'linear-gradient(45deg, rgba(12,14,23,.24) 25%, transparent 25%), linear-gradient(-45deg, rgba(12,14,23,.24) 25%, transparent 25%), linear-gradient(45deg, transparent 75%, rgba(12,14,23,.24) 75%), linear-gradient(-45deg, transparent 75%, rgba(12,14,23,.24) 75%)',
          backgroundPosition: '0 0, 0 8px, 8px -8px, -8px 0',
          backgroundSize: '16px 16px',
        }}
      />
      <p className="mt-2 text-center text-xs font-bold text-on-surface-variant">{label}</p>
    </div>
  )
}

function PhoneMockup({
  screenshot,
  alt,
  className = '',
}: {
  screenshot: string
  alt: string
  className?: string
}) {
  return (
    <div
      className={`relative h-[420px] w-[208px] shrink-0 rounded-[2.4rem] border border-white/15 bg-surface-container-low p-2 shadow-[0_30px_80px_rgba(0,0,0,.55)] ${className}`}
    >
      <div className="absolute left-1/2 top-3 z-10 h-5 w-20 -translate-x-1/2 rounded-full bg-black/80" />
      <div className="relative h-full overflow-hidden rounded-[2rem] border border-white/10 bg-[#0c0e17]">
        <img
          src={screenshot}
          alt={alt}
          className="h-full w-full object-cover object-top"
          loading="lazy"
          draggable={false}
        />
      </div>
    </div>
  )
}

function MiniPhoneMockup({ screenshot, alt, title }: { screenshot: string; alt: string; title: string }) {
  return (
    <div className="min-w-[220px] rounded-[2rem] border border-white/10 bg-surface-container-low p-3">
      <p className="mb-2 px-1 text-sm font-black text-on-surface">{title}</p>
      <div className="relative mx-auto h-[280px] w-[140px] rounded-[1.75rem] border border-white/10 bg-[#0c0e17] p-1.5 shadow-lg">
        <div className="absolute left-1/2 top-2 z-10 h-3 w-12 -translate-x-1/2 rounded-full bg-black/80" />
        <div className="h-full overflow-hidden rounded-[1.35rem]">
          <img src={screenshot} alt={alt} className="h-full w-full object-cover object-top" loading="lazy" draggable={false} />
        </div>
      </div>
    </div>
  )
}

function SectionTitle({
  eyebrow,
  title,
  text,
}: {
  eyebrow: string
  title: string
  text?: string
}) {
  return (
    <div className="mx-auto mb-8 max-w-3xl text-center">
      <p className="text-xs font-black uppercase tracking-[0.24em] text-secondary">{eyebrow}</p>
      <h2 className="headline mt-3 text-3xl font-black tracking-tight text-on-surface md:text-5xl">{title}</h2>
      {text && <p className="mx-auto mt-4 max-w-2xl text-base leading-7 text-on-surface-variant md:text-lg">{text}</p>}
    </div>
  )
}

export default function Landing() {
  useEffect(() => {
    document.title = 'Nadoo — аренда, задания и семейные награды'
    document
      .querySelector('meta[name="description"]')
      ?.setAttribute(
        'content',
        'Задания с оплатой, аренда вещей у соседей и семейные задания для детей. Выполните задачу, арендуйте инструмент или сдайте ненужное в аренду — nadoo.ru',
      )
  }, [])

  return (
    <main className="min-h-dvh overflow-hidden bg-[#0c0e17] text-on-surface">
      <div className="pointer-events-none fixed inset-0 -z-0">
        <div className="absolute -left-32 top-0 h-96 w-96 rounded-full bg-primary/20 blur-3xl" />
        <div className="absolute right-0 top-24 h-[520px] w-[520px] rounded-full bg-tertiary/10 blur-3xl" />
        <div className="absolute bottom-0 left-1/3 h-80 w-80 rounded-full bg-secondary/10 blur-3xl" />
      </div>

      <header className="sticky top-0 z-50 border-b border-white/5 bg-[#0c0e17]/75 backdrop-blur-xl">
        <div className="mx-auto flex max-w-7xl items-center justify-between px-5 py-4">
          <a href="#" className="flex items-center gap-3">
            <span className="grid h-10 w-10 place-items-center rounded-2xl bg-gradient-cta shadow-cta">
              <span className="headline text-lg font-black text-white">N</span>
            </span>
            <span className="headline text-xl font-black tracking-tight">Nadoo</span>
          </a>
          <nav className="hidden items-center gap-6 text-sm font-bold text-on-surface-variant md:flex">
            <a className="transition hover:text-on-surface" href="#features">Возможности</a>
            <a className="transition hover:text-on-surface" href="#how">Как работает</a>
            <a className="transition hover:text-on-surface" href="#family">Семья</a>
            <a className="transition hover:text-on-surface" href="#download">Скачать</a>
          </nav>
          <a
            href={landingAppUrl('/app')}
            className="rounded-2xl border border-white/10 bg-white/[0.06] px-4 py-2 text-sm font-black transition hover:bg-white/[0.1]"
          >
            Открыть приложение
          </a>
        </div>
      </header>

      <section className="relative mx-auto grid max-w-7xl items-center gap-12 px-5 pb-20 pt-16 md:grid-cols-[1fr_1.08fr] md:pb-28 md:pt-24">
        <div className="relative z-10">
          <div className="mb-5 inline-flex items-center gap-2 rounded-full border border-secondary/20 bg-secondary/10 px-4 py-2 text-xs font-black uppercase tracking-[0.16em] text-secondary">
            <Icon name="near_me" size={16} filled />
            nadoo.ru
          </div>
          <h1 className="headline max-w-4xl text-5xl font-black leading-[0.95] tracking-[-0.055em] text-on-surface md:text-7xl">
            Зарабатывайте и помогайте рядом — в одном приложении
          </h1>
          <p className="mt-6 max-w-2xl text-lg leading-8 text-on-surface-variant md:text-xl">
            Выполните задание, арендуйте инструмент у соседа и получите оплату. Или сдайте ненужные вещи в аренду.
            Родителям — задания детям с наградой за учёбу и дом.
          </p>
          <div className="mt-8 flex flex-col gap-3 sm:flex-row">
            <a
              href="#download"
              className="inline-flex items-center justify-center gap-2 rounded-card bg-gradient-cta px-6 py-4 text-base font-black text-white shadow-cta transition hover:-translate-y-0.5"
            >
              Скачать
              <Icon name="arrow_downward" size={20} />
            </a>
            <a
              href={landingAppUrl('/app')}
              className="inline-flex items-center justify-center gap-2 rounded-card border border-white/10 bg-white/[0.06] px-6 py-4 text-base font-black transition hover:bg-white/[0.1]"
            >
              Войти в приложение
              <Icon name="arrow_forward" size={20} />
            </a>
          </div>
          <div className="mt-10 grid grid-cols-3 gap-3 max-w-xl">
            {[
              ['Задания', 'и оплата'],
              ['Аренда', 'рядом'],
              ['Надлики', 'для детей'],
            ].map(([top, bottom]) => (
              <div key={top} className="glass-panel rounded-2xl p-4">
                <p className="headline text-xl font-black">{top}</p>
                <p className="text-xs font-bold text-on-surface-variant">{bottom}</p>
              </div>
            ))}
          </div>
        </div>

        <div className="relative h-[560px] [perspective:1200px] md:h-[680px]">
          <div className="absolute left-1/2 top-1/2 h-[440px] w-[440px] -translate-x-1/2 -translate-y-1/2 rounded-full bg-gradient-cta opacity-20 blur-3xl" />
          <PhoneMockup
            screenshot={landingScreenshots.map}
            alt="Карта Nadoo"
            className="absolute left-[4%] top-24 scale-90 rotate-[-10deg] opacity-80 [transform:rotateY(22deg)_rotateZ(-10deg)_scale(.9)]"
          />
          <PhoneMockup
            screenshot={landingScreenshots.rental}
            alt="Аренда в Nadoo"
            className="absolute right-[3%] top-16 scale-90 rotate-[10deg] opacity-85 [transform:rotateY(-22deg)_rotateZ(10deg)_scale(.9)]"
          />
          <PhoneMockup
            screenshot={landingScreenshots.child}
            alt="Детский кабинет Nadoo"
            className="absolute left-1/2 top-8 -translate-x-1/2 [transform:translateX(-50%)_rotateY(-6deg)_rotateZ(1deg)]"
          />
        </div>
      </section>

      <section id="features" className="relative mx-auto max-w-7xl px-5 py-16 md:py-24">
        <SectionTitle
          eyebrow="Возможности"
          title="Один сценарий может начинаться с задания, аренды или семьи"
          text="Nadoo связывает реальные бытовые задачи: инструмент, исполнитель, вещь, чат и награда находятся в одном продукте."
        />
        <div className="grid gap-4 md:grid-cols-3">
          {scenarios.map((item, index) => (
            <article
              key={item.title}
              className="glass-panel glow-purple rounded-[2rem] p-6 transition duration-300 hover:-translate-y-1 hover:border-primary/30"
            >
              <div className="mb-8 flex items-center justify-between">
                <div className="grid h-14 w-14 place-items-center rounded-2xl bg-gradient-cta shadow-cta">
                  <Icon name={item.icon} size={28} className="text-white" />
                </div>
                <span className="headline text-4xl font-black text-white/10">0{index + 1}</span>
              </div>
              <h3 className="headline text-2xl font-black tracking-tight">{item.title}</h3>
              <p className="mt-4 leading-7 text-on-surface-variant">{item.text}</p>
            </article>
          ))}
        </div>
      </section>

      <section id="how" className="relative mx-auto max-w-7xl px-5 py-16 md:py-24">
        <SectionTitle eyebrow="Как работает" title="От идеи до результата — четыре понятных шага" />
        <div className="grid gap-4 md:grid-cols-4">
          {steps.map(([title, text], index) => (
            <div key={title} className="relative rounded-[2rem] border border-white/10 bg-surface-container-low/70 p-5">
              <div className="mb-5 grid h-10 w-10 place-items-center rounded-full bg-secondary/15 text-sm font-black text-secondary">
                {index + 1}
              </div>
              <h3 className="headline text-xl font-black">{title}</h3>
              <p className="mt-3 text-sm leading-6 text-on-surface-variant">{text}</p>
            </div>
          ))}
        </div>
      </section>

      <section id="family" className="mx-auto max-w-7xl px-5 py-16 md:py-24">
        <div className="glass-panel relative overflow-hidden rounded-[2.4rem] p-6 md:grid md:grid-cols-[1fr_0.85fr] md:gap-10 md:p-10">
          <div className="absolute -right-24 -top-24 h-72 w-72 rounded-full bg-tertiary/20 blur-3xl" />
          <div className="relative z-10">
            <p className="text-xs font-black uppercase tracking-[0.24em] text-secondary">Семейный кабинет</p>
            <h2 className="headline mt-4 text-3xl font-black tracking-tight md:text-5xl">
              Дисциплина к учёбе без бесконечных напоминаний
            </h2>
            <p className="mt-5 max-w-2xl text-lg leading-8 text-on-surface-variant">
              Родитель создаёт задание: уроки, чтение, помощь по дому. Ребёнок отправляет текст, фото или голосовой отчёт.
              После подтверждения он получает надлики и награду, а прогресс становится понятным и честным.
            </p>
            <div className="mt-7 grid gap-3 sm:grid-cols-3">
              {['Учёба', 'Фото/голос', 'Nadoo Маркет'].map((label) => (
                <div key={label} className="rounded-2xl border border-white/10 bg-white/[0.05] p-4 text-sm font-black">
                  {label}
                </div>
              ))}
            </div>
          </div>
          <div className="relative z-10 mt-10 flex justify-center md:mt-0">
            <PhoneMockup screenshot={landingScreenshots.child} alt="Детский кабинет Nadoo" className="scale-[.9] md:scale-100" />
          </div>
        </div>
      </section>

      <section className="mx-auto max-w-7xl px-5 py-16 md:py-24">
        <SectionTitle eyebrow="Смотрите приложение" title="Пять экранов одного повседневного сценария" />
        <div className="no-scrollbar flex gap-4 overflow-x-auto pb-4">
          {showcaseScreens.map((screen) => (
            <MiniPhoneMockup
              key={screen.title}
              title={screen.title}
              screenshot={landingScreenshots[screen.shot]}
              alt={`Экран «${screen.title}» в Nadoo`}
            />
          ))}
        </div>
      </section>

      <section id="download" className="mx-auto max-w-7xl px-5 py-16 md:py-24">
        <div className="rounded-[2.4rem] border border-primary/20 bg-gradient-to-br from-primary/15 via-surface-container-low to-tertiary/10 p-6 md:grid md:grid-cols-[1fr_0.9fr] md:items-center md:gap-10 md:p-10">
          <div>
            <p className="text-xs font-black uppercase tracking-[0.24em] text-secondary">Скоро в магазинах</p>
            <h2 className="headline mt-4 text-3xl font-black tracking-tight md:text-5xl">Скачайте Nadoo, когда приложение появится в сторах</h2>
            <p className="mt-5 max-w-2xl text-lg leading-8 text-on-surface-variant">
              Пока QR-коды и ссылки стоят как заглушки. Позже сюда легко подставить реальные ссылки App Store и Google Play.
            </p>
            <div className="mt-8 grid gap-3 sm:grid-cols-2">
              <StoreBadge type="apple" href={storeLinks.appStore} />
              <StoreBadge type="google" href={storeLinks.googlePlay} />
            </div>
          </div>
          <div className="mt-8 flex flex-wrap justify-center gap-4 md:mt-0">
            <QrPlaceholder label="QR — App Store" />
            <QrPlaceholder label="QR — Google Play" />
          </div>
        </div>
      </section>

      <section className="mx-auto max-w-7xl px-5 py-12">
        <div className="grid gap-3 md:grid-cols-4">
          {[
            ['verified_user', 'Верификация'],
            ['chat', 'Чаты'],
            ['map', 'Карта'],
            ['account_balance_wallet', 'Кошелёк'],
          ].map(([icon, label]) => (
            <div key={label} className="glass-panel flex items-center gap-3 rounded-2xl p-4">
              <Icon name={icon} size={24} className="text-secondary" />
              <span className="font-black">{label}</span>
            </div>
          ))}
        </div>
      </section>

      <footer className="border-t border-white/10 px-5 py-10">
        <div className="mx-auto flex max-w-7xl flex-col gap-6 md:flex-row md:items-center md:justify-between">
          <div>
            <p className="headline text-2xl font-black">Nadoo</p>
            <p className="mt-2 text-sm text-on-surface-variant">© 2026 Nadoo · nadoo.ru</p>
          </div>
          <div className="flex flex-wrap gap-4 text-sm font-bold text-on-surface-variant">
            <a href="/legal" className="hover:text-on-surface">Политика и оферта</a>
            <a href="mailto:support@nadoo.ru" className="hover:text-on-surface">support@nadoo.ru</a>
            <a href="#download" className="hover:text-on-surface">Скачать</a>
          </div>
        </div>
      </footer>
    </main>
  )
}
