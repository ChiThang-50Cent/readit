#!/usr/bin/env python3
"""Build optional Readit phone data from a pinned, lawfully sourced CMUdict file."""
import argparse
from collections import defaultdict
import gzip
from pathlib import Path
import re
import sys

# Restricted to phones used by Readit's existing Viet/English front end. This is not a phonetic
# guarantee for all users or referents; skip alternate entries with conflicting readings.
phones = dict(zip(
    ("AA AE AH AO AW AY B CH D DH EH ER EY F G HH IH IY JH K L M N NG OW OY P R S SH T TH UH UW V W Y Z ZH").split(),
    ("ɑ æ ʌ ɔ aʊ aɪ b tʃ d ð ɛ ɜɹ eɪ f ɡ h ɪ iː dʒ k l m n ŋ oʊ ɔɪ p ɹ s ʃ t θ ʊ uː v w j z ʒ").split(),
))
def convert(tokens):
    parts = []
    for t in tokens:
        phone, stress = (t[:-1], t[-1]) if t[-1:].isdigit() else (t, "")
        if phone not in phones:
            return None
        value = "ə" if phone == "AH" and stress == "0" else phones[phone]
        if phone == "IY" and stress == "0":
            value = "i"
        if stress == "1":
            parts.append("ˈ")
        parts.append(value)
    return "".join(parts)
def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("dictionary", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    rows = defaultdict(set)
    for line in args.dictionary.read_text(encoding="utf-8").splitlines():
        fields = line.partition("#")[0].split()
        if len(fields) < 2 or not re.fullmatch(r"[a-z]{3,24}(?:\(\d+\))?", fields[0]):
            continue
        word = fields[0].partition("(")[0]
        value = convert(fields[1:])
        if value:
            rows[word].add(value)
    selected = sorted((word, next(iter(values))) for word, values in rows.items() if len(values) == 1)
    if not selected:
        raise ValueError("No lowercase CMUdict entries were converted; check the dictionary format and casing.")
    packed = "".join(f"{word}\t{value}\n" for word, value in selected)
    assert packed
    args.output.write_bytes(gzip.compress(packed.encode("utf-8"), compresslevel=9, mtime=0))
    print(f"packed {packed.count(chr(10))} deterministic spellings / {args.output.stat().st_size} bytes")
if __name__ == "__main__":
    main()
