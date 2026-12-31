#!/usr/bin/env python3
"""Replicates Jeyboard 1.1.0 Dict.kt lookup on dict.tsv, incl. longer 简拼,
initials-prefix, mixed full+initials, user phrases, last-choice pin, bigram.
Also simulates smart-memory learning and re-ranking."""
import bisect, math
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
for idx, r in enumerate(rows):
    initials_map[r[1]].append(idx)
for k in initials_map:
    initials_map[k].sort(key=lambda idx: -rows[idx][4])
initials_keys = sorted(initials_map)

syllable_score = {}
for p, i, w, g, fr in rows:
    if len(w) == 1:
        syllable_score[p] = max(syllable_score.get(p, -1), math.log1p(fr))
syllable_score.setdefault("me", 6.0)
ODD = {"hm", "m", "r", "xx", "ng", "n"}

def segment_entry(p, ini):
    k = len(ini)
    if k == 0 or not p:
        return None
    if k == 1:
        return (p,) if p in syllable_score else None
    from functools import lru_cache
    @lru_cache(maxsize=None)
    def go(pos, used):
        if used == k:
            return () if pos == len(p) else None
        if pos >= len(p):
            return None
        for end in range(pos + 1, min(len(p), pos + 6) + 1):
            s = p[pos:end]
            if s[0] == ini[used] and s in syllable_score:
                r = go(end, used + 1)
                if r is not None:
                    return (s,) + r
        return None
    return go(0, 0)

segmented = [segment_entry(p, i) for p, i, w, g, fr in rows]

def exact_syllable_count(s):
    dp = [-1] * (len(s) + 1)
    dp[0] = 0
    for pos in range(len(s)):
        if dp[pos] < 0:
            continue
        for end in range(pos + 1, min(len(s), pos + 6) + 1):
            syl = s[pos:end]
            if syl in ODD:
                continue
            if syl in syllable_score and dp[end] < 0:
                dp[end] = dp[pos] + 1
    return dp[len(s)] if dp[len(s)] > 0 else None

def segment_input(inp):
    if len(inp) < 3:
        return inp
    n = len(inp)
    best = [float("-inf")] * (n + 1)
    prev = [-1] * (n + 1)
    best[0] = 0.0
    for pos in range(n):
        if best[pos] == float("-inf"):
            continue
        for end in range(pos + 1, min(n, pos + 6) + 1):
            s = inp[pos:end]
            if s not in syllable_score or s in ODD:
                continue
            v = best[pos] + syllable_score[s] - 9.0
            if v > best[end]:
                best[end] = v
                prev[end] = pos
    if best[n] == float("-inf") or prev[n] < 0:
        cut = n - 1
        while cut > 0 and (best[cut] == float("-inf") or prev[cut] < 0):
            cut -= 1
        if cut <= 0:
            return inp
        return segment_input(inp[:cut]) + " " + inp[cut:]
    parts, cur = [], n
    while cur > 0:
        p = prev[cur]
        if p < 0:
            return inp
        parts.append(inp[p:cur])
        cur = p
    return " ".join(reversed(parts))

def exact_range(arr, s):
    return range(bisect.bisect_left(arr, s), bisect.bisect_right(arr, s))

def prefix_range(arr, s):
    lo = bisect.bisect_left(arr, s)
    hi = bisect.bisect_left(arr, s[:-1] + chr(ord(s[-1]) + 1)) if s else len(arr)
    return range(lo, hi)

def lookup(s, top=8, boost=None, last_choice=None, prev_word=None,
           bigram=None, user_words=None):
    boost = boost or {}
    bigram = bigram or {}
    user_words = user_words or []
    variants = {s, s.replace("v", "u"), s.replace("nu", "nv").replace("lu", "lv")}
    best = {}
    def learned(w):
        b = 0.0
        if boost.get(w, 0) > 0:
            b += min(18.0, math.log1p(boost[w]) * 6.0)
        if w == last_choice:
            b += 70.0
        if prev_word:
            bi = bigram.get(f"{prev_word}|{w}", 0)
            if bi > 0:
                b += min(35.0, math.log1p(bi) * 12.0)
        return b
    def offer(idx, bonus, consumed):
        w, g = rows[idx][2], rows[idx][3]
        score = bonus + logfreq[idx] + learned(w)
        if w not in best or score > best[w][0]:
            best[w] = (score, g, consumed)
    def offer_user(uw, bonus, consumed):
        w, p, i, g, c = uw
        score = bonus + math.log1p(c) * 2.0 + learned(w)
        if w not in best or score > best[w][0]:
            best[w] = (score, g, consumed)
    for uw in user_words:
        w, p, i, g, c = uw
        if s == p or s == i:
            offer_user(uw, 88.0 + min(18, c * 3), len(s))
        elif len(s) >= 2 and (p.startswith(s) or i.startswith(s)):
            offer_user(uw, 70.0, len(s))
        elif 2 <= len(p) < len(s) and s.startswith(p):
            offer_user(uw, 55.0, len(p))
    for v in variants:
        rank = 0
        for idx in exact_range(pinyins, v):
            if len(rows[idx][2]) == 1 and rows[idx][0] in ODD:
                continue
            elif len(rows[idx][2]) == 1:
                offer(idx, 70 - max(0, rank - 2) * 4, len(s)); rank += 1
            else:
                p, i = rows[idx][0], rows[idx][1]
                avg = len(p) / max(1, len(i))
                penalty = 14 if avg <= 2.0 else (7 if avg < 2.5 else 0)
                offer(idx, 72 + min(28, logfreq[idx] * 2.2) - penalty, len(s))
        for idx in prefix_range(pinyins, v):
            p = rows[idx][0]
            if p == v:
                continue
            offer(idx, 65 - min(24, (len(p) - len(v)) * 2), len(s))
        for k in range(1, len(v)):
            for idx in exact_range(pinyins, v[:k]):
                offer(idx, 20 + k * 3, k)
        if len(v) >= 2:
            lst = initials_map.get(v)
            if lst:
                bonus = 44.0 + min(28, (len(v) - 1) * 7)
                for idx in lst[:60]:
                    offer(idx, bonus, len(s))
            if len(v) >= 3:
                offered = 0
                for ki in prefix_range(initials_keys, v):
                    key = initials_keys[ki]
                    if key == v:
                        continue
                    for idx in initials_map[key][:8]:
                        offer(idx, 38.0 + len(v) * 4.0, len(s))
                        offered += 1
                    if offered > 400:
                        break
        if len(v) >= 3:
            for k in range(2, len(v)):
                head, tail = v[:k], v[k:]
                sc = exact_syllable_count(head)
                if sc is None:
                    continue
                for idx in prefix_range(pinyins, head):
                    seg = segmented[idx]
                    if not seg or len(seg) <= sc:
                        continue
                    if sum(len(x) for x in seg[:sc]) != k:
                        continue
                    ini = rows[idx][1]
                    if len(ini) < sc + len(tail):
                        continue
                    if ini[sc:sc + len(tail)] != tail:
                        continue
                    offer(idx, 62.0 if len(ini) == sc + len(tail) else 54.0, len(s))
    ranked = sorted(best.items(), key=lambda kv: -kv[1][0])[:top]
    return [(w, g, c) for w, (sc, g, c) in ranked]

def show(label, s, **kw):
    res = lookup(s, **kw)
    print(label, s, "=>", " | ".join(
        f"{w}({g})" + (f"[{c}]" if c < len(s) else "") for w, g, c in res))

print(f"dict entries={len(rows)} segmented={sum(1 for x in segmented if x)}")
tests = ["nihao", "xiexie", "xuexi", "wo", "pengyou", "diannao", "shouji",
         "jianpan", "yingyu", "zhongwen", "jintian", "mingtian", "gongzuo",
         "xuexiao", "chifan", "shuijiao", "nh", "bj", "sj", "zg", "xx", "wm",
         "wsm", "mwt", "dbq", "bhys", "zmy", "bhy", "nih", "zhongg",
         "zhonggr", "laoshis", "woai", "woaixuexi", "nihaoma", "lvse",
         "meiwenti", "zhongguo", "beijing", "xihuan", "weishenme", "zenme"]
for t in tests:
    show("lookup", t)
for t in ["nihao", "woaixuexi", "nihaoma", "xuexiyingyu", "zhongguoren", "nh", "nihm"]:
    print("preedit", t, "=>", segment_input(t))

# ---- smart-memory simulation ----
print("\n-- learning simulation --")
# (a) last-choice pin: user picks 拟好-ish rare word for nihao twice -> pinned top
# use a real non-top candidate for 'sj': 手机 is not top; choose it, then retype
print("before learn sj top:", [w for w, g, c in lookup("sj", top=5)])
show("after choosing 手机 for sj (last-choice pin)", "sj", last_choice="手机",
     boost={"手机": 3})
# (b) bigram: after 我, 爱 boosted
print("woai candidates plain:", [w for w, g, c in lookup("ai", top=5)])
show("ai after prev=我 with bigram 我|爱 x5", "ai", prev_word="我",
     bigram={"我|爱": 5})
# (c) user phrase learned from repeated sequence 你好+吗 -> 你好吗 (nhm / nihaoma)
uw = [("你好吗", "nihaoma", "nhm", "hello ? ", 2)]
show("learned phrase via 简拼", "nhm", user_words=uw)
show("learned phrase via full pinyin", "nihaoma", user_words=uw)
uw2 = [("我爱学习", "woaixuexi", "waxx", "I love study", 3)]
show("learned phrase via 简拼", "waxx", user_words=uw2)
# (d) boost alone re-ranks: 谢谢 chosen often for xx
show("xx with boost 谢谢 x20", "xx", boost={"谢谢": 20})
