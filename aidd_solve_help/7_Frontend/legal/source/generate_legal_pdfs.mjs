#!/usr/bin/env node
/**
 * Генерация юридических PDF для Nadoo.
 * Запуск из корня 7_Frontend: node legal/source/generate_legal_pdfs.mjs
 */
import fs from 'fs'
import path from 'path'
import { fileURLToPath } from 'url'
import PDFDocument from 'pdfkit'
import YAML from 'yaml'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const ROOT = path.resolve(__dirname, '..', '..')
const OUT = path.join(ROOT, 'legal', 'generated', 'pdf')
const PUBLIC = path.join(ROOT, 'frontend', 'public', 'legal')

const cfg = YAML.parse(fs.readFileSync(path.join(__dirname, 'config.yaml'), 'utf8'))
const op = cfg.operator
const app = cfg.app
const v = cfg.version
const d = cfg.effective_date

const FONT_CANDIDATES = [
  'C:/Windows/Fonts/arial.ttf',
  'C:/Windows/Fonts/times.ttf',
  '/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf',
]

function resolveFont() {
  for (const f of FONT_CANDIDATES) {
    if (fs.existsSync(f)) return f
  }
  throw new Error('Не найден шрифт с кириллицей (Arial/DejaVu).')
}

const FONT = resolveFont()

function writePdf(filename, title, paragraphs) {
  return new Promise((resolve, reject) => {
    const doc = new PDFDocument({ margin: 50, size: 'A4' })
    const outPath = path.join(OUT, filename)
    const stream = fs.createWriteStream(outPath)
    doc.pipe(stream)
    doc.registerFont('Body', FONT)
    doc.font('Body').fontSize(14).text(title, { align: 'center' })
    doc.moveDown()
    doc.fontSize(10)
    for (const p of paragraphs) {
      doc.text(p, { align: 'justify', lineGap: 4 })
      doc.moveDown(0.5)
    }
    doc.end()
    stream.on('finish', () => {
      console.log('  ✓', outPath)
      resolve(outPath)
    })
    stream.on('error', reject)
  })
}

const header = `Оператор: ${op.name}, ИНН ${op.inn}, ОГРНИП ${op.ogrnip}, ${op.address}. Сайт: ${op.site}, e-mail: ${op.email}.`

const docs = [
  {
    file: '01_Политика_обработки_ПДн.pdf',
    title: `ПОЛИТИКА ОБРАБОТКИ ПЕРСОНАЛЬНЫХ ДАННЫХ (${app.name}, v${v})`,
    body: [
      header,
      `Дата: ${d}. Документ определяет порядок обработки ПДн пользователей сервиса ${app.name} в соответствии с 152-ФЗ.`,
      '1. Обрабатываемые данные: телефон, имя, дата рождения, email, профиль, геолокация объявлений, фото, чаты, сделки, документы верификации, технические данные (IP, cookies).',
      '2. Цели: регистрация, предоставление функций платформы (аренда, задания, семейный сервис), верификация, платежи через ЮKassa, поддержка, исполнение закона.',
      '3. Платёжные карты обрабатывает АО «ЮMoney» (ЮKassa); оператор не хранит полные реквизиты карт.',
      '4. Передача: SMS-провайдеры (РФ), ЮKassa, 2GIS, хостинг в РФ — по договорам поручения.',
      '5. Срок хранения: период использования сервиса + 3 года, если иное не требуется законом.',
      '6. Права субъекта: доступ, уточнение, удаление, отзыв согласия — на ' + op.email,
      `7. Уведомление Роскомнадзора: ${cfg.rkn_notification} (заполнить после подачи).`,
    ],
  },
  {
    file: '02_Согласие_на_обработку_ПДн.pdf',
    title: 'СОГЛАСИЕ НА ОБРАБОТКУ ПЕРСОНАЛЬНЫХ ДАННЫХ',
    body: [
      header,
      'Я, _________________________________ (Ф.И.О.), даю согласие оператору на обработку моих персональных данных.',
      'Перечень: телефон, ФИО, дата рождения, email, профиль, объявления, сделки, чат, геоданные, документы верификации, технические данные.',
      'Цели: использование сервиса Nadoo, заключение оферты, сделки, верификация, поддержка.',
      'Действия: сбор, хранение, использование, передача подрядчикам (ЮKassa, SMS, 2GIS), удаление.',
      'Срок: до отзыва или достижения целей. Отзыв: ' + op.email,
      'Документ оформлен отдельно от оферты (152-ФЗ, ред. от 01.09.2025).',
      'Дата: «___» __________ 20___   Подпись: _____________',
    ],
  },
  {
    file: '03_Согласие_законного_представителя_ПДн_ребёнка.pdf',
    title: 'СОГЛАСИЕ ЗАКОННОГО ПРЕДСТАВИТЕЛЯ НА ОБРАБОТКУ ПДн РЕБЁНКА',
    body: [
      header,
      'Я, законный представитель ребёнка ___________________, даю согласие на обработку ПДн ребёнка в семейном сервисе Nadoo.',
      'Данные: имя, дата рождения, детский ID, игровой прогресс, семейные задания.',
      'Дата: «___» __________   Подпись: _____________',
    ],
  },
  {
    file: '04_Публичная_оферта.pdf',
    title: 'ПУБЛИЧНАЯ ОФЕРТА на доступ к платформе Nadoo',
    body: [
      header,
      `1. Оператор предоставляет доступ к платформе P2P аренды и заданий ${app.name}.`,
      '2. Платформа — информационный посредник (149-ФЗ), не сторона договоров между пользователями.',
      '3. Уровень 1 (телефон): просмотр. Уровень 2: идентификация + email + оферта + согласие ПДн + ПЭП — до 5 объявлений/мес, сделки.',
      `4. Уровень 3: кабинет юрлица, подписка ${app.subscription_rub} ₽/мес через ЮKassa — без лимита объявлений.`,
      `5. Комиссия платформы: ${app.commission_percent}% по сделкам. Платежи через ЮKassa.`,
      '6. Акцепт: регистрация и/или кнопка «Подписать» в приложении.',
      '7. Претензии: ' + op.email,
    ],
  },
  {
    file: '05_Правила_размещения_объявлений_и_сделок.pdf',
    title: 'ПРАВИЛА РАЗМЕЩЕНИЯ ОБЪЯВЛЕНИЙ И СДЕЛОК',
    body: [
      header,
      '1. Запрещён незаконный контент. Объявления должны быть достоверными.',
      '2. Сделки проводятся через платформу. Обход комиссии запрещён.',
      `3. Комиссия ${app.commission_percent}%. Депозиты и расчёты — через ЮKassa.`,
      '4. Споры: переговоры в чате, затем поддержка ' + op.email,
    ],
  },
  {
    file: '06_Правила_семейного_сервиса.pdf',
    title: 'ПРАВИЛА СЕМЕЙНОГО СЕРВИСА',
    body: [
      header,
      '1. Дети до 16 лет — только детский кабинет под контролем родителя.',
      '2. «Надлики» — игровая валюта, не деньги.',
      '3. Привязка карты ребёнка — только с согласия родителя.',
    ],
  },
  {
    file: '07_Тарифы_и_лимиты.pdf',
    title: 'ТАРИФЫ И ЛИМИТЫ',
    body: [
      header,
      'Уровень 2: до 5 публикаций объявлений (аренда + задания) в календарный месяц.',
      `Уровень 3: подписка ${app.subscription_rub} ₽/мес — неограниченные публикации.`,
      `Комиссия по сделкам: ${app.commission_percent}%.`,
    ],
  },
  {
    file: '08_Согласие_на_ПЭП.pdf',
    title: 'СОГЛАСИЕ НА ПРОСТУЮ ЭЛЕКТРОННУЮ ПОДПИСЬ (ПЭП)',
    body: [
      header,
      'Согласен на использование ПЭП (63-ФЗ) для подписания актов аренды/заданий в PDF через аккаунт Nadoo.',
      'Фиксируются: user_id, timestamp, IP, hash документа.',
      'Дата: «___» __________   Подпись: _____________',
    ],
  },
  {
    file: '09_Согласие_на_рекламные_рассылки.pdf',
    title: 'СОГЛАСИЕ НА РЕКЛАМНЫЕ РАССЫЛКИ',
    body: [
      header,
      'Согласен на информационные и рекламные сообщения по SMS/push/email. Отказ: ' + op.email,
    ],
  },
  {
    file: '10_Политика_cookie.pdf',
    title: 'ПОЛИТИКА COOKIE',
    body: [
      header,
      'Используем cookies и localStorage для авторизации, настроек и черновиков.',
    ],
  },
  {
    file: '11_Порядок_верификации.pdf',
    title: 'ПОРЯДОК ВЕРИФИКАЦИИ',
    body: [
      header,
      'Уровень 1: регистрация по телефону — просмотр.',
      'Уровень 2: документ + email + оферта + согласие ПДн + ПЭП — сделки, до 5 объявлений/мес.',
      `Уровень 3: юрлицо + подписка ${app.subscription_rub} ₽/мес — без лимита.`,
    ],
  },
  {
    file: '12_Условия_оплаты_ЮKassa.pdf',
    title: 'УСЛОВИЯ ОПЛАТЫ ЧЕРЕЗ ЮKASSA',
    body: [
      header,
      'Платежи принимает АО «ЮMoney» (ЮKassa). Оператор не хранит данные банковских карт.',
      `Подписка юрлица: ${app.subscription_rub} ₽/мес. Чеки — по 54-ФЗ через ЮKassa.`,
      'Возвраты — по правилам ЮKassa и оферты.',
    ],
  },
]

fs.mkdirSync(OUT, { recursive: true })
fs.mkdirSync(PUBLIC, { recursive: true })

console.log('Генерация PDF →', OUT)
for (const doc of docs) {
  await writePdf(doc.file, doc.title, doc.body)
  fs.copyFileSync(path.join(OUT, doc.file), path.join(PUBLIC, doc.file))
}
console.log('Скопировано в', PUBLIC)
console.log('Готово:', docs.length, 'файлов')
