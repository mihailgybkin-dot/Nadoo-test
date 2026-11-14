import { useEffect, useMemo, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { api } from '../auth'
import { Coin3DIcon } from '../components/coin3d/Coin3DIcon'
import { heroMarketPreviewPathForMascot, mergeEquippedForDisplay } from '../lib/hero3d'
import { releaseAccessoryGlbs, cancelAccessoryHeroGlbLoads } from '../lib/heroGlbLoader'
import { warmupHeroAccessory, warmupHeroAssets, warmupHeroBase } from '../lib/heroAssetPreloader'
import {
  getNadoMarketSession,
  setNadoMarketSession,
  type NadoMarketItem,
  type NadoMarketMe,
} from '../lib/nadoMarketSession'
import type { GameEquipped } from '../components/GameAvatar'
import { NadoMarketHeroStage } from '../components/NadoMarketHeroStage'
import { Icon } from '../ui/Icon'
import { Spinner } from '../ui/Spinner'
import { GradientButton } from '../ui/GradientButton'

type Item = NadoMarketItem

type MeState = NadoMarketMe

export default function NadoMarket() {
  const { t } = useTranslation()
  const navigate = useNavigate()

  const coinMultiplier = (coin?: string): { mult: number; label: string } => {
    const c = (coin ?? 'nadlik').toLowerCase()
    if (c === 'nador') return { mult: 0.01, label: t('market.coins.nador') }
    if (c === 'nadocoin') return { mult: 0.01, label: t('market.coins.nadocoin') }
    return { mult: 1, label: t('market.coins.nadlik') }
  }

  const slotLabel = (slot: string) => {
    const key = `market.slots.${slot}` as const
    const translated = t(key)
    return translated === key ? slot : translated
  }

  const cached = getNadoMarketSession()
  const [items, setItems] = useState<Item[]>(() => cached?.items ?? [])
  const [me, setMe] = useState<MeState | null>(() => cached?.me ?? null)
  const [loading, setLoading] = useState(() => !cached)
  const [err, setErr] = useState('')
  const [busy, setBusy] = useState<string | null>(null)
  const [mood, setMood] = useState<'idle' | 'happy' | 'like' | 'showoff'>('idle')
  const [previewEquipped, setPreviewEquipped] = useState<GameEquipped>({})

  const load = async () => {
    setErr('')
    try {
      const [it, m] = await Promise.all([
        api.get<Item[]>('/v1/nado-market/items'),
        api.get<MeState>('/v1/nado-market/me'),
      ])
      const coin = m?.preferred_coin
      const { mult, label } = coinMultiplier(coin)
      const mapped = (Array.isArray(it) ? it : []).map((row) => ({
        ...row,
        price_display: Math.max(1, Math.round((row.price_nadliks ?? 0) * mult)),
        coin_label: label,
      }))
      setItems(mapped)
      setMe(m ?? null)
      if (m) setNadoMarketSession(mapped, m)
      if (m?.equipped && Object.keys(m.equipped).length > 0) setMood('like')
    } catch (e) {
      setErr(e instanceof Error ? e.message : t('market.loadFail'))
    } finally {
      setLoading(false)
    }
  }

  useEffect(() => {
    void load()
    // eslint-disable-next-line react-hooks/exhaustive-deps -- load on mount
  }, [])

  const owned = (id: string) => me?.owned_item_ids?.includes(id)
  const equippedId = (slot: string) => me?.equipped?.[slot]?.item_id
  const mascotKey = ((me?.child_mascot ?? 'fox') + '').trim().toLowerCase() || 'fox'

  useEffect(() => {
    if (!mascotKey) return
    warmupHeroBase(mascotKey)
    if (items.length) {
      const codes = items
        .filter((it) => {
          const im = (it.mascot ?? '').trim().toLowerCase()
          return !im || im === 'all' || im === mascotKey
        })
        .map((it) => it.code)
      if (codes.length) warmupHeroAssets(mascotKey, codes, 'low')
    }
    return () => {
      cancelAccessoryHeroGlbLoads(mascotKey)
      releaseAccessoryGlbs(mascotKey)
    }
  }, [mascotKey, items])

  const displayEquipped = useMemo(
    () => mergeEquippedForDisplay(me?.equipped, previewEquipped),
    [me?.equipped, previewEquipped],
  )

  const leaveMarket = () => {
    cancelAccessoryHeroGlbLoads(mascotKey)
    releaseAccessoryGlbs(mascotKey)
    navigate('/app/child')
  }

  const isPreviewing = (item: Item) => previewEquipped[item.slot]?.item_id === item.id

  const tryOn = (item: Item) => {
    const im = (item?.mascot ?? '').trim().toLowerCase()
    if (im && im !== 'all' && im !== mascotKey) {
      setErr(t('market.wrongHero'))
      return
    }
    const nextPreview = { ...previewEquipped }
    if (previewEquipped[item.slot]?.item_id === item.id) {
      delete nextPreview[item.slot]
    } else {
      nextPreview[item.slot] = {
        item_id: item.id,
        name: item.name,
        slot: item.slot,
        code: item.code,
      }
      // Сразу стартуем high-priority загрузку до setState — первый клик не «промахивается».
      warmupHeroAccessory(mascotKey, item.code)
    }
    setPreviewEquipped(nextPreview)
    setMood('like')
  }

  const buy = async (item: Item) => {
    setBusy(item.id)
    try {
      await api.post(`/v1/nado-market/purchase/${item.id}`, {})
      await api.post('/v1/nado-market/equip', { slot: item.slot, item_id: item.id })
      setPreviewEquipped((prev) => {
        const next = { ...prev }
        delete next[item.slot]
        return next
      })
      await load()
      setMood('like')
    } catch (e) {
      setErr(e instanceof Error ? e.message : t('market.error'))
    } finally {
      setBusy(null)
    }
  }

  const toggleEquip = async (item: Item) => {
    const cur = equippedId(item.slot)
    setBusy(item.id)
    try {
      if (cur === item.id) {
        await api.post('/v1/nado-market/equip', { slot: item.slot, item_id: null })
        setMood(Object.keys(me?.equipped ?? {}).length > 1 ? 'like' : 'idle')
      } else {
        await api.post('/v1/nado-market/equip', { slot: item.slot, item_id: item.id })
        setMood('like')
      }
      await load()
    } catch (e) {
      setErr(e instanceof Error ? e.message : t('market.error'))
    } finally {
      setBusy(null)
    }
  }

  const hasPreview = Object.keys(previewEquipped).length > 0

  if (loading && !me) {
    return (
      <div className="py-16 flex justify-center">
        <Spinner />
      </div>
    )
  }

  if (!me?.child_features_enabled) {
    return (
      <div className="px-container-padding pt-4 pb-10 max-w-md mx-auto">
        <p className="text-sm text-on-surface-variant">{t('market.ageRestricted')}</p>
      </div>
    )
  }

  const mascot = me.child_mascot ?? 'fox'
  const visibleItems = (items ?? []).filter((it) => {
    const im = (it?.mascot ?? '').trim().toLowerCase()
    return !im || im === 'all' || im === mascotKey
  })

  return (
    <div className="px-container-padding pt-4 pb-24 max-w-2xl mx-auto space-y-md">
      <div className="flex items-center justify-between">
        <button
          type="button"
          onClick={leaveMarket}
          className="text-primary font-bold text-sm flex items-center gap-1"
        >
          <Icon name="arrow_back" size={20} />
          {t('market.back')}
        </button>
        <div className="flex items-center gap-1.5 glass-panel rounded-full px-3 py-1.5">
          <Coin3DIcon coinId={me.preferred_coin} sizeClassName="w-5 h-5" />
          <span className="text-sm font-bold text-secondary">
            {(me.nadlik_balance ?? 0).toLocaleString('ru-RU')}
          </span>
        </div>
      </div>

      <h1 className="headline text-h1 font-extrabold text-on-surface text-center">{t('market.title')}</h1>
      <p className="text-xs text-center text-on-surface-variant">
        {t('market.subtitle')}
      </p>

      <NadoMarketHeroStage mascot={mascot} equipped={displayEquipped} mood={mood} />

      {hasPreview && (
        <p className="text-[10px] text-center text-secondary font-semibold">
          {t('market.previewHint')}
        </p>
      )}

      {err && <p className="text-sm text-red-400 text-center">{err}</p>}

      {visibleItems.length === 0 ? (
        <p className="text-center text-sm text-on-surface-variant">{t('market.empty')}</p>
      ) : (
        <div className="grid grid-cols-2 gap-3">
          {visibleItems.map((item) => {
            const isEquipped = equippedId(item.slot) === item.id
            const previewOn = isPreviewing(item)
            const canBuy = (me.nadlik_balance ?? 0) >= (item.price_nadliks ?? 0)

            return (
              <article
                key={item.id}
                className={`glass-panel rounded-card p-3 flex flex-col gap-2 ${
                  isEquipped || previewOn ? 'ring-2 ring-secondary/50' : ''
                }`}
              >
                <div className="h-28 rounded-xl bg-surface-container-highest overflow-hidden border border-white/10 relative">
                  <img
                    src={heroMarketPreviewPathForMascot(mascotKey, item.code)}
                    alt={item.name}
                    className="w-full h-full object-cover object-center"
                  />
                  <div className="absolute inset-0 bg-gradient-to-t from-background/70 to-transparent pointer-events-none" />
                  {previewOn && !owned(item.id) && (
                    <span className="absolute top-2 right-2 text-[9px] font-bold uppercase tracking-wide bg-secondary text-background px-2 py-0.5 rounded-full">
                      {t('market.previewBadge')}
                    </span>
                  )}
                </div>
                <div>
                  <h2 className="font-bold text-sm text-on-surface leading-tight">{item.name}</h2>
                  <p className="text-[10px] text-on-surface-variant mt-0.5">{t('market.slot', { slot: slotLabel(item.slot) })}</p>
                  <p className="text-xs font-bold text-tertiary-container flex items-center gap-1 mt-1">
                    <Coin3DIcon coinId={me.preferred_coin} sizeClassName="w-3.5 h-3.5" />
                    {item.price_display ?? item.price_nadliks} {item.coin_label ?? t('market.coins.nadlik')}
                  </p>
                </div>
                {!owned(item.id) ? (
                  <div className="flex flex-col gap-1.5">
                    <button
                      type="button"
                      disabled={busy === item.id}
                      onClick={() => tryOn(item)}
                      className={`w-full rounded-xl py-2 text-xs font-bold border ${
                        previewOn
                          ? 'bg-secondary/20 border-secondary text-secondary'
                          : 'border-white/20 text-on-surface'
                      }`}
                    >
                      {previewOn ? t('market.removeTryOn') : t('market.tryOn')}
                    </button>
                    <GradientButton
                      variant="cta"
                      className="!py-2 !text-xs"
                      disabled={!canBuy || busy === item.id}
                      onClick={() => void buy(item)}
                    >
                      {busy === item.id ? t('market.busy') : t('market.buy')}
                    </GradientButton>
                  </div>
                ) : (
                  <button
                    type="button"
                    disabled={busy === item.id}
                    onClick={() => void toggleEquip(item)}
                    className={`w-full rounded-xl py-2 text-xs font-bold ${
                      isEquipped
                        ? 'bg-secondary text-background'
                        : 'border border-secondary/40 text-secondary'
                    }`}
                  >
                    {busy === item.id ? t('market.busy') : isEquipped ? t('market.unequip') : t('market.equip')}
                  </button>
                )}
              </article>
            )
          })}
        </div>
      )}
    </div>
  )
}
