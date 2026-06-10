import { getLegalDocContent, isSectionHeading } from '../lib/legalDocContent'

type Props = {
  docId: string
  className?: string
}

export function LegalDocBody({ docId, className = '' }: Props) {
  const content = getLegalDocContent(docId)
  if (!content) return null

  return (
    <div className={`space-y-3 text-sm text-on-surface-variant leading-relaxed ${className}`}>
      {content.paragraphs.map((paragraph, i) =>
        isSectionHeading(paragraph) ? (
          <h3 key={i} className="text-base font-bold text-on-surface pt-2 first:pt-0">
            {paragraph}
          </h3>
        ) : (
          <p key={i}>{paragraph}</p>
        ),
      )}
    </div>
  )
}
