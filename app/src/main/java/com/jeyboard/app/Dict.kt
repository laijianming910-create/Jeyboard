package com.jeyboard.app

import android.content.Context
import kotlin.math.ln
import kotlin.math.min

/** One candidate: Chinese word, English gloss, how many pinyin letters it
 *  consumes, gloss difficulty 1 (easiest, green) .. 5 (hardest, red), and
 *  whether it came from smart segmentation of a long input. */
data class Candidate(
    val word: String, val gloss: String, val consumed: Int, val score: Double,
    val difficulty: Int = 3, val segmented: Boolean = false
)

/**
 * Offline pinyin dictionary (assets/dict.tsv, sorted by pinyin).
 * Sources: CC-CEDICT (CC BY-SA 4.0) for words/pinyin/glosses,
 * jieba dictionary (MIT) for frequency ordering. See README.
 *
 * Lookup mirrors tools/verify_lookup.py:
 * exact pinyin, prefix, consumed-prefix (continuous typing), initials （简拼，
 * exact + prefix, any length), mixed full-syllable + initials (nihm-style),
 * user-learned phrases, last-choice pinning and bigram boosts.
 */
object Dict {
    @Volatile var ready = false
        private set
    var size = 0
        private set

    private var pinyin: Array<String> = emptyArray()
    private var initials: Array<String> = emptyArray()
    private var word: Array<String> = emptyArray()
    private var gloss: Array<String> = emptyArray()
    private var segmented: Array<String> = emptyArray() // "ni|hao", "" if unknown
    private var segParts: Array<Array<String>> = emptyArray()
    private var logFreq: FloatArray = FloatArray(0)
    /** Single-char effective frequency: own freq + 0.5 * frequency of
     *  compounds starting with the char. 预 alone is rare (703) but heads
     *  预测/预先/准备…, so it must still surface for "yu". */
    private var charLogFreq: FloatArray = FloatArray(0)
    /** Primary (most frequent) pinyin per single char; secondary readings
     *  （说 for "shui", 和 for "huo") are penalized so they don't steal
     *  first place from the syllable's own common chars （水/火）. */
    private var primaryPinyin: Map<Char, String> = emptyMap()
    private var initialsMap: Map<String, IntArray> = emptyMap()
    private var initialsKeys: Array<String> = emptyArray()
    private var wordIndex: Map<String, Int> = emptyMap()
    private var syllableScore: Map<String, Double> = emptyMap()
    /** Best entry index per exact pinyin (for segmentation DP). */
    private var bestExact: Map<String, Int> = emptyMap()
    /** Top entries by frequency for 1-3 letter pinyin prefixes, so a single
     *  keystroke never scans/sorts thousands of prefix matches (fast typing). */
    private var prefixTop: Map<String, IntArray> = emptyMap()

    // English-mode candidates (assets/english.tsv, sorted by word):
    // word \t display \t chinese \t score \t difficulty
    private var enWord: Array<String> = emptyArray()
    private var enDisplay: Array<String> = emptyArray()
    private var enChinese: Array<String> = emptyArray()
    private var enScore: FloatArray = FloatArray(0)
    private var enDifficulty: IntArray = IntArray(0)
    private var enPrefixTop: Map<String, IntArray> = emptyMap()
    var englishSize = 0
        private set

    @Synchronized
    fun load(context: Context) {
        if (ready) return
        val lines = ArrayList<String>(110000)
        context.assets.open("dict.tsv").bufferedReader(Charsets.UTF_8).use { reader ->
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isNotEmpty()) lines.add(line)
            }
        }
        val n = lines.size
        pinyin = Array(n) { "" }; initials = Array(n) { "" }
        word = Array(n) { "" }; gloss = Array(n) { "" }
        segmented = Array(n) { "" }
        logFreq = FloatArray(n)
        val initLists = HashMap<String, MutableList<Int>>()
        val wIndex = HashMap<String, Int>(n)
        val syl = HashMap<String, Double>()
        for (i in 0 until n) {
            val parts = lines[i].split('\t')
            if (parts.size < 5) continue
            pinyin[i] = parts[0]; initials[i] = parts[1]
            word[i] = parts[2]; gloss[i] = parts[3]
            logFreq[i] = ln(1.0 + (parts[4].toIntOrNull() ?: 3)).toFloat()
            initLists.getOrPut(parts[1]) { ArrayList() }.add(i)
            val prev = wIndex[parts[2]]
            if (prev == null || logFreq[i] > logFreq[prev]) wIndex[parts[2]] = i
            if (parts[2].length == 1) {
                val s = ln(1.0 + (parts[4].toIntOrNull() ?: 3))
                if (s > (syl[parts[0]] ?: -1.0)) syl[parts[0]] = s
            }
        }
        // Single-char effective frequency by READING: jieba freq is per
        // character, so secondary readings inherit inflated freq （说
        // "shui" freq 219817). Use compounds whose pinyin actually starts
        // with this reading: primary reading = most compound support;
        // secondary readings get their own freq heavily discounted.
        // This also lifts chars like 预 (rare alone, heads 预测/预先）.
        val compoundsByChar = HashMap<Char, MutableList<Pair<String, Double>>>()
        for (i in 0 until n) {
            if (word[i].length > 1) {
                compoundsByChar.getOrPut(word[i][0]) { ArrayList() }
                    .add(pinyin[i] to (kotlin.math.exp(logFreq[i].toDouble()) - 1.0))
            }
        }
        fun matchSum(idx: Int): Double {
            val list = compoundsByChar[word[idx][0]] ?: return 0.0
            var sum = 0.0
            for ((cp, cf) in list) if (cp.startsWith(pinyin[idx])) sum += cf
            return sum
        }
        val primary = HashMap<Char, Pair<String, Double>>()
        val matchSums = DoubleArray(n)
        for (i in 0 until n) {
            if (word[i].length == 1) {
                matchSums[i] = matchSum(i)
                val support = matchSums[i] +
                    (kotlin.math.exp(logFreq[i].toDouble()) - 1.0) * 0.02
                val cur = primary[word[i][0]]
                if (cur == null || support > cur.second) {
                    primary[word[i][0]] = pinyin[i] to support
                }
            }
        }
        primaryPinyin = primary.mapValues { it.value.first }
        charLogFreq = FloatArray(n) { i ->
            if (word[i].length == 1) {
                val own = kotlin.math.exp(logFreq[i].toDouble()) - 1.0
                val ownAdj = if (primaryPinyin[word[i][0]] == pinyin[i]) own
                else own * 0.1
                ln(1.0 + ownAdj + 0.5 * matchSums[i]).toFloat()
            } else logFreq[i]
        }
        // syllables present in words but not as single-char entries
        if (!syl.containsKey("me")) syl["me"] = 6.0
        syllableScore = syl
        size = n
        wordIndex = wIndex
        segParts = Array(n) { emptyArray() }
        val best = HashMap<String, Int>()
        val prefixLists = HashMap<String, MutableList<Int>>()
        for (i in 0 until n) {
            segmented[i] = segmentEntry(pinyin[i], initials[i]) ?: ""
            if (segmented[i].isNotEmpty()) segParts[i] = segmented[i].split('|').toTypedArray()
            val p = pinyin[i]
            val cur = best[p]
            if (cur == null || logFreq[i] + word[i].length * 0.8f >
                logFreq[cur] + word[cur].length * 0.8f) best[p] = i
            for (len in 1..min(3, p.length)) {
                prefixLists.getOrPut(p.substring(0, len)) { ArrayList() }.add(i)
            }
        }
        bestExact = best
        val tops = HashMap<String, IntArray>(prefixLists.size)
        for ((k, v) in prefixLists) {
            v.sortByDescending { logFreq[it] }
            tops[k] = v.take(80).toIntArray()
        }
        prefixTop = tops
        val map = HashMap<String, IntArray>(initLists.size)
        for ((k, v) in initLists) {
            v.sortByDescending { logFreq[it] }
            map[k] = v.toIntArray()
        }
        initialsMap = map
        initialsKeys = map.keys.sorted().toTypedArray()
        runCatching { loadEnglish(context) }
        ready = true
    }

    /** English word list for English-mode completion (assets/english.tsv). */
    private fun loadEnglish(context: Context) {
        val lines = ArrayList<String>(52000)
        context.assets.open("english.tsv").bufferedReader(Charsets.UTF_8).use { reader ->
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isNotEmpty()) lines.add(line)
            }
        }
        val n = lines.size
        enWord = Array(n) { "" }; enDisplay = Array(n) { "" }
        enChinese = Array(n) { "" }; enScore = FloatArray(n)
        enDifficulty = IntArray(n) { 3 }
        val prefixLists = HashMap<String, MutableList<Int>>()
        for (i in 0 until n) {
            val parts = lines[i].split('\t')
            if (parts.size < 5) continue
            enWord[i] = parts[0]; enDisplay[i] = parts[1]
            enChinese[i] = parts[2]
            enScore[i] = (parts[3].toIntOrNull() ?: 0) / 10f
            enDifficulty[i] = (parts[4].toIntOrNull() ?: 3).coerceIn(1, 5)
            for (len in 1..min(3, enWord[i].length)) {
                prefixLists.getOrPut(enWord[i].substring(0, len)) { ArrayList() }.add(i)
            }
        }
        val tops = HashMap<String, IntArray>(prefixLists.size)
        for ((k, v) in prefixLists) {
            v.sortByDescending { enScore[it] }
            tops[k] = v.take(80).toIntArray()
        }
        enPrefixTop = tops
        englishSize = n
    }

    /**
     * English completion candidates: word = English (display form),
     * gloss = Chinese meaning, consumed = typed length. Prefix completion
     * ranked by frequency + learned usage ("en:<word>" in [userBoost]);
     * one-edit typo correction when completions are scarce.
     */
    fun lookupEnglish(
        inputRaw: String,
        userBoost: Map<String, Int>,
        top: Int = 60
    ): List<Candidate> {
        val input = inputRaw.lowercase()
        if (!ready || input.isEmpty() || enWord.isEmpty()) return emptyList()
        val best = HashMap<String, Candidate>()
        fun offer(idx: Int, bonus: Double, capScore: Double = Double.MAX_VALUE) {
            val w = enWord[idx]
            var score = enScore[idx] + bonus -
                (w.length - input.length).coerceAtLeast(0) * 1.5
            val learned = userBoost["en:$w"]
            if (learned != null && learned > 0) {
                score += min(30.0, ln(1.0 + learned) * 8.0)
            }
            if (enChinese[idx].isNotEmpty()) score += 3.0
            if (w == input) score += 12.0
            if (score > capScore) score = capScore
            val old = best[w]
            if (old == null || score > old.score) {
                best[w] = Candidate(
                    enDisplay[idx], enChinese[idx], inputRaw.length,
                    score, enDifficulty[idx]
                )
            }
        }
        if (input.length <= 3) {
            enPrefixTop[input]?.forEach { offer(it, 0.0) }
        } else {
            val lo = lowerBound(enWord, input)
            val hi = min(prefixHi(enWord, input), lo + 6000)
            for (i in lo until hi) offer(i, 0.0)
        }
        // Typo correction: one edit away, exact lookups only, ranked below
        // real completions. Bounded (~26*len binary searches, scarce only).
        if (best.size < 5 && input.length >= 3) {
            val variants = LinkedHashSet<String>()
            for (i in input.indices) variants.add(input.removeRange(i, i + 1))
            for (i in 0 until input.length - 1) {
                variants.add(
                    input.substring(0, i) + input[i + 1] + input[i] +
                        input.substring(i + 2)
                )
            }
            for (i in input.indices) {
                for (c in 'a'..'z') {
                    if (c != input[i]) {
                        variants.add(input.replaceRange(i, i + 1, c.toString()))
                    }
                }
            }
            for (i in 0..input.length) {
                for (c in 'a'..'z') {
                    variants.add(input.substring(0, i) + c + input.substring(i))
                }
            }
            variants.remove(input)
            for (v in variants) {
                val idx = lowerBound(enWord, v)
                if (idx < enWord.size && enWord[idx] == v) offer(idx, -60.0)
            }
        }
        val out = best.values.sortedByDescending { it.score }.toMutableList()
        // The typed word itself is always selectable (unknown words included).
        if (out.none { it.word.equals(input, ignoreCase = true) }) {
            out.add(Candidate(input, "", inputRaw.length, -100.0, 3))
        }
        return out.take(top)
    }

    /** Split an entry's pinyin into exactly initials.length syllables. */
    private fun segmentEntry(p: String, ini: String): String? {
        val k = ini.length
        if (k == 0 || p.isEmpty()) return null
        if (k == 1) return if (syllableScore.containsKey(p)) p else null
        val memo = HashMap<Int, String?>()
        fun go(pos: Int, used: Int): String? {
            if (used == k) return if (pos == p.length) "" else null
            if (pos >= p.length) return null
            val key = pos * 16 + used
            if (memo.containsKey(key)) return memo[key]
            var result: String? = null
            val maxEnd = min(p.length, pos + 6)
            for (end in pos + 1..maxEnd) {
                val s = p.substring(pos, end)
                if (s[0] == ini[used] && syllableScore.containsKey(s)) {
                    val rest = go(end, used + 1)
                    if (rest != null) {
                        result = if (rest.isEmpty()) s else "$s|$rest"
                        break
                    }
                }
            }
            memo[key] = result
            return result
        }
        return go(0, 0)
    }

    private val oddSyllables = setOf("hm", "m", "r", "xx", "ng", "n")

    /** Gloss difficulty 1..5 （绿蓝紫橙红） from word frequency, adjusted by
     *  gloss length/commonness. Calibrated: hello/thanks/study=1 （绿）,
     *  keyboard/English=2 （蓝）, abandon/academic=3 （紫）, rare=4-5 （橙/红）. */
    fun difficulty(freq: Double, gloss: String): Int {
        var level = when {
            freq >= 20000 -> 1
            freq >= 6000 -> 2
            freq >= 1500 -> 3
            freq >= 200 -> 4
            else -> 5
        }
        val g = gloss.substringBefore(" / ").trim()
        if (g.length > 18 || g.count { it == ' ' } >= 3) level++
        if (g.length in 1..4 && !g.contains(' ') && level > 1 && freq >= 3000) level--
        return level.coerceIn(1, 5)
    }

    private fun difficultyOf(idx: Int): Int =
        difficulty(kotlin.math.exp(logFreq[idx].toDouble()) - 1.0, gloss[idx])

    /** Display segmentation of typed pinyin, e.g. "ni hao", "wo ai xue xi".
     *  Falls back to raw input for initials / partial typing. */
    fun segmentInput(input: String): String {
        if (input.contains('\'')) {
            return input.split('\'').filter { it.isNotEmpty() }
                .joinToString(" ' ") { segmentInput(it) }
        }
        if (!ready || input.length < 3) return input
        val n = input.length
        val best = DoubleArray(n + 1) { Double.NEGATIVE_INFINITY }
        val prev = IntArray(n + 1) { -1 }
        best[0] = 0.0
        for (pos in 0 until n) {
            if (best[pos] == Double.NEGATIVE_INFINITY) continue
            for (end in pos + 1..min(n, pos + 6)) {
                val s = input.substring(pos, end)
                val score = syllableScore[s] ?: continue
                if (s in oddSyllables) continue
                val v = best[pos] + score - 9.0
                if (v > best[end]) {
                    best[end] = v
                    prev[end] = pos
                }
            }
        }
        if (best[n] == Double.NEGATIVE_INFINITY || prev[n] < 0) {
            // longest segmentable prefix + raw remainder
            var cut = n - 1
            while (cut > 0 && (best[cut] == Double.NEGATIVE_INFINITY || prev[cut] < 0)) cut--
            if (cut <= 0) return input
            return segmentInput(input.substring(0, cut)) + " " + input.substring(cut)
        }
        val parts = ArrayList<String>()
        var cur = n
        while (cur > 0) {
            val p = prev[cur]
            if (p < 0) return input
            parts.add(input.substring(p, cur))
            cur = p
        }
        return parts.reversed().joinToString(" ")
    }

    /** Number of syllables if [s] segments exactly into whole syllables. */
    private fun exactSyllableCount(s: String): Int? {
        val n = s.length
        val dp = IntArray(n + 1) { -1 }
        dp[0] = 0
        for (pos in 0 until n) {
            if (dp[pos] < 0) continue
            for (end in pos + 1..min(n, pos + 6)) {
                val syl = s.substring(pos, end)
                if (syl in oddSyllables) continue
                if (syllableScore.containsKey(syl) && dp[end] < 0) dp[end] = dp[pos] + 1
            }
        }
        return if (dp[n] > 0) dp[n] else null
    }

    /** Dictionary pinyin/initials/gloss for a word, for sequence learning. */
    fun findWord(w: String): UserWord? {
        val idx = wordIndex[w] ?: return null
        return UserWord(w, pinyin[idx], initials[idx], gloss[idx], 0)
    }

    private fun lowerBound(arr: Array<String>, target: String): Int {
        var lo = 0; var hi = arr.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (arr[mid] < target) lo = mid + 1 else hi = mid
        }
        return lo
    }

    private fun upperBound(arr: Array<String>, target: String): Int {
        var lo = 0; var hi = arr.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (arr[mid] <= target) lo = mid + 1 else hi = mid
        }
        return lo
    }

    private fun prefixHi(arr: Array<String>, v: String): Int =
        if (v.isEmpty()) arr.size else lowerBound(arr, v.dropLast(1) + (v.last() + 1))

    fun lookup(
        input: String,
        userBoost: Map<String, Int>,
        top: Int = 60,
        lastChoiceWord: String? = null,
        prevWord: String? = null,
        bigram: Map<String, Int> = emptyMap(),
        userWords: List<UserWord> = emptyList(),
        prevBigram: Map<String, Int> = emptyMap()
    ): List<Candidate> {
        if (!ready || input.isEmpty()) return emptyList()
        if (input.contains('\'')) return lookupWithSeparators(
            input, userBoost, top, lastChoiceWord, prevWord, bigram, userWords, prevBigram
        )
        val variants = LinkedHashSet<String>()
        variants.add(input)
        variants.add(input.replace('v', 'u'))
        variants.add(input.replace("nu", "nv").replace("lu", "lv"))
        val best = HashMap<String, Candidate>()

        // Learned/context boosts reorder WITHIN a match tier only. The total
        // is capped at 16 so learning can never promote a prefix-only match
        // (键盘 for "jian") above exact matches （间/见/件） — that was the
        // 1.2.2 ranking bug J reported.
        fun learnedBonus(w: String): Double {
            var bonus = 0.0
            val learned = userBoost[w]
            if (learned != null && learned > 0) bonus += min(10.0, ln(1.0 + learned) * 4.0)
            if (w == lastChoiceWord) bonus += 14.0
            // prevBigram is pre-filtered for prevWord by the caller, avoiding a
            // string-concat hash lookup for every offered candidate.
            val bi = if (prevBigram.isNotEmpty()) prevBigram[w]
            else if (prevWord != null) bigram["$prevWord|$w"] else null
            if (bi != null && bi > 0) bonus += min(8.0, ln(1.0 + bi) * 5.0)
            return min(16.0, bonus)
        }

        fun offer(idx: Int, bonus: Double, consumed: Int) {
            val w = word[idx]
            val score = bonus + logFreq[idx] + learnedBonus(w)
            val old = best[w]
            if (old == null || score > old.score) {
                best[w] = Candidate(w, gloss[idx], consumed, score, difficultyOf(idx))
            }
        }

        fun offerUser(uw: UserWord, bonus: Double, consumed: Int) {
            val score = bonus + ln(1.0 + uw.count) * 2.0 + learnedBonus(uw.word)
            val old = best[uw.word]
            if (old == null || score > old.score) {
                val level = when {
                    uw.count >= 8 -> 1
                    uw.count >= 3 -> 2
                    uw.gloss.length > 18 -> 4
                    else -> 3
                }
                best[uw.word] = Candidate(uw.word, uw.gloss, consumed, score, level)
            }
        }

        // user-learned phrases first (strong, they are personal); exact
        // personal phrases top the list, prefix-only ones stay below exact
        // dictionary matches like everything else.
        for (uw in userWords) {
            when {
                input == uw.pinyin || input == uw.initials ->
                    offerUser(uw, 116.0 + min(12, uw.count * 2), input.length)
                input.length >= 2 && (uw.pinyin.startsWith(input) || uw.initials.startsWith(input)) ->
                    offerUser(uw, 70.0, input.length)
                uw.pinyin.length in 2 until input.length && input.startsWith(uw.pinyin) ->
                    offerUser(uw, 55.0, uw.pinyin.length)
            }
        }
        // Best prefix-only matches, guaranteed a slot in the final list even
        // when dozens of exact single chars outrank them （键盘 for "jian").
        val prefixBest = HashMap<String, Double>()

        for (v in variants) {
            // exact pinyin
            val eLo = lowerBound(pinyin, v); val eHi = upperBound(pinyin, v)
            var rank = 0
            for (i in eLo until eHi) {
                if (word[i].length == 1 && pinyin[i] in oddSyllables) {
                    continue
                } else if (word[i].length == 1) {
                    // Exact single chars: gentle rank slope + compound-head
                    // frequency, so 预 surfaces for "yu" instead of being
                    // buried by a steep per-rank penalty (the old -4/rank
                    // pushed it below zero). Gloss may be weak/empty; the
                    // char is still offered.
                    val secondary = if (primaryPinyin[word[i][0]] == pinyin[i]) 0.0 else 12.0
                    offer(
                        i,
                        88.0 + charLogFreq[i] * 1.6 - min(18.0, rank * 0.35) - secondary,
                        input.length
                    )
                    rank++
                } else {
                    val avg = pinyin[i].length.toDouble() / maxOf(1, initials[i].length)
                    val penalty = when {
                        avg <= 2.0 -> 14.0
                        avg < 2.5 -> 7.0
                        else -> 0.0
                    }
                    offer(i, 104.0 + min(16.0, logFreq[i] * 1.2) - penalty, input.length)
                }
            }
            // prefix: input is the start of the word's pinyin. Short inputs
            // use the precomputed top-by-frequency list (a raw range scan for
            // "h"/"sh" touches thousands of entries per keystroke = lag).
            // Prefix tier sits a full band below exact matches: even with
            // the capped learned boost (+16) a prefix word cannot pass a
            // common exact word.
            if (v.length <= 3) {
                val topList = prefixTop[v]
                if (topList != null) {
                    for (i in topList) {
                        if (pinyin[i] == v) continue
                        val diff = pinyin[i].length - v.length
                        offer(i, 60.0 - min(20, diff * 2), input.length)
                        best[word[i]]?.let { prefixBest[word[i]] = it.score }
                    }
                }
            } else {
                val pLo = lowerBound(pinyin, v)
                val pHi = min(prefixHi(pinyin, v), pLo + 4000)
                for (i in pLo until pHi) {
                    if (pinyin[i] == v) continue
                    val diff = pinyin[i].length - v.length
                    offer(i, 60.0 - min(20, diff * 2), input.length)
                    best[word[i]]?.let { prefixBest[word[i]] = it.score }
                }
            }
            // consumed prefix: word pinyin is the start of input (continuous typing)
            for (k in 1 until v.length) {
                val sub = v.substring(0, k)
                val cLo = lowerBound(pinyin, sub); val cHi = upperBound(pinyin, sub)
                for (i in cLo until cHi) {
                    offer(i, 20.0 + k * 3.0, k)
                }
            }
            // initials （简拼） exact, any length; longer = more specific = higher
            if (v.length >= 2) {
                val list = initialsMap[v]
                if (list != null) {
                    val bonus = 44.0 + min(28, (v.length - 1) * 7)
                    val limit = min(60, list.size)
                    for (j in 0 until limit) offer(list[j], bonus, input.length)
                }
                // initials prefix: input is the start of a longer 简拼
                if (v.length >= 3) {
                    val kLo = lowerBound(initialsKeys, v)
                    val kHi = prefixHi(initialsKeys, v)
                    var offered = 0
                    for (ki in kLo until kHi) {
                        val key = initialsKeys[ki]
                        if (key == v) continue
                        val list2 = initialsMap[key] ?: continue
                        val limit = min(8, list2.size)
                        for (j in 0 until limit) {
                            offer(list2[j], 38.0 + v.length * 4.0, input.length)
                            offered++
                        }
                        if (offered > 160) break
                    }
                }
            }
            // mixed: full syllable(s) + initials, e.g. nih -> 你好, zhonggr -> 中国人
            if (v.length >= 3) {
                for (k in 2 until v.length) {
                    val head = v.substring(0, k)
                    val tail = v.substring(k)
                    // head must itself segment into whole syllables
                    val syllableCount = exactSyllableCount(head) ?: continue
                    val mLo = lowerBound(pinyin, head)
                    val mHi = prefixHi(pinyin, head)
                    for (i in mLo until min(mHi, mLo + 3000)) {
                        val parts = segParts[i]
                        if (parts.isEmpty()) continue
                        if (parts.size <= syllableCount) continue
                        var cum = 0
                        for (s in 0 until syllableCount) cum += parts[s].length
                        if (cum != k) continue
                        val ini = initials[i]
                        if (ini.length < syllableCount + tail.length) continue
                        if (ini.substring(syllableCount, syllableCount + tail.length) != tail) continue
                        val exact = ini.length == syllableCount + tail.length
                        offer(i, if (exact) 62.0 else 54.0, input.length)
                    }
                }
            }
        }
        val hasFull = best.values.any { it.consumed == input.length }

        // Smart segmentation for long inputs: best word sequence covering the
        // whole input becomes a candidate, so long pinyin never dead-ends.
        if (input.length >= 5) {
            val seg = segmentPhrase(input)
            if (seg != null) {
                val old = best[seg.word]
                // Only a high-quality segmentation of a longer input tops
                // the list; short inputs are more likely typos, where fuzzy
                // correction should win.
                val base = when {
                    hasFull -> 58.0
                    input.length >= 7 && seg.score >= 10.0 -> 96.0
                    else -> 40.0
                }
                val scored = seg.copy(
                    score = base + seg.score + learnedBonus(seg.word)
                )
                if (old == null || scored.score > old.score) best[seg.word] = scored
            }
        }

        // Fuzzy pinyin （模糊音） always: souji should still offer 手机 even
        // though souji itself has exact words. Ranked below exact matches.
        for (variant in fuzzyPinyinVariants(input)) {
            val eLo = lowerBound(pinyin, variant)
            val eHi = upperBound(pinyin, variant)
            for (i in eLo until eHi) {
                if (word[i].length == 1 && pinyin[i] in oddSyllables) continue
                offer(i, 44.0, input.length)
            }
        }

        // Typo correction: only when nothing matches the full input, try
        // one-edit variants (delete/insert/substitute/transpose, adjacent
        // keys, fuzzy pinyin) via exact lookups, ranked below exact matches.
        if (!hasFull && input.length >= 3) {
            for (variant in fuzzyVariants(input)) {
                val eLo = lowerBound(pinyin, variant)
                val eHi = upperBound(pinyin, variant)
                for (i in eLo until eHi) {
                    if (word[i].length == 1 && pinyin[i] in oddSyllables) continue
                    offer(i, 46.0, input.length)
                }
                if (variant.length >= 3) {
                    val list = initialsMap[variant]
                    if (list != null) {
                        for (j in 0 until min(20, list.size)) {
                            offer(list[j], 42.0, input.length)
                        }
                    }
                }
            }
        }

        // Never show "没有候选词": fall back to a partial segmentation plus
        // the remaining letters, or the raw input itself, always selectable.
        if (best.values.none { it.consumed == input.length }) {
            val partial = segmentPhrase(input, allowPartial = true)
            if (partial != null) {
                val old = best[partial.word]
                val scored = partial.copy(score = 34.0 + partial.score)
                if (old == null || scored.score > old.score) best[partial.word] = scored
            }
        }
        if (best.isEmpty()) {
            return listOf(Candidate(input, "", input.length, 1.0, 3))
        }
        val result = best.values.sortedByDescending { it.score }
            .take(top).toMutableList()
        // Inclusion guarantee (general, not per-word): the best few
        // prefix-completion words always appear in the list, even when a
        // syllable has dozens of exact single chars outranking them.
        // They slot in after the top exact matches, never at position 0.
        val guaranteed = prefixBest.entries.sortedByDescending { it.value }
            .take(3)
        guaranteed.forEachIndexed { gi, (w, _) ->
            val cand = best[w] ?: return@forEachIndexed
            if (result.none { it.word == w }) {
                val at = min(20 + gi * 6, result.size)
                result.add(at, cand)
                while (result.size > top) result.removeAt(result.size - 1)
            }
        }
        return result
    }

    /** Input containing ' separators (分词键）: segment respecting the forced
     *  boundaries, plus normal candidates mapped back to consumed lengths. */
    private fun lookupWithSeparators(
        input: String,
        userBoost: Map<String, Int>,
        top: Int,
        lastChoiceWord: String?,
        prevWord: String?,
        bigram: Map<String, Int>,
        userWords: List<UserWord>,
        prevBigram: Map<String, Int>
    ): List<Candidate> {
        val clean = input.replace("'", "")
        if (clean.isEmpty()) return listOf(Candidate(input, "", input.length, 1.0, 3))
        val out = ArrayList<Candidate>()
        val seg = segmentPhrase(input)
        if (seg != null) out.add(seg.copy(score = 200.0 + seg.score))
        // map a consumed length in `clean` back to a length in `input`
        fun mapConsumed(c: Int): Int {
            var seen = 0
            for (i in input.indices) {
                if (seen >= c) return i
                if (input[i] != '\'') seen++
            }
            return input.length
        }
        val normal = lookup(
            clean, userBoost, top, lastChoiceWord, prevWord, bigram, userWords, prevBigram
        )
        for (cand in normal) {
            if (out.any { it.word == cand.word }) continue
            out.add(cand.copy(consumed = mapConsumed(cand.consumed)))
        }
        return out.take(top)
    }

    /**
     * DP segmentation of [input] into dictionary words (exact pinyin, plus
     * initials segments and one-deletion fuzzy segments with penalties).
     * Apostrophes force boundaries. With [allowPartial], returns the longest
     * segmentable prefix joined with the remaining raw letters.
     * Returned score is a small quality term; caller sets the base score.
     */
    private fun segmentPhrase(input: String, allowPartial: Boolean = false): Candidate? {
        // positions in input; apostrophe is a zero-cost boundary we must cross
        // only at segment edges
        val n = input.length
        val neg = Double.NEGATIVE_INFINITY
        val bestScore = DoubleArray(n + 1) { neg }
        val prevPos = IntArray(n + 1) { -1 }
        val prevIdx = IntArray(n + 1) { -1 }
        val segCount = IntArray(n + 1)
        bestScore[0] = 0.0
        for (pos in 0 until n) {
            if (bestScore[pos] == neg) continue
            if (input[pos] == '\'') {
                if (bestScore[pos] > bestScore[pos + 1]) {
                    bestScore[pos + 1] = bestScore[pos]
                    prevPos[pos + 1] = pos
                    prevIdx[pos + 1] = -2 // separator marker
                    segCount[pos + 1] = segCount[pos]
                }
                continue
            }
            val maxEnd = min(n, pos + 12)
            for (end in pos + 1..maxEnd) {
                if (input[end - 1] == '\'') break
                val sub = input.substring(pos, end)
                var idx = bestExact[sub]
                var penalty = 0.0
                if (idx == null && sub.length >= 4) {
                    // one extra letter typed inside this segment
                    for (d in sub.indices) {
                        val variant = sub.removeRange(d, d + 1)
                        val hit = bestExact[variant]
                        if (hit != null) {
                            idx = hit
                            penalty = 18.0
                            break
                        }
                    }
                }
                if (idx == null && sub.length >= 3) {
                    // one missed vowel inside this segment (mngtian -> mingtian)
                    outer@ for (d in 0..sub.length) {
                        for (c in "aeiou") {
                            val variant = sub.substring(0, d) + c + sub.substring(d)
                            val hit = bestExact[variant]
                            if (hit != null) {
                                idx = hit
                                penalty = 18.0
                                break@outer
                            }
                        }
                    }
                }
                if (idx == null) continue
                // Strong per-segment penalty + word-length reward so real
                // words （学习） beat single-char chains （需+俄+西）, and rare
                // single chars （噢/呣） are heavily discouraged.
                var value = bestScore[pos] + logFreq[idx] * 2.2 +
                    word[idx].length * word[idx].length * 6.0 - 14.0 - penalty
                if (word[idx].length == 1) value -= 12.0
                if (logFreq[idx] < 6.9f) value -= 10.0 // freq < ~1000
                if (value > bestScore[end]) {
                    bestScore[end] = value
                    prevPos[end] = pos
                    prevIdx[end] = idx
                    segCount[end] = segCount[pos] + 1
                }
            }
        }
        var target = n
        if (bestScore[n] == neg || segCount[n] == 0) {
            if (!allowPartial) return null
            target = (n - 1 downTo 1).firstOrNull {
                bestScore[it] != neg && segCount[it] > 0
            } ?: return null
        }
        if (!allowPartial && segCount[target] < 2 && !input.contains('\'')) {
            // single dictionary word: exact lookup already covers it
            return null
        }
        val parts = ArrayList<Int>()
        var cur = target
        while (cur > 0) {
            val idx = prevIdx[cur]
            val p = prevPos[cur]
            if (p < 0) return null
            if (idx >= 0) parts.add(idx)
            cur = p
        }
        parts.reverse()
        if (parts.isEmpty()) return null
        val joinedWord = parts.joinToString("") { word[it] }
        val remainder = if (target < n) input.substring(target).replace("'", "") else ""
        val joinedGloss = parts.joinToString(" ") {
            gloss[it].substringBefore(" / ").trim()
        }.trim()
        return Candidate(
            word = joinedWord + remainder,
            gloss = joinedGloss,
            consumed = n,
            score = min(20.0, bestScore[target] / 4.0),
            difficulty = parts.maxOf { difficultyOf(it) },
            segmented = true
        )
    }

    private val adjacentKeys = mapOf(
        'q' to "wa", 'w' to "qeas", 'e' to "wrds", 'r' to "etdf", 't' to "ryfg",
        'y' to "tugh", 'u' to "yijh", 'i' to "uokj", 'o' to "iplk", 'p' to "ol",
        'a' to "qwsz", 's' to "awedxz", 'd' to "serfcx", 'f' to "drtgvc",
        'g' to "ftyhbv", 'h' to "gyujnb", 'j' to "huikmn", 'k' to "jiolm",
        'l' to "kop", 'z' to "asx", 'x' to "zsdc", 'c' to "xdfv", 'v' to "cfgb",
        'b' to "vghn", 'n' to "bhjm", 'm' to "njk"
    )

    /** Bounded one-edit variants of [input] for typo correction. */
    private fun fuzzyVariants(input: String): Set<String> {
        val out = LinkedHashSet<String>()
        val n = input.length
        // deletion (extra letter typed)
        for (i in 0 until n) out.add(input.removeRange(i, i + 1))
        // transposition
        for (i in 0 until n - 1) {
            out.add(input.substring(0, i) + input[i + 1] + input[i] + input.substring(i + 2))
        }
        // substitution: adjacent keys + vowels
        for (i in 0 until n) {
            val subs = (adjacentKeys[input[i]] ?: "") + "aeiou"
            for (c in subs) {
                if (c != input[i]) out.add(input.replaceRange(i, i + 1, c.toString()))
            }
        }
        // insertion of a missed vowel (or g/n for -ng endings)
        for (i in 0..n) {
            for (c in "aeiougn") {
                out.add(input.substring(0, i) + c + input.substring(i))
            }
        }
        out.addAll(fuzzyPinyinVariants(input))
        out.remove(input)
        out.remove("")
        return out
    }

    /** Fuzzy-pinyin （模糊音） variants: zh/z, ch/c, sh/s, n/l, f/h, r/l, -n/-ng. */
    private fun fuzzyPinyinVariants(input: String): Set<String> {
        val out = LinkedHashSet<String>()
        val n = input.length
        val fuzzyPairs = listOf(
            "zh" to "z", "z" to "zh", "ch" to "c", "c" to "ch",
            "sh" to "s", "s" to "sh"
        )
        for ((a, b) in fuzzyPairs) {
            var at = input.indexOf(a)
            while (at >= 0) {
                out.add(input.replaceRange(at, at + a.length, b))
                at = input.indexOf(a, at + 1)
            }
        }
        if (input.startsWith("n")) out.add("l" + input.substring(1))
        if (input.startsWith("l")) out.add("n" + input.substring(1))
        if (input.startsWith("f")) out.add("h" + input.substring(1))
        if (input.startsWith("h")) out.add("f" + input.substring(1))
        if (input.startsWith("r")) out.add("l" + input.substring(1))
        for ((a, b) in listOf("eng" to "en", "en" to "eng", "ing" to "in",
            "in" to "ing", "ang" to "an", "an" to "ang")) {
            if (input.endsWith(a)) {
                out.add(input.substring(0, n - a.length) + b)
            }
        }
        out.remove(input)
        out.remove("")
        return out
    }
}
