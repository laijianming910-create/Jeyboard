#!/usr/bin/env python3
"""Build assets/english.tsv for English-mode candidates.

Sources:
- FrequencyWords en_50k (OpenSubtitles frequency, 50k words with counts)
  https://github.com/hermitdave/FrequencyWords
- google-10000-english 20k list (frequency rank)
  https://github.com/first20hours/google-10000-english
- Jtudy CET word list (~/workspace/jtudy Words.kt): Chinese meanings + level
- Reverse mapping from assets/dict.tsv (CC-CEDICT glosses -> Chinese word)

Output columns: word(lowercase) \t display \t chinese \t score \t difficulty
Sorted by word for binary-search prefix lookup in Dict.lookupEnglish.
"""
import csv
import io
import math
import re
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ASSETS = ROOT / "app/src/main/assets"
JTUDY_WORDS = Path.home() / "workspace/jtudy/app/src/main/java/com/jtudy/app/Words.kt"

URL_50K = ("https://raw.githubusercontent.com/hermitdave/FrequencyWords/"
           "master/content/2018/en/en_50k.txt")
URL_20K = ("https://raw.githubusercontent.com/first20hours/"
           "google-10000-english/master/20k.txt")

# Manual Chinese meanings for very common words where the reverse mapping
# picks an awkward sense.
MANUAL = {
    "hello": "你好", "hi": "你好", "thanks": "谢谢", "thank": "谢谢",
    "english": "英语", "chinese": "中文", "china": "中国",
    "england": "英格兰", "america": "美国", "american": "美国的",
    "keyboard": "键盘", "computer": "电脑", "phone": "手机",
    "study": "学习", "student": "学生", "teacher": "老师",
    "engine": "发动机", "please": "请", "sorry": "对不起",
    "yes": "是的", "no": "不", "ok": "好的", "okay": "好的",
    "love": "爱", "friend": "朋友", "school": "学校", "work": "工作",
    "today": "今天", "tomorrow": "明天", "yesterday": "昨天",
    "morning": "早上", "night": "夜晚", "good": "好", "bad": "坏",
    "big": "大", "small": "小", "happy": "开心", "water": "水",
    "eat": "吃", "sleep": "睡觉", "go": "去", "come": "来",
    "see": "看", "know": "知道", "want": "想要", "like": "喜欢",
    "time": "时间", "day": "天", "people": "人们", "man": "男人",
    "woman": "女人", "money": "钱", "home": "家", "house": "房子",
    "i": "我", "you": "你", "he": "他", "she": "她", "we": "我们",
    "they": "他们", "what": "什么", "where": "哪里", "when": "什么时候",
    "why": "为什么", "how": "怎么", "who": "谁",
}

PROPER = {
    "english", "chinese", "china", "england", "america", "american",
    "london", "beijing", "shanghai", "monday", "tuesday", "wednesday",
    "thursday", "friday", "saturday", "sunday", "january", "february",
    "march", "april", "may", "june", "july", "august", "september",
    "october", "november", "december", "christmas", "internet",
}

WORD_RE = re.compile(r"^[a-z][a-z'-]*$")


def fetch(url: str) -> str:
    with urllib.request.urlopen(url, timeout=60) as r:
        return r.read().decode("utf-8", "replace")


def main() -> None:
    # ---- frequency lists ----
    count50: dict[str, int] = {}
    rank50: dict[str, int] = {}
    for i, line in enumerate(fetch(URL_50K).splitlines()):
        parts = line.split()
        if len(parts) == 2 and WORD_RE.match(parts[0]):
            w = parts[0].strip("-'")
            if w and w not in count50:
                count50[w] = int(parts[1])
                rank50[w] = i + 1
    rank20: dict[str, int] = {}
    for i, line in enumerate(fetch(URL_20K).splitlines()):
        w = line.strip()
        if WORD_RE.match(w) and w not in rank20:
            rank20[w] = i + 1

    # ---- Jtudy CET words: meaning + level ----
    jtudy: dict[str, tuple[str, int]] = {}
    if JTUDY_WORDS.exists():
        for line in JTUDY_WORDS.read_text(encoding="utf-8").splitlines():
            parts = line.split("|")
            if len(parts) >= 4 and WORD_RE.match(parts[0].strip()):
                w = parts[0].strip()
                level = int(parts[1]) if parts[1].strip().isdigit() else 4
                meaning = re.split(r"[；;，,、/]", parts[3].strip())[0].strip()
                if meaning:
                    jtudy[w] = (meaning, level)

    # ---- reverse mapping from dict.tsv glosses ----
    # english word -> (score, chinese); prefer frequent, short Chinese words
    reverse: dict[str, tuple[float, str]] = {}
    dict_path = ASSETS / "dict.tsv"
    for line in dict_path.read_text(encoding="utf-8").splitlines():
        parts = line.split("\t")
        if len(parts) < 5:
            continue
        chinese, gloss = parts[2], parts[3]
        freq = int(parts[4]) if parts[4].isdigit() else 3
        if not (1 <= len(chinese) <= 5):
            continue
        for sense in re.split(r"[;/]", gloss):
            w = sense.strip().lower()
            w = re.sub(r"^to\s+", "", w)
            w = w.strip("() ")
            if not WORD_RE.match(w) or len(w) < 2:
                continue
            score = math.log1p(freq) - (len(chinese) - 2) * 1.2
            old = reverse.get(w)
            if old is None or score > old[0]:
                reverse[w] = (score, chinese)

    # ---- ECDICT translations (EN->ZH) for broad Chinese coverage ----
    ecdict: dict[str, str] = {}
    cache = Path("/tmp/ecdict.csv")
    try:
        raw = cache.read_text(encoding="utf-8", errors="replace") if cache.exists() \
            else fetch("https://raw.githubusercontent.com/skywind3000/ECDICT/master/ecdict.csv")
        for row in csv.DictReader(io.StringIO(raw)):
            w = (row.get("word") or "").strip().lower()
            if not WORD_RE.match(w):
                continue
            trans = (row.get("translation") or "").strip()
            if not trans:
                continue
            first = trans.split("\\n")[0].split("\n")[0].strip()
            first = re.sub(r"^(n|v|vt|vi|adj|adv|prep|pron|conj|interj|abbr|num|art)\.\s*", "", first)
            first = re.split(r"[；;]", first)[0].strip()
            first = re.sub(r"^\[[^\]]*\]\s*", "", first)
            if len(first) > 8:
                first = re.split(r"[,，]", first)[0].strip()
            first = re.sub(r"^(n|v|vt|vi|adj|adv|prep|pron|conj)\.\s*", "", first)
            if first and len(first) <= 14 and w not in ecdict:
                ecdict[w] = first
    except Exception as e:  # offline rebuild: reverse mapping still works
        print("ECDICT unavailable:", e)

    words = set(count50) | set(rank20) | set(jtudy) | set(MANUAL)
    rows = []
    for w in words:
        if len(w) > 24:
            continue
        # score: log frequency from 50k list + rank bonus from 20k list
        score = math.log1p(count50.get(w, 0)) * 10.0
        if w in rank20:
            score += max(0.0, 60.0 - math.log(rank20[w]) * 6.0)
        if w in jtudy:
            score += 25.0
        if w in MANUAL and w != "engine":  # meaning override only, no boost
            score += 85.0
        # Chinese meaning: manual > Jtudy > reverse mapping
        if w in MANUAL:
            chinese = MANUAL[w]
        elif w in jtudy:
            chinese = jtudy[w][0]
        elif w in ecdict:
            chinese = ecdict[w]
        elif w in reverse:
            chinese = reverse[w][1]
        else:
            chinese = ""
        if not chinese and w.endswith("s") and len(w) > 3:
            # plural fallback: students -> student meaning
            for sing in (w[:-1], w[:-2] if w.endswith("es") else ""):
                if sing in MANUAL:
                    chinese = MANUAL[sing]; break
                if sing in jtudy:
                    chinese = jtudy[sing][0]; break
                if sing in ecdict:
                    chinese = ecdict[sing]; break
                if sing in reverse:
                    chinese = reverse[sing][1]; break
        # difficulty 1..5 （绿蓝紫橙红） by effective rank; CET level floors it
        eff_rank = min(rank50.get(w, 99999), rank20.get(w, 99999))
        if eff_rank <= 800:
            level = 1
        elif eff_rank <= 5000:
            level = 2
        elif eff_rank <= 12000:
            level = 3
        elif eff_rank <= 28000:
            level = 4
        else:
            level = 5
        if w in jtudy and eff_rank > 1000:
            level = max(level, 3 if jtudy[w][1] <= 4 else 4)
        if w in MANUAL:
            level = min(level, 2)
        display = w.capitalize() if w in PROPER or w == "i" else w
        rows.append((w, display, chinese, int(score * 10), level))

    rows.sort(key=lambda r: r[0])
    out = ASSETS / "english.tsv"
    with out.open("w", encoding="utf-8") as f:
        for r in rows:
            f.write("\t".join(str(x) for x in r) + "\n")
    with_cn = sum(1 for r in rows if r[2])
    print(f"english.tsv: {len(rows)} words, {with_cn} with Chinese meaning")
    for probe in ("eng", "keyb", "stud", "hell", "thank", "compu"):
        hits = [r for r in rows if r[0].startswith(probe)]
        hits.sort(key=lambda r: -r[3])
        print(probe, "->", [(r[1], r[2], r[4]) for r in hits[:5]])


if __name__ == "__main__":
    main()
