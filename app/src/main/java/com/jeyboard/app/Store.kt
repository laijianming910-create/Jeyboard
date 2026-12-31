package com.jeyboard.app

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

data class ClipItem(val text: String, val pinned: Boolean, val time: Long)

/** A phrase the user taught the keyboard by committing the same word sequence
 *  repeatedly; surfaces as one candidate via its pinyin / initials. */
data class UserWord(
    val word: String, val pinyin: String, val initials: String,
    val gloss: String, val count: Int
)

/** All user data, local only: phrases, clipboard, settings, learned memory.
 *  Keys from v1.0.0 (phrases/clips/boost) are kept so upgrades keep data. */
object Store {
    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences("jeyboard", Context.MODE_PRIVATE)


    // Crash-safe preference reads: a value stored under a different type by an
    // older version (or corrupted data) must reset to the default, not crash
    // the app/keyboard on launch with ClassCastException.
    private fun safeBoolean(context: Context, key: String, default: Boolean): Boolean =
        runCatching { prefs(context).getBoolean(key, default) }.getOrDefault(default)

    private fun safeString(context: Context, key: String, default: String): String =
        runCatching { prefs(context).getString(key, default) }.getOrNull() ?: default

    // ---------- settings ----------
    /** true = 9-key numeric pad, false = full symbol page. Default 9-key. */
    fun numberPad(context: Context): Boolean = safeBoolean(context, "number_pad", true)
    fun setNumberPad(context: Context, v: Boolean) =
        prefs(context).edit().putBoolean("number_pad", v).apply()

    fun dynamicColor(context: Context): Boolean =
        safeBoolean(context, "dynamic_color", true)
    fun setDynamicColor(context: Context, v: Boolean) =
        prefs(context).edit().putBoolean("dynamic_color", v).apply()

    /** Keyboard height scale percent, 80..125 in steps of 5. Default 100. */
    fun keyboardHeightPercent(context: Context): Int {
        val v = runCatching { prefs(context).getInt("keyboard_height", 100) }
            .getOrDefault(100)
        return (v.coerceIn(80, 125) / 5 * 5).coerceIn(80, 125)
    }
    fun setKeyboardHeightPercent(context: Context, v: Int) =
        prefs(context).edit()
            .putInt("keyboard_height", (v.coerceIn(80, 125) / 5 * 5).coerceIn(80, 125))
            .apply()

    // ---------- common phrases (default empty, user-managed) ----------
    fun phrases(context: Context): MutableList<String> {
        val raw = safeString(context, "phrases", "[]")
        val arr = runCatching { JSONArray(raw) }.getOrDefault(JSONArray())
        return MutableList(arr.length()) { arr.optString(it) }.filter { it.isNotEmpty() }.toMutableList()
    }

    fun savePhrases(context: Context, list: List<String>) {
        val arr = JSONArray()
        list.forEach { arr.put(it) }
        prefs(context).edit().putString("phrases", arr.toString()).apply()
    }

    fun addPhrase(context: Context, text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        val list = phrases(context)
        if (!list.contains(t)) {
            list.add(t)
            savePhrases(context, list)
        }
    }

    // ---------- clipboard history (recent 20 unpinned + pinned kept) ----------
    fun clips(context: Context): MutableList<ClipItem> {
        val raw = safeString(context, "clips", "[]")
        val arr = runCatching { JSONArray(raw) }.getOrDefault(JSONArray())
        val out = ArrayList<ClipItem>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val t = o.optString("t")
            if (t.isNotEmpty()) out.add(ClipItem(t, o.optBoolean("p"), o.optLong("ts")))
        }
        return out
    }

    fun saveClips(context: Context, list: List<ClipItem>) {
        val pinned = list.filter { it.pinned }
        val recent = list.filter { !it.pinned }.take(20)
        val arr = JSONArray()
        (pinned + recent).forEach {
            arr.put(JSONObject().put("t", it.text).put("p", it.pinned).put("ts", it.time))
        }
        prefs(context).edit().putString("clips", arr.toString()).apply()
    }

    /** Record a copied text. Returns true if the list changed. */
    fun recordClip(context: Context, text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty() || t.length > 5000) return false
        val list = clips(context)
        val existing = list.firstOrNull { it.text == t }
        if (existing != null && list.firstOrNull()?.text == t && !existing.pinned) return false
        val pinned = existing?.pinned ?: false
        list.removeAll { it.text == t }
        list.add(0, ClipItem(t, pinned, System.currentTimeMillis()))
        val sorted = list.filter { it.pinned } + list.filter { !it.pinned }
        saveClips(context, sorted)
        return true
    }

    // ---------- learned memory （智能词库记忆）, all local ----------
    private fun countMap(context: Context, key: String): HashMap<String, Int> {
        val raw = safeString(context, key, "{}")
        val obj = runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
        val map = HashMap<String, Int>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            map[k] = obj.optInt(k)
        }
        return map
    }

    private fun saveCountMap(context: Context, key: String, map: Map<String, Int>) {
        val obj = JSONObject()
        map.forEach { (k, v) -> if (v > 0) obj.put(k, v) }
        prefs(context).edit().putString(key, obj.toString()).apply()
    }

    /** Halve every count (decay) when a map grows past [cap], dropping zeros,
     *  so old habits fade instead of locking the ranking forever. */
    private fun decayed(map: HashMap<String, Int>, cap: Int): HashMap<String, Int> {
        if (map.size <= cap) return map
        val out = HashMap<String, Int>()
        map.forEach { (k, v) -> if (v / 2 > 0) out[k] = v / 2 }
        return out
    }

    fun userBoost(context: Context): Map<String, Int> = countMap(context, "boost")

    fun bigram(context: Context): Map<String, Int> = countMap(context, "bigram")

    /** Last word chosen for an exact typed input, LRU list of [input, word]. */
    fun lastChoice(context: Context, input: String): String? {
        val raw = safeString(context, "last_choice", "[]")
        val arr = runCatching { JSONArray(raw) }.getOrDefault(JSONArray())
        for (i in 0 until arr.length()) {
            val pair = arr.optJSONArray(i) ?: continue
            if (pair.optString(0) == input) return pair.optString(1)
        }
        return null
    }

    fun lastChoices(context: Context): Map<String, String> {
        val raw = safeString(context, "last_choice", "[]")
        val arr = runCatching { JSONArray(raw) }.getOrDefault(JSONArray())
        val map = HashMap<String, String>()
        for (i in 0 until arr.length()) {
            val pair = arr.optJSONArray(i) ?: continue
            val k = pair.optString(0)
            if (k.isNotEmpty() && !map.containsKey(k)) map[k] = pair.optString(1)
        }
        return map
    }

    private fun saveLastChoice(context: Context, input: String, word: String) {
        val raw = safeString(context, "last_choice", "[]")
        val old = runCatching { JSONArray(raw) }.getOrDefault(JSONArray())
        val entries = ArrayList<Pair<String, String>>()
        entries.add(input to word)
        for (i in 0 until old.length()) {
            val pair = old.optJSONArray(i) ?: continue
            val k = pair.optString(0)
            if (k != input && k.isNotEmpty()) entries.add(k to pair.optString(1))
        }
        val arr = JSONArray()
        entries.take(1000).forEach { arr.put(JSONArray().put(it.first).put(it.second)) }
        prefs(context).edit().putString("last_choice", arr.toString()).apply()
    }

    fun userWords(context: Context): List<UserWord> {
        val raw = safeString(context, "user_words", "[]")
        val arr = runCatching { JSONArray(raw) }.getOrDefault(JSONArray())
        val out = ArrayList<UserWord>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val w = o.optString("w")
            if (w.isNotEmpty()) out.add(
                UserWord(w, o.optString("p"), o.optString("i"), o.optString("g"), o.optInt("c"))
            )
        }
        return out
    }

    private fun saveUserWords(context: Context, list: List<UserWord>) {
        val arr = JSONArray()
        list.take(500).forEach {
            arr.put(
                JSONObject().put("w", it.word).put("p", it.pinyin)
                    .put("i", it.initials).put("g", it.gloss).put("c", it.count)
            )
        }
        prefs(context).edit().putString("user_words", arr.toString()).apply()
    }

    /**
     * Learn from one committed candidate:
     * (a) word frequency boost (capped), (b) last-choice pin for this input,
     * (c) bigram: this word followed [prevWord].
     */
    fun learnSelection(context: Context, input: String, word: String, prevWord: String?) {
        var boost = countMap(context, "boost")
        boost[word] = minOf(60, (boost[word] ?: 0) + 1)
        boost = decayed(boost, 2000)
        saveCountMap(context, "boost", boost)
        if (input.isNotEmpty()) saveLastChoice(context, input, word)
        if (!prevWord.isNullOrEmpty() && prevWord != word) {
            var bi = countMap(context, "bigram")
            val key = "$prevWord|$word"
            bi[key] = minOf(60, (bi[key] ?: 0) + 1)
            bi = decayed(bi, 3000)
            saveCountMap(context, "bigram", bi)
        }
    }

    /** Back-compat with v1.0.0 call sites. */
    fun learnWord(context: Context, word: String) = learnSelection(context, "", word, null)

    /**
     * Learn a repeated consecutive sequence (2-4 committed words) as a user
     * phrase once it has been committed at least twice. [parts] carries each
     * word's dictionary pinyin/initials/gloss.
     */
    fun learnSequence(context: Context, parts: List<UserWord>) {
        if (parts.size < 2) return
        val word = parts.joinToString("") { it.word }
        if (word.length > 12) return
        var seq = countMap(context, "seq_counts")
        val count = (seq[word] ?: 0) + 1
        seq[word] = minOf(60, count)
        seq = decayed(seq, 2000)
        saveCountMap(context, "seq_counts", seq)
        if (count < 2) return
        val list = userWords(context).toMutableList()
        val existing = list.indexOfFirst { it.word == word }
        val entry = UserWord(
            word = word,
            pinyin = parts.joinToString("") { it.pinyin },
            initials = parts.joinToString("") { it.initials },
            gloss = parts.joinToString(" ") { it.gloss.substringBefore(" / ").trim() }
                .trim().ifEmpty { word },
            count = count
        )
        if (existing >= 0) list[existing] = entry else list.add(0, entry)
        saveUserWords(context, list.sortedByDescending { it.count })
    }

    fun seqCounts(context: Context): Map<String, Int> = countMap(context, "seq_counts")

    /** Persist the IME's in-memory learning caches in one batch. Called
     *  coalesced/off the typing path so commits never block on JSON writes. */
    fun saveLearningSnapshot(
        context: Context,
        boost: Map<String, Int>,
        bigram: Map<String, Int>,
        lastChoices: Map<String, String>,
        userWords: List<UserWord>,
        seqCounts: Map<String, Int>
    ) {
        saveCountMap(context, "boost", decayed(HashMap(boost), 2000))
        saveCountMap(context, "bigram", decayed(HashMap(bigram), 3000))
        saveCountMap(context, "seq_counts", decayed(HashMap(seqCounts), 2000))
        val arr = JSONArray()
        lastChoices.entries.take(1000).forEach {
            arr.put(JSONArray().put(it.key).put(it.value))
        }
        prefs(context).edit().putString("last_choice", arr.toString()).apply()
        saveUserWords(context, userWords)
    }

    fun clearLearning(context: Context) {
        prefs(context).edit()
            .remove("boost").remove("bigram").remove("last_choice")
            .remove("user_words").remove("seq_counts")
            .apply()
    }

    // ---------- backup: export / import phrases + clipboard + learning ----------
    /** JSON backup (v2) of phrases, clipboard and learning records
     *  (frequency counts, last-choice pins, bigrams, learned user phrases,
     *  sequence counts), so a new phone types just as smoothly. */
    fun exportJson(context: Context): String {
        val root = JSONObject()
        root.put("app", "jeyboard")
        root.put("backupVersion", 2)
        root.put("exportedAt", System.currentTimeMillis())
        val ph = JSONArray()
        phrases(context).forEach { ph.put(it) }
        root.put("phrases", ph)
        val cl = JSONArray()
        clips(context).forEach {
            cl.put(JSONObject().put("t", it.text).put("p", it.pinned).put("ts", it.time))
        }
        root.put("clips", cl)
        val learning = JSONObject()
        fun countObj(key: String): JSONObject {
            val obj = JSONObject()
            countMap(context, key).forEach { (k, v) -> if (v > 0) obj.put(k, v) }
            return obj
        }
        learning.put("boost", countObj("boost"))
        learning.put("bigram", countObj("bigram"))
        learning.put("seq_counts", countObj("seq_counts"))
        val lc = JSONArray()
        lastChoices(context).forEach { (input, word) ->
            lc.put(JSONArray().put(input).put(word))
        }
        learning.put("last_choice", lc)
        val uw = JSONArray()
        userWords(context).forEach {
            uw.put(
                JSONObject().put("w", it.word).put("p", it.pinyin)
                    .put("i", it.initials).put("g", it.gloss).put("c", it.count)
            )
        }
        learning.put("user_words", uw)
        root.put("learning", learning)
        return root.toString(2)
    }

    data class ImportResult(val phrases: Int, val clips: Int, val learning: Int)

    /**
     * Merge a backup into current data (existing entries are kept, duplicates
     * skipped; learning counts merge by max with caps, so re-importing the
     * same file is idempotent). Accepts backup v1 (phrases+clips), v2
     * (+learning), or plain text with one phrase per line.
     * Returns what was added, or null if nothing could be read.
     */
    fun importBackup(context: Context, raw: String): ImportResult? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        val phraseList = phrases(context)
        var phrasesAdded = 0
        var clipsAdded = 0
        var learningAdded = 0
        fun addPhrase(t: String) {
            val v = t.trim()
            if (v.isNotEmpty() && !phraseList.contains(v)) {
                phraseList.add(v)
                phrasesAdded++
            }
        }
        val root = runCatching { JSONObject(text) }.getOrNull()
        if (root != null && (root.has("phrases") || root.has("clips") ||
                root.has("learning"))) {
            val ph = root.optJSONArray("phrases")
            if (ph != null) for (i in 0 until ph.length()) addPhrase(ph.optString(i))
            val cl = root.optJSONArray("clips")
            if (cl != null) {
                val clipList = clips(context)
                val known = clipList.map { it.text }.toMutableSet()
                val incoming = ArrayList<ClipItem>()
                for (i in 0 until cl.length()) {
                    val o = cl.optJSONObject(i) ?: continue
                    val t = o.optString("t").trim()
                    if (t.isNotEmpty() && t.length <= 5000 && known.add(t)) {
                        incoming.add(ClipItem(t, o.optBoolean("p"), o.optLong("ts")))
                        clipsAdded++
                    }
                }
                if (incoming.isNotEmpty()) {
                    // Imported pinned first, then existing order, then imported recent.
                    val merged = (clipList.filter { it.pinned } + incoming.filter { it.pinned } +
                        clipList.filter { !it.pinned } + incoming.filter { !it.pinned })
                    saveClips(context, merged)
                }
            }
            // learning records (backup v2): merge counts by max, capped
            val learning = root.optJSONObject("learning")
            if (learning != null) {
                for (key in listOf("boost", "bigram", "seq_counts")) {
                    val incomingObj = learning.optJSONObject(key) ?: continue
                    val merged = countMap(context, key)
                    var changed = false
                    val keys = incomingObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val v = minOf(60, incomingObj.optInt(k))
                        if (v > (merged[k] ?: 0)) {
                            merged[k] = v
                            changed = true
                            learningAdded++
                        }
                    }
                    if (changed) saveCountMap(context, key, decayed(merged, 3000))
                }
                val lc = learning.optJSONArray("last_choice")
                if (lc != null) {
                    val existing = lastChoices(context).toMutableMap()
                    var changed = false
                    for (i in 0 until lc.length()) {
                        val pair = lc.optJSONArray(i) ?: continue
                        val input = pair.optString(0)
                        val word = pair.optString(1)
                        if (input.isNotEmpty() && word.isNotEmpty() &&
                            !existing.containsKey(input)) {
                            existing[input] = word
                            changed = true
                            learningAdded++
                        }
                    }
                    if (changed) {
                        val arr = JSONArray()
                        existing.entries.take(1000).forEach {
                            arr.put(JSONArray().put(it.key).put(it.value))
                        }
                        prefs(context).edit()
                            .putString("last_choice", arr.toString()).apply()
                    }
                }
                val uw = learning.optJSONArray("user_words")
                if (uw != null) {
                    val merged = userWords(context).toMutableList()
                    var changed = false
                    for (i in 0 until uw.length()) {
                        val o = uw.optJSONObject(i) ?: continue
                        val w = o.optString("w")
                        if (w.isEmpty()) continue
                        val incomingWord = UserWord(
                            w, o.optString("p"), o.optString("i"),
                            o.optString("g"), minOf(60, o.optInt("c"))
                        )
                        val at = merged.indexOfFirst { it.word == w }
                        if (at < 0) {
                            merged.add(incomingWord)
                            changed = true
                            learningAdded++
                        } else if (incomingWord.count > merged[at].count) {
                            merged[at] = incomingWord
                            changed = true
                            learningAdded++
                        }
                    }
                    if (changed) {
                        saveUserWords(context, merged.sortedByDescending { it.count })
                    }
                }
            }
        } else {
            // Plain text fallback: one phrase per line.
            text.lineSequence().forEach { addPhrase(it) }
        }
        if (phrasesAdded > 0) savePhrases(context, phraseList)
        return if (phrasesAdded == 0 && clipsAdded == 0 && learningAdded == 0) null
        else ImportResult(phrasesAdded, clipsAdded, learningAdded)
    }
}
