#!/usr/bin/env python3
"""Verify Jeyboard 1.2.0 lookup additions on dict.tsv: typo correction
(one-edit fuzzy), smart segmentation of long input, apostrophe separators,
gloss difficulty levels, never-empty candidates, and lookup timing.
Mirrors Dict.kt logic for these paths."""
import bisect, math, time
from collections import defaultdict

PATH = "/home/hatch/workspace/jeyboard/app/src/main/assets/dict.tsv"
rows = []
with open(PATH, encoding="utf-8") as f:
    for line in f:
        p, i, w, g, fr = line.rstrip("\n").split("\t")
        rows.append((p, i, w, g, int(fr)))
pinyins = [r[0] for r in rows]
logfreq = [math.log1p(r[4]) for r in rows]
initials_map = defaultdict(list)
best_exact = {}
prefix_lists = defaultdict(list)
for idx, (p, i, w, g, fr) in enumerate(rows):
    initials_map[i].append(idx)
    cur = best_exact.get(p)
    if cur is None or logfreq[idx] + len(w) * 0.8 > logfreq[cur] + len(rows[cur][2]) * 0.8:
        best_exact[p] = idx
    for ln in range(1, min(3, len(p)) + 1):
        prefix_lists[p[:ln]].append(idx)
for k in initials_map:
    initials_map[k].sort(key=lambda idx: -rows[idx][4])
prefix_top = {}
for k, v in prefix_lists.items():
    v.sort(key=lambda idx: -logfreq[idx])
    prefix_top[k] = v[:80]

ODD = {"hm", "m", "r", "xx", "ng", "n"}
ADJ = {
    'q': "wa", 'w': "qeas", 'e': "wrds", 'r': "etdf", 't': "ryfg",
    'y': "tugh", 'u': "yijh", 'i': "uokj", 'o': "iplk", 'p': "ol",
    'a': "qwsz", 's': "awedxz", 'd': "serfcx", 'f': "drtgvc",
    'g': "ftyhbv", 'h': "gyujnb", 'j': "huikmn", 'k': "jiolm",
    'l': "kop", 'z': "asx", 'x': "zsdc", 'c': "xdfv", 'v': "cfgb",
    'b': "vghn", 'n': "bhjm", 'm': "njk",
}

def difficulty(freq, gloss):
    level = 1 if freq >= 20000 else 2 if freq >= 6000 else 3 if freq >= 1500 \
        else 4 if freq >= 200 else 5
    g = gloss.split(" / ")[0].strip()
    if len(g) > 18 or g.count(" ") >= 3:
        level += 1
    if 1 <= len(g) <= 4 and " " not in g and level > 1 and freq >= 3000:
        level -= 1
    return max(1, min(5, level))

def fuzzy_variants(inp):
    out = []
    seen = set()
    def add(v):
        if v and v != inp and v not in seen:
            seen.add(v); out.append(v)
    n = len(inp)
    for i in range(n):
        add(inp[:i] + inp[i+1:])
    for i in range(n - 1):
        add(inp[:i] + inp[i+1] + inp[i] + inp[i+2:])
    for i in range(n):
        for c in ADJ.get(inp[i], "") + "aeiou":
            if c != inp[i]:
                add(inp[:i] + c + inp[i+1:])
    for i in range(n + 1):
        for c in "aeiougn":
            add(inp[:i] + c + inp[i:])
    for a, b in [("zh", "z"), ("z", "zh"), ("ch", "c"), ("c", "ch"),
                 ("sh", "s"), ("s", "sh")]:
        at = inp.find(a)
        while at >= 0:
            add(inp[:at] + b + inp[at+len(a):])
            at = inp.find(a, at + 1)
    if inp.startswith("n"): add("l" + inp[1:])
    if inp.startswith("l"): add("n" + inp[1:])
    if inp.startswith("f"): add("h" + inp[1:])
    if inp.startswith("h"): add("f" + inp[1:])
    if inp.startswith("r"): add("l" + inp[1:])
    for a, b in [("eng", "en"), ("en", "eng"), ("ing", "in"), ("in", "ing"),
                 ("ang", "an"), ("an", "ang")]:
        if inp.endswith(a):
            add(inp[:n-len(a)] + b)
    return out

def segment_phrase(inp, allow_partial=False):
    n = len(inp)
    NEG = float("-inf")
    best = [NEG] * (n + 1)
    prev_pos = [-1] * (n + 1)
    prev_idx = [-1] * (n + 1)
    seg_count = [0] * (n + 1)
    best[0] = 0.0
    for pos in range(n):
        if best[pos] == NEG:
            continue
        if inp[pos] == "'":
            if best[pos] > best[pos + 1]:
                best[pos + 1] = best[pos]
                prev_pos[pos + 1] = pos
                prev_idx[pos + 1] = -2
                seg_count[pos + 1] = seg_count[pos]
            continue
        for end in range(pos + 1, min(n, pos + 12) + 1):
            if inp[end - 1] == "'":
                break
            sub = inp[pos:end]
            idx = best_exact.get(sub)
            penalty = 0.0
            if idx is None and len(sub) >= 4:
                for d in range(len(sub)):
                    hit = best_exact.get(sub[:d] + sub[d+1:])
                    if hit is not None:
                        idx = hit
                        penalty = 18.0
                        break
            if idx is None and len(sub) >= 3:
                for d in range(len(sub) + 1):
                    for c in "aeiou":
                        hit = best_exact.get(sub[:d] + c + sub[d:])
                        if hit is not None:
                            idx = hit
                            penalty = 18.0
                            break
                    if idx is not None:
                        break
            if idx is None:
                continue
            value = best[pos] + logfreq[idx] * 2.2 + len(rows[idx][2]) ** 2 * 6.0 - 14.0 - penalty
            if len(rows[idx][2]) == 1:
                value -= 12.0
            if logfreq[idx] < 6.9:
                value -= 10.0
            if value > best[end]:
                best[end] = value
                prev_pos[end] = pos
                prev_idx[end] = idx
                seg_count[end] = seg_count[pos] + 1
    target = n
    if best[n] == NEG or seg_count[n] == 0:
        if not allow_partial:
            return None
        cand = [t for t in range(n - 1, 0, -1) if best[t] != NEG and seg_count[t] > 0]
        if not cand:
            return None
        target = cand[0]
    if not allow_partial and seg_count[target] < 2 and "'" not in inp:
        return None
    parts = []
    cur = target
    while cur > 0:
        idx, p = prev_idx[cur], prev_pos[cur]
        if p < 0:
            return None
        if idx >= 0:
            parts.append(idx)
        cur = p
    parts.reverse()
    if not parts:
        return None
    word = "".join(rows[i][2] for i in parts)
    remainder = inp[target:].replace("'", "") if target < n else ""
    gloss = " ".join(rows[i][3].split(" / ")[0].strip() for i in parts).strip()
    level = max(difficulty(rows[i][4], rows[i][3]) for i in parts)
    return (word + remainder, gloss, n, min(20.0, best[target] / 4.0), level, True)

def lookup(inp, top=60):
    if "'" in inp:
        clean = inp.replace("'", "")
        out = []
        seg = segment_phrase(inp)
        if seg:
            out.append((seg[0], seg[1], seg[2], 200.0 + seg[3], seg[4], True))
        def map_consumed(c):
            seen = 0
            for i, ch in enumerate(inp):
                if seen >= c:
                    return i
                if ch != "'":
                    seen += 1
            return len(inp)
        for cand in lookup(clean, top):
            if any(o[0] == cand[0] for o in out):
                continue
            out.append((cand[0], cand[1], map_consumed(cand[2]), cand[3], cand[4], cand[5]))
        return out[:top]
    best = {}
    def offer(idx, bonus, consumed):
        w = rows[idx][2]
        score = bonus + logfreq[idx]
        if w not in best or score > best[w][3]:
            best[w] = (w, rows[idx][3], consumed, score,
                       difficulty(rows[idx][4], rows[idx][3]), False)
    # exact
    lo = bisect.bisect_left(pinyins, inp)
    hi = bisect.bisect_right(pinyins, inp)
    rank = 0
    for i in range(lo, hi):
        if len(rows[i][2]) == 1:
            if rows[i][0] in ODD:
                continue
            offer(i, 70.0 - max(0, rank - 2) * 4.0, len(inp)); rank += 1
        else:
            avg = len(rows[i][0]) / max(1, len(rows[i][1]))
            penalty = 14.0 if avg <= 2.0 else 7.0 if avg < 2.5 else 0.0
            offer(i, 72.0 + min(28.0, logfreq[i] * 2.2) - penalty, len(inp))
    # prefix
    if len(inp) <= 3:
        for i in prefix_top.get(inp, []):
            if pinyins[i] == inp:
                continue
            offer(i, 65.0 - min(24, (len(pinyins[i]) - len(inp)) * 2), len(inp))
    else:
        lo = bisect.bisect_left(pinyins, inp)
        hi = bisect.bisect_left(pinyins, inp[:-1] + chr(ord(inp[-1]) + 1))
        for i in range(lo, min(hi, lo + 4000)):
            if pinyins[i] == inp:
                continue
            offer(i, 65.0 - min(24, (len(pinyins[i]) - len(inp)) * 2), len(inp))
    # consumed prefix
    for k in range(1, len(inp)):
        sub = inp[:k]
        lo = bisect.bisect_left(pinyins, sub)
        hi = bisect.bisect_right(pinyins, sub)
        for i in range(lo, hi):
            offer(i, 20.0 + k * 3.0, k)
    # initials exact
    if len(inp) >= 2 and initials_map.get(inp):
        bonus = 44.0 + min(28, (len(inp) - 1) * 7)
        for idx in initials_map[inp][:60]:
            offer(idx, bonus, len(inp))
    has_full = any(c[2] == len(inp) for c in best.values())
    if len(inp) >= 5:
        seg = segment_phrase(inp)
        if seg:
            base = 58.0 if has_full else 96.0 if len(inp) >= 7 and seg[3] >= 10.0 else 40.0
            scored = (seg[0], seg[1], seg[2], base + seg[3], seg[4], True)
            if seg[0] not in best or scored[3] > best[seg[0]][3]:
                best[seg[0]] = scored
    # fuzzy pinyin always (approx: transforms inside fuzzy_variants that
    # change sh/ch/zh/n/l/f/h/r or -n/-ng endings)
    for variant in fuzzy_variants(inp):
        if any(t in variant for t in ("sh", "ch", "zh")) or variant[:1] in "nlfhr" \
                or variant.endswith(("eng", "ing", "ang")):
            lo = bisect.bisect_left(pinyins, variant)
            hi = bisect.bisect_right(pinyins, variant)
            for i in range(lo, hi):
                if len(rows[i][2]) == 1 and rows[i][0] in ODD:
                    continue
                offer(i, 44.0, len(inp))
    if not has_full and len(inp) >= 3:
        for variant in fuzzy_variants(inp):
            lo = bisect.bisect_left(pinyins, variant)
            hi = bisect.bisect_right(pinyins, variant)
            for i in range(lo, hi):
                if len(rows[i][2]) == 1 and rows[i][0] in ODD:
                    continue
                offer(i, 46.0, len(inp))
            if len(variant) >= 3 and initials_map.get(variant):
                for idx in initials_map[variant][:20]:
                    offer(idx, 42.0, len(inp))
    if not any(c[2] == len(inp) for c in best.values()):
        partial = segment_phrase(inp, allow_partial=True)
        if partial:
            scored = (partial[0], partial[1], partial[2], 34.0 + partial[3],
                      partial[4], True)
            if partial[0] not in best or scored[3] > best[partial[0]][3]:
                best[partial[0]] = scored
    if not best:
        return [(inp, "", len(inp), 1.0, 3, False)]
    return sorted(best.values(), key=lambda c: -c[3])[:top]

def show(inp, n=5):
    cands = lookup(inp)
    print(f"{inp:28s} -> " + " | ".join(
        f"{c[0]}({c[1].split(' / ')[0][:20]},L{c[4]},吃{c[2]})" for c in cands[:n]))
    return cands

print("== regression ==")
for inp in ["nihao", "xiexie", "xuexi", "jianpan", "yingyu", "nh", "bhys", "hao"]:
    show(inp)
print("== typo correction ==")
for inp in ["nihap", "niha", "niihao", "xuexii", "jianpn", "zhongwn",
            "xuexi ", "pengyuo", "diannaoo", "shouji".replace("sh", "s")]:
    show(inp.strip())
print("== segmentation / long input ==")
for inp in ["woaixuexiyingyu", "nihaomawoshijie", "wojintianquxuexiao",
            "ni'hao'ma", "woaixuexi", "zhongguorenmin",
            "mngtianwoyaoshangbanle", "xyzabc", "nihaoxyz"]:
    show(inp)
print("== difficulty examples ==")
by_word = {}
for p, i, w, g, fr in rows:
    if w not in by_word or fr > by_word[w][4]:
        by_word[w] = (p, i, w, g, fr)
for w in ["你好", "谢谢", "学习", "键盘", "英语", "放弃", "学术", "电脑",
          "朋友", "好好", "锕", "龘"]:
    r = by_word.get(w)
    if r:
        print(f"{w} freq={r[4]} gloss={r[3][:40]!r} level={difficulty(r[4], r[3])}")
for level in range(1, 6):
    examples = [r for r in rows if difficulty(r[4], r[3]) == level and len(r[2]) == 2][:3]
    print(f"level {level}: " + ", ".join(
        f"{r[2]}={r[3].split(' / ')[0][:16]}" for r in examples))
print("== timing (avg per lookup, ms) ==")
for inp in ["n", "ni", "nih", "nihao", "nihap", "woaixuexiyingyu",
            "nihaomawoshijie", "jianpan", "zhongwn"]:
    reps = 200
    t0 = time.perf_counter()
    for _ in range(reps):
        lookup(inp)
    print(f"{inp:22s} {(time.perf_counter()-t0)/reps*1000:.3f} ms")
