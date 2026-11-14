import { useNavigate, useParams, useLocation } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { findLegalDoc } from '../lib/legalDocs'
import { getLegalDocContent } from '../lib/legalDocContent'
import { LegalDocBody } from '../components/LegalDocBody'
import { Icon } from '../ui/Icon'

type Props = {
  backTo?: string
  backLabel?: string
}

export default function LegalDocumentView({
  backTo = '/app/legal',
  backLabel,
}: Props) {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const location = useLocation()
  const { docId } = useParams<{ docId: string }>()
  const doc = findLegalDoc(docId)
  const content = getLegalDocContent(doc?.id)

  const navState = location.state as { returnTo?: string; childMode?: boolean } | null
  const stateReturnTo = navState?.returnTo
  const childMode = navState?.childMode === true
  const effectiveBackTo = stateReturnTo ?? backTo
  const defaultBack = backLabel ?? t('legalUi.backToList')
  const effectiveBackLabel = stateReturnTo ? t('legalUi.backToRegistration') : defaultBack

  const goBack = () => {
    if (childMode && effectiveBackTo.replace(/\?.*$/, '') === '/app/legal') {
      navigate('/app/legal', { state: { childMode: true, returnTo: '/app/profile' } })
      return
    }
    navigate(effectiveBackTo)
  }

  const close = () => {
    if (window.history.length > 1) {
      navigate(-1)
    } else {
      goBack()
    }
  }

  if (!doc || !content) {
    return (
      <div className="px-5 pt-4 pb-10 max-w-md mx-auto space-y-md">
        <p className="text-sm text-red-300">{t('legalUi.docNotFound')}</p>
        <button type="button" onClick={goBack} className="text-sm text-primary font-semibold">
          {effectiveBackLabel}
        </button>
      </div>
    )
  }

  return (
    <div className="flex flex-col h-full min-h-0 bg-surface">
      <header className="sticky top-0 z-20 flex items-center gap-2 px-3 py-3 border-b border-white/10 bg-surface/95 backdrop-blur-md">
        <button
          type="button"
          onClick={goBack}
          className="flex h-10 w-10 items-center justify-center rounded-full hover:bg-surface-container-high transition-colors"
          aria-label={t('legalUi.backAria')}
        >
          <Icon name="arrow_back" size={22} />
        </button>
        <div className="flex-1 min-w-0">
          <h1 className="headline text-sm font-extrabold text-on-surface truncate">{doc.title}</h1>
          <p className="text-[10px] text-on-surface-variant">{t('legalUi.docVersion')}</p>
        </div>
        <button
          type="button"
          onClick={close}
          className="flex h-10 w-10 items-center justify-center rounded-full hover:bg-surface-container-high transition-colors"
          aria-label={t('legalUi.closeAria')}
        >
          <Icon name="close" size={22} />
        </button>
      </header>

      <article className="flex-1 min-h-0 overflow-y-auto overscroll-contain px-5 py-5 max-w-2xl mx-auto w-full">
        <h2 className="headline text-xl font-extrabold text-on-surface mb-4 leading-snug">{content.title}</h2>
        <LegalDocBody docId={doc.id} />
      </article>

      <footer className="sticky bottom-0 px-5 py-4 border-t border-white/10 bg-surface/95 backdrop-blur-md flex gap-3 max-w-2xl mx-auto w-full">
        <button
          type="button"
          onClick={goBack}
          className="flex-1 py-3 rounded-xl text-sm font-bold text-on-surface bg-surface-container-highest hover:bg-surface-container-high transition-colors"
        >
          ← {effectiveBackLabel}
        </button>
        <button
          type="button"
          onClick={close}
          className="flex-1 py-3 rounded-xl text-sm font-bold text-on-primary bg-primary hover:opacity-90 transition-opacity"
        >
          {t('legalUi.close')}
        </button>
      </footer>
    </div>
  )
}
