/**
 * Скриншоты 1080×1920 (9:16) для карточки RuStore.
 * Требуется: npm run dev (порт 5173).
 *
 *   npm run capture:rustore
 */
import { chromium } from 'playwright'
import { mkdir } from 'node:fs/promises'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const OUT_DIR = path.resolve(__dirname, '../../rustore/screenshots')
const APP_BASE = (process.env.APP_URL || 'http://localhost:5173').replace(/\/$/, '')

const VIEWPORT = { width: 1080, height: 1920 }

const SCREENS = [
  { route: '/preview/landing/home', file: '01-home-map.jpg', caption: 'Карта заданий и аренды рядом' },
  { route: '/preview/landing/tasks', file: '02-tasks.jpg', caption: 'Задания с оплатой' },
  { route: '/preview/landing/rental', file: '03-rental.jpg', caption: 'Аренда вещей у соседей' },
  { route: '/preview/landing/wallet', file: '04-wallet.jpg', caption: 'Кошелёк и сделки' },
  { route: '/preview/landing/child', file: '05-child.jpg', caption: 'Семейные задания для детей' },
]

async function capture(page, route, filename) {
  await page.goto(`${APP_BASE}${route}`, { waitUntil: 'domcontentloaded', timeout: 60_000 })
  await page.waitForSelector('[data-capture-ready]', { timeout: 30_000 })
  await page.waitForTimeout(1200)
  const el = await page.$('[data-capture-ready]')
  if (!el) throw new Error(`Capture root not found for ${route}`)
  await el.screenshot({
    path: path.join(OUT_DIR, filename),
    type: 'jpeg',
    quality: 88,
  })
  console.log('saved', filename)
}

async function main() {
  await mkdir(OUT_DIR, { recursive: true })
  const browser = await chromium.launch()
  const context = await browser.newContext({
    viewport: VIEWPORT,
    deviceScaleFactor: 1,
    colorScheme: 'dark',
  })
  const page = await context.newPage()
  await page.emulateMedia({ colorScheme: 'dark' })
  await page.addInitScript(() => {
    localStorage.setItem('nadoo-color-scheme', 'dark')
  })

  for (const screen of SCREENS) {
    await capture(page, screen.route, screen.file)
  }

  await browser.close()
  console.log('Done →', OUT_DIR)
  console.log('Загрузите JPG в RuStore Консоль (9:16, до 3 МБ каждый).')
}

main().catch((e) => {
  console.error(e)
  process.exit(1)
})
