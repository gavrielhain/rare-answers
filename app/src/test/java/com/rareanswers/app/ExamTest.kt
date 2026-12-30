package com.rareanswers.app

import com.rareanswers.app.core.HebrewText
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** Realistic questions with known meanings. The numbers are written to build/exam.txt. */
class ExamTest {
    private fun report(name: String, text: String) = File("build/$name").apply { parentFile.mkdirs() }.writeText(text)

    private fun run(file: String, show: Boolean): Map<String, Int> {
        val grades = Exam.load(file).map(Exam::grade)
        fun percent(ok: (Exam.Grade) -> Boolean) = grades.count(ok) * 100 / grades.size
        val result = mapOf(
            "category" to percent { it.category }, "conditions" to percent { it.conditions },
            "answers" to percent { it.answers }, "rarity" to percent { it.rarity },
        )
        val bad = grades.filter { it.problem.isNotEmpty() }
        val text = "$file: ${grades.size} questions, percent correct: $result"
        println(text)
        report(file.replace("questions_", "exam_"), text + "\n" + if (show) bad.joinToString("\n") { "${it.question.text} -> ${it.problem}" } else "")
        return result
    }

    @Test
    fun questionsUsedForDevelopment() {
        for (f in listOf("questions_dev.txt", "questions_more.txt", "questions_fresh.txt")) assertTrue(run(f, show = true).values.all { it >= 90 })
    }

    /** These were kept aside until the parser was finished: 97, 90, 91 and 90 percent then. See PROGRESS.md. */
    @Test
    fun questionsKeptAside() {
        val r = run("questions_kept.txt", show = System.getenv("SHOW_KEPT") == "1")
        assertTrue("$r", r.values.all { it >= 90 })
    }

    @Test
    fun famousThingsAreInTheCommonLevels() {
        val wrong = mutableListOf<String>()
        val absent = mutableListOf<String>()
        var checked = 0
        for (l in Exam.load("known.txt")) {
            val c = TestDb.engine.parser.categories.first { it.key == l.text }
            // Without filters: "אל יווני" alone would leave out the goddesses.
            val all = TestDb.engine.answers(TestDb.engine.parser.parse("תנו שם של ${c.name}").copy(filters = emptyList())).all
            fun level(name: String) = all.firstOrNull { a -> HebrewText.normalize(a.name) == HebrewText.normalize(name) }?.level
                ?: Exam.idsOf(name).let { ids -> all.firstOrNull { it.id in ids }?.level }
            for (n in l.categories) { checked++; level(n).let { if (it == null || it > 3) wrong += "${c.key}: $n is known, level $it" } }
            for (n in l.conditions) { checked++; level(n.replace('_', ' ')).let { if (it == null) absent += "${c.key}: $n" else if (it < 5) wrong += "${c.key}: $n is not known, level $it" } }
        }
        checked -= absent.size
        println("popularity: ${checked - wrong.size} of $checked as expected, not in the database: $absent")
        report("exam_known.txt", wrong.joinToString("\n"))
        assertTrue("$wrong", wrong.size * 10 <= checked)
    }

    /** After a button is tapped, the same phrasing is understood without asking, also with other conditions. */
    @Test
    fun aTappedCategoryIsRemembered() {
        val parser = com.rareanswers.app.engine.Engine(TestDb).parser
        val fruit = parser.categories.first { it.key == "fruit" }
        val q = "תנו שם של קשקושון מתחיל באות ת"
        assertTrue(!parser.parse(q).understood)
        assertTrue(parser.parseAs(q, fruit).category == fruit)
        parser.learned = parser.phrases(q, fruit).associateWith { fruit.key }
        for (again in listOf(q, "כתבו קשקושון", "איזה קשקושון מתחיל באות א")) assertTrue(again, parser.parse(again).let { it.category == fruit && it.understood })
    }
}
