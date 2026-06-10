# -*- coding: utf-8 -*-
"""Generate Nadoo legal PDF pack (12 documents)."""
from __future__ import annotations

from pathlib import Path
import json
import shutil
import sys

import yaml
from fpdf import FPDF

from docx_reader import (
    DOCX_BY_ID,
    LOCAL_DOCX_DIR,
    docx_title_from_paragraphs,
    load_docx_body,
    resolve_docx_dir,
)
from document_bodies import (
    cookie_body,
    family_body,
    listing_rules_body,
    pd_consent_body,
    pep_body,
    privacy_body,
    subscription_body,
    tariffs_body,
    user_agreement_body,
    verification_body,
    yookassa_body,
)

ROOT = Path(__file__).resolve().parents[1]
SOURCE_DIR = Path(__file__).resolve().parent
OUT_DIR = ROOT / "generated" / "pdf"
PUBLIC_DIR = ROOT.parent / "frontend" / "public" / "legal"

ENGLISH_FILENAMES = [
    "01_privacy_policy.pdf",
    "02_pd_consent.pdf",
    "03_user_agreement.pdf",
    "04_public_offer.pdf",
    "05_cookie_policy.pdf",
    "06_pep_consent.pdf",
    "07_family_rules.pdf",
    "08_verification_guide.pdf",
    "09_listing_rules.pdf",
    "10_subscription_terms.pdf",
    "11_tariffs.pdf",
    "12_yookassa_terms.pdf",
]

ENGLISH_IDS = [
    "privacy",
    "pd-consent",
    "user-agreement",
    "public-offer",
    "cookie",
    "pep",
    "family",
    "verification",
    "listing-rules",
    "subscription",
    "tariffs",
    "yookassa",
]

CONTENT_JSON = ROOT.parent / "frontend" / "src" / "lib" / "legalDocContent.json"

FONT_CANDIDATES = [
    Path(r"C:/Windows/Fonts/arial.ttf"),
    Path("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"),
    Path("/usr/share/fonts/TTF/DejaVuSans.ttf"),
    Path("/usr/share/fonts/dejavu/DejaVuSans.ttf"),
]


def load_config() -> dict:
    with open(SOURCE_DIR / "config.yaml", encoding="utf-8") as fh:
        return yaml.safe_load(fh)


def resolve_font() -> Path:
    for candidate in FONT_CANDIDATES:
        if candidate.is_file():
            return candidate
    raise FileNotFoundError(
        "Cyrillic font not found. Expected C:/Windows/Fonts/arial.ttf or DejaVu Sans."
    )


def operator_block(cfg: dict) -> str:
    op = cfg["operator"]
    site = cfg["site"]
    app = cfg["app"]
    return (
        f"Оператор сервиса {app['name']}: {op['name']}, ИНН {op['inn']}, "
        f"ОГРНИП {op['ogrnip']}, адрес: {op['address']}. "
        f"Сайт: {site['url']}, e-mail: {site['email']}."
    )


def build_documents(cfg: dict) -> list[tuple[str, str, list[str]]]:
    op = cfg["operator"]
    site = cfg["site"]
    app = cfg["app"]
    limits = cfg["limits"]
    ver = cfg["verification"]
    op_line = operator_block(cfg)
    region = app["services_region"]
    commission = app["commission_percent"]
    sub_price = app["subscription_rub"]
    listings = limits["listings_per_month"]
    levels = ver["levels"]

    common = [
        op_line,
        f"Настоящий документ опубликован в мобильном приложении и на сайте {site['url']} "
        f"и регулирует использование сервиса {app['name']} на территории {region}.",
    ]

    docs: list[tuple[str, str, list[str]]] = []

    docs.append(
        (
            "01_Политика_обработки_ПДн.pdf",
            "Политика обработки персональных данных сервиса Nadoo",
            common + privacy_body(cfg),
        )
    )

    docs.append(
        (
            "02_Согласие_на_обработку_ПДн.pdf",
            "Согласие на обработку персональных данных (отдельно от оферты)",
            common + pd_consent_body(cfg),
        )
    )

    docs.append(
        (
            "03_Пользовательское_соглашение.pdf",
            "Пользовательское соглашение сервиса Nadoo",
            common + user_agreement_body(cfg),
        )
    )

    docs.append(
        (
            "04_Публичная_оферта.pdf",
            "Публичная оферта на оказание услуг сервиса Nadoo",
            common
            + [
                "1. Общие положения",
                "1.1. Настоящий документ является публичной офертой в смысле ст. 437 ГК РФ и определяет условия оказания услуг доступа к платформе "
                + app["name"]
                + ".",
                "1.2. Акцепт оферты — регистрация в приложении, нажатие «Подписать» или оплата услуг через интерфейс сервиса.",
                "1.3. Оферта не заменяет отдельное Согласие на обработку ПДн; оба документа принимаются независимо.",
                "2. Предмет",
                "2.1. Оператор предоставляет пользователю доступ к программному комплексу "
                + app["name"]
                + " — платформе P2P аренды вещей и бытовых заданий на территории "
                + region
                + ".",
                "2.2. Услуги включают: регистрацию и авторизацию, размещение объявлений, поиск, чаты, верификацию, семейный сервис, "
                "инструменты сделок и расчётов через платёжного партнёра.",
                "3. Статус платформы",
                "3.1. "
                + app["name"]
                + " — информационный посредник в смысле Федерального закона № 149-ФЗ и не является стороной договоров между пользователями.",
                "3.2. Оператор не гарантирует исполнение обязательств пользователями друг перед другом, но вправе модерировать контент и блокировать нарушителей.",
                "4. Уровни верификации и доступ",
                f"4.1. Уровень 1 — подтверждение телефона: просмотр объявлений и базовые функции.",
                f"4.2. Уровень 2 — идентификация (email, согласие на ПДн, оферта, ПЭП, документ): публикация до {listings} объявлений в календарный месяц, "
                "отклики на объявления, чаты и сделки.",
                f"4.3. Уровень 3 — кабинет юрлица при активной подписке {sub_price} ₽/мес через YooKassa: неограниченная публикация объявлений "
                "и расширенный кабинет.",
                "5. Стоимость услуг и комиссия",
                f"5.1. Подписка кабинета юрлица: {sub_price} руб. в месяц (при подключении).",
                f"5.2. Комиссия платформы при расчётах между пользователями по сделкам: {commission}% от суммы сделки.",
                "5.3. Оплата подписки, комиссий и расчётов между пользователями осуществляется исключительно через YooKassa; "
                "иные способы оплаты в приложении не поддерживаются.",
                "5.4. Оператор не хранит полные реквизиты банковских карт; обработка платежей выполняется платёжным партнёром.",
                "6. Порядок оказания услуг",
                "6.1. Услуги оказываются дистанционно через мобильное приложение и веб-интерфейс.",
                "6.2. Срок оказания — с момента акцепта оферты до удаления аккаунта пользователем или прекращения доступа по основаниям, "
                "предусмотренным законом и настоящей офертой.",
                "7. Права и обязанности пользователя",
                "7.1. Пользователь обязан предоставлять достоверные данные, соблюдать законодательство РФ, правила размещения объявлений "
                "и не использовать сервис для противоправных целей.",
                "7.2. Пользователь вправе пользоваться функциями сервиса в пределах своего уровня верификации и оплаченных услуг.",
                "8. Ответственность и ограничения",
                "8.1. Сервис предоставляется «как есть» в пределах, допустимых законом. Оператор не несёт ответственности за действия "
                "пользователей и качество услуг, оказываемых ими друг другу.",
                "8.2. Оператор вправе приостановить доступ при нарушении оферты, правил платформы или по требованию уполномоченных органов.",
                "9. Возвраты",
                "9.1. Возвраты цифровых услуг и платежей осуществляются в порядке Закона РФ «О защите прав потребителей» и правил YooKassa.",
                "10. Персональные данные",
                "10.1. Обработка ПДн регулируется отдельной Политикой и Согласием на обработку ПДн, опубликованными в приложении.",
                "11. Порядок разрешения споров",
                "11.1. Претензии направляются на e-mail " + site["email"] + ". Срок рассмотрения — до 30 календарных дней.",
                "11.2. При недостижении согласия спор подлежит рассмотрению в суде по месту регистрации оператора после претензионного порядка.",
                "12. Заключительные положения",
                "12.1. Оператор вправе изменять оферту; новая редакция вступает в силу с момента публикации в приложении, "
                "если иной срок не указан отдельно.",
                "12.2. Применимое право — законодательство Российской Федерации.",
            ],
        )
    )

    docs.append(
        (
            "05_Политика_cookie.pdf",
            "Политика использования файлов cookie и аналогичных технологий",
            common + cookie_body(cfg),
        )
    )

    docs.append(
        (
            "06_Соглашение_об_использовании_ПЭП.pdf",
            "Соглашение об использовании простой электронной подписи (ПЭП)",
            common + pep_body(cfg),
        )
    )

    docs.append(
        (
            "07_Условия_семейного_сервиса.pdf",
            "Условия использования семейного сервиса Nadoo",
            common + family_body(cfg),
        )
    )

    docs.append(
        (
            "08_Политика_трёхуровневой_верификации.pdf",
            "Политика многоуровневой верификации пользователей",
            common + verification_body(cfg),
        )
    )

    docs.append(
        (
            "09_Правила_размещения_объявлений.pdf",
            "Правила размещения объявлений и лимиты",
            common + listing_rules_body(cfg),
        )
    )

    docs.append(
        (
            "10_Условия_подписки.pdf",
            "Условия платной подписки Nadoo",
            common + subscription_body(cfg),
        )
    )

    docs.append(
        (
            "11_Тарифы_и_комиссия.pdf",
            "Тарифы, комиссия и расчёты между пользователями",
            common + tariffs_body(cfg),
        )
    )

    docs.append(
        (
            "12_Условия_оплаты_ЮKassa.pdf",
            "Условия оплаты через YooKassa",
            common + yookassa_body(cfg),
        )
    )

    return docs


class LegalPDF(FPDF):
    def __init__(self, font_path: Path) -> None:
        super().__init__(format="A4")
        self._family = "NadooLegal"
        self.add_font(self._family, "", str(font_path))
        self.set_auto_page_break(auto=True, margin=15)

    def write_paragraphs(self, title: str, paragraphs: list[str]) -> None:
        self.set_margins(15, 15, 15)
        self.add_page()
        width = self.epw
        self.set_font(self._family, size=14)
        self.multi_cell(width, 8, title)
        self.ln(4)
        self.set_font(self._family, size=10)
        for block in paragraphs:
            if block and len(block) < 80 and block[0].isdigit() and "." in block[:4]:
                self.ln(2)
                self.set_font(self._family, size=11)
                self.multi_cell(width, 6, block)
                self.set_font(self._family, size=10)
            else:
                self.multi_cell(width, 5, block)
                self.ln(1)


def render_pdf(path: Path, title: str, paragraphs: list[str], font_path: Path) -> None:
    pdf = LegalPDF(font_path)
    pdf.set_title(title)
    pdf.write_paragraphs(title, paragraphs)
    path.parent.mkdir(parents=True, exist_ok=True)
    pdf.output(str(path))


def sync_docx_into_project() -> None:
    """Копирует .docx из папки проекта в legal/source/docx для сборки в Docker."""
    src = resolve_docx_dir()
    if src is None:
        print("DOCX source folder not found, using embedded templates")
        return
    if src.resolve() == LOCAL_DOCX_DIR.resolve():
        return
    LOCAL_DOCX_DIR.mkdir(parents=True, exist_ok=True)
    for filename in DOCX_BY_ID.values():
        source = src / filename
        if source.is_file():
            shutil.copy2(source, LOCAL_DOCX_DIR / filename)
            print(f"Synced {filename}")


def apply_docx_overrides(
    documents: list[tuple[str, str, list[str]]],
) -> list[tuple[str, str, list[str]]]:
    updated: list[tuple[str, str, list[str]]] = []
    for idx, (filename, title, paragraphs) in enumerate(documents):
        if idx < len(ENGLISH_IDS):
            doc_id = ENGLISH_IDS[idx]
            docx_paras = load_docx_body(doc_id)
            if docx_paras:
                title = docx_title_from_paragraphs(docx_paras, title)
                paragraphs = docx_paras
                print(f"Using DOCX for {doc_id} ({len(docx_paras)} paragraphs)")
        updated.append((filename, title, paragraphs))
    return updated


def main() -> int:
    sync_docx_into_project()
    cfg = load_config()
    font_path = resolve_font()
    documents = apply_docx_overrides(build_documents(cfg))
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    created: list[Path] = []
    web_content: dict[str, dict] = {}
    for idx, (filename, title, paragraphs) in enumerate(documents):
        target = OUT_DIR / filename
        render_pdf(target, title, paragraphs, font_path)
        created.append(target)
        print(f"Created {target}")
        if idx < len(ENGLISH_FILENAMES):
            PUBLIC_DIR.mkdir(parents=True, exist_ok=True)
            public_target = PUBLIC_DIR / ENGLISH_FILENAMES[idx]
            shutil.copy2(target, public_target)
            print(f"Copied to {public_target}")
        if idx < len(ENGLISH_IDS):
            web_content[ENGLISH_IDS[idx]] = {
                "id": ENGLISH_IDS[idx],
                "title": title,
                "paragraphs": paragraphs,
            }
    CONTENT_JSON.parent.mkdir(parents=True, exist_ok=True)
    payload = json.dumps(list(web_content.values()), ensure_ascii=False, indent=2)
    payload = payload.replace("nadoosupport@mail.ru", cfg["site"]["email"])
    CONTENT_JSON.write_text(payload, encoding="utf-8")
    print(f"Wrote {CONTENT_JSON}")
    print(f"Total PDF files: {len(created)}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
