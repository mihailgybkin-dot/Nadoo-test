import { useEffect, useMemo, useState } from 'react'
import { useNavigate, useSearchParams } from 'react-router-dom'
import { api } from '../auth'
import { coinImg } from '../lib/childProfile'
import { Icon } from '../ui/Icon'

type Coin = {
  id: string
  name: string
  desc: string
  rate: string
}

const COINS: Coin[] = [
  {
    id: 'nadlik',
    name: 'Надлик',
    desc: 'Базовая монета для повседневных дел и заданий. Награда детям за помощь.',
    rate: '1 ₽ ≈ 1 надлик',
  },
  {
    id: 'nadocoin',
    name: 'Надокойн',
    desc: 'Премиальная монета. Используется для крупных аренд и долгих заданий.',
    rate: '1 надокойн ≈ 100 надликов',
  },
  {
    id: 'nador',
    name: 'Надор',
    desc: 'Золотой стандарт семьи. Открывает магазин подарков и геройский набор.',
    rate: '1 надор ≈ 10 надокойнов',
  },
]

export default function CoinSelect() {
  const navigate = useNavigate()
  const [search] = useSearchParams()
  const onboarding = search.get('onboarding') === '1'
  const [index, setIndex] = useState(0)
  const [savedId, setSavedId] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')

  useEffect(() => {
    api
      .get<{ preferred_coin?: string }>('/v1/users/me')
      .then((r) => {
        const id = r.preferred_coin
        if (id) {
          const i = COINS.findIndex((c) => c.id === id)
          if (i >= 0) setIndex(i)
          setSavedId(id)
        }
      })
      .catch(() => {})
  }, [])

  const coin = useMemo(() => COINS[index], [index])

  const prev = () => setIndex((i) => (i - 1 + COINS.length) % COINS.length)
  const next = () => setIndex((i) => (i + 1) % COINS.length)

  const choose = async () => {
    setBusy(true)
    setError('')
    try {
      await api.patch('/v1/users/me', { preferred_coin: coin.id })
      setSavedId(coin.id)
      if (onboarding) navigate('/app/child/onboarding', { replace: true, state: { refresh: true } })
      else navigate(-1)
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Не удалось сохранить монетку')
    } finally {
      setBusy(false)
    }
  }

  return (
    <div className="flex flex-col min-h-full px-container-padding pt-4 pb-10 max-w-2xl mx-auto w-full">
      <div className="flex items-center gap-2 mb-2">
        <button
          type="button"
          onClick={() => navigate(-1)}
          className="w-10 h-10 rounded-full flex items-center justify-center text-tertiary"
          aria-label="Назад"
        >
          <Icon name="arrow_back" size={22} />
        </button>
        <h1 className="headline text-h2 font-extrabold text-on-surface">Выбор монеты</h1>
      </div>

      <div className="relative w-full aspect-[3/4] glass-panel rounded-[2rem] overflow-hidden flex flex-col justify-end mt-4 shadow-[0_0_30px_rgba(255,81,250,0.18)]">
        <div className="absolute inset-0 bg-gradient-to-b from-tertiary/5 to-transparent pointer-events-none" />
        <div className="absolute inset-0 z-0 flex items-center justify-center p-8">
          <img
            key={coin.id}
            src={coinImg(coin.id)}
            alt={coin.name}
            className="w-full h-[min(48%,320px)] max-w-[min(88%,360px)] object-contain drop-shadow-[0_10px_40px_rgba(255,81,250,0.35)]"
            draggable={false}
          />
        </div>
        <div className="absolute inset-0 bg-gradient-to-t from-background via-background/40 to-transparent z-10" />

        <div className="relative z-20 p-md flex flex-col gap-sm">
          <h2 className="headline text-h1 font-extrabold text-tertiary uppercase drop-shadow-[0_0_8px_rgba(255,81,250,0.5)]">
            {coin.name}
          </h2>
          <p className="text-xs text-on-surface/80 leading-relaxed">{coin.desc}</p>
          <div className="bg-surface-container-highest/60 backdrop-blur-sm p-sm rounded-xl border border-outline-variant/30 text-center">
            <p className="text-[11px] text-on-surface-variant uppercase tracking-widest font-semibold mb-1">
              Курс
            </p>
            <p className="text-sm font-bold text-tertiary">{coin.rate}</p>
          </div>
        </div>

        <button
          type="button"
          onClick={prev}
          aria-label="Предыдущая монета"
          className="absolute left-3 top-1/2 -translate-y-1/2 z-30 w-12 h-12 rounded-full glass-panel text-tertiary border border-white/10 flex items-center justify-center"
        >
          <Icon name="chevron_left" size={28} />
        </button>
        <button
          type="button"
          onClick={next}
          aria-label="Следующая монета"
          className="absolute right-3 top-1/2 -translate-y-1/2 z-30 w-12 h-12 rounded-full glass-panel text-tertiary border border-white/10 flex items-center justify-center"
        >
          <Icon name="chevron_right" size={28} />
        </button>
      </div>

      <div className="flex gap-2 items-center justify-center h-6 mt-4">
        {COINS.map((c, i) => (
          <button
            key={c.id}
            type="button"
            onClick={() => setIndex(i)}
            className={`rounded-full transition-all ${
              i === index
                ? 'w-8 h-2 bg-tertiary shadow-[0_0_8px_rgba(255,81,250,0.6)]'
                : 'w-2 h-2 bg-surface-container-highest'
            }`}
          />
        ))}
      </div>

      <button
        type="button"
        onClick={choose}
        disabled={busy}
        className="mt-6 w-full py-4 rounded-xl bg-gradient-warning text-white font-extrabold uppercase tracking-wider shadow-[0_0_25px_rgba(255,81,250,0.3)] active:scale-95 transition-all flex items-center justify-center gap-sm disabled:opacity-60"
      >
        {savedId === coin.id ? 'Выбрана' : 'Выбрать монету'}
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
