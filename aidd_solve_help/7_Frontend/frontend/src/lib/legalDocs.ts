export const LEGAL_BASE = '/legal'

export type LegalDoc = {
  id: string
  file: string
  title: string
  type: string
}

/**
 * Единый каталог юридических документов Nadoo.
 * Источник правды: legal/source/build_legal_pack.py (генерирует PDF и legalDocContent.json).
 * Нумерация файлов совпадает с legal/generated/file_list.txt и ConsentService на бэкенде.
 */
export const LEGAL_DOCS: LegalDoc[] = [
  { id: 'privacy', file: '01_privacy_policy.pdf', title: 'Политика обработки персональных данных', type: 'privacy_policy' },
  { id: 'pd-consent', file: '02_pd_consent.pdf', title: 'Согласие на обработку персональных данных', type: 'pd_consent' },
  { id: 'parental-consent', file: '03_parental_pd_consent.pdf', title: 'Согласие законного представителя (ПДн ребёнка)', type: 'parental_pd_consent' },
  { id: 'user-agreement', file: '04_user_agreement.pdf', title: 'Пользовательское соглашение', type: 'user_agreement' },
  { id: 'public-offer', file: '05_public_offer.pdf', title: 'Публичная оферта', type: 'public_offer' },
  { id: 'cookie', file: '06_cookie_policy.pdf', title: 'Политика использования Cookie', type: 'cookie_policy' },
  { id: 'pep-regulation', file: '07_pep_regulation.pdf', title: 'Регламент использования ПЭП', type: 'pep_regulation' },
  { id: 'pep', file: '08_pep_consent.pdf', title: 'Согласие на использование ПЭП', type: 'pep_consent' },
  { id: 'marketing-consent', file: '09_marketing_consent.pdf', title: 'Согласие на рекламные сообщения', type: 'marketing' },
  { id: 'family', file: '10_family_rules.pdf', title: 'Правила семейного сервиса и детского кабинета', type: 'family_rules' },
  { id: 'verification', file: '11_verification_rules.pdf', title: 'Порядок идентификации и верификации', type: 'verification_guide' },
  { id: 'listing-rules', file: '12_listing_rules.pdf', title: 'Правила объявлений и сделок', type: 'listing_rules' },
  { id: 'moderation', file: '13_moderation_rules.pdf', title: 'Правила модерации и блокировки', type: 'moderation_rules' },
  { id: 'prohibited-items', file: '14_prohibited_items.pdf', title: 'Политика запрещённых товаров и услуг', type: 'prohibited_items' },
  { id: 'refund-policy', file: '15_refund_policy.pdf', title: 'Политика возвратов, отмен и споров', type: 'refund_policy' },
  { id: 'deposit', file: '16_deposit_rules.pdf', title: 'Порядок работы залога, расчётов и выплат', type: 'deposit_rules' },
  { id: 'tariffs', file: '17_tariffs.pdf', title: 'Тарифы, лимиты и комиссии', type: 'tariffs' },
  { id: 'subscription', file: '18_subscription_terms.pdf', title: 'Условия подписки Nadoo (199 ₽/мес)', type: 'subscription_terms' },
  { id: 'yookassa', file: '19_yookassa_terms.pdf', title: 'Условия оплаты через платёжного партнёра', type: 'yookassa_terms' },
  { id: 'payment-security', file: '23_payment_security_policy.pdf', title: 'Политика безопасности платежей', type: 'payment_security_policy' },
  { id: 'rental-contract', file: '20_rental_contract_template.pdf', title: 'Типовой договор аренды', type: 'rental_contract_template' },
  { id: 'task-contract', file: '21_task_contract_template.pdf', title: 'Типовой договор выполнения задания', type: 'task_contract_template' },
  { id: 'offline-safety', file: '22_offline_safety_rules.pdf', title: 'Правила безопасности offline-сделок', type: 'offline_safety_rules' },
]

/** Документы, актуальные для детского кабинета (<14 лет). */
export const CHILD_LEGAL_DOC_IDS = [
  'privacy',
  'pd-consent',
  'parental-consent',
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
