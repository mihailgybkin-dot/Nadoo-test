# -*- coding: utf-8 -*-
"""Извлечение текста из .docx (без внешних зависимостей)."""
from __future__ import annotations

import zipfile
import xml.etree.ElementTree as ET
from pathlib import Path

W_NS = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
_W_P = f"{{{W_NS}}}p"
_W_T = f"{{{W_NS}}}t"

# Папка с официальными документами проекта (можно переопределить через env NADOO_LEGAL_DOCX_DIR)
DEFAULT_DOCX_DIR = Path(__file__).resolve().parents[4] / "ДОКУМЕНТЫ ПРОЕКТА NADOO"
LOCAL_DOCX_DIR = Path(__file__).resolve().parent / "docx"

DOCX_BY_ID: dict[str, str] = {
    "privacy": "Политика обработки персональных данных.docx",
    "pd-consent": "Согласие на обработку персональных данных.docx",
    "user-agreement": "ПОЛЬЗОВАТЕЛЬСКОЕ СОГЛАШЕНИЕ.docx",
    "public-offer": "ПУБЛИЧНАЯ ОФЕРТА О ПРЕДОСТАВЛЕНИИ ДОСТУПА К ЦИФРОВОЙ ПЛАТФОРМЕ Nadoo.docx",
    "cookie": "Политика использования Cookie.docx",
    "pep": "Регламент использования ПЭП.docx",
    "family": "Правила детского кабинета.docx",
    "verification": "Порядок идентификации и верификации пользователей.docx",
    "listing-rules": "ПРАВИЛА РАЗМЕЩЕНИЯ ОБЪЯВЛЕНИЙ.docx",
    "subscription": "Условия подписки 299 р мес.docx",
    "tariffs": "ТАРИФЫ, Лимиты и комиссии.docx",
    "yookassa": "Условия приема платежей через Юкасса.docx",
}


def resolve_docx_dir() -> Path | None:
    import os

    override = os.environ.get("NADOO_LEGAL_DOCX_DIR")
    if override:
        p = Path(override)
        if p.is_dir():
            return p
    if LOCAL_DOCX_DIR.is_dir() and any(LOCAL_DOCX_DIR.glob("*.docx")):
        return LOCAL_DOCX_DIR
    if DEFAULT_DOCX_DIR.is_dir():
        return DEFAULT_DOCX_DIR
    return None


def read_docx_paragraphs(path: Path) -> list[str]:
    with zipfile.ZipFile(path) as archive:
        xml_bytes = archive.read("word/document.xml")
    root = ET.fromstring(xml_bytes)
    paragraphs: list[str] = []
    for para in root.iter(_W_P):
        parts: list[str] = []
        for node in para.iter(_W_T):
            if node.text:
                parts.append(node.text)
            if node.tail:
                parts.append(node.tail)
        line = "".join(parts).replace("\xa0", " ").strip()
        if line:
            paragraphs.append(line)
    return paragraphs


def load_docx_body(doc_id: str) -> list[str] | None:
    docx_dir = resolve_docx_dir()
    if not docx_dir:
        return None
    filename = DOCX_BY_ID.get(doc_id)
    if not filename:
        return None
    path = docx_dir / filename
    if not path.is_file():
        return None
    paragraphs = read_docx_paragraphs(path)
    return paragraphs if paragraphs else None


def docx_title_from_paragraphs(paragraphs: list[str], fallback: str) -> str:
    if not paragraphs:
        return fallback
    first = paragraphs[0].strip()
    if len(first) <= 120:
        return first
    return fallback
