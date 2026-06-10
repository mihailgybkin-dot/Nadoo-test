import { Link, useLocation } from 'react-router-dom'
import { findLegalDoc, legalDocViewPath, navigationReturnTo } from '../lib/legalDocs'
import type { RegistrationConsentKey, RegistrationConsents } from '../lib/legalConsents'

function LegalCheckbox({
  checked,
  onChange,
  required,
  children,
}: {
  checked: boolean
  onChange: (v: boolean) => void
  required?: boolean
  children: React.ReactNode
}) {
  return (
    <label className="flex items-start gap-3 cursor-pointer group">
      <input
        type="checkbox"
        checked={checked}
        onChange={(e) => onChange(e.target.checked)}
        className="mt-1 h-4 w-4 rounded border-white/20 accent-primary shrink-0"
        required={required}
      />
      <span className="text-xs text-on-surface-variant leading-relaxed group-hover:text-on-surface transition-colors">
        {children}
      </span>
    </label>
  )
}

function DocLink({ file, children }: { file: string; children: React.ReactNode }) {
  const location = useLocation()
  const doc = findLegalDoc(file)
  if (!doc) return <span className="text-primary underline">{children}</span>
  const returnTo = location.pathname + location.search
  return (
    <Link
      to={legalDocViewPath(doc)}
      state={{ returnTo }}
      className="text-primary underline"
      onClick={(e) => e.stopPropagation()}
    >
      {children}
    </Link>
  )
}

type Props = {
  consents: RegistrationConsents
  onChange: (key: RegistrationConsentKey, value: boolean) => void
  showAllDocsLink?: boolean
  className?: string
}

/** Обязательные и опциональные согласия при регистрации. */
export function LegalConsentBlock({
  consents,
  onChange,
  showAllDocsLink = true,
  className = '',
}: Props) {
  const location = useLocation()
  return (
    <div className={`space-y-3 pt-2 border-t border-white/10 ${className}`}>
      <p className="text-xs font-bold text-on-surface uppercase tracking-widest">Юридические согласия</p>
      <p className="text-[11px] text-on-surface-variant leading-snug">
        Для регистрации отметьте обязательные пункты. Нажмите на название документа, чтобы прочитать текст.
      </p>

      <LegalCheckbox
        checked={consents.privacyRead}
        onChange={(v) => onChange('privacyRead', v)}
        required
      >
        Ознакомлен с{' '}
        <DocLink file="01_privacy_policy.pdf">Политикой обработки персональных данных</DocLink>
      </LegalCheckbox>

      <LegalCheckbox checked={consents.pdConsent} onChange={(v) => onChange('pdConsent', v)} required>
        Даю{' '}
        <DocLink file="02_pd_consent.pdf">согласие на обработку персональных данных</DocLink> (отдельный документ)
      </LegalCheckbox>

      <LegalCheckbox checked={consents.offer} onChange={(v) => onChange('offer', v)} required>
        Принимаю <DocLink file="04_public_offer.pdf">Публичную оферту</DocLink>
      </LegalCheckbox>

      <LegalCheckbox checked={consents.rules} onChange={(v) => onChange('rules', v)} required>
        Ознакомлен с{' '}
        <DocLink file="09_listing_rules.pdf">Правилами размещения объявлений и сделок</DocLink>
      </LegalCheckbox>

      <LegalCheckbox checked={consents.marketing} onChange={(v) => onChange('marketing', v)}>
        Согласен на рекламные рассылки (необязательно)
      </LegalCheckbox>

      {showAllDocsLink && (
        <Link
          to="/app/legal"
          state={navigationReturnTo(location.pathname, location.search)}
          className="block text-[11px] text-primary text-center pt-1"
        >
          Все юридические документы →
        </Link>
      )}
    </div>
  )
}
