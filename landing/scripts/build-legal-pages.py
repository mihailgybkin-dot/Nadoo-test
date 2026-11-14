"""Генерирует статические HTML-страницы юридических документов для лендинга."""
import html
import json
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
CONTENT_JSON = (
    ROOT / 'aidd_solve_help' / '7_Frontend' / 'frontend' / 'src' / 'lib' / 'legalDocContent.json'
)
OUT = ROOT / 'landing' / 'legal'

DOCS = [
    ('privacy', 'Политика обработки персональных данных'),
    ('pd-consent', 'Согласие на обработку персональных данных'),
    ('parental-consent', 'Согласие законного представителя (ПДн ребёнка)'),
    ('user-agreement', 'Пользовательское соглашение'),
    ('public-offer', 'Публичная оферта'),
    ('cookie', 'Политика использования Cookie'),
    ('pep-regulation', 'Регламент использования ПЭП'),
    ('pep', 'Согласие на использование ПЭП'),
    ('marketing-consent', 'Согласие на рекламные сообщения'),
    ('family', 'Правила семейного сервиса и детского кабинета'),
    ('verification', 'Порядок идентификации и верификации'),
    ('listing-rules', 'Правила объявлений и сделок'),
    ('moderation', 'Правила модерации и блокировки'),
    ('prohibited-items', 'Политика запрещённых товаров и услуг'),
    ('refund-policy', 'Политика возвратов, отмен и споров'),
    ('deposit', 'Порядок работы депозита и выплат'),
    ('tariffs', 'Тарифы, лимиты и комиссии'),
    ('subscription', 'Условия подписки Nadoo Business'),
    ('yookassa', 'Условия оплаты'),
    ('payment-security', 'Политика безопасности платежей'),
    ('rental-contract', 'Типовой договор аренды'),
    ('task-contract', 'Типовой договор выполнения задания'),
    ('offline-safety', 'Правила безопасности offline-сделок'),
]

DOCS_VERSION = 'v2.1'
DOCS_EFFECTIVE = '29.07.2026'


def is_section_heading(paragraph: str) -> bool:
    t = paragraph.strip()
    return len(t) < 80 and bool(re.match(r'^\d', t)) and '.' in t and '  ' not in t


def page_shell(title: str, body: str, back_href: str = 'index.html') -> str:
    return f"""<!DOCTYPE html>
<html lang="ru">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width, initial-scale=1.0">
<title>{html.escape(title)} — Nadoo</title>
<link rel="preconnect" href="https://fonts.googleapis.com">
<link rel="preconnect" href="https://fonts.gstatic.com" crossorigin>
<link href="https://fonts.googleapis.com/css2?family=Unbounded:wght@400;600;700&family=Manrope:wght@400;600;700&display=swap" rel="stylesheet">
<link rel="stylesheet" href="../styles.css">
<link rel="stylesheet" href="../legal.css">
</head>
<body>
<header class="header legal-header">
  <div class="container header__inner">
    <a href="../index.html" class="brand"><span class="nplus">N+</span><span class="logo">Nadoo</span></a>
    <a href="{back_href}" class="btn btn--ghost btn--sm">← К списку документов</a>
  </div>
</header>
<main class="legal-page">
  <div class="container container--narrow">
    {body}
  </div>
</main>
<footer class="footer footer--compact">
  <div class="container footer__inner">
    <p class="footer__operator">ИП Губкин Михаил Александрович · ИНН 190402023103 · ОГРНИП 321237500415088</p>
    <p class="footer__operator"><a href="mailto:nadoohelp@mail.ru">nadoohelp@mail.ru</a></p>
    <p class="footer__copy">© 2026 Nadoo</p>
  </div>
</footer>
</body>
</html>"""


def render_doc(doc_id: str, title: str, paragraphs: list[str]) -> str:
    parts = [f'<h1 class="legal-page__title">{html.escape(title)}</h1>', '<div class="legal-page__body">']
    for p in paragraphs:
        esc = html.escape(p)
        if is_section_heading(p):
            parts.append(f'<h2 class="legal-page__h">{esc}</h2>')
        else:
            parts.append(f'<p>{esc}</p>')
    parts.append('</div>')
    return page_shell(title, '\n'.join(parts))


def render_index() -> str:
    items = '\n'.join(
        f'<li><a href="{doc_id}.html">{html.escape(title)}</a></li>' for doc_id, title in DOCS
    )
    body = f"""
<h1 class="legal-page__title">Юридические документы</h1>
<p class="legal-page__lead">Документы платформы Nadoo. Версия пакета: {DOCS_VERSION}, действует с {DOCS_EFFECTIVE}.</p>
<ul class="legal-page__list">
{items}
</ul>
<p class="legal-page__note">По вопросам: <a href="mailto:nadoohelp@mail.ru">nadoohelp@mail.ru</a></p>
"""
    return page_shell('Юридические документы', body, back_href='../index.html')


def main():
    data = json.loads(CONTENT_JSON.read_text(encoding='utf-8'))
    by_id = {item['id']: item for item in data}
    OUT.mkdir(parents=True, exist_ok=True)
    (OUT / 'index.html').write_text(render_index(), encoding='utf-8')
    for doc_id, title in DOCS:
        item = by_id.get(doc_id)
        if not item:
            print('skip missing', doc_id)
            continue
        (OUT / f'{doc_id}.html').write_text(
            render_doc(doc_id, item.get('title', title), item['paragraphs']),
            encoding='utf-8',
        )
        print('ok', doc_id)
    print('done ->', OUT)


if __name__ == '__main__':
    main()
