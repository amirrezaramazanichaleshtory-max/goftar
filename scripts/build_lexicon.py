#!/usr/bin/env python3
"""Builds app/src/main/assets/lexicon_en_fa.json from scripts/lexicon_source.txt and checks it."""
import json, os, re, sys
HERE = os.path.dirname(os.path.abspath(__file__))
SRC = os.path.join(HERE, 'lexicon_source.txt')
OUT = os.path.join(HERE, '..', 'app', 'src', 'main', 'assets', 'lexicon_en_fa.json')

NEVER_CONVERT = [
    # Established Persian words (loanwords long part of the everyday language) ...
    "تلفن", "تلویزیون", "رادیو", "کامپیوتر", "اینترنت", "موبایل", "فایل", "سایت", "تست", "پست", "چت", "کد", "بانک",
    "دکتر", "پارک", "فیلم", "ماشین", "اتوبوس", "تاکسی", "مترو", "هتل", "کافه", "رستوران", "پیتزا", "ساندویچ", "کیک",
    "تیم", "فوتبال", "والیبال", "بسکتبال", "کلاس", "پلیس", "لامپ", "باتری", "شارژ", "سینما", "تئاتر", "کنسرت", "کارت",
    "استرس", "سریال", "گراف", "چارت", "هک", "پنل",
    # ... and ordinary Persian words that look like spellings of English words.
    "پول", "رو", "ریز", "کار", "بار", "تور", "مد", "سس", "سوپ", "شیر", "چک", "مدل", "فرم", "فلش", "کش", "رم", "سیل",
    "شور", "دیوار", "بله", "ویزا", "ورد", "زوم", "لول", "فن", "ریل", "گول", "کول", "جیم", "میم", "لگ", "دیت", "سینگل",
]

def main():
    entries, seen_fa, problems = [], {}, []
    for ln, line in enumerate(open(SRC, encoding='utf-8'), 1):
        line = line.strip()
        if not line or line.startswith('#'): continue
        parts = [p.strip() for p in line.split('|')]
        if len(parts) != 3: problems.append(f'{ln}: bad line'); continue
        en, fa, cat = parts
        forms = []
        for f in fa.split(';'):
            f = f.strip().rstrip('\u200c')
            if not f: continue
            if re.search(r'[A-Za-z؛,.]', f): problems.append(f'{ln}: bad spelling {f!r}')
            k = re.sub(r'[\s\u200c]+', ' ', f)
            if k in seen_fa and seen_fa[k] != en: problems.append(f'{ln}: {f} already maps to {seen_fa[k]}')
            seen_fa[k] = en
            if f not in forms: forms.append(f)
        entries.append({'en': en, 'fa': forms, 'cat': cat})
    never = NEVER_CONVERT
    words = sum(1 for e in entries)
    if problems:
        print('\n'.join(problems)); sys.exit(1)
    if words < 400: print(f'only {words} entries'); sys.exit(1)
    json.dump({'version': 1, 'never_convert': never, 'entries': entries}, open(OUT, 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    conv = sum(1 for e in entries if not all(re.sub(r'[\s\u200c]+',' ',f) in never for f in e['fa']))
    print(f'{words} entries ({conv} convertible by default), {len(never)} never-convert words -> {os.path.relpath(OUT)}')

main()
