#!/usr/bin/env python3
"""Verify 1.2.3 ranking (mirror Dict.lookup tiers, no user learning):
exact > prefix generally, common single chars visible, prefix inclusion
guarantee. Broad syllable audit — jian/yu are just two samples."""
import bisect
import collections
import math
from pathlib import Path

ASSETS = Path(__file__).resolve().parent.parent / "app/src/main/assets"
rows = []
for line in (ASSETS / "dict.tsv").read_text(encoding="utf-8").splitlines():
    p, ini, w, g, f = line.split("\t")
    rows.append((p, ini, w, g, int(f)))
pinyins = [r[0] for r in rows]
compounds = collections.defaultdict(list)
for p, ini, w, g, f in rows:
    if len(w) > 1:
        compounds[w[0]].append((p, f))


def match_sum(w, p):
    return sum(f for cp, f in compounds[w] if cp.startswith(p))
initials_map = collections.defaultdict(list)
for i, r in enumerate(rows):
    initials_map[r[1]].append(i)
for k in initials_map:
    initials_map[k].sort(key=lambda i: -math.log(1 + rows[i][4]))
prefix_top = collections.defaultdict(list)
for i, r in enumerate(rows):
    for ln in range(1, min(3, len(r[0])) + 1):
        prefix_top[r[0][:ln]].append(i)
for k in prefix_top:
    prefix_top[k].sort(key=lambda i: -math.log(1 + rows[i][4]))
    prefix_top[k] = prefix_top[k][:80]
primary = {}
for p, ini, w, g, f in rows:
    if len(w) == 1:
        support = match_sum(w, p) + f * 0.02
        if w not in primary or support > primary[w][1]:
            primary[w] = (p, support)
word_pinyin = collections.defaultdict(set)
for p, ini, w, g, f in rows:
    word_pinyin[w].add(p)


def lookup(inp, top=60):
    best = {}
    prefix_best = {}

    def offer(i, bonus):
        p, ini, w, g, f = rows[i]
        s = bonus + math.log(1 + f)
        if w not in best or s > best[w]:
            best[w] = s

    lo = bisect.bisect_left(pinyins, inp)
    hi = bisect.bisect_right(pinyins, inp)
    rank = 0
    for i in range(lo, hi):
        p, ini, w, g, f = rows[i]
        if len(w) == 1:
            own = f if primary[w][0] == p else f * 0.1
            cl = math.log(1 + own + 0.5 * match_sum(w, p))
            secondary = 0 if primary[w][0] == p else 12
            offer(i, 88 + cl * 1.6 - min(18, rank * 0.35) - secondary)
            rank += 1
        else:
            avg = len(p) / max(1, len(ini))
            pen = 14 if avg <= 2 else 7 if avg < 2.5 else 0
            offer(i, 104 + min(16, math.log(1 + f) * 1.2) - pen)
    if len(inp) <= 3:
        cand_idx = prefix_top.get(inp, [])
    else:
        plo = bisect.bisect_left(pinyins, inp)
        phi = plo
        while phi < len(rows) and pinyins[phi].startswith(inp):
            phi += 1
        cand_idx = range(plo, min(phi, plo + 4000))
    for i in cand_idx:
        p, ini, w, g, f = rows[i]
        if p == inp:
            continue
        offer(i, 60 - min(20, (len(p) - len(inp)) * 2))
        prefix_best[w] = best[w]
    if len(inp) >= 2 and inp in initials_map:
        bonus = 44 + min(28, (len(inp) - 1) * 7)
        for i in initials_map[inp][:60]:
            offer(i, bonus)
    result = sorted(best.items(), key=lambda x: -x[1])[:top]
    result = list(result)
    for gi, (w, s) in enumerate(
            sorted(prefix_best.items(), key=lambda x: -x[1])[:3]):
        if all(rw != w for rw, _ in result):
            result.insert(min(20 + gi * 6, len(result)), (w, best[w]))
            result = result[:top]
    return result


SYLLABLES = """shi de le wo ta zai you ren da xiao shang xia lai qu shuo kan ting
xiang dao gei ba bei rang cong dui he ye hai dou hui neng yao jiu zhe na mei
guo zi li hou qian dong xi nan jian yu ni hao xue jia guo2 zhong wen ri yue
shui huo shan chuan tian di feng yu2 yun dian che ma long hu niao hua cao
shu lin sen jin mu tu wang yu3 xin shou kou er mu2 zu jian2""".split()
SYLLABLES = [s.rstrip("0123456789") for s in SYLLABLES]
SYLLABLES = list(dict.fromkeys(SYLLABLES))

fails = []
print(f"{'input':8} {'first':6} exact?  top8")
for s in SYLLABLES:
    r = lookup(s)
    if not r:
        fails.append((s, "empty"))
        continue
    first = r[0][0]
    exact = s in word_pinyin[first]
    if not exact:
        fails.append((s, f"first={first} pinyin={word_pinyin[first]}"))
    print(f"{s:8} {first:6} {str(exact):6}  " +
          " ".join(w for w, _ in r[:8]))

print("\nregression:")
for inp, want in [("nihao", "你好"), ("jianpan", "键盘"), ("xuexi", "学习"),
                  ("jian", None), ("yu", None)]:
    r = lookup(inp)
    pos = {w: i + 1 for i, (w, _) in enumerate(r)}
    print(inp, [w for w, _ in r[:10]],
          {t: pos.get(t) for t in ["键盘", "预", "间", "见", "于", "与", "语"]
           if t in pos})
    if want and r[0][0] != want:
        fails.append((inp, f"want {want} first, got {r[0][0]}"))

# common single chars visible: for each syllable, the 5 highest
# effective-freq exact singles should mostly be within first 15
vis_fail = []
for s in SYLLABLES:
    singles = [r for r in rows if r[0] == s and len(r[2]) == 1]
    singles.sort(key=lambda r: -(
        (r[4] if primary[r[2]][0] == r[0] else r[4] * 0.1)
        + 0.5 * match_sum(r[2], r[0])))
    pos = {w: i + 1 for i, (w, _) in enumerate(lookup(s))}
    for r in singles[:5]:
        if pos.get(r[2], 999) > 15:
            vis_fail.append((s, r[2], pos.get(r[2])))
print("\ntop-5 exact singles beyond position 15:", vis_fail[:20],
      f"({len(vis_fail)} total)")
print("FAILURES:", fails if fails else "none")
