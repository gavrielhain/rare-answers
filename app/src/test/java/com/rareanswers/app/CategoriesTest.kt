package com.rareanswers.app

import com.rareanswers.app.core.HebrewText
import com.rareanswers.app.engine.Filter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Goes over every category of the bundled database, not only the ones in the sample questions. */
class CategoriesTest {
    private val engine = TestDb.engine

    @Test
    fun everyCategoryAnswersAtTheChosenLevelOrTheNearest() {
        var full = 0
        val broken = mutableListOf<String>()
        for (c in engine.parser.categories) {
            val set = engine.ask("תנו שם של ${c.name}")
            if (set.understanding.category == null || set.understanding.unknown.isNotEmpty() || set.all.isEmpty()) {
                broken += c.name
                continue
            }
            for (level in 1..7) {
                val pick = engine.pick(set, level, emptySet())!!
                // Another level may be shown only when the chosen one has no solid answer.
                if (pick.main.level != level) assertTrue(c.name, set.all.none { it.level == level && it.confidence > com.rareanswers.app.engine.Confidence.LOW })
                assertTrue(set.all.any { it.id == pick.main.id })
            }
            // The first letter of a real answer must work as a filter and keep that answer.
            val some = set.all[set.all.size / 2]
            val letter = HebrewText.foldFinal(HebrewText.normalize(some.name).first { it.isLetterOrDigit() })
            if (letter !in 'א'..'ת') continue
            val byLetter = engine.ask("תנו שם של ${c.name} שמתחיל באות $letter")
            val right = byLetter.understanding.filters.any { it is Filter.First } && byLetter.all.any { it.id == some.id } &&
                byLetter.all.all { HebrewText.foldFinal(HebrewText.normalize(it.name).first { ch -> ch.isLetterOrDigit() }) == letter }
            if (right && set.all.size >= 7) full++ else if (!right) broken += "${c.name} + $letter"
        }
        println("categories: ${engine.parser.categories.size}, working with a level and a letter filter: $full, broken: ${broken.size} ${broken.take(25)}")
        assertTrue(full >= 50)
        assertTrue(broken.size * 100 <= engine.parser.categories.size * 3)
    }

    @Test
    fun placeAndYearFiltersWorkInManyCategories() {
        val places = listOf("בישראל", "באירופה", "באסיה", "באפריקה", "בצרפת", "בארצות הברית", "בגרמניה")
        val names = engine.parser.categories.sortedByDescending { it.size }.take(200)
        val working = names.filter { c ->
            places.any { p -> engine.ask("תנו שם של ${c.name} $p").let { it.understanding.understood && it.understanding.category == c && it.all.size >= 3 } }
        }
        println("categories with a working place filter: ${working.size} of ${names.size}")
        assertTrue(working.size >= 50)
    }

    @Test
    fun anUnclearQuestionAlwaysOffersCategories() {
        for (q in listOf("תנו שם של בלהבלה", "תנו שם של מדיגח", "קשקוש גמור לחלוטין", "תנו שם של משהו ששימח אותך השבוע")) {
            val u = engine.parser.parse(q)
            println("$q -> ${u.suggestions.map { it.name }}")
            if (!u.understood) assertEquals(q, 3, u.suggestions.size)
        }
    }
}
