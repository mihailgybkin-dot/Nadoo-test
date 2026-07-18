import { api } from '../auth'

export const DOC_VERSION = '1.0'

export type RegistrationConsentKey = 'privacyRead' | 'pdConsent' | 'offer' | 'rules' | 'marketing'

export type RegistrationConsents = Record<RegistrationConsentKey, boolean>

export const EMPTY_REGISTRATION_CONSENTS: RegistrationConsents = {
  privacyRead: false,
  pdConsent: false,
  offer: false,
  rules: false,
  marketing: false,
}

export function registrationConsentsRequiredOk(consents: RegistrationConsents, isChild = false): boolean {
  if (isChild) {
    return consents.privacyRead
  }
  return consents.privacyRead && consents.pdConsent && consents.offer && consents.rules
}

export function registrationConsentsPayload(consents: RegistrationConsents) {
  return {
    privacy_read: consents.privacyRead,
    pd_consent: consents.pdConsent,
    offer: consents.offer,
    rules: consents.rules,
    marketing: consents.marketing,
  }
}

/** @deprecated Согласия фиксируются на бэкенде при register-confirm. */
export async function postRegistrationConsents(consents: RegistrationConsents): Promise<void> {
  const items: { document_type: string; version: string }[] = [
    { document_type: 'privacy_policy', version: DOC_VERSION },
    { document_type: 'pd_consent', version: DOC_VERSION },
    { document_type: 'public_offer', version: DOC_VERSION },
    { document_type: 'listing_rules', version: DOC_VERSION },
  ]
  if (consents.marketing) {
    items.push({ document_type: 'marketing', version: DOC_VERSION })
  }
  for (const item of items) {
    await api.post('/v1/consents/accept', item)
  }
}

export type ParentalConsents = {
  parentalPd: boolean
  familyRules: boolean
  offer: boolean
  rules: boolean
}

export const EMPTY_PARENTAL_CONSENTS: ParentalConsents = {
  parentalPd: false,
  familyRules: false,
  offer: false,
  rules: false,
}

export function parentalConsentsRequiredOk(consents: ParentalConsents): boolean {
  return consents.parentalPd && consents.familyRules && consents.offer && consents.rules
}
