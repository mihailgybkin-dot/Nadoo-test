/** Пути к PNG из public/landing/screenshots (генерируются scripts/capture-landing-screenshots.mjs). */
export const landingScreenshots = {
  map: '/landing/screenshots/map.png',
  rental: '/landing/screenshots/rental.png',
  child: '/landing/screenshots/child.png',
  tasks: '/landing/screenshots/tasks.png',
  family: '/landing/screenshots/family.png',
  market: '/landing/screenshots/market.png',
} as const

export type LandingScreenshotKey = keyof typeof landingScreenshots
