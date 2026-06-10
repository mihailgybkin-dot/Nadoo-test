import { useCallback, useEffect, useRef, useState } from 'react'
import { useLocation, useNavigate } from 'react-router-dom'
import { api } from '../auth'
import { useMeProfile } from '../hooks/useMeProfile'
import { usePoll } from '../hooks/usePoll'
import { GradientButton } from '../ui/GradientButton'
import { Icon } from '../ui/Icon'
import { Spinner } from '../ui/Spinner'

type FamilyInvite = { id: string; parent_display_name?: string }

export default function ChildOnboarding() {
  const navigate = useNavigate()
  const location = useLocation()
  const { profile, loading, reloadSilent } = useMeProfile()
  const [incoming, setIncoming] = useState<FamilyInvite[]>([])
  const [inviteBusy, setInviteBusy] = useState<string | null>(null)
  const initialLoad = useRef(true)

  const loadInvites = useCallback(() => {
    api
      .get<FamilyInvite[]>('/v1/family/invitations/incoming')
      .then((r) => setIncoming(Array.isArray(r) ? r : []))
      .catch(() => setIncoming([]))
  }, [])

  useEffect(() => {
    loadInvites()
  }, [loadInvites])

  usePoll(() => {
    loadInvites()
    if (!profile?.parent_id?.trim()) {
      void reloadSilent()
    }
  }, 4000, true)

  useEffect(() => {
    if (location.state && (location.state as { refresh?: boolean }).refresh) {
      void reloadSilent()
    }
  }, [location.state, reloadSilent])

  useEffect(() => {
    if (initialLoad.current && !loading) {
      initialLoad.current = false
    }
  }, [loading])

  const acceptInvite = async (id: string) => {
    setInviteBusy(id)
    try {
      await api.post(`/v1/family/invitations/${id}/accept`, {})
      await reloadSilent()
      loadInvites()
    } finally {
      setInviteBusy(null)
    }
  }

  const hasParent = !!profile?.parent_id?.trim()
  const hasHero = !!profile?.child_mascot?.trim()
  const hasCoin = !!profile?.preferred_coin?.trim()
  const step = !hasParent ? 0 : !hasHero ? 1 : !hasCoin ? 2 : 3

  if (loading && !profile) {
    return (
      <div className="flex justify-center py-20">
        <Spinner />
      </div>
    )
  }

  return (
    <div className="px-container-padding pt-6 pb-10 max-w-md mx-auto space-y-lg">
      <div className="text-center space-y-2">
        <h1 className="headline text-h1 font-extrabold text-on-surface">Добро пожаловать!</h1>
        <p className="text-sm text-on-surface-variant">Настроим твой детский кабинет за пару шагов</p>
      </div>

      <div className="flex justify-center gap-2">
        {[0, 1, 2].map((i) => (
          <div
            key={i}
            className={`h-2 rounded-full transition-all duration-300 ${
              step === i ? 'w-8 bg-primary' : step > i ? 'w-2 bg-primary/60' : 'w-2 bg-outline-variant/40'
            }`}
          />
        ))}
      </div>

      {step === 0 && (
        <section className="glass-panel rounded-card p-md space-y-4">
          <h2 className="headline text-lg font-bold text-on-surface flex items-center gap-2">
            <Icon name="family_restroom" size={22} className="text-primary" />
            Шаг 1 — родитель
          </h2>
          <p className="text-sm text-on-surface-variant">
            Попроси маму или папу открыть «Семейный кабинет» → «Добавить» и ввести твой детский ID:
          </p>
          {profile?.child_public_id && (
            <div className="rounded-xl bg-primary/10 border border-primary/30 py-4 text-center">
              <span className="font-mono text-xl font-black text-secondary tracking-widest">
                {profile.child_public_id}
              </span>
            </div>
          )}
          {incoming.length > 0 ? (
            <div className="space-y-2">
              <p className="text-xs text-on-surface-variant">Приглашение от родителя:</p>
              {incoming.map((inv) => (
                <GradientButton
                  key={inv.id}
                  variant="cta"
                  fullWidth
                  disabled={inviteBusy === inv.id}
                  onClick={() => void acceptInvite(inv.id)}
                >
                  {inviteBusy === inv.id ? 'Принимаем…' : `Принять — ${inv.parent_display_name || 'родитель'}`}
                </GradientButton>
              ))}
            </div>
          ) : (
            <p className="text-xs text-center text-on-surface-variant animate-pulse">Ждём родителя… (обновляется автоматически)</p>
          )}
        </section>
      )}

      {step === 1 && (
        <section className="glass-panel rounded-card p-md space-y-4 text-center">
          <h2 className="headline text-lg font-bold text-on-surface">Шаг 2 — выбери героя</h2>
          <GradientButton
            variant="cta"
            fullWidth
            onClick={() => navigate('/app/hero?onboarding=1', { state: { refresh: true } })}
          >
            Выбрать героя
          </GradientButton>
        </section>
      )}

      {step === 2 && (
        <section className="glass-panel rounded-card p-md space-y-4 text-center">
          <h2 className="headline text-lg font-bold text-on-surface">Шаг 3 — монетка</h2>
          <GradientButton
            variant="cta"
            fullWidth
            onClick={() => navigate('/app/coin?onboarding=1', { state: { refresh: true } })}
          >
            Выбрать монетку
          </GradientButton>
        </section>
      )}

      {step === 3 && (
        <section className="glass-panel rounded-card p-md text-center space-y-4">
          <Icon name="celebration" size={48} className="text-secondary mx-auto" />
          <p className="text-on-surface font-bold">Всё готово!</p>
          <GradientButton variant="cta" fullWidth onClick={() => navigate('/app/child', { replace: true })}>
            В кабинет
          </GradientButton>
        </section>
      )}
    </div>
  )
}
