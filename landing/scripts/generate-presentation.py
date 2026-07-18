#!/usr/bin/env python3
"""Generate Nadoo pitch deck (PPTX) with brand colors."""

from pathlib import Path
from pptx import Presentation
from pptx.util import Inches, Pt
from pptx.dml.color import RGBColor
from pptx.enum.text import PP_ALIGN, MSO_ANCHOR
from pptx.enum.shapes import MSO_SHAPE

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "NADOO_PRESENTATION.pptx"

# Brand tokens (landing/styles.css)
BG = RGBColor(0x0A, 0x0A, 0x12)
CARD = RGBColor(0x15, 0x15, 0x1F)
TEXT = RGBColor(0xEE, 0xF0, 0xF6)
MUTED = RGBColor(0x9A, 0xA0, 0xB4)
CYAN = RGBColor(0x2D, 0xE1, 0xC2)
PURPLE = RGBColor(0x79, 0x50, 0xF2)
BLUE = RGBColor(0x4D, 0xAB, 0xF7)
GREEN = RGBColor(0x69, 0xDB, 0x7C)
VIOLET = RGBColor(0xB1, 0x97, 0xFC)


def set_slide_bg(slide, color=BG):
    fill = slide.background.fill
    fill.solid()
    fill.fore_color.rgb = color


def add_brand_header(slide, num: str, total: str = "07"):
    # N+ badge
    badge = slide.shapes.add_shape(MSO_SHAPE.ROUNDED_RECTANGLE, Inches(0.45), Inches(0.35), Inches(0.45), Inches(0.45))
    badge.fill.solid()
    badge.fill.fore_color.rgb = CYAN
    badge.line.fill.background()
    tf = badge.text_frame
    tf.text = "N+"
    p = tf.paragraphs[0]
    p.font.size = Pt(11)
    p.font.bold = True
    p.font.color.rgb = RGBColor(0x04, 0x22, 0x1C)
    p.alignment = PP_ALIGN.CENTER
    tf.vertical_anchor = MSO_ANCHOR.MIDDLE

    logo = slide.shapes.add_textbox(Inches(0.95), Inches(0.38), Inches(2), Inches(0.4))
    lp = logo.text_frame.paragraphs[0]
    lp.text = "Nadoo"
    lp.font.size = Pt(16)
    lp.font.bold = True
    lp.font.color.rgb = CYAN

    counter = slide.shapes.add_textbox(Inches(11.8), Inches(0.4), Inches(1.2), Inches(0.35))
    cp = counter.text_frame.paragraphs[0]
    cp.text = f"{num} / {total}"
    cp.font.size = Pt(9)
    cp.font.bold = True
    cp.font.color.rgb = MUTED
    cp.alignment = PP_ALIGN.RIGHT


def add_title_block(slide, eyebrow: str, title: str, left=Inches(0.55), top=Inches(1.05), width=Inches(12)):
    if eyebrow:
        eb = slide.shapes.add_textbox(left, top, width, Inches(0.35))
        ep = eb.text_frame.paragraphs[0]
        ep.text = eyebrow.upper()
        ep.font.size = Pt(9)
        ep.font.bold = True
        ep.font.color.rgb = CYAN
        top += Inches(0.42)

    tb = slide.shapes.add_textbox(left, top, width, Inches(1.1))
    tp = tb.text_frame.paragraphs[0]
    tp.text = title
    tp.font.size = Pt(28)
    tp.font.bold = True
    tp.font.color.rgb = TEXT
    tp.font.name = "Arial"
    return top + Inches(1.15)


def add_body(slide, text: str, top, width=Inches(11.5), size=14, color=MUTED):
    box = slide.shapes.add_textbox(Inches(0.55), top, width, Inches(1.2))
    tf = box.text_frame
    tf.word_wrap = True
    p = tf.paragraphs[0]
    p.text = text
    p.font.size = Pt(size)
    p.font.color.rgb = color
    p.line_spacing = 1.3
    return top + Inches(0.9)


def add_bullets(slide, items, top, width=Inches(6.5)):
    box = slide.shapes.add_textbox(Inches(0.55), top, width, Inches(2.8))
    tf = box.text_frame
    tf.word_wrap = True
    for i, item in enumerate(items):
        p = tf.paragraphs[0] if i == 0 else tf.add_paragraph()
        p.text = item
        p.font.size = Pt(13)
        p.font.color.rgb = MUTED
        p.level = 0
        p.space_after = Pt(8)
    return top + Inches(2.5)


def add_card(slide, left, top, w, h, icon, title, body, title_color=TEXT):
    shape = slide.shapes.add_shape(MSO_SHAPE.ROUNDED_RECTANGLE, left, top, w, h)
    shape.fill.solid()
    shape.fill.fore_color.rgb = CARD
    shape.line.color.rgb = RGBColor(0x30, 0x30, 0x40)

    tb = slide.shapes.add_textbox(left + Inches(0.15), top + Inches(0.12), w - Inches(0.3), h - Inches(0.2))
    tf = tb.text_frame
    tf.word_wrap = True
    p0 = tf.paragraphs[0]
    p0.text = icon
    p0.font.size = Pt(18)
    p1 = tf.add_paragraph()
    p1.text = title
    p1.font.size = Pt(12)
    p1.font.bold = True
    p1.font.color.rgb = title_color
    p2 = tf.add_paragraph()
    p2.text = body
    p2.font.size = Pt(10)
    p2.font.color.rgb = MUTED
    p2.line_spacing = 1.2


def add_stat(slide, left, top, value, label):
    add_card(slide, left, top, Inches(2.7), Inches(1.05), "", value, label, CYAN)
    # recolor value
    for shape in slide.shapes:
        if shape.has_text_frame and shape.left == left and shape.top == top + Inches(0.12):
            for para in shape.text_frame.paragraphs:
                if para.text == value:
                    para.font.color.rgb = CYAN
                    para.font.bold = True
                    para.font.size = Pt(16)


def slide_01(prs):
    slide = prs.slides.add_slide(prs.slide_layouts[6])
    set_slide_bg(slide)
    add_brand_header(slide, "01")

    chips = slide.shapes.add_textbox(Inches(0.55), Inches(1.0), Inches(8), Inches(0.4))
    cp = chips.text_frame.paragraphs[0]
    cp.text = "Аренда   ·   Задания   ·   Семья"
    cp.font.size = Pt(11)
    cp.font.color.rgb = MUTED

    tb = slide.shapes.add_textbox(Inches(0.55), Inches(1.55), Inches(11), Inches(1.5))
    tp = tb.text_frame.paragraphs[0]
    tp.text = "Зарабатывайте на том,\nчто у вас уже есть"
    tp.font.size = Pt(34)
    tp.font.bold = True
    tp.font.color.rgb = TEXT

    sub = slide.shapes.add_textbox(Inches(0.55), Inches(3.2), Inches(10), Inches(1))
    sp = sub.text_frame.paragraphs[0]
    sp.text = (
        "Мобильная платформа: аренда вещей, задания рядом с домом "
        "и семейные поручения в одном приложении с гарантией сделки."
    )
    sp.font.size = Pt(15)
    sp.font.color.rgb = MUTED

    pills = slide.shapes.add_textbox(Inches(0.55), Inches(4.5), Inches(8), Inches(0.5))
    pp = pills.text_frame.paragraphs[0]
    pp.text = "nadoo.ru          Запуск: г. Краснодар, 2026"
    pp.font.size = Pt(13)
    pp.font.bold = True
    pp.font.color.rgb = CYAN

    foot = slide.shapes.add_textbox(Inches(0.55), Inches(6.8), Inches(12), Inches(0.4))
    fp = foot.text_frame.paragraphs[0]
    fp.text = "ИП Губкин М.А. · ИНН 190402023103          Найди мастера · Возьми напрокат · Заработай"
    fp.font.size = Pt(9)
    fp.font.color.rgb = MUTED


def slide_02(prs):
    slide = prs.slides.add_slide(prs.slide_layouts[6])
    set_slide_bg(slide)
    add_brand_header(slide, "02")
    top = add_title_block(slide, "Проблема", "Сегодня заработок и помощь разбросаны по чатам")
    add_body(slide, "Люди ищут мастеров в домовых чатах, сдают вещи на Авито, ставят детям задачи «на словах». Нет единого места, где сделка защищена деньгами.", top)
    y = Inches(3.0)
    add_card(slide, Inches(0.55), y, Inches(3.9), Inches(2.2), "📱", "Разрозненные каналы", "Авито, Telegram, звонки соседям — каждый раз заново.")
    add_card(slide, Inches(4.65), y, Inches(3.9), Inches(2.2), "⚠️", "Нет гарантии", "Вещь могут не вернуть, задание — не оплатить.")
    add_card(slide, Inches(8.75), y, Inches(3.9), Inches(2.2), "👵", "Сложно для людей", "Пенсионеры и семьи не хотят десяток сервисов.")


def slide_03(prs):
    slide = prs.slides.add_slide(prs.slide_layouts[6])
    set_slide_bg(slide)
    add_brand_header(slide, "03")
    top = add_title_block(slide, "Решение", "Три способа заработка — одна платформа")
    add_body(slide, "Вещи, время, навыки и семейные поручения превращаются в доход. Всё на карте, в чате и в кошельке Nadoo.", top)
    y = Inches(3.0)
    add_card(slide, Inches(0.55), y, Inches(3.9), Inches(2.4), "🔧", "Аренда", "Депозит и договор в приложении.\n600 ₽/день × 10 дней = 6 000 ₽", BLUE)
    add_card(slide, Inches(4.65), y, Inches(3.9), Inches(2.4), "✅", "Задания", "Оплата гарантирована эскроу.\n3 задания/нед. ≈ +9 600 ₽/мес", GREEN)
    add_card(slide, Inches(8.75), y, Inches(3.9), Inches(2.4), "👨‍👩‍👧", "Семья", "Задания детям с наградой и надликами.\nПервый опыт честного труда", VIOLET)


def slide_04(prs):
    slide = prs.slides.add_slide(prs.slide_layouts[6])
    set_slide_bg(slide)
    add_brand_header(slide, "04")
    top = add_title_block(slide, "Как это работает", "Платформа — гарант сделки")
    steps = [
        ("1", "Регистрация", "По телефону за 2 минуты"),
        ("2", "Верификация", "Один документ — безопасность"),
        ("3", "Сделка", "Чат, договор, эскроу"),
        ("4", "Кошелёк", "Вывод на карту"),
    ]
    x0 = Inches(0.55)
    for i, (n, t, b) in enumerate(steps):
        add_card(slide, x0 + Inches(i * 3.1), Inches(2.5), Inches(2.85), Inches(1.65), n, t, b, TEXT)
    y = Inches(4.5)
    stats = [("Эскроу", "деньги до завершения сделки"), ("ЮKassa", "платежи и вывод"), ("ПЭП", "электронная подпись"), ("152-ФЗ", "защита ПДн")]
    for i, (v, l) in enumerate(stats):
        add_stat(slide, x0 + Inches(i * 3.1), y, v, l)


def slide_05(prs):
    slide = prs.slides.add_slide(prs.slide_layouts[6])
    set_slide_bg(slide)
    add_brand_header(slide, "05")
    top = add_title_block(slide, "Бизнес-модель", "Монетизация только с успешных сделок")
    add_bullets(slide, [
        "Комиссия 10% с завершённой сделки (аренда, задания)",
        "Регистрация и объявления — бесплатно",
        "Доход пользователей: 500–5 000 ₽/день, активные — 8 000–35 000 ₽/мес",
        "Целевая аудитория — обычные люди: пенсионеры, семьи, мастера",
    ], Inches(2.3))
    add_stat(slide, Inches(7.2), Inches(2.3), "10%", "комиссия с сделки")
    add_stat(slide, Inches(10.0), Inches(2.3), "0 ₽", "регистрация")
    add_stat(slide, Inches(7.2), Inches(3.6), "2 мин", "вход по телефону")
    add_stat(slide, Inches(10.0), Inches(3.6), "24/7", "безопасная сделка")


def slide_06(prs):
    slide = prs.slides.add_slide(prs.slide_layouts[6])
    set_slide_bg(slide)
    add_brand_header(slide, "06")
    top = add_title_block(slide, "Запуск", "Краснодар — первый город")
    add_body(slide, "Продукт готов: приложение, бэкенд, кошелёк, эскроу, 22 юридических документа. Публикация в App Store и Google Play — после разрешения Роскомнадзора.", top)
    y = Inches(3.2)
    add_card(slide, Inches(0.55), y, Inches(3.9), Inches(2.0), "📍", "Локальный старт", "Пилот в Краснодаре: прокаты, мастера, семьи.")
    add_card(slide, Inches(4.65), y, Inches(3.9), Inches(2.0), "📲", "Каналы роста", "App Store, Google Play, веб, VK/Яндекс.")
    add_card(slide, Inches(8.75), y, Inches(3.9), Inches(2.0), "🎯", "Цели года 1", "10 000 пользователей за 3 месяца.")


def slide_07_investment(prs):
    slide = prs.slides.add_slide(prs.slide_layouts[6])
    set_slide_bg(slide)
    add_brand_header(slide, "07")
    top = add_title_block(slide, "Запрос инвестиций", "Масштабирование и устойчивая инфраструктура")
    add_body(
        slide,
        "Для выхода за пределы пилота в Краснодаре и роста до 10 000+ пользователей "
        "требуется усиление платформы и маркетинга. Запрашиваем 1,5 млн ₽ (pre-seed).",
        top,
    )

    y = Inches(2.85)
    items = [
        ("🔐", "Keycloak (IAM)", "500 000 ₽", "Миграция аутентификации на Keycloak: OAuth2/OIDC, единый вход, роли buyer/admin, отказоустойчивый кластер. Стабильная работа при росте нагрузки."),
        ("🖥️", "Инфраструктура", "400 000 ₽", "Масштабирование серверов, балансировка, мониторинг, резервное копирование БД. Подготовка к 50 000+ сессий."),
        ("📣", "Маркетинг", "400 000 ₽", "Таргет VK/Яндекс, офлайн-партнёры, выход на города Краснодарского края. Привлечение первых 10 000 пользователей."),
        ("⚙️", "Runway 12 мес.", "200 000 ₽", "Операционные расходы: SMS, хостинг, поддержка, юридическое сопровождение (~32 000 ₽/мес)."),
    ]
    positions = [(Inches(0.55), Inches(2.85)), (Inches(6.55), Inches(2.85)), (Inches(0.55), Inches(4.55)), (Inches(6.55), Inches(4.55))]
    for (left, top_c), (icon, title, amount, body) in zip(positions, items):
        add_card(slide, left, top_c, Inches(5.8), Inches(1.45), icon, f"{title} — {amount}", body, CYAN)

  # highlight box
    box = slide.shapes.add_shape(MSO_SHAPE.ROUNDED_RECTANGLE, Inches(0.55), Inches(6.15), Inches(12.1), Inches(0.75))
    box.fill.solid()
    box.fill.fore_color.rgb = RGBColor(0x0D, 0x1F, 0x1A)
    box.line.color.rgb = CYAN
    tb = slide.shapes.add_textbox(Inches(0.75), Inches(6.28), Inches(11.8), Inches(0.55))
    tf = tb.text_frame
    p = tf.paragraphs[0]
    p.text = "Контакты: nadoohelp@mail.ru · nadoo.ru · ИП Губкин М.А., г. Краснодар · ОГРНИП 321237500415088"
    p.font.size = Pt(11)
    p.font.color.rgb = TEXT


def main():
    prs = Presentation()
    prs.slide_width = Inches(13.333)
    prs.slide_height = Inches(7.5)

    slide_01(prs)
    slide_02(prs)
    slide_03(prs)
    slide_04(prs)
    slide_05(prs)
    slide_06(prs)
    slide_07_investment(prs)

    prs.save(OUT)
    print(f"Saved: {OUT}")


if __name__ == "__main__":
    main()
