package com.rareanswers.app

import com.rareanswers.app.engine.Filter
import com.rareanswers.app.engine.Kind
import com.rareanswers.app.engine.Understanding
import org.junit.Assert.assertTrue
import org.junit.Test

/** At least 300 sample questions, of which at least 90% must be understood completely. */
class QuestionsTest {
    private val kinds: Map<Int, String> = Kind::class.java.declaredFields.filter { it.type == Int::class.javaPrimitiveType }
        .associate { it.getInt(null) to it.name.lowercase() }

    private fun describe(f: Filter): String = when (f) {
        is Filter.First -> "First:${f.letter}"
        is Filter.Last -> "Last:${f.letter}"
        is Filter.Contains -> (if (f.present) "Has:" else "No:") + f.letter
        is Filter.Length -> "Len:${f.min}-" + if (f.max == Int.MAX_VALUE) "" else f.max
        is Filter.Words -> "Words:${f.count}"
        is Filter.Years -> "Year:${f.field}:${f.from}-" + if (f.to >= Filter.Years.MAX) "" else f.to
        is Filter.Population -> "Pop:${f.min}-" + if (f.max == Long.MAX_VALUE) "" else f.max
        is Filter.Size -> "Size"
        is Filter.Gender -> "Gender:${f.value}"
        is Filter.Alive -> "Alive:${if (f.value) 1 else 0}"
        is Filter.Not -> "Not"
            is Filter.Facet -> (if (f.negate) "!" else "") + (kinds[f.values.first().first] ?: "kind${f.values.first().first}")
    }

    private fun problem(u: Understanding, category: String, filters: String): String? {
        if (u.category?.key !in category.split('|')) return "category ${u.category?.key ?: u.base?.text}"
        if (u.unknown.isNotEmpty()) return "unknown ${u.unknown}"
        val got = u.filters.map(::describe).toMutableList()
        for (want in filters.split(' ').filter { it.isNotEmpty() }) {
            val options = want.removePrefix("?").let { w -> if (w.startsWith("!")) listOf(w) else w.split('|') }
            val hit = got.firstOrNull { it in options }
            if (hit != null) got.remove(hit) else if (!want.startsWith("?")) return "missing $want, got $got"
        }
        // The implied gender of a noun is not a mistake.
        return got.filterNot { it.startsWith("Gender") }.takeIf { it.isNotEmpty() }?.let { "extra $it" }
    }

    @Test
    fun understandsSampleQuestions() {
        val lines = javaClass.getResource("/questions.txt")!!.readText().lines().filter { it.isNotBlank() && !it.startsWith("#") }
        var good = 0
        var answered = 0
        val bad = mutableListOf<String>()
        for (line in lines) {
            val (question, category, filters) = line.split(';').map { it.trim() }
            val set = TestDb.engine.ask(question)
            val problem = problem(set.understanding, category, filters)
            if (problem == null) {
                good++
                if (set.all.isNotEmpty()) answered++ else bad += "NO ANSWERS: $question"
            } else {
                bad += "$question  ->  $problem"
            }
        }
        println("understood $good of ${lines.size}, with answers $answered")
        bad.forEach(::println)
        assertTrue("need 300 questions", lines.size >= 300)
        assertTrue("understood only $good of ${lines.size}", good >= lines.size * 0.9)
        assertTrue("answers for only $answered", answered >= good * 0.97)
    }
}
