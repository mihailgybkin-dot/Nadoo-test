import { useCallback, useEffect, useState } from 'react'
import i18n from './index'
import {
  LANGUAGE_STORAGE_KEY,
  applyDocumentLang,
  normalizeLanguageCode,
  type AppLanguageCode,
} from './languages'

let currentLanguage: AppLanguageCode = normalizeLanguageCode(i18n.language)
const listeners = new Set<(code: AppLanguageCode) => void>()

function setLanguageGlobal(code: AppLanguageCode) {
  const next = normalizeLanguageCode(code)
  if (next === currentLanguage && i18n.language === next) return
  currentLanguage = next
  try {
    window.localStorage.setItem(LANGUAGE_STORAGE_KEY, next)
  } catch {
    /* ignore */
  }
  applyDocumentLang(next)
  void i18n.changeLanguage(next)
  listeners.forEach((fn) => fn(next))
}

if (typeof window !== 'undefined') {
  applyDocumentLang(currentLanguage)
}

/** Глобальный язык интерфейса (как useThemeMode). */
export function useAppLanguage() {
  const [language, setLocal] = useState<AppLanguageCode>(currentLanguage)

  useEffect(() => {
    const onChange = (code: AppLanguageCode) => setLocal(code)
    listeners.add(onChange)
    setLocal(currentLanguage)
    return () => {
      listeners.delete(onChange)
    }
  }, [])

  const setLanguage = useCallback((code: string) => {
    setLanguageGlobal(normalizeLanguageCode(code))
  }, [])

  return { language, setLanguage }
}

export { setLanguageGlobal as setAppLanguage }
