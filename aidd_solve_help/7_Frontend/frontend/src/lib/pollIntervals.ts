/** Интервалы polling (мс). Переопределяются через VITE_POLL_* при сборке. */
function envMs(name: string, fallback: number): number {
  const raw = (import.meta.env[name] as string | undefined)?.trim()
  if (!raw) return fallback
  const n = Number(raw)
  return Number.isFinite(n) && n > 0 ? n : fallback
}

export const pollIntervals = {
  chatsMs: envMs('VITE_POLL_CHATS_MS', 5000),
  dealsMs: envMs('VITE_POLL_DEALS_MS', 8000),
  listingsMs: envMs('VITE_POLL_LISTINGS_MS', 15000),
  childOnboardingMs: envMs('VITE_POLL_CHILD_ONBOARDING_MS', 4000),
  activeRentalMs: envMs('VITE_POLL_ACTIVE_RENTAL_MS', 8000),
} as const
