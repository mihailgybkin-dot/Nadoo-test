import { useEffect, useState } from 'react'
import { Link, useNavigate, useSearchParams } from 'react-router-dom'
import { api } from '../auth'
import { LegalDocBody } from '../components/LegalDocBody'
import { findLegalDoc, legalDocViewPath } from '../lib/legalDocs'
import { getLegalDocContent } from '../lib/legalDocContent'
import { GradientButton } from '../ui/GradientButton'
import { Icon } from '../ui/Icon'
import { Spinner } from '../ui/Spinner'

const OFFER_VERSION = '1.0'
const offerContent = getLegalDocContent('public-offer')

export default function OfferSign() {
  const navigate = useNavigate()
  const [searchParams] = useSearchParams()
  const returnTo = searchParams.get('return') || '/app/verification'
  const [version, setVersion] = useState(OFFER_VERSION)
  const [loadState, setLoadState] = useState<'loading' | 'ready'>('loading')
  const [loading, setLoading] = useState(false)
  const [message, setMessage] = useState('')
  const [success, setSuccess] = useState(false)
  const [offerAccepted, setOfferAccepted] = useState(false)

  useEffect(() => {
    let cancelled = false
    void (async () => {
      try {
        const data = await api.get<{ version?: string }>('/v1/offers/current')
        if (!cancelled && data?.version) setVersion(data.version)
      } catch {
        /* используем локальный полный текст */
      } finally {
        if (!cancelled) setLoadState('ready')
      }
    })()
    return () => {
      cancelled = true
    }
  }, [])

  const sign = async (e: React.FormEvent) => {
    e.preventDefault()
    if (!offerAccepted) return
    setLoading(true)
    setMessage('')
    setSuccess(false)
    try {
      await api.post('/v1/offers/sign', { document_version: version })
      try {
        await api.post('/v1/consents/accept', { document_type: 'public_offer', version })
      } catch {
        /* best-effort */
      }
      setMessage('Оферта подписана. Переходим к следующему шагу…')
      setSuccess(true)
      window.setTimeout(() => {
        navigate(`${returnTo}?offer_signed=1`, { replace: true })
      }, 600)
    } catch (err) {
      const msg = err instanceof Error ? err.message : 'Ошибка'
      setMessage(
        msg.includes('400') || msg.toLowerCase().includes('bad') || msg.includes('email') || msg.includes('ПДн')
          ? 'Сначала подтвердите email и примите согласие на ПДн в разделе «Верификация»'
          : msg,
      )
    } finally {
      setLoading(false)
    }
  }

  if (loadState === 'loading') {
    return (
      <div className="flex flex-col items-center justify-center py-16 gap-3">
        <Spinner size="lg" />
        <p className="text-sm text-on-surface-variant">Загружаем оферту…</p>
      </div>
    )
  }

  const offerDoc = findLegalDoc('public-offer')

  return (
    <div className="flex flex-col h-full min-h-0 bg-surface">
      <header className="shrink-0 flex items-center gap-2 px-3 py-3 border-b border-white/10">
        <button
          type="button"
          onClick={() => navigate(returnTo)}
          className="flex h-10 w-10 items-center justify-center rounded-full hover:bg-surface-container-high"
          aria-label="Назад"
        >
          <Icon name="arrow_back" size={22} />
        </button>
        <div className="flex-1 min-w-0">
          <h1 className="headline text-sm font-extrabold text-on-surface">Подписание оферты</h1>
          <p className="text-[10px] text-on-surface-variant">Версия {version}</p>
        </div>
      </header>

      <div className="flex-1 min-h-0 overflow-y-auto overscroll-contain px-5 py-4 max-w-2xl mx-auto w-full">
        <h2 className="headline text-lg font-extrabold text-on-surface mb-3">
          {offerContent?.title ?? 'Публичная оферта'}
        </h2>
        {offerContent ? (
          <LegalDocBody docId="public-offer" />
        ) : (
          <p className="text-sm text-on-surface-variant">Текст оферты временно недоступен.</p>
        )}
        {offerDoc && (
          <Link to={legalDocViewPath(offerDoc)} className="block text-center text-sm text-primary font-semibold mt-4">
            Открыть на отдельной странице →
          </Link>
        )}
      </div>

      <footer className="shrink-0 px-5 py-4 border-t border-white/10 space-y-3 max-w-2xl mx-auto w-full">
        <form onSubmit={sign} className="space-y-3">
          <label className="flex items-start gap-3 cursor-pointer">
            <input
              type="checkbox"
              checked={offerAccepted}
              onChange={(e) => setOfferAccepted(e.target.checked)}
              className="mt-1 h-4 w-4 rounded border-white/20 accent-primary shrink-0"
            />
            <span className="text-xs text-on-surface-variant leading-relaxed">
              Ознакомлен с полным текстом оферты и принимаю условия
            </span>
          </label>
          <GradientButton variant="cta" fullWidth disabled={loading || !offerAccepted} type="submit">
            {loading ? 'Подписываем…' : 'Подписать'}
          </GradientButton>
        </form>

        {message && (
          <div
            className={`rounded-xl p-3 text-sm border ${
              success
                ? 'bg-secondary/10 border-secondary/30 text-secondary'
                : 'bg-red-500/10 border-red-500/30 text-red-300'
            }`}
          >
            {message}
          </div>
        )}
      </footer>
    </div>
  )
}
