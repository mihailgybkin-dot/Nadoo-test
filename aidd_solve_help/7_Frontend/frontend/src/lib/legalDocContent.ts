import content from './legalDocContent.json'

export type LegalDocContent = {
  id: string
  title: string
  paragraphs: string[]
}

const byId = new Map<string, LegalDocContent>(
  (content as LegalDocContent[]).map((item) => [item.id, item]),
)

export function getLegalDocContent(id: string | undefined): LegalDocContent | undefined {
  if (!id) return undefined
  return byId.get(id)
}

/** Заголовок раздела — короткая строка с номером (например «1. Общие положения»). */
export function isSectionHeading(paragraph: string): boolean {
  const t = paragraph.trim()
  return t.length < 80 && /^\d/.test(t) && t.includes('.') && !t.includes('  ')
}

export function formatLegalDocPlainText(content: LegalDocContent): string {
  return [content.title, '', ...content.paragraphs].join('\n\n')
}
