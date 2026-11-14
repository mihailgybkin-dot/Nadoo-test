import { useEffect, useMemo } from 'react'
import { useTranslation } from 'react-i18next'
import { Icon } from '../ui/Icon'
import { landingAppUrl } from '../lib/landingAppUrl'
import { landingScreenshots, type LandingScreenshotKey } from '../lib/landingScreenshots'

const storeLinks = {
  appStore: '#',
  ruStore: '#',
}

function StoreBadge({
  type,
  href,
}: {
  type: 'apple' | 'rustore'
  href: string
}) {
  const { t } = useTranslation()
  return (
    <a
      href={href}
      aria-label={type === 'apple' ? t('landing.download.appStoreAria') : t('landing.download.ruStoreAria')}
      className="flex min-h-[56px] items-center gap-3 rounded-2xl border border-white/10 bg-black px-4 py-3 shadow-cta transition hover:-translate-y-0.5 hover:border-white/25"
    >
      <Icon name={type === 'apple' ? 'phone_iphone' : 'store'} size={28} filled className="text-white" />
      <span className="leading-tight">
        <span className="block text-[10px] font-bold uppercase tracking-[0.18em] text-white/60">
          {type === 'apple' ? t('landing.download.downloadOn') : t('landing.download.getItOn')}
        </span>
        <span className="headline block text-lg font-extrabold text-white">
          {type === 'apple' ? 'App Store' : 'RuStore'}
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
  const { t } = useTranslation()

  const scenarios = useMemo(
    () => [
      {
        icon: 'construction',
        title: t('landing.features.scenario1Title'),
        text: t('landing.features.scenario1Text'),
      },
      {
        icon: 'inventory_2',
        title: t('landing.features.scenario2Title'),
        text: t('landing.features.scenario2Text'),
      },
      {
        icon: 'school',
        title: t('landing.features.scenario3Title'),
        text: t('landing.features.scenario3Text'),
      },
    ],
    [t],
  )

  const steps = useMemo(
    () => [
      [t('landing.how.step1Title'), t('landing.how.step1Text')],
      [t('landing.how.step2Title'), t('landing.how.step2Text')],
      [t('landing.how.step3Title'), t('landing.how.step3Text')],
      [t('landing.how.step4Title'), t('landing.how.step4Text')],
    ],
    [t],
  )

  const showcaseScreens: { title: string; tag: string; shot: LandingScreenshotKey }[] = useMemo(
    () => [
      { title: t('landing.showcase.map'), tag: t('landing.showcase.mapTag'), shot: 'map' },
      { title: t('landing.showcase.rental'), tag: t('landing.showcase.rentalTag'), shot: 'rental' },
      { title: t('landing.showcase.task'), tag: t('landing.showcase.taskTag'), shot: 'tasks' },
      { title: t('landing.showcase.family'), tag: t('landing.showcase.familyTag'), shot: 'family' },
      { title: t('landing.showcase.market'), tag: t('landing.showcase.marketTag'), shot: 'market' },
    ],
    [t],
  )

  const heroStats = useMemo(
    () => [
      [t('landing.hero.stats.tasks'), t('landing.hero.stats.tasksSub')],
      [t('landing.hero.stats.rental'), t('landing.hero.stats.rentalSub')],
      [t('landing.hero.stats.nadliks'), t('landing.hero.stats.nadliksSub')],
    ],
    [t],
  )

  const highlights = useMemo(
    () => [
      ['verified_user', t('landing.highlights.verification')],
      ['chat', t('landing.highlights.chats')],
      ['map', t('landing.highlights.map')],
      ['account_balance_wallet', t('landing.highlights.wallet')],
    ],
    [t],
  )

  const familyTags = useMemo(
    () => [t('landing.family.tagStudy'), t('landing.family.tagMedia'), t('landing.family.tagMarket')],
    [t],
  )

  useEffect(() => {
    document.title = t('landing.documentTitle')
    document.querySelector('meta[name="description"]')?.setAttribute('content', t('landing.metaDescription'))
  }, [t])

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
            <a className="transition hover:text-on-surface" href="#features">{t('landing.nav.features')}</a>
            <a className="transition hover:text-on-surface" href="#how">{t('landing.nav.how')}</a>
            <a className="transition hover:text-on-surface" href="#family">{t('landing.nav.family')}</a>
            <a className="transition hover:text-on-surface" href="#download">{t('landing.nav.download')}</a>
          </nav>
          <a
            href={landingAppUrl('/app')}
            className="rounded-2xl border border-white/10 bg-white/[0.06] px-4 py-2 text-sm font-black transition hover:bg-white/[0.1]"
          >
            {t('landing.nav.openApp')}
          </a>
        </div>
      </header>

      <section className="relative mx-auto grid max-w-7xl items-center gap-12 px-5 pb-20 pt-16 md:grid-cols-[1fr_1.08fr] md:pb-28 md:pt-24">
        <div className="relative z-10">
          <div className="mb-5 inline-flex items-center gap-2 rounded-full border border-secondary/20 bg-secondary/10 px-4 py-2 text-xs font-black uppercase tracking-[0.16em] text-secondary">
            <Icon name="near_me" size={16} filled />
            {t('landing.hero.badge')}
          </div>
          <h1 className="headline max-w-4xl text-5xl font-black leading-[0.95] tracking-[-0.055em] text-on-surface md:text-7xl">
            {t('landing.hero.title')}
          </h1>
          <p className="mt-6 max-w-2xl text-lg leading-8 text-on-surface-variant md:text-xl">
            {t('landing.hero.subtitle')}
          </p>
          <div className="mt-8 flex flex-col gap-3 sm:flex-row">
            <a
              href="#download"
              className="inline-flex items-center justify-center gap-2 rounded-card bg-gradient-cta px-6 py-4 text-base font-black text-white shadow-cta transition hover:-translate-y-0.5"
            >
              {t('landing.hero.download')}
              <Icon name="arrow_downward" size={20} />
            </a>
            <a
              href={landingAppUrl('/app')}
              className="inline-flex items-center justify-center gap-2 rounded-card border border-white/10 bg-white/[0.06] px-6 py-4 text-base font-black transition hover:bg-white/[0.1]"
            >
              {t('landing.hero.enterApp')}
              <Icon name="arrow_forward" size={20} />
            </a>
          </div>
          <div className="mt-10 grid grid-cols-3 gap-3 max-w-xl">
            {heroStats.map(([top, bottom]) => (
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
            alt={t('landing.hero.altMap')}
            className="absolute left-[4%] top-24 scale-90 rotate-[-10deg] opacity-80 [transform:rotateY(22deg)_rotateZ(-10deg)_scale(.9)]"
          />
          <PhoneMockup
            screenshot={landingScreenshots.rental}
            alt={t('landing.hero.altRental')}
            className="absolute right-[3%] top-16 scale-90 rotate-[10deg] opacity-85 [transform:rotateY(-22deg)_rotateZ(10deg)_scale(.9)]"
          />
          <PhoneMockup
            screenshot={landingScreenshots.child}
            alt={t('landing.hero.altChild')}
            className="absolute left-1/2 top-8 -translate-x-1/2 [transform:translateX(-50%)_rotateY(-6deg)_rotateZ(1deg)]"
          />
        </div>
      </section>

      <section id="features" className="relative mx-auto max-w-7xl px-5 py-16 md:py-24">
        <SectionTitle
          eyebrow={t('landing.features.eyebrow')}
          title={t('landing.features.title')}
          text={t('landing.features.text')}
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
        <SectionTitle eyebrow={t('landing.how.eyebrow')} title={t('landing.how.title')} />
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
            <p className="text-xs font-black uppercase tracking-[0.24em] text-secondary">{t('landing.family.eyebrow')}</p>
            <h2 className="headline mt-4 text-3xl font-black tracking-tight md:text-5xl">
              {t('landing.family.title')}
            </h2>
            <p className="mt-5 max-w-2xl text-lg leading-8 text-on-surface-variant">
              {t('landing.family.text')}
            </p>
            <div className="mt-7 grid gap-3 sm:grid-cols-3">
              {familyTags.map((label) => (
                <div key={label} className="rounded-2xl border border-white/10 bg-white/[0.05] p-4 text-sm font-black">
                  {label}
                </div>
              ))}
            </div>
          </div>
          <div className="relative z-10 mt-10 flex justify-center md:mt-0">
            <PhoneMockup screenshot={landingScreenshots.child} alt={t('landing.family.altChild')} className="scale-[.9] md:scale-100" />
          </div>
        </div>
      </section>

      <section className="mx-auto max-w-7xl px-5 py-16 md:py-24">
        <SectionTitle eyebrow={t('landing.showcase.eyebrow')} title={t('landing.showcase.title')} />
        <div className="no-scrollbar flex gap-4 overflow-x-auto pb-4">
          {showcaseScreens.map((screen) => (
            <MiniPhoneMockup
              key={screen.title}
              title={screen.title}
              screenshot={landingScreenshots[screen.shot]}
              alt={t('landing.showcase.screenAlt', { title: screen.title })}
            />
          ))}
        </div>
      </section>

      <section id="download" className="mx-auto max-w-7xl px-5 py-16 md:py-24">
        <div className="rounded-[2.4rem] border border-primary/20 bg-gradient-to-br from-primary/15 via-surface-container-low to-tertiary/10 p-6 md:grid md:grid-cols-[1fr_0.9fr] md:items-center md:gap-10 md:p-10">
          <div>
            <p className="text-xs font-black uppercase tracking-[0.24em] text-secondary">{t('landing.download.eyebrow')}</p>
            <h2 className="headline mt-4 text-3xl font-black tracking-tight md:text-5xl">{t('landing.download.title')}</h2>
            <p className="mt-5 max-w-2xl text-lg leading-8 text-on-surface-variant">
              {t('landing.download.text')}
            </p>
            <div className="mt-8 grid gap-3 sm:grid-cols-2">
              <StoreBadge type="apple" href={storeLinks.appStore} />
              <StoreBadge type="rustore" href={storeLinks.ruStore} />
            </div>
          </div>
          <div className="mt-8 flex flex-wrap justify-center gap-4 md:mt-0">
            <QrPlaceholder label={t('landing.download.qrAppStore')} />
            <QrPlaceholder label={t('landing.download.qrRuStore')} />
          </div>
        </div>
      </section>

      <section className="mx-auto max-w-7xl px-5 py-12">
        <div className="grid gap-3 md:grid-cols-4">
          {highlights.map(([icon, label]) => (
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
            <p className="mt-2 text-sm text-on-surface-variant">{t('landing.footer.copyright')}</p>
          </div>
          <div className="flex flex-wrap gap-4 text-sm font-bold text-on-surface-variant">
            <a href="/legal" className="hover:text-on-surface">{t('landing.footer.legal')}</a>
            <a href="mailto:nadoohelp@mail.ru" className="hover:text-on-surface">{t('landing.footer.email')}</a>
            <a href="#download" className="hover:text-on-surface">{t('landing.footer.download')}</a>
          </div>
        </div>
      </footer>
    </main>
  )
}
