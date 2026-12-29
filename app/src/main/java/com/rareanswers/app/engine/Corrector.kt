package com.rareanswers.app.engine

import com.rareanswers.app.core.HebrewText
import java.util.concurrent.ConcurrentHashMap

/** A question as it was probably meant. [cost] is 0 when nothing had to be changed. */
data class Corrected(val text: String, val cost: Float)

/**
 * Repairs recognition mistakes ("חנו שס של מדינח") with the words that questions are made of.
 * Only words that are not known are touched.
 */
class Corrector(vocabulary: Collection<String>) {
    private val words: Set<String> = (vocabulary.asSequence() + common.asSequence()).filter { it.length >= 2 }.toHashSet()

    /** Sorted, so that neighbors share their beginnings and the comparison of a beginning is done once. */
    private val sorted: Array<String> = words.sorted().toTypedArray()
    private val shared = IntArray(sorted.size) { i -> if (i == 0) 0 else sorted[i].commonPrefixWith(sorted[i - 1]).length }

    /** The same words come back in every attempt and in every look at the same screen. */
    private val seen = ConcurrentHashMap<String, List<Pair<String, Float>>>()

    /** The best repair, when it is clear without knowing what the question means. */
    fun fix(raw: String): Corrected = options(raw).first()

    /** Possible repairs, the closest first. Which one makes sense is for the parser to say. */
    fun options(raw: String): List<Corrected> {
        // Lone marks and Latin crumbs come from pictures around the text.
        val tokens = HebrewText.normalize(raw).split(' ').filter { it.isNotEmpty() }.toMutableList()
        while (tokens.size > 1 && tokens.first().length == 1 && !tokens.first()[0].isDigit()) tokens.removeAt(0)
        while (tokens.size > 1 && tokens.last().length == 1 && !isLetterWord(tokens[tokens.size - 2])) tokens.removeAt(tokens.lastIndex)
        if (tokens.isEmpty()) return listOf(Corrected("", 0f))
        // Both are real words, but only one of them is a prize.
        for (i in 1 until tokens.size) if (tokens[i] == "גובל" && tokens[i - 1].endsWith("פרס")) tokens[i] = "נובל"
        val opening = fixOpening(tokens)
        // beams[i]: the best readings of the first i tokens.
        val beams = Array(tokens.size + 1) { mutableListOf<Corrected>() }
        beams[0] += Corrected("", 0f)
        val steps = Array(tokens.size) { i -> choices(tokens[i], i > 0 && isLetterWord(tokens[i - 1])) }
        for (i in tokens.indices) {
            val from = beams[i].sortedBy { it.cost }.take(16)
            fun go(to: Int, options: List<Pair<String, Float>>) {
                for (b in from) for ((w, c) in options) beams[to] += Corrected((b.text + " " + w).trim(), b.cost + c)
            }
            go(i + 1, steps[i])
            // Pixel letters with wide gaps: "נג ינה".
            if (i + 1 < tokens.size && !isLetterWord(tokens[i]) && !(known(tokens[i]) && known(tokens[i + 1]))) {
                val joined = tokens[i] + tokens[i + 1]
                if (joined.length >= 4 && joined.none { it.isDigit() }) {
                    go(i + 2, if (known(joined)) listOf(joined to 0.3f) else closest(joined).map { it.first to it.second + 0.3f })
                }
            }
        }
        return beams[tokens.size].sortedBy { it.cost }.distinctBy { it.text }.take(16).map { it.copy(cost = it.cost + opening) }
    }

    private fun choices(t: String, afterLetter: Boolean): List<Pair<String, Float>> = when {
        afterLetter -> listOf(letter(t) to if (t.length == 1) 0f else 0.5f)
        t.length < 3 || t.any { it.isDigit() } -> listOf(t to 0f)
        known(t) && t.last() !in "כמנפצ" -> listOf(t to 0f)
        // Names of people and works are not in the vocabulary; the parser may still know them as they are.
        else -> closest(t).filter { it.first != t } + (t to 0.4f)
    }

    private fun isLetterWord(t: String) = t == "באות" || t == "האות" || t == "אות" || t == "לאות"

    /** The single letter after "באות". No name starts with a final form, so those are specks. */
    private fun letter(t: String): String {
        if (t.length == 1) return t
        val left = t.filter { it in 'א'..'ת' && it !in "ךםןףץ" }
        return if (left.length == 1) left else t
    }

    /** "חנושס של מדינה": the opening is always the same few phrases, so it is compared as one string without spaces. */
    private fun fixOpening(tokens: MutableList<String>): Float {
        var bestCost = Float.MAX_VALUE
        var bestSkip = 0
        var bestCount = 0
        var phrase = ""
        for (skip in 0..minOf(1, tokens.size - 1)) {
            for (n in 1..minOf(5, tokens.size - skip)) {
                val joined = tokens.subList(skip, skip + n).joinToString("")
                if (joined.length > 14) break
                for (o in openings) {
                    val letters = o.filter { it != ' ' }
                    if (kotlin.math.abs(letters.length - joined.length) > 3) continue
                    val limit = letters.length * 0.36f
                    val c = distance(joined, letters, limit) + skip * 0.9f
                    if (c <= limit && c < bestCost) {
                        bestCost = c; bestSkip = skip; bestCount = n; phrase = o
                    }
                }
            }
        }
        if (phrase.isEmpty()) return 0f
        repeat(bestSkip + bestCount) { tokens.removeAt(0) }
        tokens.addAll(0, phrase.split(' '))
        return if (bestSkip == 0 && bestCost == 0f) 0f else bestCost
    }

    private fun known(t: String) = t in words || prefixes.any { t.length > it.length + 2 && t.startsWith(it) && t.substring(it.length) in words }

    private fun closest(t: String): List<Pair<String, Float>> {
        seen[t]?.let { return it }
        val limit = when {
            t.length <= 3 -> 0.5f
            t.length == 4 -> 0.95f
            t.length <= 6 -> 1.5f
            else -> 2.1f
        }
        val found = HashMap<String, Float>()
        search(t, limit) { w, c -> found.merge(w, c) { a, b -> minOf(a, b) } }
        for (p in prefixes) {
            if (t.length < p.length + 4 || !t.startsWith(p)) continue
            search(t.substring(p.length), limit - 0.1f) { w, c -> if (w.length >= 4) found.merge(p + w, c + 0.1f) { a, b -> minOf(a, b) } }
        }
        val out = found.entries.sortedBy { it.value }.take(5).map { it.key to it.value }
        if (seen.size > 2000) seen.clear()
        seen[t] = out
        return out
    }

    /** All words within [limit] of [t]. */
    private inline fun search(t: String, limit: Float, hit: (String, Float) -> Unit) {
        val a = codes(t)
        // columns[d]: the cost of turning every beginning of t into the first d letters of the current word.
        val columns = Array(MAX_WORD + 1) { FloatArray(a.size + 1) }
        for (i in a.indices) columns[0][i + 1] = columns[0][i] + GAP[a[i]]
        var ready = 0
        var dead = Int.MAX_VALUE
        for (k in sorted.indices) {
            val w = sorted[k]
            if (shared[k] >= dead) continue
            dead = Int.MAX_VALUE
            if (w.length > MAX_WORD) { ready = minOf(ready, shared[k]); continue }
            var d = minOf(ready, shared[k])
            while (d < w.length) {
                val low = step(columns[d], columns[d + 1], a, code(w[d]))
                d++
                if (low > limit) { dead = d; break }
            }
            ready = d
            if (dead == Int.MAX_VALUE) columns[w.length][a.size].let { if (it <= limit) hit(w, it) }
        }
    }

    companion object {
        /** Letters that look alike in small and pixelated type. */
        private val alike: Map<Char, String> = buildMap<Char, String> {
            for (g in listOf("דרך", "החת", "וזןי", "וןי", "סםמ", "סט", "בכנ", "נגכ", "עצ", "שע", "צא", "פכ", "תח", "גנ", "יו", "מט", "קר", "םח", "כב", "ךן", "ףך", "ץע", "אצ", "נז", "זו", "דה")) {
                for (c in g) merge(c, g) { a, b -> a + b }
            }
        }

        private val split: Map<Char, List<String>> = mapOf(
            'מ' to listOf("וז", "זו", "ונ", "נו", "גו", "חז", "יו", "וו"), 'ח' to listOf("רו", "וו", "ני", "ון", "רי"),
            'ת' to listOf("רו", "דו", "ח", "נר"), 'ה' to listOf("רו", "רי", "די"), 'ש' to listOf("עו", "וע", "וט", "טו"),
            'ט' to listOf("נו", "ני", "וצ", "גו"), 'א' to listOf("וצ", "יצ", "צי"), 'ם' to listOf("רו", "דו"), 'ל' to listOf("יל", "לי"),
        )

        private const val MAX_WORD = 18

        /** Hebrew letters in order, then the space, then everything else. */
        private const val CODES = 29

        private fun code(c: Char) = if (c in 'א'..'ת') c - 'א' else if (c == ' ') 27 else 28

        private fun codes(t: String) = IntArray(t.length) { code(t[it]) }

        private fun letter(code: Int) = 'א' + code

        private val SWAP = FloatArray(CODES * CODES) { i ->
            val x = i / CODES
            val y = i % CODES
            when {
                x == y -> if (x == 28) 1f else 0f
                x >= 27 || y >= 27 -> 1f
                HebrewText.foldFinal(letter(x)) == HebrewText.foldFinal(letter(y)) -> 0.15f
                alike[letter(x)]?.contains(letter(y)) == true -> 0.45f
                else -> 1f
            }
        }
        private val GAP = FloatArray(CODES) { i -> if (i < 27 && letter(i) in "יון") 0.6f else 0.9f }
        private val SPLIT = BooleanArray(CODES * CODES * CODES).also { table ->
            for ((whole, parts) in split) for (p in parts) if (p.length == 2) table[(code(whole) * CODES + code(p[0])) * CODES + code(p[1])] = true
        }

        /** Adds one letter [b] of the known word. Returns the lowest cost, for giving up early. */
        private fun step(prev: FloatArray, cur: FloatArray, a: IntArray, b: Int): Float {
            cur[0] = prev[0] + GAP[b]
            var low = cur[0]
            for (i in a.indices) {
                var c = prev[i] + SWAP[a[i] * CODES + b]
                val skip = cur[i] + GAP[a[i]]
                if (skip < c) c = skip
                val add = prev[i + 1] + GAP[b]
                if (add < c) c = add
                // One wide letter that fell apart into two.
                if (i > 0 && SPLIT[(b * CODES + a[i - 1]) * CODES + a[i]] && prev[i - 1] + 0.6f < c) c = prev[i - 1] + 0.6f
                cur[i + 1] = c
                if (c < low) low = c
            }
            return low
        }

        /** How far the recognized [a] is from the real [b]; at least MAX_VALUE when it is over [max]. */
        fun distance(a: String, b: String, max: Float): Float {
            val q = codes(a)
            var prev = FloatArray(q.size + 1)
            var cur = FloatArray(q.size + 1)
            for (i in q.indices) prev[i + 1] = prev[i] + GAP[q[i]]
            for (ch in b) {
                if (step(prev, cur, q, code(ch)) > max) return Float.MAX_VALUE
                val t = prev; prev = cur; cur = t
            }
            return prev[q.size]
        }

        private val openings = listOf("תנו שם של", "תן שם של", "תני שם של", "כתבו שם של", "ציינו שם של", "רשמו שם של", "מה שמו של", "מה שמה של", "איזו", "איזה")
        private val prefixes = listOf("ב", "ה", "מ", "ל", "ש", "ו", "שב", "מה", "שה", "וה", "שמ")
        private val common = (
            "תנו תן תני שם של שמו שמה כתבו ציינו רשמו איזו איזה איזהו אילו מהו מהי מיהו מיהי אחד אחת שמתחיל שמתחילה שמתחילים מתחיל מתחילה שנגמר שנגמרת " +
                "שמסתיים שמסתיימת נגמר נגמרת באות האות אות אותיות מילים מילה בת בן עם בלי ללא שיש בשמו בשמה בשם יותר פחות מעל מתחת לפחות עד תושבים " +
                "שזכה שזכתה זכה זכתה זוכה זוכת בפרס פרס שיצא שיצאה יצא בשנת משנת שנת בשנות משנות שנות לפני אחרי מהמאה במאה המאה שנולד שנולדה נולד נולדה " +
                "שמת שמתה שכתב שכתבה ששיחק ששיחקה שביים שביימה בבימוי בכיכוב מאת שגובל שגובלת גובל גובלת גבול שנמצא שנמצאת נמצא נמצאת " +
                "בעולם בצבע שצבעו שצבעה מפורסם מפורסמת הוא היא שהוא שהיא או לא שלא אינו אינה מתוך סוג כל בדיוק אלף מיליון מטר השלושים הארבעים " +
                "החמישים השישים השבעים השמונים התשעים האלפיים העשרים"
            ).split(' ')

    }
}
