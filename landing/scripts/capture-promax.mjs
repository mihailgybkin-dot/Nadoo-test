/**
 * Снимает экраны приложения для мокапов лендинга (iPhone 17 Pro Max: 440×956 @3x → 1320×2868).
 * Требуется запущенный Vite: npm run dev (порт 5173).
 *
 *   node scripts/capture-promax.mjs
 */
import { chromium } from 'playwright'
import { mkdir } from 'node:fs/promises'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const OUT_DIR = path.resolve(__dirname, '../assets')
const APP_BASE = (process.env.APP_URL || 'http://localhost:5173').replace(/\/$/, '')

/** iPhone 17 Pro Max logical viewport */
const VIEWPORT = { width: 440, height: 956 }
const DEVICE_SCALE = 3

async function capture(page, route, filename) {
  await page.goto(`${APP_BASE}${route}`, { waitUntil: 'networkidle', timeout: 120_000 })
  await page.waitForSelector('[data-capture-ready]', { timeout: 30_000 })
  await page.waitForTimeout(1200)
  const el = await page.$('[data-capture-ready]')
  if (!el) throw new Error(`Capture root not found for ${route}`)
  await el.screenshot({ path: path.join(OUT_DIR, filename), type: 'png' })
  console.log('saved', filename, `(${VIEWPORT.width * DEVICE_SCALE}×${VIEWPORT.height * DEVICE_SCALE})`)
}

async function main() {
  await mkdir(OUT_DIR, { recursive: true })
  const browser = await chromium.launch()
  const context = await browser.newContext({
    viewport: VIEWPORT,
    deviceScaleFactor: DEVICE_SCALE,
    colorScheme: 'dark',
  })
  const page = await context.newPage()
  await page.emulateMedia({ colorScheme: 'dark' })
  await page.addInitScript(() => {
    localStorage.setItem('nadoo-color-scheme', 'dark')
  })

  await capture(page, '/preview/landing/home', 'app-main-promax.png')
  await capture(page, '/preview/landing/wallet', 'app-wallet-promax.png')

  await browser.close()
  console.log('Done →', OUT_DIR)
}

main().catch((e) => {
  console.error(e)
  process.exit(1)
})
