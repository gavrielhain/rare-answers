package com.rareanswers.app.core

/** Plain rectangle in screen pixels, so that this package has no Android dependency. */
data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right - left
    val height get() = bottom - top
    val isEmpty get() = width <= 0 || height <= 0
    val centerY get() = (top + bottom) / 2
    val centerX get() = (left + right) / 2

    fun union(o: Box) = Box(minOf(left, o.left), minOf(top, o.top), maxOf(right, o.right), maxOf(bottom, o.bottom))
    fun intersects(o: Box) = left < o.right && o.left < right && top < o.bottom && o.top < bottom
    fun contains(x: Int, y: Int) = x in left until right && y in top until bottom
}

/** One piece of text that is visible on the screen, in document order. */
data class ScreenText(
    val text: String,
    val box: Box,
    val editable: Boolean = false,
    val clickable: Boolean = false,
    val heading: Boolean = false,
)

data class DetectedQuestion(val text: String, val box: Box, val score: Float)

/** Separates the question from menus, timers, scores and answers. */
class QuestionDetector(
    /** How much of the text is understood as a trivia category, 0..1. */
    private val understand: (String) -> Float = { 0f },
) {
    /**
     * @param region optional area marked by the user: only text whose center is inside counts.
     */
    fun detect(texts: List<ScreenText>, screen: Box, region: Box? = null): DetectedQuestion? {
        val input = texts.firstOrNull { it.editable }?.box
        val usable = joinPieces(texts.filter { !it.editable }).filter {
             !it.box.isEmpty && it.box.intersects(screen) &&
                (region == null || region.contains(it.box.centerX, it.box.centerY))
        }
        var best: DetectedQuestion? = null
        for (i in usable.indices) {
            var text = ""
            var box = usable[i].box
            for (j in i until minOf(usable.size, i + MAX_PARTS)) {
                val part = usable[j]
                if (j > i) {
                    // Only join pieces of the same sentence: same line, or the next line.
                    val lineHeight = minOf(usable[j - 1].box.height, part.box.height)
                    if (part.clickable || part.box.top - box.bottom > lineHeight || part.box.bottom < box.top) break
                    box = box.union(part.box)
                }
                if (isNoise(part.text)) break
                text = if (text.isEmpty()) part.text.trim() else text + " " + part.text.trim()
                if (text.length > MAX_LENGTH) break
                val score = score(text, box, usable.subList(i, j + 1), input, screen, region != null)
                if (score >= THRESHOLD && (best == null || score > best.score + 0.01f)) {
                    best = DetectedQuestion(clean(text), box, score)
                }
            }
        }
        return best
    }

    /** Pages may split one line into words or even single letters; pieces that touch become one line again. */
    private fun joinPieces(texts: List<ScreenText>): List<ScreenText> {
        val out = mutableListOf<ScreenText>()
        // Right edge or left edge of the last piece, whichever side the text continues on.
        var last: ScreenText? = null
        for (t in texts) {
            val prev = last
            val line = out.lastOrNull()
            last = t
            if (prev == null || line == null || prev.box.isEmpty || t.box.isEmpty || prev.clickable != t.clickable) { out += t; continue }
            val high = maxOf(prev.box.height, t.box.height)
            val overlap = minOf(prev.box.bottom, t.box.bottom) - maxOf(prev.box.top, t.box.top)
            val gap = maxOf(prev.box.left, t.box.left) - minOf(prev.box.right, t.box.right)
            val number = isNoise(t.text) && !isCut(line.text)
            if (overlap < high * 6 / 10 || gap > high * 6 / 10 || number || isNoise(prev.text) && prev === line) { out += t; continue }
            // Letters of one word touch. A space is at least a seventh of the line, less than a fifth in some fonts.
            val letters = prev.text.length == 1 && t.text.length == 1 && gap * 10 < high
            out[out.lastIndex] = line.copy(
                text = line.text + (if (letters) "" else " ") + t.text, box = line.box.union(t.box), heading = line.heading || t.heading,
            )
        }
        return out
    }

    private fun score(
        text: String, box: Box, parts: List<ScreenText>, input: Box?, screen: Box, inRegion: Boolean,
    ): Float {
        val norm = HebrewText.normalize(text)
        val letters = HebrewText.hebrewLetters(norm)
        if (letters < 2) return -10f
        var s = 0f
        val cue = cueLength(norm)
        if (cue > 0) s += 5f
        // A cue with nothing after it ("תנו שם של") is only the first half of the question.
        if (cue == norm.length) s -= 4f
        if (text.trim().endsWith("?")) s += 2.5f
        val rest = norm.substring(cue).trim()
        if (rest.isNotEmpty()) s += 6f * understand(rest)
        if (parts.any { it.clickable }) s -= 3f
        if (parts.any { it.heading }) s += 1f
        if (inRegion) s += 4f
        if (input != null && box.bottom <= input.top + 8) {
            // The question normally sits right above the answer box.
            val gap = (input.top - box.bottom).toFloat() / screen.height
            if (gap < 0.35f) s += 1.5f * (1f - gap / 0.35f)
        }
        val lineHeight = parts.maxOf { it.box.height }.toFloat() / screen.height
        s += (lineHeight * 30f).coerceAtMost(1f)
        val words = norm.count { it == ' ' } + 1
        if (words > 14) s -= (words - 14) * 0.5f
        if (norm in menuWords) s -= 6f
        // Longer parsed text wins over its own fragment when everything else is equal.
        s += (words.coerceAtMost(8)) * 0.05f
        return s
    }

    private fun isNoise(text: String): Boolean {
        val t = text.trim()
        return t.isEmpty() || t.none { it.isLetter() } || timer.matches(t) || progress.containsMatchIn(t)
    }

    companion object {
        const val THRESHOLD = 4.5f
        private const val MAX_PARTS = 8
        private const val MAX_LENGTH = 160
        private val timer = Regex("^[\\d:.,/%\\s]+(שניות|שנ'?|sec|s)?$")
        private val progress = Regex("^(שאלה|סיבוב|שלב|round)\\s*\\d+(\\s*(מתוך|/|of)\\s*\\d+)?$")
        private val menuWords = setOf(
            "תפריט", "ניקוד", "הגדרות", "התחברות", "התנתקות", "שלח", "שלחו", "שליחה", "אישור", "המשך", "הבא",
            "דלג", "דלגו", "איך משחקים", "שחקו", "משחק חדש", "היריב", "אתם", "אתה", "את", "ניצחון", "הפסד",
            "תיקו", "ממתינים ליריב", "ממתין ליריב", "שתפו", "שיתוף", "זמן", "דף הבית", "פרטיות", "תנאי שימוש",
        )

        // Opening phrases that ask for an answer, on normalized text. Longest match wins.
        private val cue = Regex(
            "^(?:(?:אנא|נא|עכשיו|מהר|קדימה|השאלה|שאלה) )*" +
                "(?:(?:תנו|תן|תני|כתבו|כתוב|כתבי|רשמו|רשום|רשמי|ציינו|ציין|צייני|הזינו|הזן|הזיני|אמרו|אמור|" +
                "מצאו|מצא|מצאי|חשבו על|חשוב על|נסו למצוא|הביאו|הבא|נקבו ב|נקוב ב|תגידו|תכתבו|תרשמו|ענו|הקלידו|הקלד|נחשו|בחרו) ?" +
                "(?:לנו |לי )?(?:את )?(?:ה)?(?:שמו|שמה|שמם|שם|שמות)?(?: אחד| אחת)?(?: של)?" +
                "|(?:ה)?(?:שם|שמו|שמה) (?:אחד )?של" +
                "|(?:מה|מהו|מהי|מי|מיהו|מיהי|איזה|איזו|אילו)(?: הוא| היא)?(?: שמו| שמה| השם)?(?: של)?)" +
                "(?= |$)",
        )

        /** Length of the opening phrase in normalized text, 0 if there is none. */
        fun cueLength(norm: String): Int = cue.find(norm)?.value?.length ?: 0

        private val openEnd = Regex(
            "(?:^| )(?:של|שם|את|עם|או|באות|האות|אות|ש?(?:מתחיל|נגמר|מסתיימ|מסתיים)(?:ה|ת|ים|ות)?|שזכה|שזכתה|בשנת|משנת|שנת|שיצא|שיצאה|שגובלת|שגובל|יותר|פחות|בצבע|תנו|תן)$",
        )

        /** True for "עיר שמתחילה באות": more words must follow, so the text was cut or is still being typed out. */
        fun isCut(text: String): Boolean = openEnd.containsMatchIn(HebrewText.normalize(text))

        fun isMenuWord(norm: String): Boolean = norm in menuWords

        private fun clean(text: String) = text.replace(Regex("\\s+"), " ").trim()
    }
}
