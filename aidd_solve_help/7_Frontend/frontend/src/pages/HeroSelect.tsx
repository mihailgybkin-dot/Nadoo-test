import { useEffect, useMemo, useState } from 'react'
import { useNavigate, useSearchParams } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { api } from '../auth'
import { useMeProfile } from '../hooks/useMeProfile'
import type { MeProfile } from '../lib/childProfile'
import { warmupHeroBase } from '../lib/heroAssetPreloader'
import { staticAssetPath } from '../lib/staticAssets'
import { Icon } from '../ui/Icon'

type HeroId = 'fox' | 'bear' | 'eagle'

const HERO_IDS: HeroId[] = ['fox', 'bear', 'eagle']

const HERO_META: Record<HeroId, { img: string; stats: { key: string; value: number }[] }> = {
  fox: {
    img: staticAssetPath('/heroes/fox.png'),
    stats: [
      { key: 'strength', value: 70 },
      { key: 'speed', value: 85 },
      { key: 'cunning', value: 95 },
    ],
  },
  bear: {
    img: staticAssetPath('/heroes/bear.png'),
    stats: [
      { key: 'strength', value: 100 },
      { key: 'speed', value: 50 },
      { key: 'endurance', value: 95 },
    ],
  },
  eagle: {
    img: staticAssetPath('/heroes/eagle.png'),
    stats: [
      { key: 'strength', value: 75 },
      { key: 'speed', value: 100 },
      { key: 'vision', value: 100 },
    ],
  },
}

export default function HeroSelect() {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const [search] = useSearchParams()
  const onboarding = search.get('onboarding') === '1'
  const { setProfile } = useMeProfile()
  const [index, setIndex] = useState(0)
  const [savedId, setSavedId] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')

  useEffect(() => {
    api
      .get<{ child_mascot?: string; mascot?: string }>('/v1/users/me')
      .then((r) => {
        const id = r.child_mascot ?? r.mascot
        if (id) {
          const i = HERO_IDS.findIndex((h) => h === id)
          if (i >= 0) setIndex(i)
          setSavedId(id)
        }
      })
      .catch(() => {})
  }, [])

  const heroId = HERO_IDS[index]
  const hero = useMemo(() => {
    const meta = HERO_META[heroId]
    return {
      id: heroId,
      img: meta.img,
      name: t(`child.heroSelect.heroes.${heroId}.name`),
      desc: t(`child.heroSelect.heroes.${heroId}.desc`),
      stats: meta.stats.map((s) => ({
        label: t(`child.heroSelect.stats.${s.key}`),
        value: s.value,
      })),
    }
  }, [heroId, t])

  const prev = () => setIndex((i) => (i - 1 + HERO_IDS.length) % HERO_IDS.length)
  const next = () => setIndex((i) => (i + 1) % HERO_IDS.length)

  const choose = async () => {
    setBusy(true)
    setError('')
    try {
      await api.patch('/v1/users/me', { child_mascot: hero.id })
      setSavedId(hero.id)
      warmupHeroBase(hero.id)
      try {
        const me = await api.get<MeProfile>('/v1/users/me')
        setProfile(me)
      } catch {
        /* ignore */
      }
      if (onboarding) navigate('/app/child/onboarding', { replace: true, state: { refresh: true } })
      else navigate(-1)
    } catch (err) {
      setError(err instanceof Error ? err.message : t('child.heroSelect.saveFail'))
    } finally {
      setBusy(false)
    }
  }

  return (
    <div className="flex flex-col min-h-full px-container-padding pt-4 pb-10 max-w-md mx-auto w-full">
      <div className="flex items-center gap-2 mb-2">
        <button
          type="button"
          onClick={() => navigate(-1)}
          className="w-10 h-10 rounded-full flex items-center justify-center text-primary"
          aria-label={t('child.heroSelect.backAria')}
        >
          <Icon name="arrow_back" size={22} />
        </button>
        <h1 className="headline text-h2 font-extrabold text-on-surface">{t('child.heroSelect.title')}</h1>
      </div>

      <div className="relative w-full aspect-[3/4] glass-panel rounded-[2rem] overflow-hidden flex flex-col justify-end shadow-glow-cyan mt-4">
        <div className="absolute inset-0 bg-gradient-to-b from-secondary/5 to-transparent pointer-events-none" />
        <img
          src={hero.img}
          alt={hero.name}
          className="absolute inset-0 w-full h-full object-contain object-center z-0 p-4"
        />
        <div className="absolute inset-0 bg-gradient-to-t from-background via-background/40 to-transparent z-10" />

        <div className="relative z-20 p-md flex flex-col gap-sm w-full">
          <h2 className="headline text-h1 font-extrabold text-secondary uppercase drop-shadow-[0_0_8px_rgba(0,236,236,0.5)]">
            {hero.name}
          </h2>
          <p className="text-xs text-on-surface/80 leading-relaxed">{hero.desc}</p>

          <div className="flex flex-col gap-1 w-full bg-surface-container-highest/60 backdrop-blur-sm p-sm rounded-xl border border-outline-variant/30 mt-1">
            {hero.stats.map((s) => (
              <div key={s.label} className="flex flex-col gap-[2px]">
                <div className="flex justify-between items-center w-full">
                  <span className="text-[11px] text-on-surface-variant uppercase tracking-widest font-semibold">
                    {s.label}
                  </span>
                  <span className="text-[11px] text-secondary font-bold">{s.value}/100</span>
                </div>
                <div className="h-1.5 w-full bg-surface-container-highest rounded-full overflow-hidden">
                  <div
                    className="h-full bg-secondary rounded-full shadow-[0_0_10px_rgba(0,236,236,0.6)]"
                    style={{ width: `${s.value}%` }}
                  />
                </div>
              </div>
            ))}
          </div>
        </div>

        <button
          type="button"
          onClick={prev}
          aria-label={t('child.heroSelect.prevAria')}
          className="absolute left-3 top-1/2 -translate-y-1/2 z-30 w-12 h-12 rounded-full glass-panel text-secondary border border-white/10 flex items-center justify-center"
        >
          <Icon name="chevron_left" size={28} />
        </button>
        <button
          type="button"
          onClick={next}
          aria-label={t('child.heroSelect.nextAria')}
          className="absolute right-3 top-1/2 -translate-y-1/2 z-30 w-12 h-12 rounded-full glass-panel text-secondary border border-white/10 flex items-center justify-center"
        >
          <Icon name="chevron_right" size={28} />
        </button>
      </div>

      <div className="flex gap-2 items-center justify-center h-6 mt-4">
        {HERO_IDS.map((id, i) => (
          <button
            key={id}
            type="button"
            onClick={() => setIndex(i)}
            aria-label={t(`child.heroSelect.heroes.${id}.name`)}
            className={`rounded-full transition-all ${
              i === index
                ? 'w-8 h-2 bg-secondary shadow-[0_0_8px_rgba(0,236,236,0.6)]'
                : 'w-2 h-2 bg-surface-container-highest'
            }`}
          />
        ))}
      </div>

      <button
        type="button"
        onClick={choose}
        disabled={busy}
        className="mt-6 w-full py-4 rounded-xl bg-gradient-emerald text-on-secondary font-extrabold uppercase tracking-wider shadow-[0_0_25px_rgba(0,236,236,0.3)] active:scale-95 transition-all flex items-center justify-center gap-sm disabled:opacity-60"
      >
        {savedId === hero.id ? t('child.heroSelect.currentHero') : t('child.heroSelect.chooseHero')}
        <Icon name="arrow_forward" size={20} />
      </button>
      {error && (
        <p className="mt-3 text-sm text-red-300 text-center rounded-lg border border-red-500/30 bg-red-500/10 p-3">
          {error}
        </p>
      )}
    </div>
  )
}
