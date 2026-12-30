package com.rareanswers.app.engine

import com.rareanswers.app.core.Box
import com.rareanswers.app.core.HebrewText
import com.rareanswers.app.core.Look
import com.rareanswers.app.core.Page
import com.rareanswers.app.core.Picture
import com.rareanswers.app.core.PicturePrep
import com.rareanswers.app.core.QuestionDetector

/** Text of one page and how sure the recognition is, 0..100. */
data class Recognized(val text: String, val confidence: Int)

data class PictureRun(val name: String, val area: Box, val text: String, val confidence: Int, val millis: Long)

data class PictureQuestion(
    val text: String,
    /** As recognized, before correction. */
    val raw: String,
    val box: Box,
    /** False when the attempts disagreed: the user should look at the question. */
    val sure: Boolean,
)

/** Finds the question in a picture of the game: where the text is, several ways to read it, and correction. */
class PictureReader(
    private val parser: Parser,
    /** After this time no new attempt starts, and the best one so far is the result. */
    private val budgetMs: Long = 2500,
    private val recognize: (Page) -> Recognized,
) {
    private var deadline = Long.MAX_VALUE
    private var tried = 0

    private val corrector = parser.corrector
    private val parsed = HashMap<String, Understanding>()

    private class Try(val look: Look, val fixed: Corrected, val raw: String, val key: String, val score: Float)

    /**
     * @param area where to look: the area marked by the user, or the page above the answer box.
     * @param last where the previous question was: the next one is probably there too.
     * @param marked true when the user marked [area], so that it holds the question and little else.
     */
    fun read(p: Picture, area: Box, marked: Boolean, answerTop: Int? = null, runs: MutableList<PictureRun> = mutableListOf(), last: Box? = null): PictureQuestion? {
        parsed.clear()
        tried = 0
        deadline = System.nanoTime() + budgetMs * 1_000_000
        val blocks = PicturePrep.blocks(p, area).sortedByDescending { likely(it.box, it.lineHeight, area, answerTop) + minOf(1.5f, PicturePrep.density(p, it.box, it.lineHeight) / 2f) + if (last?.intersects(it.box) == true) 1.5f else 0f }.take(if (marked) 3 else 6)
        val places = blocks.map { grow(it.box, it.lineHeight / 3, p) }.toMutableList()
        if (marked) places.add(0, area)
        var best: Pair<Box, List<Try>>? = null
        // Quick look at every place first. Only when nothing looks like a question, a closer look at the likely ones.
        val seen = HashMap<Box, MutableList<Try>>()
        // The likeliest place gets two looks before the others get one.
        val plan = places.take(1).flatMap { listOf(it to Look.HARD, it to Look.FADED) } + places.drop(1).map { it to Look.HARD } +
            places.take(3).flatMap { listOf(it to Look.FADED, it to Look.THIN) }
        val firstRound = places.size + 1
        for ((step, next) in plan.withIndex()) {
            if (step == firstRound && best != null && top(best.second).score >= 0.6f) break
            val (box, look) = next
            val tries = seen.getOrPut(box) { mutableListOf() }
            if (tries.any { it.look == look }) continue
            val t = attempt(p, box, look, runs) ?: continue
            tries += t
            if (t.score < 0.25f && (t.score < 0f || tries.size < 2)) continue
            val all = settle(p, box, tries, runs)
            if (best == null || top(all).score > top(best.second).score) best = box to all
            if (top(all).score >= DONE) break
        }
        val (box, tries) = best ?: return null
        var winner = top(tries)
        if (letterCue.containsMatchIn(winner.fixed.text)) winner = addLetter(p, box, winner, runs)
        if (winner.score < 0.3f) return null
        val votes = tries.count { it.key == winner.key }
        val clear = votes >= 2 || (winner.fixed.cost == 0f && winner.score >= 1f)
        return PictureQuestion(winner.fixed.text, winner.raw, box, clear && !doubtful(winner.fixed.text))
    }

    /** "שמתחיל באות": the letter itself is missing, so it is read alone. */
    private fun addLetter(p: Picture, box: Box, t: Try, runs: MutableList<PictureRun>): Try {
        for (look in listOf(Look.HARD, Look.SOFT)) {
            val start = System.nanoTime()
            val page = PicturePrep.lastLetter(p, box, look) ?: continue
            val r = recognize(page)
            runs += PictureRun(look.name + "+", box, r.text, r.confidence, (System.nanoTime() - start) / 1_000_000)
            val letter = HebrewText.normalize(r.text).singleOrNull { it in 'א'..'ת' } ?: continue
            return Try(look, Corrected(t.fixed.text + " " + letter, t.fixed.cost), t.raw + " " + letter, t.key, t.score + 0.4f)
        }
        return t
    }

    /** Reads again in other ways until two attempts mean the same thing. */
    private fun settle(p: Picture, box: Box, tries: MutableList<Try>, runs: MutableList<PictureRun>): List<Try> {
        val left = Look.entries.filter { l -> tries.none { it.look == l } }.toMutableList()
        while (left.isNotEmpty()) {
            val good = tries.filter { it.score >= DONE }
            if (good.any { t -> t.fixed.cost == 0f && !oneLetter(t.fixed.text) } || good.groupBy { it.key }.values.any { it.size >= 2 }) break
            attempt(p, box, left.removeAt(0), runs)?.let { tries += it }
        }
        return tries
    }

    /** One wrong letter changes "שמתחילה באות ד" completely, so it is always read twice. */
    private fun oneLetter(text: String) = text.split(' ').any { it.length == 1 && it[0] in 'א'..'ת' }

    /** Cut text, or a single letter that has a twin in pixel type: the user should glance at it. */
    private fun doubtful(text: String) =
        QuestionDetector.isCut(text) || text.split(' ').any { it.length == 1 && it[0] in "וידרהחתסםכבגנ" }

    /** The attempt whose meaning got the most support. */
    private fun top(tries: List<Try>): Try {
        val support = tries.groupBy { it.key }.mapValues { e -> e.value.sumOf { it.score.toDouble() } }
        val key = support.maxBy { it.value }.key
        return tries.filter { it.key == key }.maxBy { it.score }
    }

    private fun attempt(p: Picture, box: Box, look: Look, runs: MutableList<PictureRun>): Try? {
        val start = System.nanoTime()
        // A slow start must not use up the whole time: the likeliest place always gets its two looks.
        if (start > deadline && tried >= 2) return null
        tried++
        val page = PicturePrep.page(p, box, look) ?: return null
        val r = recognize(page)
        runs += PictureRun(look.name, box, r.text, r.confidence, (System.nanoTime() - start) / 1_000_000)
        val all = HebrewText.hebrewLetters(r.text).coerceAtLeast(1)
        return candidates(r.text).flatMap { raw ->
            // Leaving out a line may leave out half of the question.
            val dropped = 1f - HebrewText.hebrewLetters(raw).toFloat() / all
            var best: Try? = null
            for (o in corrector.options(raw)) {
                // Options come cheapest first: stop when even a perfect meaning could not win any more.
                if (best != null && best.score >= PERFECT - 0.12f * o.cost - 0.35f * dropped) break
                val t = judge(look, raw, o, dropped)
                if (best == null || t.score > best.score) best = t
                if (t.score < 0f) break
            }
            listOfNotNull(best)
        }.maxByOrNull { it.score }
    }

    /** The whole text, and parts of it when lines of other things got in. */
    private fun candidates(text: String): List<String> {
        val lines = text.lines().map { it.trim() }.filter { HebrewText.hebrewLetters(it) >= 2 }
        if (lines.isEmpty()) return emptyList()
        // Lines above may be a title or a timer. Lines below belong to the question: without them it would mean something else.
        return lines.indices.map { from -> lines.drop(from).take(4).joinToString(" ") }.distinct().take(4)
    }

    private fun judge(look: Look, raw: String, fixed: Corrected, dropped: Float): Try {
        val u = parsed.getOrPut(fixed.text) { parser.parse(fixed.text, deep = false) }
        val opening = QuestionDetector.cueLength(HebrewText.normalize(fixed.text)) > 0
        val letters = HebrewText.hebrewLetters(raw)
        // A picture that happens to resemble a short word is not a question.
        if (!opening && (letters < 3 || fixed.cost > letters * 0.12f)) return Try(look, fixed, raw, raw, -1f)
        // Next to the question there are the names of the players.
        if (!opening && (u.category?.key == "person" || ' ' !in fixed.text.trim() && !parser.isName(fixed.text))) return Try(look, fixed, raw, raw, -1f)
        var s = 0f
        if (!opening && (isPageWord(raw) || isPageWord(fixed.text))) return Try(look, fixed, raw, raw, -1f)
        if (opening) s += 0.45f
        if (u.category != null || u.base != null) s += 0.55f * u.coverage else if (opening && fixed.text.count { it == ' ' } < 3) s -= 0.3f
        if (!opening && u.unknown.isNotEmpty()) s -= 0.35f
        if (!opening && u.category == null) s -= 0.2f
        // Longer text that is understood beats its own beginning.
        s += minOf(fixed.text.length, 60) * 0.001f
        // "כלי נגינה" is a more likely question than "כלי" made of cheese.
        if (u.category != null) s += 0.1f
        s -= 0.12f * fixed.cost + 0.35f * dropped
        val cut = QuestionDetector.isCut(fixed.text)
        if (cut) s -= 0.4f
        val meaning = if (u.understood && !cut) "${u.category?.key}|${u.base?.values}|${u.filters.map { it.label }.sorted()}" else fixed.text
        return Try(look, fixed, raw, meaning, s)
    }

    /** Big text just above the answer box is probably the question. */
    private fun likely(box: Box, lineHeight: Int, area: Box, answerTop: Int?): Float {
        var s = minOf(1f, lineHeight * 12f / area.height.coerceAtLeast(1)) + minOf(1f, box.width.toFloat() / area.width)
        if (answerTop != null) s += if (box.bottom <= answerTop + 8) 0.8f - 0.5f * (answerTop - box.bottom) / area.height.coerceAtLeast(1) else -1.2f
        val off = kotlin.math.abs(box.centerX - area.centerX).toFloat() / area.width
        return s - off
    }

    private fun grow(b: Box, by: Int, p: Picture) =
        Box(maxOf(0, b.left - by), maxOf(0, b.top - by), minOf(p.width, b.right + by), minOf(p.height, b.bottom + by))

    /** "שיבוב 2": the round counter after bad recognition. */
    private fun isPageWord(text: String): Boolean {
        val t = HebrewText.normalize(text).filter { it in 'א'..'ת' || it == ' ' }.trim()
        return QuestionDetector.isMenuWord(t) || pageWords.any { w -> Corrector.distance(t, w, w.length * 0.4f) <= w.length * 0.4f }
    }

    private companion object {
        /** Words of the page itself, which small type may turn into something else. */
        val pageWords = listOf("סיבוב", "התשובה שלך", "שלח", "שולח", "חגורה", "ניקוד", "שניות", "היריב", "המשך")
        const val DONE = 0.95f
        const val PERFECT = 1.16f
        val letterCue = Regex("(?:^| )(?:באות|האות|לאות)$")
    }
}
