/**
 * Политика показа VK ID (чтобы не дублировать кнопки на одном экране):
 *
 * 1. /app/auth/* — одна встроенная чёрная кнопка OneTap в форме (вход и регистрация).
 * 2. Главная карта /app (гость) — опциональная плавающая «шторка» FloatingOneTap.
 * 3. Остальные экраны — без VK-виджетов (вход через шапку / профиль → auth).
 */

export function isVkidInlineAuthRoute(pathname: string): boolean {
  return pathname.startsWith('/app/auth/')
}

/** Плавающая шторка VK ID — только гость на карте, не на формах входа. */
export function shouldShowVkidFloating(pathname: string): boolean {
  if (isVkidInlineAuthRoute(pathname)) return false
  if (pathname.startsWith('/app/legal') || pathname.startsWith('/legal')) return false
  if (pathname.startsWith('/app/offers/sign')) return false
  if (pathname.startsWith('/app/child/onboarding')) return false
  return pathname === '/app' || pathname === '/app/'
}
