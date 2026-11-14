import { Link, useLocation, useNavigate } from 'react-router-dom'
import { useTranslation } from 'react-i18next'

import { CHILD_LEGAL_DOCS, LEGAL_DOCS, legalDocViewPath } from '../lib/legalDocs'
import { Icon } from '../ui/Icon'

type Props = {
  basePath?: string
  backTo?: string
  backLabel?: string
}

export default function Legal({
  basePath = '/app/legal',
  backTo = '/app/profile',
  backLabel,
}: Props) {
  const { t } = useTranslation()
  const location = useLocation()
  const navigate = useNavigate()
  const navState = location.state as { returnTo?: string; childMode?: boolean } | null
  const stateReturnTo = navState?.returnTo
  const childMode = navState?.childMode === true
  const docs = childMode ? CHILD_LEGAL_DOCS : LEGAL_DOCS
  const effectiveBackTo = stateReturnTo ?? backTo
  const effectiveBackLabel = backLabel ?? t('legalUi.back')
  const listReturnTo = location.pathname + location.search

  const goBack = () => {
    navigate(effectiveBackTo)
  }

  const close = () => {
    if (window.history.length > 1) {
      navigate(-1)
    } else {
      navigate(effectiveBackTo)
    }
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
        <div className="flex-1 min-h-0">
          <h1 className="headline text-sm font-extrabold text-on-surface truncate">{t('legalUi.listTitle')}</h1>
          <p className="text-[10px] text-on-surface-variant">{t('legalUi.listSubtitle')}</p>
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

      <div className="flex-1 min-h-0 overflow-y-auto overscroll-contain px-5 py-5 max-w-md mx-auto w-full space-y-md">
        <div className="glass-panel rounded-xl divide-y divide-outline-variant/30 overflow-hidden">
          {docs.map((doc) => (
            <Link
              key={doc.file}
              to={legalDocViewPath(doc, basePath)}
              state={{ returnTo: listReturnTo, childMode }}
              className="flex items-center justify-between gap-3 px-4 py-3.5 hover:bg-surface-container-high/50 transition-colors"
            >
              <span className="text-sm font-medium text-on-surface">{doc.title}</span>
              <span className="material-symbols-outlined text-primary text-[20px]">description</span>
            </Link>
          ))}
        </div>

        <p className="text-xs text-on-surface-variant leading-relaxed">
          {t('legalUi.disclaimer')}{' '}
          <a href="mailto:nadoohelp@mail.ru" className="text-primary">
            nadoohelp@mail.ru
          </a>
        </p>
      </div>

      <footer className="sticky bottom-0 px-5 py-4 border-t border-white/10 bg-surface/95 backdrop-blur-md flex gap-3 max-w-md mx-auto w-full">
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
