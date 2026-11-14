import { useCallback, useEffect, useRef, useState } from 'react'
import { Link, useLocation, useNavigate } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { api, useAuth } from '../auth'
import { useMeProfile } from '../hooks/useMeProfile'
import { usePoll } from '../hooks/usePoll'
import { pollIntervals } from '../lib/pollIntervals'
import { isChildOnboardingStepsDone, type MeProfile } from '../lib/childProfile'
import { GradientButton } from '../ui/GradientButton'
import { Icon } from '../ui/Icon'
import { Spinner } from '../ui/Spinner'

type FamilyInvite = { id: string; parent_display_name?: string }

export default function ChildOnboarding() {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const location = useLocation()
  const { logout } = useAuth()
  const { profile, loading, reloadSilent, setProfile } = useMeProfile()
  const [incoming, setIncoming] = useState<FamilyInvite[]>([])
  const [inviteBusy, setInviteBusy] = useState<string | null>(null)
  const [cabinetBusy, setCabinetBusy] = useState(false)
  const [cabinetErr, setCabinetErr] = useState('')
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
  }, pollIntervals.childOnboardingMs, true)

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

  const exitToLogin = () => {
    logout()
    navigate('/app/auth/register-request?mode=login', { replace: true })
  }

  const hasParent = !!profile?.parent_id?.trim()
  const hasHero = !!profile?.child_mascot?.trim()
  const hasCoin = !!profile?.preferred_coin?.trim()
  const hasCard = !!(profile?.wallet_card_last4?.trim() || profile?.child_payout_bound)
  const [cardBusy, setCardBusy] = useState(false)
  const [cardErr, setCardErr] = useState('')
  const step = !hasParent ? 0 : !hasHero ? 1 : !hasCoin ? 2 : !hasCard ? 3 : 4

  const bindPayoutCard = async () => {
    setCardBusy(true)
    setCardErr('')
    try {
      const res = await api.post<{ confirmation_url?: string; attached?: boolean }>('/v1/wallet/card/bind', {})
      if (res?.confirmation_url) {
        window.location.href = res.confirmation_url
        return
      }
      if (res?.attached) {
        await reloadSilent()
        return
      }
      setCardErr('Не удалось открыть привязку карты')
    } catch (e) {
      setCardErr(e instanceof Error ? e.message : 'Не удалось открыть привязку карты')
    } finally {
      setCardBusy(false)
    }
  }

  const goToCabinet = async () => {
    setCabinetBusy(true)
    setCabinetErr('')
    try {
      const fresh = await api.get<MeProfile>('/v1/users/me')
      setProfile(fresh)
      if (!isChildOnboardingStepsDone(fresh)) {
        setCabinetErr(t('child.onboarding.errIncomplete'))
        return
      }
      navigate('/app/child', { replace: true })
    } catch {
      setCabinetErr(t('child.onboarding.errOpenCabinet'))
    } finally {
      setCabinetBusy(false)
    }
  }

  if (loading && !profile) {
    return (
      <div className="flex justify-center py-20">
        <Spinner />
      </div>
    )
  }

  return (
    <div className="px-container-padding pt-6 pb-10 max-w-md mx-auto space-y-lg">
      <div className="flex items-center justify-between gap-2">
        <button
          type="button"
          onClick={() => navigate(-1)}
          className="w-10 h-10 rounded-full flex items-center justify-center text-on-surface-variant border border-outline-variant/30"
          aria-label={t('child.onboarding.backAria')}
        >
          <Icon name="arrow_back" size={22} />
        </button>
        <div className="flex gap-2">
          <Link
            to="/app/auth/register-request?mode=login"
            onClick={() => logout()}
            className="px-3 py-1.5 rounded-lg text-xs font-semibold border border-outline-variant/40 text-on-surface-variant"
          >
            {t('child.onboarding.login')}
          </Link>
          <button
            type="button"
            onClick={exitToLogin}
            className="px-3 py-1.5 rounded-lg text-xs font-semibold border border-red-500/30 text-red-300"
          >
            {t('child.onboarding.logout')}
          </button>
        </div>
      </div>

      <div className="text-center space-y-2">
        <h1 className="headline text-h1 font-extrabold text-on-surface">{t('child.onboarding.welcome')}</h1>
        <p className="text-sm text-on-surface-variant">{t('child.onboarding.subtitle')}</p>
      </div>

      <div className="flex justify-center gap-2">
        {[0, 1, 2, 3].map((i) => (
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
            {t('child.onboarding.step1Title')}
          </h2>
          <p className="text-sm text-on-surface-variant">{t('child.onboarding.step1Hint')}</p>
          {profile?.child_public_id && (
            <div className="rounded-xl bg-primary/10 border border-primary/30 py-4 text-center">
              <span className="font-mono text-xl font-black text-secondary tracking-widest">
                {profile.child_public_id}
              </span>
            </div>
          )}
          {incoming.length > 0 ? (
            <div className="space-y-2">
              <p className="text-xs text-on-surface-variant">{t('child.onboarding.inviteFrom')}</p>
              {incoming.map((inv) => (
                <GradientButton
                  key={inv.id}
                  variant="cta"
                  fullWidth
                  disabled={inviteBusy === inv.id}
                  onClick={() => void acceptInvite(inv.id)}
                >
                  {inviteBusy === inv.id
                    ? t('child.onboarding.accepting')
                    : t('child.onboarding.acceptInvite', {
                        name: inv.parent_display_name || t('child.onboarding.parentFallback'),
                      })}
                </GradientButton>
              ))}
            </div>
          ) : (
            <p className="text-xs text-center text-on-surface-variant animate-pulse">
              {t('child.onboarding.waitingParent')}
            </p>
          )}
          <p className="text-xs text-center text-on-surface-variant">{t('child.onboarding.progressSaved')}</p>
        </section>
      )}

      {step === 1 && (
        <section className="glass-panel rounded-card p-md space-y-4 text-center">
          <h2 className="headline text-lg font-bold text-on-surface">{t('child.onboarding.step2Title')}</h2>
          <GradientButton
            variant="cta"
            fullWidth
            onClick={() => navigate('/app/hero?onboarding=1', { state: { refresh: true } })}
          >
            {t('child.onboarding.chooseHero')}
          </GradientButton>
        </section>
      )}

      {step === 2 && (
        <section className="glass-panel rounded-card p-md space-y-4 text-center">
          <h2 className="headline text-lg font-bold text-on-surface">{t('child.onboarding.step3Title')}</h2>
          <GradientButton
            variant="cta"
            fullWidth
            onClick={() => navigate('/app/coin?onboarding=1', { state: { refresh: true } })}
          >
            {t('child.onboarding.chooseCoin')}
          </GradientButton>
        </section>
      )}

      {step === 3 && (
        <section className="glass-panel rounded-card p-md space-y-4">
          <h2 className="headline text-lg font-bold text-on-surface">Шаг 4 — карта для награды</h2>
          <p className="text-sm text-on-surface-variant leading-snug">
            Привяжи детскую карту или любую другую, в том числе карту родителя. Награда за поручения придёт на неё.
            Отдельного кошелька в кабинете нет: оплата идёт с карты и возвращается на карту.
          </p>
          <GradientButton variant="cta" fullWidth disabled={cardBusy} onClick={() => void bindPayoutCard()}>
            {cardBusy ? 'Открываем…' : 'Привязать карту'}
          </GradientButton>
          {cardErr && <p className="text-sm text-red-300">{cardErr}</p>}
        </section>
      )}

      {step === 4 && (
        <section className="glass-panel rounded-card p-md text-center space-y-4">
          <Icon name="celebration" size={48} className="text-secondary mx-auto" />
          <p className="text-on-surface font-bold">{t('child.onboarding.allReady')}</p>
          <GradientButton variant="cta" fullWidth disabled={cabinetBusy} onClick={() => void goToCabinet()}>
            {cabinetBusy ? t('child.onboarding.opening') : t('child.onboarding.toCabinet')}
          </GradientButton>
          {cabinetErr && <p className="text-sm text-red-300">{cabinetErr}</p>}
        </section>
      )}
    </div>
  )
}
