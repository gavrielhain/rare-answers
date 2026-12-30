package com.rareanswers.app

import com.rareanswers.app.core.HebrewText
import com.rareanswers.app.engine.AnswerSet
import com.rareanswers.app.engine.Filter
import com.rareanswers.app.engine.Kind
import com.rareanswers.app.engine.Understanding
import com.rareanswers.app.engine.YearField

/** Grades questions with known meaning. The format is explained at the top of questions_dev.txt. */
object Exam {
    class Question(val text: String, val categories: List<String>, val conditions: List<String>, val good: List<String>, val bad: List<String>)

    class Grade(val question: Question, val set: AnswerSet, val category: Boolean, val conditions: Boolean, val answers: Boolean, val rarity: Boolean, val problem: String)

    private val kinds: Map<String, Int> = Kind::class.java.declaredFields.filter { it.type == Int::class.javaPrimitiveType }
        .associate { it.name.lowercase() to it.getInt(null) }

    fun load(name: String): List<Question> = javaClass.getResource("/$name")!!.readText().lines().filter { it.isNotBlank() && !it.startsWith("#") }.map { l ->
        val f = l.split(';').map { it.trim() }
        fun list(s: String) = s.split('|').map { it.trim() }.filter { it.isNotEmpty() }
        Question(f[0], list(f[1]), f[2].split(' ').filter { it.isNotEmpty() }, list(f[3]), list(f[4]))
    }

    private fun valuesOf(kind: Int, name: String): Set<Int> =
        TestDb.query("SELECT value FROM facet_name WHERE kind = ? AND norm = ?", listOf(kind, HebrewText.normalize(name.replace('_', ' ')))) { it.int(0) }.toSet()

    private fun matches(want: String, f: Filter): Boolean {
        val m = Regex("^([a-z|?]+)([=<>])(.*)$").find(want) ?: return false
        val (keys, op, value) = m.destructured
        val from = value.substringBefore('-').toLongOrNull()
        val to = value.substringAfter('-').toLongOrNull()
        return keys.split('|').any { k ->
            when (k) {
                "first" -> f is Filter.First && "${f.letter}" == value
                "last" -> f is Filter.Last && "${f.letter}" == value
                "has" -> f is Filter.Contains && f.present && "${f.letter}" == value
                "no" -> f is Filter.Contains && !f.present && "${f.letter}" == value || value.isEmpty() && (f is Filter.Facet && f.negate || f is Filter.Not)
                "len" -> f is Filter.Length && f.min == f.max && f.min == value.toInt()
                "words" -> f is Filter.Words && f.count == value.toInt()
                "gender" -> f is Filter.Gender && f.value == value.toInt()
                "alive" -> f is Filter.Alive && f.value == (value == "1")
                "pop" -> f is Filter.Population && if (op == ">") f.min in from!!..from + 1 else f.max in from!! - 1..from
                "size" -> f is Filter.Size && if (op == ">") f.min >= from!! - 1 else f.max <= from!! + 1
                "years", "year", "made", "born" -> f is Filter.Years && (k != "born" || f.field == YearField.BIRTH) && when (op) {
                    ">" -> f.from in from!!.toInt()..from.toInt() + 1 && f.to >= Filter.Years.MAX
                    "<" -> f.to in from!!.toInt() - 1..from.toInt() && f.from <= Filter.Years.MIN
                    else -> f.from in from!!.toInt() - 1..from.toInt() + 1 && f.to in to!!.toInt() - 1..to.toInt() + 1
                }
                else -> f is Filter.Facet && kinds[k]?.let { kind ->
                    val ids = valuesOf(kind, value)
                    f.values.any { it.first == kind && (value.isEmpty() || it.second in ids) }
                } == true
            }
        }
    }

    private fun conditions(q: Question, u: Understanding): String? {
        val left = u.filters.toMutableList()
        var mayBeUnknown = false
        for (want in q.conditions) {
            if (want == "unknown?") { mayBeUnknown = true; continue }
            if (want == "unknown") { if (u.unknown.isEmpty()) return "did not say that something is unclear"; mayBeUnknown = true; continue }
            val hit = left.firstOrNull { matches(want.removePrefix("?"), it) }
            if (hit != null) { left -= hit; if ("unknown" in want) mayBeUnknown = true; continue }
            if (want.startsWith("?")) continue
            if ("unknown" in want.substringBefore('=') && u.unknown.isNotEmpty()) { mayBeUnknown = true; continue }
            return "missing $want, got ${u.filters.map { it.label }} unknown ${u.unknown}"
        }
        if (u.unknown.isNotEmpty() && !mayBeUnknown) return "unknown ${u.unknown}"
        return left.filterNot { it is Filter.Gender }.takeIf { it.isNotEmpty() && !mayBeUnknown }?.let { l -> "extra ${l.map { it.label }}" }
    }

    fun idsOf(name: String): Set<Int> =
        TestDb.query("SELECT item FROM alias WHERE norm = ?", listOf(HebrewText.normalize(name))) { it.int(0) }.toSet()

    /**
     * What is wrong with the rarity of the offered answers, or null. Does not trust the levels that the engine
     * wrote on the answers: it compares the place of each answer in the full list, sorted by popularity.
     */
    private fun levels(set: AnswerSet): String? {
        val sorted = set.all.sortedByDescending { it.fame }
        val n = sorted.size
        if (n < 2) return null
        val places = (1..7).map { l ->
            val pick = TestDb.engine.pick(set, l, emptySet()) ?: return "level $l has no answer"
            if (n >= 7 && pick.main.level != l) return "level $l gave ${pick.main.name} of level ${pick.main.level}"
            val far = pick.others.filter { kotlin.math.abs(it.level - l) > if (n < 40) 3 else 1 }
            if (n >= 20 && far.isNotEmpty()) return "level $l has alternatives of levels ${far.map { it.level }}"
            sorted.count { it.fame >= pick.main.fame && it.id != pick.main.id }.toFloat() / (n - 1) // Equals count as better known.
        }
        if (places.zipWithNext().any { (a, b) -> a > b + 0.001f }) return "a higher level gave a better known answer: $places"
        if (places[6] < 0.5f || n >= 7 && places[5] < 0.45f) return "a rare level gave an answer of the better known half: $places"
        if (n >= 7 && places[0] > 0.2f) return "level 1 is not well known: $places"
        return null
    }

    fun grade(q: Question): Grade {
        val set = TestDb.engine.ask(q.text)
        val u = set.understanding
        if (q.categories == listOf("-")) {
            val ok = u.category == null && u.base == null
            return Grade(q, set, ok, ok, ok, ok, if (ok) "" else "CATEGORY should be missing, got ${u.category?.key ?: u.base?.text}")
        }
        val category = u.category?.key in q.categories
        val problem = conditions(q, u)
        // A question that the app openly did not understand completely has no verified answers to check.
        val open = "unknown" in q.conditions
        val have = set.all.map { it.id }.toSet()
        val names = set.all.map { HebrewText.normalize(it.name) }.toSet()
        fun has(n: String) = HebrewText.normalize(n) in names || idsOf(n).any { it in have }
        val missing = q.good.filterNot(::has)
        val wrong = q.bad.filter(::has)
        val answers = open || set.all.isNotEmpty() && missing.isEmpty() && wrong.isEmpty()
        val level = levels(set)
        val understood = category && problem == null
        return Grade(
            q, set, category, understood, category && answers, understood && (open || set.all.isNotEmpty() && level == null),
            listOfNotNull(
                if (category) null else if (u.category == null && u.base == null) "NO CATEGORY (unknown ${u.unknown})" else "WRONG CATEGORY ${u.category?.key ?: u.base?.text}",
                problem?.takeIf { category }?.let { "CONDITIONS $it" },
                if (understood && !open) level?.let { "RARITY $it" } else null,
                if (category && !answers) "DATA n=${have.size} missing $missing wrong $wrong" else null,
            ).joinToString(" | "),
        )
    }
}
