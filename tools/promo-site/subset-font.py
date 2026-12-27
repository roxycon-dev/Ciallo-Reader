#!/usr/bin/env python3
"""Subset Noto Serif SC variable font to all display/editorial glyphs used in docs/promo-site."""
from html.parser import HTMLParser
from pathlib import Path
import os
import sys

try:
    from fontTools import subset as ft_subset
except ImportError as exc:
    raise SystemExit(f"fontTools is required: {exc}")

ROOT = Path(__file__).resolve().parents[2]
SITE_DIR = ROOT / "docs" / "promo-site"
HTML_FILES = [SITE_DIR / "index.html", SITE_DIR / "en" / "index.html"]
OUT_FONT = SITE_DIR / "fonts" / "ciallo-display.woff2"
EXTRA_CHARS = (
    "，。、·：；！？「」『』《》—…／（）"
    "青岚暮堇松墨胭脂陶赭月烟玉晚玫砂琥"
    "纸晶阅览室卷首序一二三四五六七八九十零"
    "书架小说漫画纪年随身藏书源格式问答"
)


class DisplayTextCollector(HTMLParser):
    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.stack = []
        self.chars = []

    def handle_starttag(self, tag, attrs):
        attr_map = dict(attrs)
        cls = attr_map.get("class", "")
        is_display = (
            tag in ("h1", "h2", "h3", "blockquote")
            or ("data-display" in attr_map)
            or any(
                k in cls.split()
                for k in (
                    "seal",
                    "rail-text",
                    "wordmark",
                    "specimen-page",
                    "book-leaf",
                    "spine-label",
                    "chapter-num",
                    "folio-title",
                )
            )
        )
        self.stack.append((tag, is_display or (self.stack[-1][1] if self.stack else False)))

    def handle_endtag(self, tag):
        for i in range(len(self.stack) - 1, -1, -1):
            if self.stack[i][0] == tag:
                del self.stack[i:]
                break

    def handle_data(self, data):
        if self.stack and self.stack[-1][1]:
            self.chars.append(data)


def collect_text() -> str:
    collector = DisplayTextCollector()
    for path in HTML_FILES:
        collector.feed(path.read_text(encoding="utf-8"))
        collector.close()
        collector.stack.clear()

    glyphs = set("".join(collector.chars))
    for code in range(0x20, 0x7F):
        glyphs.add(chr(code))
    glyphs.update(EXTRA_CHARS)
    glyphs = {ch for ch in glyphs if ord(ch) >= 0x20 and ch not in "\r\n\t"}
    return "".join(sorted(glyphs))


def main():
    font_path = None
    if len(sys.argv) > 1:
        font_path = Path(sys.argv[1])
    elif os.environ.get("NOTO_SERIF_SC_TTF"):
        font_path = Path(os.environ["NOTO_SERIF_SC_TTF"])
    else:
        win_font = Path(r"C:\Windows\Fonts\NotoSerifSC-VF.ttf")
        if win_font.is_file():
            font_path = win_font

    if not font_path or not font_path.is_file():
        raise SystemExit(
            "Usage: python tools/promo-site/subset-font.py <path/to/NotoSerifSC-VF.ttf>"
        )

    text = collect_text()
    OUT_FONT.parent.mkdir(parents=True, exist_ok=True)
    args = [
        str(font_path),
        f"--text={text}",
        f"--output-file={OUT_FONT}",
        "--flavor=woff2",
        "--layout-features=*",
        "--no-hinting",
        "--desubroutinize",
    ]
    ft_subset.main(args)
    size_kb = OUT_FONT.stat().st_size / 1024
    print(f"Wrote {OUT_FONT} ({size_kb:.1f} KiB, {len(text)} unique characters)")


if __name__ == "__main__":
    main()
