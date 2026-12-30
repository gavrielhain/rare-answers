package com.rareanswers.app.engine

import com.rareanswers.app.core.HebrewText
import kotlin.math.abs
import kotlin.math.roundToInt

/** Finds verified answers in the local database and ranks them by rarity. */
class Engine(private val sql: Sql) {
    val parser = Parser(sql)
    val itemCount: Int = sql.query("SELECT COUNT(*) FROM item") { it.int(0) }.first()
    val dataVersion: String = sql.query("SELECT v FROM meta WHERE k = 'created'") { it.string(0) }.firstOrNull().orEmpty()

    @Volatile
    var learning = Learning()

    private class Hit(val id: Int, val name: String, val fame: Int, val sure: Boolean)

    fun answers(u: Understanding): AnswerSet {
        if (u.category == null && u.base == null) return AnswerSet(u, emptyList())
        val key = keyOf(u)
        val marked = learning.knows(key)
        val hits = select(u).let { l -> if (marked) l.filterNot { learning.rejected(key, HebrewText.normalize(it.name)) } else l }
        val shift = learning.shift(key)
        val all = hits.mapIndexed { rank, h ->
            val norm = if (marked) HebrewText.normalize(h.name) else ""
            // Whatever was learned about the category, the best known half never becomes "rarest".
            val most = if (rank * 2 < hits.size && hits.size > 1) 6 else 7
            val level = learning.belt(key, norm) ?: (level(rank, hits.size) + shift).roundToInt().coerceIn(1, most)
            val confidence = when {
                u.unknown.isNotEmpty() -> Confidence.LOW
                learning.accepted(key, norm) -> Confidence.HIGH
                // Whether it is a correct answer, not whether it is a famous one.
                h.sure -> Confidence.HIGH
                h.fame < LITTLE_KNOWN -> Confidence.LOW
                else -> Confidence.MEDIUM
            }
            Answer(h.id, h.name, level, confidence, rank, h.fame)
        }
        return AnswerSet(u, all)
    }

    fun ask(question: String): AnswerSet = answers(parser.parse(question))

    fun keyOf(u: Understanding): String = u.category?.key ?: u.base?.text.orEmpty()

    private fun select(u: Understanding): List<Hit> {
        val args = mutableListOf<Any>()
        val where = StringBuilder()
        val from = if (u.category != null) {
            args += u.category.id
            "SELECT i.id, i.name, i.fame, m.sure FROM member m JOIN item i ON i.id = m.item WHERE m.cat = ?"
        } else {
            "SELECT i.id, i.name, i.fame, 1 FROM item i WHERE 1"
        }
        fun facet(f: Filter.Facet) {
            if (u.category != null && u.category.size.toLong() * f.values.size <= f.values.sumOf { parser.facetSize(it).toLong() }) {
                // Checks each member instead of listing every item of, say, "Asia".
                where.append(if (f.negate) " AND NOT (" else " AND (")
                where.append(f.values.joinToString(" OR ") { "EXISTS (SELECT 1 FROM facet WHERE kind = ${it.first} AND value = ${it.second} AND item = m.item)" })
                where.append(")")
                return
            }
            where.append(if (f.negate) " AND i.id NOT IN (" else " AND i.id IN (")
            where.append(f.values.joinToString(" UNION ALL ") { "SELECT item FROM facet WHERE kind = ${it.first} AND value = ${it.second}" })
            where.append(")")
        }
        u.base?.let(::facet)
        for (f in u.filters) when (f) {
            is Filter.Facet -> facet(f)
            is Filter.Not -> where.append(" AND i.id NOT IN (${f.items.joinToString(",")})")
            is Filter.Gender -> where.append(" AND i.gender = ${f.value}")
            is Filter.Alive -> where.append(if (f.value) " AND i.death IS NULL AND i.birth > 1910" else " AND i.death IS NOT NULL")
            is Filter.Population -> where.append(" AND i.population BETWEEN ${f.min} AND ${f.max}")
            is Filter.Size -> where.append(" AND i.size BETWEEN ${f.min} AND ${f.max}")
            is Filter.Years -> where.append(
                when (f.field) {
                    YearField.BIRTH -> " AND i.birth BETWEEN ${f.from} AND ${f.to}"
                    YearField.DEATH -> " AND i.death BETWEEN ${f.from} AND ${f.to} AND i.death <> 9999"
                    YearField.MADE -> " AND i.year BETWEEN ${f.from} AND ${f.to}"
                    // Adult and alive at some point of the period.
                    YearField.ACTIVE -> " AND i.birth <= ${f.to - 20} AND coalesce(i.death, i.birth + 80) >= ${f.from}"
                },
            )
            else -> Unit
        }
        val text = u.filters.filter { it is Filter.First || it is Filter.Last || it is Filter.Contains || it is Filter.Length || it is Filter.Words }
        return sql.query("$from$where ORDER BY i.fame DESC", args) { Hit(it.int(0), it.string(1), it.int(2), it.int(3) == 1) }
            .filter { h -> text.isEmpty() || matches(HebrewText.normalize(h.name), text) }
    }

    /** The answer for the wanted level, plus three alternatives as near to that level as possible. */
    fun pick(set: AnswerSet, level: Int, exclude: Set<Int>): Pick? {
        val main = best(set.all, level, exclude) ?: return null
        val taken = (exclude + main.id).toMutableSet()
        val others = mutableListOf<Answer>()
        for (l in listOf(level, level - 1, level + 1, level)) {
            if (others.size == 3 || l !in 1..7) continue
            best(set.all, l, taken)?.let { others += it; taken += it.id }
        }
        return Pick(main, others.sortedBy { it.rank })
    }

    private fun best(all: List<Answer>, level: Int, exclude: Set<Int>): Answer? {
        val free = all.filter { it.id !in exclude }
        // The exact level. When it is empty, the nearest one; of two equally near the rarer, since rarity wins the game.
        val near = free.minOfOrNull { distance(it.level, level) } ?: return null
        val band = free.filter { distance(it.level, level) == near }
        // Inside the level fame plays no part: the middle one of the answers that are most certainly correct.
        val top = band.maxOf { it.confidence }
        return band.filter { it.confidence == top }.let { it[it.size / 2] }
    }

    private fun distance(level: Int, wanted: Int) = abs(level - wanted) * 2 + if (level < wanted) 1 else 0

    /** The next answer that is rarer ([direction] = 1) or better known (-1) than the current one. */
    fun step(set: AnswerSet, from: Answer, direction: Int, exclude: Set<Int>): Answer? {
        val side = set.all.filter { it.id !in exclude && it.id != from.id && if (direction > 0) it.rank > from.rank else it.rank < from.rank }
        if (side.isEmpty()) return null
        val target = from.level + direction
        val good = side.filter { it.confidence >= minOf(from.confidence, Confidence.MEDIUM) }.ifEmpty { side }
        if (target in 1..7) {
            val level = good.filter { it.level == target }
            if (level.isNotEmpty()) return level[level.size / 2]
        }
        // At the end of the scale: move a tenth of the way.
        val step = maxOf(1, good.size / 10)
        return if (direction > 0) good[step - 1] else good[good.size - step]
    }

    data class Pick(val main: Answer, val others: List<Answer>)

    companion object {
        /** Visits a year. Below it, an answer on which only one source agrees may be wrong. */
        const val LITTLE_KNOWN = 150

        /**
         * Which part of all matching answers ends each level, from the best known on. Players name famous items
         * far more often, so the common levels are narrow, and among thousands of singers only the first few dozen
         * are "best known". Levels 6 and 7 always lie entirely in the less known half.
         */
        private val share = floatArrayOf(0.05f, 0.12f, 0.22f, 0.35f, 0.52f, 0.75f)
        private val cap = intArrayOf(30, 100, 300, Int.MAX_VALUE, Int.MAX_VALUE, Int.MAX_VALUE)

        /** The level of the answer at [rank] (0 = best known) among [size] answers to the same question. */
        fun level(rank: Int, size: Int): Int {
            if (size == 1) return 4
            if (size <= 7) return 1 + (rank * 6f / (size - 1)).roundToInt()
            for (i in share.indices) if (rank < (share[i] * size).roundToInt().coerceIn(i + 1, cap[i])) return i + 1
            return 7
        }

        internal fun matches(norm: String, filters: List<Filter>): Boolean {
            val letters = norm.filter { it.isLetterOrDigit() }
            if (letters.isEmpty()) return false
            return filters.all { f ->
                when (f) {
                    is Filter.First -> HebrewText.foldFinal(letters.first()) == f.letter
                    is Filter.Last -> HebrewText.foldFinal(letters.last()) == f.letter
                    is Filter.Contains -> letters.any { HebrewText.foldFinal(it) == f.letter } == f.present
                    is Filter.Length -> letters.length in f.min..f.max
                    is Filter.Words -> norm.count { it == ' ' } + 1 == f.count
                    else -> true
                }
            }
        }
    }
}
