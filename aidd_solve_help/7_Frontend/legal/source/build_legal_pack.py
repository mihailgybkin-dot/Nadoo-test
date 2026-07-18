# -*- coding: utf-8 -*-
"""Единый генератор юридического пакета Nadoo.

Источник правды: исходные .docx в папке `D:\\МИША\\1ПРОЕКТ NADOO\\ДОКУМЕНТЫ ПРОЕКТА NADOO`,
извлечённые в текст скриптом `extract_docx_texts.py` (папка `extracted/`).

Этот скрипт:
  1. Читает извлечённые тексты документов.
  2. Применяет точечные правки (заполнение плейсхолдеров, унификация контактов
     и возрастных порогов, налоговый блок, ответственный за ПДн, статус
     уведомления Роскомнадзора) — список правок задокументирован в PATCHES.
  3. Генерирует:
       - frontend/src/lib/legalDocContent.json  (тексты для UI)
       - frontend/public/legal/NN_*.pdf         (публичные PDF)
       - legal/generated/pdf/NN_*.pdf           (архивная копия)
       - legal/generated/file_list.txt          (перечень файлов)

Запуск:  python build_legal_pack.py
Зависимости: fpdf2, pyyaml (pip install fpdf2 pyyaml)
"""
from __future__ import annotations

import json
import shutil
import sys
from dataclasses import dataclass, field
from pathlib import Path

import yaml
from fpdf import FPDF

SOURCE_DIR = Path(__file__).resolve().parent
ROOT = SOURCE_DIR.parents[0]                      # .../legal
PROJECT = ROOT.parent                             # .../7_Frontend
EXTRACTED = SOURCE_DIR / "extracted"
OUT_PDF = ROOT / "generated" / "pdf"
PUBLIC_LEGAL = PROJECT / "frontend" / "public" / "legal"
CONTENT_JSON = PROJECT / "frontend" / "src" / "lib" / "legalDocContent.json"
FILE_LIST = ROOT / "generated" / "file_list.txt"

FONT_CANDIDATES = [
    Path(r"C:/Windows/Fonts/arial.ttf"),
    Path("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"),
    Path("/usr/share/fonts/TTF/DejaVuSans.ttf"),
]
FONT_BOLD_CANDIDATES = [
    Path(r"C:/Windows/Fonts/arialbd.ttf"),
    Path("/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"),
]


@dataclass
class Doc:
    id: str
    file: str
    consent_type: str
    title: str
    source: str          # имя файла в extracted/
    child: bool = False  # документ актуален для детского кабинета


# Единый реестр документов: нумерация = имена файлов = каталог в приложении.
DOCS: list[Doc] = [
    Doc("privacy", "01_privacy_policy.pdf", "privacy_policy",
        "Политика обработки персональных данных",
        "Политика обработки персональных данных.txt", child=True),
    Doc("pd-consent", "02_pd_consent.pdf", "pd_consent",
        "Согласие на обработку персональных данных",
        "Согласие на обработку персональных данных.txt", child=True),
    Doc("parental-consent", "03_parental_pd_consent.pdf", "parental_pd_consent",
        "Согласие законного представителя на обработку ПДн ребёнка",
        "Согласие законного представителя.txt", child=True),
    Doc("user-agreement", "04_user_agreement.pdf", "user_agreement",
        "Пользовательское соглашение",
        "ПОЛЬЗОВАТЕЛЬСКОЕ СОГЛАШЕНИЕ.txt", child=True),
    Doc("public-offer", "05_public_offer.pdf", "public_offer",
        "Публичная оферта",
        "ПУБЛИЧНАЯ ОФЕРТА О ПРЕДОСТАВЛЕНИИ ДОСТУПА К ЦИФРОВОЙ ПЛАТФОРМЕ Nadoo.txt"),
    Doc("cookie", "06_cookie_policy.pdf", "cookie_policy",
        "Политика использования Cookie",
        "Политика использования Cookie.txt", child=True),
    Doc("pep-regulation", "07_pep_regulation.pdf", "pep_regulation",
        "Регламент использования ПЭП",
        "Регламент использования ПЭП.txt"),
    Doc("pep", "08_pep_consent.pdf", "pep_consent",
        "Согласие на использование ПЭП",
        "Согласие на использование ПЭП.txt"),
    Doc("marketing-consent", "09_marketing_consent.pdf", "marketing",
        "Согласие на получение рекламных сообщений",
        "Согласие на получение рекламных сообщений.txt"),
    Doc("family", "10_family_rules.pdf", "family_rules",
        "Правила семейного сервиса и детского кабинета",
        "Правила детского кабинета.txt", child=True),
    Doc("verification", "11_verification_rules.pdf", "verification_guide",
        "Порядок идентификации и верификации",
        "Порядок идентификации и верификации пользователей.txt"),
    Doc("listing-rules", "12_listing_rules.pdf", "listing_rules",
        "Правила размещения объявлений и проведения сделок",
        "ПРАВИЛА РАЗМЕЩЕНИЯ ОБЪЯВЛЕНИЙ.txt"),
    Doc("moderation", "13_moderation_rules.pdf", "moderation_rules",
        "Правила модерации контента и блокировки аккаунтов",
        "Правила модерации контента.txt"),
    Doc("prohibited-items", "14_prohibited_items.pdf", "prohibited_items",
        "Политика запрещённых товаров и услуг",
        "Политика запрещенных товаров.txt"),
    Doc("refund-policy", "15_refund_policy.pdf", "refund_policy",
        "Политика возвратов, отмен и разрешения споров",
        "ПОЛИТИКА ВОЗВРАТОВ И ОТМЕН.txt"),
    Doc("deposit", "16_deposit_rules.pdf", "deposit_rules",
        "Порядок работы депозита, удержания комиссии и выплат",
        "Порядок работы депозита.txt"),
    Doc("tariffs", "17_tariffs.pdf", "tariffs",
        "Тарифы, лимиты и комиссии",
        "ТАРИФЫ, Лимиты и комиссии.txt"),
    Doc("subscription", "18_subscription_terms.pdf", "subscription_terms",
        "Условия подписки Nadoo Business",
        "Условия подписки 299 р мес.txt"),
    Doc("yookassa", "19_yookassa_terms.pdf", "yookassa_terms",
        "Условия приёма платежей через ЮKassa",
        "Условия приема платежей через Юкасса.txt"),
    Doc("rental-contract", "20_rental_contract_template.pdf", "rental_contract_template",
        "Типовой договор аренды имущества",
        "Договор АРЕНДЫ (Типовой).txt"),
    Doc("task-contract", "21_task_contract_template.pdf", "task_contract_template",
        "Типовой договор выполнения задания",
        "Договор ЗАДАНИЙ.txt"),
    Doc("offline-safety", "22_offline_safety_rules.pdf", "offline_safety_rules",
        "Правила безопасности offline-сделок",
        "Правила безопасности offline-сделок.txt"),
]

# Конкретный перечень обработчиков ПДн (замена плейсхолдера «[уточнить: перечень подрядчиков]»).
PROCESSORS_TEXT = [
    "АО «ЮMoney» (платёжный сервис ЮKassa) — проведение платежей и возвратов;",
    "ООО «ДубльГИС» (картографический сервис 2ГИС) — отображение карт и геокодирование адресов;",
    "провайдер SMS-сообщений — отправка кодов подтверждения (привлекается на основании договора, предусматривающего обязанность обеспечивать конфиденциальность персональных данных);",
    "провайдер услуг электронной почты — отправка кодов подтверждения и сервисных уведомлений;",
    "хостинг-провайдер, обеспечивающий размещение серверов Платформы на территории Российской Федерации;",
    "сервисы аналитики и мониторинга сбоев (при подключении — Яндекс Метрика, AppMetrica либо аналогичные сервисы, осуществляющие обработку на территории РФ).",
    "Актуальный перечень обработчиков публикуется в разделе правовой информации Платформы и обновляется при подключении новых подрядчиков.",
]


@dataclass
class Patch:
    """Точечная правка текста документа. kind: replace | insert_after | delete_line."""
    doc_id: str
    kind: str
    anchor: str
    payload: list[str] = field(default_factory=list)
    reason: str = ""


def build_patches(cfg: dict) -> list[Patch]:
    rkn = cfg.get("legal", {}).get("rkn_notification", "уведомление направлено в Роскомнадзор")
    responsible = cfg.get("legal", {}).get("pd_responsible", cfg["operator"]["name"])
    return [
        # ---------- Политика обработки ПДн ----------
        Patch("privacy", "replace", "[уточнить: перечень подрядчиков].",
              PROCESSORS_TEXT,
              "152-ФЗ требует конкретизации обработчиков"),
        Patch("privacy", "replace", "nadoosupport@mail.ru",
              ["nadoohelp@mail.ru"],
              "Единый контакт поддержки"),
        Patch("privacy", "insert_after",
              "1.4. Политика является общедоступным документом и размещается в сети Интернет.",
              [f"1.5. Лицом, ответственным за организацию обработки персональных данных, является {responsible}.",
               f"1.6. Сведения об уведомлении уполномоченного органа по защите прав субъектов персональных данных (Роскомнадзор): {rkn}."],
              "152-ФЗ: ответственный за обработку и уведомление РКН"),
        Patch("privacy", "insert_after",
              "14.3. Ответ предоставляется в сроки, предусмотренные законодательством РФ.",
              ["14.4. Удаление аккаунта и связанных с ним персональных данных доступно пользователю непосредственно в приложении (раздел «Профиль» → «Удалить аккаунт»), а также по запросу на адрес nadoohelp@mail.ru. После удаления аккаунта данные удаляются либо обезличиваются, за исключением сведений, хранение которых обязательно в силу законодательства РФ (данные по сделкам — в пределах сроков исковой давности, не более 5 лет)."],
              "Требование сторов: способ удаления аккаунта"),
        # ---------- Согласие на обработку ПДн ----------
        Patch("pd-consent", "replace", "[уточнить: перечень подрядчиков].",
              PROCESSORS_TEXT,
              "152-ФЗ требует конкретизации обработчиков"),
        # ---------- Пользовательское соглашение ----------
        Patch("user-agreement", "insert_after",
              "15.3. Информация может сохраняться после удаления аккаунта в случаях, предусмотренных законодательством РФ, правилами бухгалтерского учёта, налогового законодательства, требованиями по противодействию мошенничеству и рассмотрению споров.",
              ["15.4. Удаление аккаунта осуществляется пользователем самостоятельно в приложении (раздел «Профиль» → «Удалить аккаунт») либо путём направления запроса на адрес nadoohelp@mail.ru. Удаление невозможно при наличии незавершённых сделок либо зарезервированных денежных средств — в этом случае необходимо сначала завершить или отменить активные сделки."],
              "Требование стора: in-app удаление"),
        # ---------- Правила семейного сервиса: возрастной порог 16 → 14 ----------
        Patch("family", "replace", "3.3. Пользователи младше 16 лет не вправе самостоятельно:",
              ["3.3. Пользователи младше 14 лет не вправе самостоятельно:"],
              "Унификация возрастной модели: <14 — детский кабинет; 14–18 — с согласием представителя; 18+ — самостоятельно"),
        Patch("family", "insert_after",
              "3.4. Все действия ребёнка осуществляются под контролем законного представителя.",
              ["3.5. Пользователи в возрасте от 14 до 18 лет вправе использовать отдельные функции Платформы только при наличии согласия законного представителя в соответствии с Пользовательским соглашением."],
              "Унификация возрастной модели"),
        # ---------- Тарифы: налоговый блок про самозанятых/НПД ----------
        Patch("tariffs", "insert_after",
              "16.3. Юридические лица и индивидуальные предприниматели самостоятельно обеспечивают соблюдение требований бухгалтерского и налогового законодательства.",
              ["16.4. Исполнители и арендодатели — физические лица самостоятельно определяют применимый к ним налоговый режим. Систематическое получение дохода от выполнения заданий либо сдачи имущества в аренду может требовать регистрации в качестве самозанятого (налог на профессиональный доход, Федеральный закон №422-ФЗ) либо индивидуального предпринимателя.",
               "16.5. Самозанятые исполнители самостоятельно формируют чеки в приложении «Мой налог» и уплачивают налог на профессиональный доход с сумм, полученных по сделкам через Платформу.",
               "16.6. Платформа не является налоговым агентом пользователей, не удерживает и не перечисляет за них налоги, если иное прямо не предусмотрено законодательством РФ. Комиссия Платформы не включает какие-либо налоговые платежи пользователей."],
              "Налоговый блок: НПД/самозанятые"),
    ]


def apply_patches(doc: Doc, lines: list[str], patches: list[Patch]) -> list[str]:
    for p in patches:
        if p.doc_id != doc.id:
            continue
        if p.kind == "replace":
            hit = False
            out: list[str] = []
            for ln in lines:
                if p.anchor in ln:
                    hit = True
                    if len(p.payload) == 1:
                        out.append(ln.replace(p.anchor, p.payload[0]))
                    else:
                        out.extend(p.payload)
                else:
                    out.append(ln)
            if not hit:
                raise SystemExit(f"PATCH FAILED (replace): {doc.id}: anchor not found: {p.anchor!r}")
            lines = out
        elif p.kind == "insert_after":
            try:
                idx = lines.index(p.anchor)
            except ValueError:
                raise SystemExit(f"PATCH FAILED (insert_after): {doc.id}: anchor not found: {p.anchor!r}")
            lines = lines[: idx + 1] + p.payload + lines[idx + 1:]
        else:
            raise SystemExit(f"Unknown patch kind: {p.kind}")
    return lines


SANITIZE_MAP = {
    "\t": " ",
    "\u00a0": " ",
    "☐": "[ ]",
    "✅": "",
    "🔴": "",
    "\u200b": "",
    "\ufeff": "",
}


def sanitize_line(ln: str) -> str:
    for src, dst in SANITIZE_MAP.items():
        ln = ln.replace(src, dst)
    return " ".join(ln.split())


def load_doc_lines(doc: Doc) -> list[str]:
    path = EXTRACTED / doc.source
    if not path.exists():
        raise SystemExit(f"Source text not found: {path}")
    raw = path.read_text(encoding="utf-8")
    lines = [sanitize_line(ln) for ln in raw.splitlines()]
    return [ln for ln in lines if ln]


def find_font(candidates: list[Path]) -> Path | None:
    for c in candidates:
        if c.exists():
            return c
    return None


def render_pdf(doc: Doc, lines: list[str], font: Path, font_bold: Path | None, out_path: Path) -> None:
    pdf = FPDF(format="A4")
    pdf.set_auto_page_break(auto=True, margin=18)
    pdf.add_font("Main", "", str(font))
    bold_style = ""
    if font_bold is not None:
        pdf.add_font("Main", "B", str(font_bold))
        bold_style = "B"
    pdf.add_page()
    pdf.set_margins(18, 18, 18)

    title = lines[0] if lines else doc.title
    pdf.set_font("Main", bold_style, 14)
    pdf.multi_cell(0, 7, title, new_x="LMARGIN", new_y="NEXT")
    pdf.ln(3)

    pdf.set_font("Main", "", 10.5)
    for ln in lines[1:]:
        is_heading = len(ln) < 90 and ln[:1].isdigit() and "." in ln[:4]
        try:
            if is_heading:
                pdf.ln(2)
                pdf.set_font("Main", bold_style, 11.5)
                pdf.multi_cell(0, 6, ln, new_x="LMARGIN", new_y="NEXT")
                pdf.set_font("Main", "", 10.5)
            else:
                pdf.multi_cell(0, 5.5, ln, new_x="LMARGIN", new_y="NEXT")
        except Exception as exc:  # noqa: BLE001
            raise SystemExit(f"PDF render failed: {doc.id}: line {ln!r}: {exc}")
    pdf.output(str(out_path))


def main() -> None:
    with open(SOURCE_DIR / "config.yaml", encoding="utf-8") as fh:
        cfg = yaml.safe_load(fh)

    patches = build_patches(cfg)
    font = find_font(FONT_CANDIDATES)
    if font is None:
        raise SystemExit("No Unicode TTF font found (arial.ttf / DejaVuSans.ttf)")
    font_bold = find_font(FONT_BOLD_CANDIDATES)

    OUT_PDF.mkdir(parents=True, exist_ok=True)
    PUBLIC_LEGAL.mkdir(parents=True, exist_ok=True)

    content = []
    for doc in DOCS:
        lines = apply_patches(doc, load_doc_lines(doc), patches)
        content.append({"id": doc.id, "title": lines[0], "paragraphs": lines})
        pdf_path = OUT_PDF / doc.file
        render_pdf(doc, lines, font, font_bold, pdf_path)
        shutil.copy2(pdf_path, PUBLIC_LEGAL / doc.file)
        print(f"OK  {doc.file}  ({len(lines)} lines)")

    CONTENT_JSON.write_text(
        json.dumps(content, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    FILE_LIST.write_text("\n".join(d.file for d in DOCS) + "\n", encoding="utf-8")

    print(f"\nWrote {CONTENT_JSON}")
    print(f"Wrote {FILE_LIST}")
    print(f"PDFs: {OUT_PDF} and {PUBLIC_LEGAL}")


if __name__ == "__main__":
    main()
