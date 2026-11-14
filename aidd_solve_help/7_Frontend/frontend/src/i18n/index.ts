import i18n from 'i18next'
import { initReactI18next } from 'react-i18next'
import {
  DEFAULT_LANGUAGE,
  LANGUAGE_STORAGE_KEY,
  applyDocumentLang,
  normalizeLanguageCode,
  type AppLanguageCode,
} from './languages'
import ru from './locales/ru'
import be from './locales/be'
import ky from './locales/ky'
import kk from './locales/kk'
import { authMessages } from './locales/modules/auth'
import { walletMessages } from './locales/modules/wallet'
import { legalMessages } from './locales/modules/legal'
import { marketplaceMessages } from './locales/modules/marketplace'
import { familyChildMessages } from './locales/modules/familyChild'
import { adminMessages } from './locales/modules/admin'
import { chatMessages } from './locales/modules/chat'

function readStoredLanguage(): AppLanguageCode {
  if (typeof window === 'undefined') return DEFAULT_LANGUAGE
  try {
    return normalizeLanguageCode(window.localStorage.getItem(LANGUAGE_STORAGE_KEY))
  } catch {
    return DEFAULT_LANGUAGE
  }
}

function deepMerge<T extends Record<string, unknown>>(base: T, extra: Record<string, unknown>): T {
  const out: Record<string, unknown> = { ...base }
  for (const key of Object.keys(extra)) {
    const bv = out[key]
    const ev = extra[key]
    if (
      ev &&
      typeof ev === 'object' &&
      !Array.isArray(ev) &&
      bv &&
      typeof bv === 'object' &&
      !Array.isArray(bv)
    ) {
      out[key] = deepMerge(bv as Record<string, unknown>, ev as Record<string, unknown>)
    } else {
      out[key] = ev
    }
  }
  return out as T
}

function withModules(base: Record<string, unknown>, lang: 'ru' | 'be' | 'ky' | 'kk') {
  let out = base
  // auth / wallet / legal хранят плоские ключи — обязательно под namespace,
  // иначе wallet.profile (строка) затирает весь объект profile из ru.ts.
  for (const mod of [
    { auth: authMessages[lang] },
    { wallet: walletMessages[lang] },
    { legal: legalMessages[lang] },
    marketplaceMessages[lang],
    familyChildMessages[lang],
    adminMessages[lang],
    chatMessages[lang],
  ]) {
    out = deepMerge(out, mod as unknown as Record<string, unknown>)
  }
  return out
}

/** Если во втором языке нет фразы — берём русскую, а не сырой ключ вроде rental.bookingHeading. */
function fillMissingFromFallback(
  target: Record<string, unknown>,
  fallback: Record<string, unknown>,
): Record<string, unknown> {
  const out: Record<string, unknown> = { ...target }
  for (const key of Object.keys(fallback)) {
    const fv = fallback[key]
    const tv = out[key]
    if (fv && typeof fv === 'object' && !Array.isArray(fv)) {
      out[key] = fillMissingFromFallback(
        tv && typeof tv === 'object' && !Array.isArray(tv) ? (tv as Record<string, unknown>) : {},
        fv as Record<string, unknown>,
      )
    } else if (typeof fv === 'string' && (typeof tv !== 'string' || tv.length === 0)) {
      out[key] = fv
    }
  }
  return out
}

function humanizeMissingKey(key: string): string {
  const last = key.includes('.') ? (key.split('.').pop() ?? key) : key
  const spaced = last.replace(/([a-zа-я])([A-ZА-Я])/g, '$1 $2').replace(/[_\-]+/g, ' ')
  return spaced.charAt(0).toUpperCase() + spaced.slice(1)
}

const ruTranslation = withModules(ru as unknown as Record<string, unknown>, 'ru')
const initialLng = readStoredLanguage()

void i18n.use(initReactI18next).init({
  resources: {
    ru: { translation: ruTranslation },
    be: { translation: fillMissingFromFallback(withModules(be as unknown as Record<string, unknown>, 'be'), ruTranslation) },
    ky: { translation: fillMissingFromFallback(withModules(ky as unknown as Record<string, unknown>, 'ky'), ruTranslation) },
    kk: { translation: fillMissingFromFallback(withModules(kk as unknown as Record<string, unknown>, 'kk'), ruTranslation) },
  },
  lng: initialLng,
  fallbackLng: DEFAULT_LANGUAGE,
  interpolation: { escapeValue: false },
  returnNull: false,
  parseMissingKeyHandler: humanizeMissingKey,
  saveMissing: false,
})

applyDocumentLang(initialLng)

i18n.on('languageChanged', (lng) => {
  applyDocumentLang(normalizeLanguageCode(lng))
})

export default i18n
