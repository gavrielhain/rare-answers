package com.rareanswers.app

import com.rareanswers.app.core.Box
import com.rareanswers.app.core.QuestionDetector
import com.rareanswers.app.core.ScreenText
import com.rareanswers.app.engine.Engine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedTest {
    private val questions = javaClass.getResource("/questions.txt")!!.readText().lines()
        .filter { it.isNotBlank() && !it.startsWith("#") }.map { it.substringBefore(';').trim() }

    @Test
    fun answersUnder100Milliseconds() {
        val engine = Engine(TestDb)
        questions.take(40).forEach { engine.ask(it) }
        val times = questions.map { q ->
            val t = System.nanoTime()
            val set = engine.ask(q)
            engine.pick(set, 5, emptySet())
            q to (System.nanoTime() - t) / 1e6
        }.sortedBy { it.second }
        println("median ${times[times.size / 2].second} ms, 95% ${times[times.size * 95 / 100].second} ms, slowest ${times.takeLast(5)}")
        assertTrue(times[times.size * 95 / 100].second < 100)
        assertTrue(times.last().second < 300)
    }

    /** From page text to an answer, on a page with many texts. */
    @Test
    fun wholePageUnder100Milliseconds() {
        val engine = Engine(TestDb)
        val detector = QuestionDetector { engine.parser.coverage(it) }
        val screen = Box(0, 0, 1080, 2340)
        val times = questions.take(120).filter { it.startsWith("תנו") }.map { q ->
            val page = List(60) { ScreenText("פריט בתפריט $it", Box(20, 1500 + it * 10, 400, 1540 + it * 10), clickable = it % 2 == 0) } +
                ScreenText("28", Box(500, 300, 580, 360)) + ScreenText(q, Box(100, 420, 980, 520), heading = true) +
                ScreenText("", Box(100, 600, 980, 700), editable = true)
            val t = System.nanoTime()
            val found = detector.detect(page, screen)
            assertEquals(q, found?.text)
            engine.pick(engine.ask(found!!.text), 5, emptySet())
            (System.nanoTime() - t) / 1e6
        }.drop(20).sorted()
        println("page to answer: median ${times[times.size / 2]} ms, 95% ${times[times.size * 95 / 100]} ms")
        assertTrue(times[times.size * 95 / 100] < 100)
    }
}
