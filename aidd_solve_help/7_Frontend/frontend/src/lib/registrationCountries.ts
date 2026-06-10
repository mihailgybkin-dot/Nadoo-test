export type RegistrationCountry = {
  id: string
  name: string
  dial: string
}

/** Страны и телефонные коды для регистрации (расширяйте по мере необходимости). */
export const REGISTRATION_COUNTRIES: RegistrationCountry[] = [
  { id: 'RU', name: 'Россия', dial: '+7' },
  { id: 'KG', name: 'Кыргызстан', dial: '+996' },
]

export function getCountryById(id: string): RegistrationCountry | undefined {
  return REGISTRATION_COUNTRIES.find((c) => c.id === id)
}

/** Только цифры национальной части (без кода страны). */
export function digitsOnly(s: string): string {
  return s.replace(/\D/g, '')
}

/**
 * Разбор уже введённого E.164-подобного номера в страну и национальную часть.
 */
export function parsePhoneToCountryAndNational(phone: string): { countryId: string; national: string } {
  const trimmed = phone.trim().replace(/\s/g, '')
  if (trimmed.startsWith('+996')) {
    return { countryId: 'KG', national: digitsOnly(trimmed.slice(4)) }
  }
  if (trimmed.startsWith('+7')) {
    return { countryId: 'RU', national: digitsOnly(trimmed.slice(2)) }
  }
  if (trimmed.startsWith('8') && digitsOnly(trimmed).length >= 10) {
    const d = digitsOnly(trimmed)
    return { countryId: 'RU', national: d.startsWith('8') ? d.slice(1) : d }
  }
  const d = digitsOnly(trimmed)
  if (d.length === 0) return { countryId: 'RU', national: '' }
  return { countryId: 'RU', national: d }
}

export function buildFullPhone(countryId: string, nationalDigits: string): string {
  const c = getCountryById(countryId)
  const dial = c?.dial ?? '+7'
  return `${dial}${nationalDigits}`
}
