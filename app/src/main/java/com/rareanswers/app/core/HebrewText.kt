package com.rareanswers.app.core

/** Text normalization shared by the question parser, the detector and the feedback store. */
object HebrewText {
    private val spaces = Regex("\\s+")

    /**
     * Removes niqqud, quote marks and geresh, turns every other separator into a space and
     * lower-cases Latin letters. Must stay identical to normalize() in tools/data/common.py.
     */
    fun normalize(text: String): String {
        val sb = StringBuilder(text.length)
        for (c in text) {
            when {
                c in '\u0591'..'\u05BD' || c == '\u05BF' || c in '\u05C1'..'\u05C2' ||
                    c in '\u05C4'..'\u05C5' || c == '\u05C7' -> Unit
                c == '"' || c == '\'' || c == '\u05F3' || c == '\u05F4' || c == '\u2019' ||
                    c == '\u2018' || c == '\u201C' || c == '\u201D' || c == '`' || c == '\u00B4' -> Unit
                // Bidi control characters are common in web pages.
                c in '\u200B'..'\u200F' || c in '\u202A'..'\u202E' || c in '\u2066'..'\u2069' || c == '\uFEFF' -> Unit
                c.isLetterOrDigit() -> sb.append(c.lowercaseChar())
                else -> sb.append(' ')
            }
        }
        return sb.toString().replace(spaces, " ").trim()
    }

    /** Maps the five final letter forms to their regular form. */
    fun foldFinal(c: Char): Char = when (c) {
        'ך' -> 'כ'
        'ם' -> 'מ'
        'ן' -> 'נ'
        'ף' -> 'פ'
        'ץ' -> 'צ'
        else -> c
    }

    fun foldFinals(s: String): String = buildString(s.length) { s.forEach { append(foldFinal(it)) } }

    fun hebrewLetters(s: String): Int = s.count { it in 'א'..'ת' }

    /** Optimal string alignment distance, cut off at [max]. */
    fun distance(a: String, b: String, max: Int): Int {
        if (kotlin.math.abs(a.length - b.length) > max) return max + 1
        var prev2 = IntArray(b.length + 1)
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1)
            cur[0] = i
            var best = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                var v = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) v = minOf(v, prev2[j - 2] + 1)
                cur[j] = v
                if (v < best) best = v
            }
            if (best > max) return max + 1
            prev2 = prev
            prev = cur
        }
        return prev[b.length]
    }
}
