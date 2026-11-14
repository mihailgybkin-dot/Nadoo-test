/** Языки интерфейса — целевой набор регионов (кабинет). */
export const APP_LANGUAGES = [
  { code: 'ru', label: 'Русский', flag: '🇷🇺', htmlLang: 'ru' },
  { code: 'be', label: 'Беларуская', flag: '🇧🇾', htmlLang: 'be' },
  { code: 'ky', label: 'Кыргызча', flag: '🇰🇬', htmlLang: 'ky' },
  { code: 'kk', label: 'Қазақша', flag: '🇰🇿', htmlLang: 'kk' },
] as const

export type AppLanguageCode = (typeof APP_LANGUAGES)[number]['code']

export const DEFAULT_LANGUAGE: AppLanguageCode = 'ru'

export const LANGUAGE_STORAGE_KEY = 'profile_language'

const LEGACY_CODES: Record<string, AppLanguageCode> = { kz: 'kk', kg: 'ky' }

export function normalizeLanguageCode(raw: string | null | undefined): AppLanguageCode {
  if (!raw) return DEFAULT_LANGUAGE
  const remapped = LEGACY_CODES[raw] ?? raw
  return APP_LANGUAGES.some((l) => l.code === remapped)
    ? (remapped as AppLanguageCode)
    : DEFAULT_LANGUAGE
}

export function htmlLangFor(code: AppLanguageCode): string {
  return APP_LANGUAGES.find((l) => l.code === code)?.htmlLang ?? 'ru'
}

export function applyDocumentLang(code: AppLanguageCode) {
  if (typeof document === 'undefined') return
  document.documentElement.lang = htmlLangFor(code)
}
