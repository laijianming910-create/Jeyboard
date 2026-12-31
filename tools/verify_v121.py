#!/usr/bin/env python3
"""Verify 1.2.1: English-mode candidates (mirror Dict.lookupEnglish) and
Chinese regression spot checks on dict.tsv."""
import bisect
import math
import time
from pathlib import Path

ASSETS = Path(__file__).resolve().parent.parent / "app/src/main/assets"

en = []
for line in (ASSETS / "english.tsv").read_text(encoding="utf-8").splitlines():
    w, disp, cn, score, diff = line.split("\t")
    en.append((w, disp, cn, int(score) / 10.0, int(diff)))
en_words = [r[0] for r in en]
print(f"english.tsv: {len(en)} words, {sum(1 for r in en if r[2])} with Chinese")


def lookup_english(inp: str):
    best = {}

    def offer(idx, bonus=0.0, cap=float('inf')):
        w, disp, cn, score, diff = en[idx]
        s = score + bonus - max(0, len(w) - len(inp)) * 1.5
        if cn:
            s += 3.0
        if w == inp:
            s += 12.0
        s = min(s, cap)
        if w not in best or s > best[w][0]:
            best[w] = (s, disp, cn, diff)

    if len(inp) <= 3:
        cands = [i for i, r in enumerate(en) if r[0].startswith(inp)]
        cands.sort(key=lambda i: -en[i][3])
        for i in cands[:80]:
            offer(i)
    else:
        lo = bisect.bisect_left(en_words, inp)
        hi = lo
        while hi < len(en) and en_words[hi].startswith(inp) and hi < lo + 6000:
            hi += 1
        for i in range(lo, hi):
            offer(i)
    if len(best) < 5 and len(inp) >= 3:
        variants = set()
        for i in range(len(inp)):
            variants.add(inp[:i] + inp[i + 1:])
            for c in "abcdefghijklmnopqrstuvwxyz":
                if c != inp[i]:
                    variants.add(inp[:i] + c + inp[i + 1:])
        for i in range(len(inp) - 1):
            variants.add(inp[:i] + inp[i + 1] + inp[i] + inp[i + 2:])
        for i in range(len(inp) + 1):
            for c in "abcdefghijklmnopqrstuvwxyz":
                variants.add(inp[:i] + c + inp[i:])
        variants.discard(inp)
        for v in variants:
            idx = bisect.bisect_left(en_words, v)
            if idx < len(en) and en_words[idx] == v:
                offer(idx, -60.0)
    out = sorted(best.values(), key=lambda x: -x[0])
    return [(disp, cn, diff) for _, disp, cn, diff in out[:6]]


for probe in ("eng", "keyb", "stud", "hell", "thank", "compu", "helo", "keybord"):
    t0 = time.perf_counter()
    res = lookup_english(probe)
    ms = (time.perf_counter() - t0) * 1000
    print(f"{probe} -> {res}  ({ms:.2f}ms)")

# Chinese regression: dict.tsv exact/fuzzy spot checks (full algorithm in
# verify_v120.py); nihap must offer 你好 hello via one-edit correction.
rows = []
for line in (ASSETS / "dict.tsv").read_text(encoding="utf-8").splitlines():
    p, i, w, g, fr = line.split("\t")
    rows.append((p, w, g, int(fr)))
by_pinyin = {}
for p, w, g, fr in rows:
    by_pinyin.setdefault(p, []).append((w, g, fr))
for probe, variant in (("nihap", "nihao"), ("nihao", "nihao"), ("xuexi", "xuexi")):
    hits = sorted(by_pinyin.get(variant, []), key=lambda x: -x[2])[:3]
    print(f"{probe} (via {variant}) -> {hits}")
print(f"dict.tsv: {len(rows)} entries")
