package com.rareanswers.app.engine

import com.rareanswers.app.core.HebrewText
import com.rareanswers.app.core.QuestionDetector

/** A question as it was probably meant. [cost] is 0 when nothing had to be changed. */
data class Corrected(val text: String, val cost: Float)

/**
 * Repairs recognition mistakes ("חנו שס של מדינח") with the words that questions are made of.
 * Only words that are not known are touched.
 */
class Corrector(vocabulary: Collection<String>) {
    private val words: Set<String> = (vocabulary.asSequence() + common.asSequence()).filter { it.length >= 2 }.toHashSet()
    private val byLength: Map<Int, List<String>> = words.groupBy { it.length }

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
        val limit = when {
            t.length <= 3 -> 0.5f
            t.length == 4 -> 0.95f
            t.length <= 6 -> 1.5f
            else -> 2.1f
        }
        val found = HashMap<String, Float>()
        fun offer(word: String, c: Float) {
            if (c <= limit) found.merge(word, c) { a, b -> minOf(a, b) }
        }
        for (len in t.length - 2..t.length + 2) for (w in byLength[len].orEmpty()) offer(w, distance(t, w, limit))
        for (p in prefixes) {
            if (t.length < p.length + 4 || !t.startsWith(p)) continue
            val rest = t.substring(p.length)
            for (len in rest.length - 1..rest.length + 1) for (w in byLength[len].orEmpty()) {
                if (w.length >= 4) offer(p + w, distance(rest, w, limit) + 0.1f)
            }
        }
        return found.entries.sortedBy { it.value }.take(5).map { it.key to it.value }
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

        private fun swap(a: Char, b: Char): Float = when {
            a == b -> 0f
            HebrewText.foldFinal(a) == HebrewText.foldFinal(b) -> 0.15f
            alike[a]?.contains(b) == true -> 0.45f
            else -> 1f
        }

        private fun gap(c: Char) = if (c == 'י' || c == 'ו' || c == 'ן') 0.6f else 0.9f

        fun distance(a: String, b: String, max: Float): Float {
            var before = FloatArray(0)
            var prev = FloatArray(b.length + 1)
            for (j in b.indices) prev[j + 1] = prev[j] + gap(b[j])
            for (i in a.indices) {
                val cur = FloatArray(b.length + 1)
                cur[0] = prev[0] + gap(a[i])
                var low = cur[0]
                for (j in b.indices) {
                    cur[j + 1] = minOf(prev[j] + swap(a[i], b[j]), prev[j + 1] + gap(a[i]), cur[j] + gap(b[j]))
                    // One wide letter that fell apart into two.
                    if (i > 0 && split[b[j]]?.contains(a.substring(i - 1, i + 1)) == true) cur[j + 1] = minOf(cur[j + 1], before[j] + 0.6f)
                    if (cur[j + 1] < low) low = cur[j + 1]
                }
                if (low > max && prev.min() > max) return Float.MAX_VALUE
                before = prev
                prev = cur
            }
            return prev[b.length]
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

        /** Everything the parser can name with a word or two. */
        fun of(parser: Parser) = Corrector(parser.vocabulary)

        /** Whether the text starts like a question. */
        fun hasOpening(text: String) = QuestionDetector.cueLength(HebrewText.normalize(text)) > 0
    }
}
