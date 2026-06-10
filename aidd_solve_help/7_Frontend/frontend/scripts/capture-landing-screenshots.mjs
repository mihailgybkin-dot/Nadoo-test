/**
 * Снимает реальные экраны приложения для лендинга.
 * Требуется: docker compose up (frontend :3000, backend :8080).
 *
 *   node scripts/capture-landing-screenshots.mjs
 */
import { chromium } from 'playwright'
import { mkdir } from 'node:fs/promises'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const OUT_DIR = path.resolve(__dirname, '../public/landing/screenshots')
const APP_BASE = process.env.APP_URL?.replace(/\/$/, '') || 'http://localhost:3000'
const API_BASE = process.env.API_URL?.replace(/\/$/, '') || APP_BASE

const VIEWPORT = { width: 390, height: 844 }

async function registerUser(phone, firstName, lastName, dateOfBirth) {
  const req = await fetch(`${API_BASE}/v1/auth/register-request`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ phone, first_name: firstName, last_name: lastName }),
  })
  if (!req.ok) throw new Error(`register-request failed: ${req.status}`)

  const conf = await fetch(`${API_BASE}/v1/auth/register-confirm`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({
      phone,
      code: '123456',
      first_name: firstName,
      last_name: lastName,
      date_of_birth: dateOfBirth,
    }),
  })
  if (!conf.ok) throw new Error(`register-confirm failed: ${conf.status}`)
  const data = await conf.json()
  if (!data.access_token) throw new Error('No access_token in register-confirm response')
  return data.access_token
}

async function injectToken(page, token) {
  await page.goto(`${APP_BASE}/app`, { waitUntil: 'domcontentloaded' })
  await page.evaluate((t) => {
    localStorage.setItem('solvehelp_token', t)
  }, token)
}

async function capture(page, url, filename, waitMs = 4500) {
  await page.goto(`${APP_BASE}${url}`, { waitUntil: 'networkidle', timeout: 120_000 })
  await page.waitForTimeout(waitMs)
  await page.screenshot({
    path: path.join(OUT_DIR, filename),
    fullPage: false,
  })
  console.log('saved', filename)
}

async function main() {
  await mkdir(OUT_DIR, { recursive: true })

  const suffix = String(Date.now()).slice(-5)
  const childPhone = `+7999${suffix}1`
  const parentPhone = `+7999${suffix}2`

  console.log('Registering test users…')
  const childToken = await registerUser(childPhone, 'Миша', 'Герой', '2015-03-15')
  const parentToken = await registerUser(parentPhone, 'Анна', 'Родитель', '1988-07-20')

  const browser = await chromium.launch()
  const page = await browser.newPage({ viewport: VIEWPORT })

  // Публичные экраны
  await capture(page, '/app', 'map.png', 6000)
  await capture(page, '/app/rentals', 'rental.png', 3500)
  await capture(page, '/app/tasks', 'tasks.png', 3500)

  // Детский кабинет
  await injectToken(page, childToken)
  await page.evaluate(() => {
    localStorage.setItem('nadoo-color-scheme', 'dark')
  })
  await capture(page, '/app/child', 'child.png', 8000)
  await capture(page, '/app/nado-market', 'market.png', 5000)

  // Семейный кабинет (родитель)
  await injectToken(page, parentToken)
  await capture(page, '/app/family', 'family.png', 4000)

  await browser.close()
  console.log('Done →', OUT_DIR)
}

main().catch((e) => {
  console.error(e)
  process.exit(1)
})
