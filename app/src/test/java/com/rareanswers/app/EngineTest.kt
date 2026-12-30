package com.rareanswers.app

import com.rareanswers.app.core.HebrewText
import com.rareanswers.app.data.LearningStore
import com.rareanswers.app.engine.Filter
import com.rareanswers.app.engine.Confidence
import com.rareanswers.app.engine.Engine
import com.rareanswers.app.engine.Learning
import com.rareanswers.app.engine.Mark
import com.rareanswers.app.engine.Practice
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineTest {
    private val engine = Engine(TestDb)

    private fun names(q: String) = engine.ask(q).all.map { it.name }

    private fun check(q: String, has: List<String>, hasNot: List<String>) {
        val names = names(q)
        has.forEach { assertTrue("$q must include $it, got ${names.take(30)}", it in names) }
        hasNot.forEach { assertTrue("$q must not include $it", it !in names) }
    }

    @Test
    fun answersAreCorrect() {
        check("מדינה באפריקה", listOf("קניה", "מצרים", "לסוטו"), listOf("ישראל", "צרפת", "תימן"))
        check("עיר בישראל שמתחילה באות ק", listOf("קריית גת", "קריית שמונה"), listOf("חיפה", "קהיר"))
        check("נהר באירופה", listOf("דנובה", "ריין"), listOf("הנילוס", "האמזונאס"))
        check("שחקן שזכה באוסקר", listOf("טום הנקס"), listOf("ג'ים קארי"))
        check("מדינה שגובלת בגרמניה", listOf("פולין", "צרפת"), listOf("איטליה", "ספרד"))
        check("עיר בירה באירופה", listOf("פריז", "רומא"), listOf("ברצלונה", "קהיר"))
        check("כוכב לכת", listOf("מאדים", "שבתאי"), listOf("פלוטו", "הירח"))
        check("סרט של סטיבן ספילברג", listOf("פארק היורה"), listOf("טיטניק"))
        check("צבע", listOf("אדום", "טורקיז"), emptyList())
    }

    @Test
    fun aCutWordDoesNotBecomeAnotherLetter() {
        val u = engine.ask("תנו שם של עיר בישראל שמתחיל ה באות ק").understanding
        assertEquals(listOf(Filter.First('ק')), u.filters.filterIsInstance<Filter.First>())
        assertEquals(emptyList<String>(), u.unknown)
    }

    @Test
    fun levelsFollowRarity() {
        val all = engine.ask("מדינה").all
        assertEquals((1..7).toSet(), all.map { it.level }.toSet())
        assertEquals(all.map { it.level }, all.map { it.level }.sorted())
        val common = engine.pick(engine.ask("מדינה"), 1, emptySet())!!.main
        val rare = engine.pick(engine.ask("מדינה"), 7, emptySet())!!.main
        assertTrue(common.fame > rare.fame * 3)
        assertTrue(rare.confidence >= Confidence.MEDIUM)
    }

    @Test
    fun theRarestLevelsAreInTheLessKnownHalf() {
        for (size in 1..3000) {
            val levels = (0 until size).map { Engine.level(it, size) }
            assertEquals("$size", levels.sorted(), levels)
            if (size > 1) assertEquals("$size", 1 to 7, levels.first() to levels.last())
            if (size >= 7) assertEquals("$size", 7, levels.distinct().size)
            assertTrue("$size", size == 1 || levels.indexOf(7) * 2 >= size)
            assertTrue("$size", size < 20 || (levels.indexOf(6) + 1) * 2 >= size)
        }
    }

    @Test
    fun theChosenLevelIsUsedInEveryBigCategory() {
        for (c in engine.parser.categories.filter { it.size >= 20 }) {
            val set = engine.answers(engine.parser.parseAs(c.name, c).copy(filters = emptyList(), unknown = emptyList()))
            for (level in 1..7) {
                val pick = engine.pick(set, level, emptySet())!!
                assertEquals("${c.key} $level", level, pick.main.level)
                assertTrue("${c.key} $level ${pick.others}", pick.others.all { kotlin.math.abs(it.level - level) <= if (set.all.size < 40) 2 else 1 })
                if (level == 7) assertTrue(c.key, pick.main.rank * 2 >= set.all.size)
            }
        }
    }

    @Test
    fun everyCityInIsraelIsThere() {
        val names = names("ערים בישראל")
        assertTrue("${names.size}", names.size >= 80)
        for (n in listOf("ירושלים", "אילת", "אום אל-פחם", "באר יעקב", "מודיעין עילית", "קלנסווה", "טמרה", "כפר קרע", "גני תקווה")) assertTrue(n, n in names)
        val famous = names.take(20)
        for (level in 5..7) assertTrue(engine.pick(engine.ask("ערים בישראל"), level, emptySet())!!.main.name !in famous)
    }

    @Test
    fun pickGivesThreeDifferentAlternativesAndSkipsUsed() {
        val set = engine.ask("מדינה באסיה")
        val used = mutableSetOf<Int>()
        repeat(10) {
            val p = engine.pick(set, 5, used)!!
            assertTrue(p.main.id !in used)
            assertEquals(3, p.others.size)
            assertEquals(4, (p.others + p.main).map { it.id }.toSet().size)
            used += p.main.id
        }
    }

    @Test
    fun rarerAndSaferMoveInTheRightDirection() {
        val set = engine.ask("ציפור")
        val from = engine.pick(set, 4, emptySet())!!.main
        assertTrue(engine.step(set, from, 1, emptySet())!!.fame <= from.fame)
        assertTrue(engine.step(set, from, -1, emptySet())!!.fame >= from.fame)
    }

    @Test
    fun nothingIsInvented() {
        for (q in listOf("תנו שם של קשקוש בלבוש", "תנו שם של מדינה עם פילים סגולים", "", "שלחו", "תנו שם של")) {
            val s = engine.ask(q)
            assertTrue("$q gave ${s.understanding}", s.all.isEmpty() || s.understanding.unknown.isNotEmpty())
        }
    }

    @Test
    fun learningCorrectsRankingAndHidesRejected() {
        val e = Engine(TestDb)
        val first = e.ask("מדינה").all
        val a = first[5]
        val b = first[6]
        e.learning = Learning(listOf(Mark("country", a.name, false, null, a.level, 1), Mark("country", b.name, true, 6, b.level, 2)))
        val now = e.ask("מדינה").all
        assertTrue(now.none { it.id == a.id })
        assertEquals(6, now.first { it.id == b.id }.level)
        // Many marks that say "rarer than predicted" move the whole category.
        e.learning = Learning(first.filter { it.level == 3 }.take(12).mapIndexed { i, x -> Mark("country", x.name, true, 5, 3, i.toLong()) })
        val shifted = e.ask("מדינה").all.associateBy { it.id }
        assertTrue(first.filter { it.level == 4 }.sumOf { shifted.getValue(it.id).level - 4 } > 0)
    }

    @Test
    fun marksSurviveExportAndImport() {
        val marks = listOf(Mark("country", "צ'אד", true, 5, 4, 10), Mark("color", "בז'", false, null, 2, 20))
        assertEquals(marks, LearningStore.parse(LearningStore.toJson(marks).toString()))
    }

    @Test
    fun practiceQuestionsHaveAnswersAndAcceptSpellingVariants() {
        val p = Practice(TestDb, engine, Random(7))
        repeat(40) {
            val q = p.next()
            assertTrue(q.set.all.size >= 8)
            val a = q.set.all.first()
            assertNotNull("${q.text}: ${a.name}", p.check(q, a.name))
            assertNull(p.check(q, "קשקוש בלבוש שלא קיים"))
        }
    }

    @Test
    fun normalizationMatchesTheDatabase() {
        val bad = TestDb.query("SELECT name, len FROM item") { it.string(0) to it.int(1) }
            .filter { (name, len) -> HebrewText.normalize(name).count(Char::isLetterOrDigit) != len }
        assertTrue("${bad.size}: ${bad.take(10)}", bad.isEmpty())
        for (table in listOf("cat_name", "facet_name", "alias")) {
            val wrong = TestDb.query("SELECT norm FROM $table") { it.string(0) }.filter { HebrewText.normalize(it) != it }
            assertTrue("$table ${wrong.size}: ${wrong.take(10)}", wrong.isEmpty())
        }
    }

    @Test
    fun hasEnoughCategories() {
        val big = engine.parser.categories.filter { it.size >= 5 }
        println("categories: ${big.size}")
        assertTrue(big.size >= 150)
    }
}
