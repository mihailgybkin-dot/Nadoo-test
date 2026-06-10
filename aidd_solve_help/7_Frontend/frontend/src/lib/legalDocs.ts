export const LEGAL_BASE = '/legal'



export type LegalDoc = {

  id: string

  file: string

  title: string

  type: string

}



export const LEGAL_DOCS: LegalDoc[] = [

  { id: 'privacy', file: '01_privacy_policy.pdf', title: 'Политика обработки ПДн', type: 'privacy_policy' },

  { id: 'pd-consent', file: '02_pd_consent.pdf', title: 'Согласие на обработку ПДн', type: 'pd_consent' },

  { id: 'user-agreement', file: '03_user_agreement.pdf', title: 'Пользовательское соглашение', type: 'user_agreement' },

  { id: 'public-offer', file: '04_public_offer.pdf', title: 'Публичная оферта', type: 'public_offer' },

  { id: 'cookie', file: '05_cookie_policy.pdf', title: 'Политика cookie', type: 'cookie_policy' },

  { id: 'pep', file: '06_pep_consent.pdf', title: 'Согласие на ПЭП', type: 'pep_consent' },

  { id: 'family', file: '07_family_rules.pdf', title: 'Правила семейного сервиса', type: 'family_rules' },

  { id: 'verification', file: '08_verification_guide.pdf', title: 'Порядок верификации', type: 'verification_guide' },

  { id: 'listing-rules', file: '09_listing_rules.pdf', title: 'Правила объявлений и сделок', type: 'listing_rules' },

  { id: 'subscription', file: '10_subscription_terms.pdf', title: 'Условия подписки', type: 'subscription_terms' },

  { id: 'tariffs', file: '11_tariffs.pdf', title: 'Тарифы и лимиты', type: 'tariffs' },

  { id: 'yookassa', file: '12_yookassa_terms.pdf', title: 'Условия оплаты ЮKassa', type: 'yookassa_terms' },

]

/** Документы, актуальные для детского кабинета (<16 лет). */
export const CHILD_LEGAL_DOC_IDS = [
  'privacy',
  'pd-consent',
  'user-agreement',
  'family',
  'cookie',
] as const

export const CHILD_LEGAL_DOCS: LegalDoc[] = LEGAL_DOCS.filter((d) =>
  (CHILD_LEGAL_DOC_IDS as readonly string[]).includes(d.id),
)

export function legalDocUrl(filename: string): string {
  return `${LEGAL_BASE}/${encodeURIComponent(filename)}`

}



export function legalDocViewPath(doc: LegalDoc, base = '/app/legal'): string {
  return `${base}/${doc.id}`
}

export function legalListPath(base = '/app/legal'): string {
  return base
}

export function navigationReturnTo(pathname: string, search = ''): { returnTo: string } {
  return { returnTo: `${pathname}${search}` }
}



export function findLegalDoc(idOrFile: string | undefined): LegalDoc | undefined {

  if (!idOrFile) return undefined

  return LEGAL_DOCS.find((d) => d.id === idOrFile || d.file === idOrFile)

}


