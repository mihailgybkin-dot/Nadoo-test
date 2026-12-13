# -*- coding: utf-8 -*-
"""Извлекает текст из всех .docx в папке исходных юридических документов
в legal/source/extracted/*.txt (UTF-8). Нужен defusedxml: pip install defusedxml."""
import os
import re
import sys
import zipfile

import defusedxml.ElementTree as ET

SRC_DIR = r"D:\МИША\1ПРОЕКТ NADOO\ДОКУМЕНТЫ ПРОЕКТА NADOO"
OUT_DIR = os.path.join(os.path.dirname(os.path.abspath(__file__)), "extracted")

W_NS = "{http://schemas.openxmlformats.org/wordprocessingml/2006/main}"


def docx_to_text(path: str) -> str:
    with zipfile.ZipFile(path) as z:
        with z.open("word/document.xml") as f:
            tree = ET.parse(f)
    root = tree.getroot()
    lines = []
    for p in root.iter(f"{W_NS}p"):
        parts = []
        for node in p.iter():
            if node.tag == f"{W_NS}t" and node.text:
                parts.append(node.text)
            elif node.tag == f"{W_NS}tab":
                parts.append("\t")
            elif node.tag == f"{W_NS}br":
                parts.append("\n")
        lines.append("".join(parts))
    text = "\n".join(lines)
    text = re.sub(r"\n{3,}", "\n\n", text)
    return text.strip()


def safe_name(name: str) -> str:
    base = os.path.splitext(name)[0]
    base = re.sub(r"[\\/:*?\"<>|]", "_", base).strip()
    return base + ".txt"


def main() -> None:
    os.makedirs(OUT_DIR, exist_ok=True)
    files = sorted(f for f in os.listdir(SRC_DIR) if f.lower().endswith(".docx"))
    if not files:
        print("NO_DOCX_FOUND", file=sys.stderr)
        sys.exit(1)
    for fname in files:
        src = os.path.join(SRC_DIR, fname)
        try:
            text = docx_to_text(src)
        except Exception as exc:  # noqa: BLE001
            print(f"ERROR\t{fname}\t{exc}")
            continue
        out = os.path.join(OUT_DIR, safe_name(fname))
        with open(out, "w", encoding="utf-8") as fh:
            fh.write(text)
        print(f"OK\t{fname}\t{len(text)} chars")


if __name__ == "__main__":
    main()
