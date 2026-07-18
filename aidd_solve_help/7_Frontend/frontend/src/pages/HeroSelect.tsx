import { useEffect, useMemo, useState } from 'react'
import { useNavigate, useSearchParams } from 'react-router-dom'
import { api } from '../auth'
import { Icon } from '../ui/Icon'

type Hero = {
  id: string
  name: string
  img: string
  stats: { label: string; value: number }[]
  desc: string
}

const HEROES: Hero[] = [
  {
    id: 'fox',
    name: 'Лисичка',
    img: '/heroes/fox.png',
    stats: [
      { label: 'Сила', value: 70 },
      { label: 'Скорость', value: 85 },
      { label: 'Хитрость', value: 95 },
    ],
    desc: 'Хитрая и сообразительная. Находит обходные пути и любит сложные задания.',
  },
  {
    id: 'bear',
    name: 'Миша',
    img: '/heroes/bear.png',
    stats: [
      { label: 'Сила', value: 100 },
      { label: 'Скорость', value: 50 },
      { label: 'Стойкость', value: 95 },
    ],
    desc: 'Самый сильный. Ему можно поручить самое тяжёлое — выдержит всё.',
  },
  {
    id: 'eagle',
    name: 'Орёл',
    img: '/heroes/eagle.png',
    stats: [
      { label: 'Сила', value: 75 },
      { label: 'Скорость', value: 100 },
      { label: 'Зрение', value: 100 },
    ],
    desc: 'Видит цель издалека. Отлично подходит для дальних или сложных миссий.',
  },
]

export default function HeroSelect() {
  const navigate = useNavigate()
  const [search] = useSearchParams()
  const onboarding = search.get('onboarding') === '1'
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
          const i = HEROES.findIndex((h) => h.id === id)
          if (i >= 0) setIndex(i)
          setSavedId(id)
        }
      })
      .catch(() => {})
  }, [])

  const hero = useMemo(() => HEROES[index], [index])

  const prev = () => setIndex((i) => (i - 1 + HEROES.length) % HEROES.length)
  const next = () => setIndex((i) => (i + 1) % HEROES.length)

  const choose = async () => {
    setBusy(true)
    setError('')
    try {
      await api.patch('/v1/users/me', { child_mascot: hero.id })
      setSavedId(hero.id)
      if (onboarding) navigate('/app/child/onboarding', { replace: true, state: { refresh: true } })
      else navigate(-1)
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Не удалось сохранить героя')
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
          aria-label="Назад"
        >
          <Icon name="arrow_back" size={22} />
        </button>
        <h1 className="headline text-h2 font-extrabold text-on-surface">Выбор героя</h1>
      </div>

      {/* Карточка героя */}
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
          aria-label="Предыдущий герой"
          className="absolute left-3 top-1/2 -translate-y-1/2 z-30 w-12 h-12 rounded-full glass-panel text-secondary border border-white/10 flex items-center justify-center"
        >
          <Icon name="chevron_left" size={28} />
        </button>
        <button
          type="button"
          onClick={next}
          aria-label="Следующий герой"
          className="absolute right-3 top-1/2 -translate-y-1/2 z-30 w-12 h-12 rounded-full glass-panel text-secondary border border-white/10 flex items-center justify-center"
        >
          <Icon name="chevron_right" size={28} />
        </button>
      </div>

      {/* Дотс */}
      <div className="flex gap-2 items-center justify-center h-6 mt-4">
        {HEROES.map((h, i) => (
          <button
            key={h.id}
            type="button"
            onClick={() => setIndex(i)}
            aria-label={h.name}
            className={`rounded-full transition-all ${
              i === index
                ? 'w-8 h-2 bg-secondary shadow-[0_0_8px_rgba(0,236,236,0.6)]'
                : 'w-2 h-2 bg-surface-container-highest'
            }`}
          />
        ))}
      </div>

      {/* CTA */}
      <button
        type="button"
        onClick={choose}
        disabled={busy}
        className="mt-6 w-full py-4 rounded-xl bg-gradient-emerald text-on-secondary font-extrabold uppercase tracking-wider shadow-[0_0_25px_rgba(0,236,236,0.3)] active:scale-95 transition-all flex items-center justify-center gap-sm disabled:opacity-60"
      >
        {savedId === hero.id ? 'Текущий герой' : 'Выбрать героя'}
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
