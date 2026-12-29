package com.rareanswers.app

import com.rareanswers.app.core.Box
import com.rareanswers.app.core.HebrewText
import com.rareanswers.app.engine.PictureReader
import com.rareanswers.app.engine.Recognized
import com.rareanswers.app.engine.Understanding
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.Collections

/**
 * The full path on pictures in the style of the game: picture, question, category, answer.
 * The pictures are drawn by tools/mock/make_images.js; they are imitations, not screenshots of the real game.
 */
class ImagesTest {
    private val folder = listOf("src/test/resources/screens", "app/src/test/resources/screens").map(::File).first { it.exists() }
    private val engine = TestDb.engine
    private val attempts = java.util.concurrent.atomic.AtomicInteger()

    /** No time limit here: the build machine runs many programs at once. */
    private fun reader() = PictureReader(engine.parser, 60_000) { p -> Cli.recognize(p).let { (t, c) -> Recognized(t, c) } }

    private class Row(val file: String, val question: String, val box: Box)
    private class Outcome(val file: String, val text: Boolean, val category: Boolean, val meaning: Boolean, val answer: Boolean, val sure: Boolean, val note: String)

    private fun rows(set: String) = File(folder, "$set/index.txt").readLines().filter { it.isNotBlank() && !it.startsWith("#") }.map { l ->
        val p = l.split(';').map(String::trim)
        val b = p[4].split(',').map { it.toInt() }
        Row(p[0], p[1], Box(b[0], b[1], b[2], b[3]))
    }

    private fun meaning(u: Understanding) = listOf(u.category?.key, u.base, u.filters.map { it.label }.sorted(), u.unknown)

    private fun run(set: String): List<Outcome> {
        // The build machine has the program, so there it must not be skipped.
        assumeTrue("tesseract is not installed", Cli.available || System.getenv("CI") != null)
        val out = Collections.synchronizedList(mutableListOf<Outcome>())
        rows(set).parallelStream().forEach { r ->
            val p = Cli.load(File(folder, "$set/${r.file}"))
            val runs = mutableListOf<com.rareanswers.app.engine.PictureRun>()
            // Readers keep a clock, so every picture gets its own.
            val q = reader().read(p, Box(0, 0, p.width, p.height), marked = false, runs = runs)
            attempts.addAndGet(runs.size)
            val right = engine.ask(r.question)
            val got = q?.let { engine.ask(it.text) }
            val answer = got?.takeIf { it.understanding.unknown.isEmpty() }?.let { engine.pick(it, 4, emptySet()) }?.main
            out += Outcome(
                r.file,
                text = q != null && HebrewText.normalize(q.text) == HebrewText.normalize(r.question),
                category = got != null && got.understanding.category == right.understanding.category && got.understanding.base == right.understanding.base,
                meaning = got != null && meaning(got.understanding) == meaning(right.understanding),
                // Right only when it answers the real question.
                answer = answer != null && right.all.any { it.id == answer.id },
                sure = q?.sure == true,
                note = "${r.question}  ->  ${q?.text}",
            )
        }
        return out.sortedBy { it.file }
    }

    private fun check(set: String, need: Int) {
        val all = run(set)
        fun rate(f: (Outcome) -> Boolean) = all.count(f) * 100 / all.size
        println("$set: ${all.size} pictures. text exact ${rate { it.text }}%, category ${rate { it.category }}%, category and filters ${rate { it.meaning }}%, right answer ${rate { it.answer }}%")
        println("  attempts for a picture: ${attempts.get().toFloat() / all.size}")
        println("  wrong but not marked as doubtful: ${all.count { it.sure && !it.meaning }}")
        all.filterNot { it.meaning && it.answer }.forEach { println("  ${it.file}: ${it.note}") }
        assertTrue(all.size >= 40)
        assertTrue(rate { it.meaning } >= need)
        assertTrue(rate { it.answer } >= need)
        assertTrue(all.count { it.sure && !it.meaning } <= all.size / 50)
    }

    /** The pictures that the reader was tuned on. */
    @Test
    fun gameStyle() = check("game", 90)

    /**
     * Other questions, letter styles and sizes. One of the eight styles, karantina20, is hard even for a person,
     * so the bar is a little lower here.
     */
    @Test
    fun unseenStyles() = check("fresh", 85)

    /** The bar of names and the part below the question hold no question, and none may be made up. */
    @Test
    fun noQuestionNoText() {
        assumeTrue("tesseract is not installed", Cli.available || System.getenv("CI") != null)
        val wrong = rows("game").filterIndexed { i, _ -> i % 2 == 0 }.parallelStream().map { r ->
            val p = Cli.load(File(folder, "game/${r.file}"))
            listOfNotNull(
                reader().read(p, Box(0, 0, p.width, r.box.top - 20), marked = false),
                reader().read(p, Box(0, r.box.bottom + 20, p.width, p.height), marked = false),
            ).map { r.file + ": " + it.text }
        }.toList().flatten()
        println("invented questions: $wrong")
        assertEquals(emptyList<String>(), wrong)
    }

    @Test
    fun aSlowStartStillReadsTheQuestion() {
        val dir = java.io.File("src/test/resources/screens/game")
        val p = Cli.load(java.io.File(dir, "04-rubik16.png"))
        // No time at all: only the guaranteed looks are left.
        val reader = PictureReader(engine.parser, 0) { page -> Cli.recognize(page).let { (a, b) -> com.rareanswers.app.engine.Recognized(a, b) } }
        org.junit.Assert.assertNotNull(reader.read(p, Box(0, 0, p.width, p.height), marked = false))
    }
}
