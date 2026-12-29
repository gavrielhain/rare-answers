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

    private class Hit(val id: Int, val name: String, val views: Int, val sure: Boolean)

    fun answers(u: Understanding): AnswerSet {
        if (u.category == null && u.base == null) return AnswerSet(u, emptyList())
        val key = keyOf(u)
        val marked = learning.knows(key)
        val hits = select(u).let { l -> if (marked) l.filterNot { learning.rejected(key, HebrewText.normalize(it.name)) } else l }
        // Very obscure items must not push well-known ones towards "common", so levels are set by the solid ones.
        val solid = hits.count { it.views >= MEDIUM_VIEWS }.let { if (it >= 7) it else hits.size }
        val shift = learning.shift(key)
        val all = hits.mapIndexed { rank, h ->
            val norm = if (marked) HebrewText.normalize(h.name) else ""
            val level = learning.belt(key, norm) ?: (level(rank, solid) + shift).roundToInt().coerceIn(1, 7)
            val confidence = when {
                u.unknown.isNotEmpty() -> Confidence.LOW
                learning.accepted(key, norm) -> Confidence.HIGH
                h.views < LOW_VIEWS -> Confidence.LOW
                h.sure && h.views >= MEDIUM_VIEWS -> Confidence.HIGH
                else -> Confidence.MEDIUM
            }
            Answer(h.id, h.name, level, confidence, rank, h.views)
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
            "SELECT i.id, i.name, i.views, m.sure FROM member m JOIN item i ON i.id = m.item WHERE m.cat = ?"
        } else {
            "SELECT i.id, i.name, i.views, 1 FROM item i WHERE 1"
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
        return sql.query("$from$where ORDER BY i.views DESC", args) { Hit(it.int(0), it.string(1), it.int(2), it.int(3) == 1) }
            .filter { h -> text.isEmpty() || matches(HebrewText.normalize(h.name), text) }
    }

    /** The answer for the wanted level, plus three alternatives: safer, similar and rarer. */
    fun pick(set: AnswerSet, level: Int, exclude: Set<Int>): Pick? {
        val main = best(set.all, level, exclude) ?: return null
        val taken = exclude + main.id
        val others = mutableListOf<Answer>()
        for (l in listOf(main.level - 1, main.level, main.level + 1)) {
            best(set.all, l.coerceIn(1, 7), taken + others.map { it.id })?.let { others += it }
        }
        return Pick(main, others.sortedBy { it.rank })
    }

    private fun best(all: List<Answer>, level: Int, exclude: Set<Int>): Answer? {
        val free = all.filter { it.id !in exclude }
        if (free.isEmpty()) return null
        // Prefer the exact level; then the nearest one, safer first.
        for (minimum in listOf(Confidence.MEDIUM, Confidence.LOW)) {
            val ok = free.filter { it.confidence >= minimum }
            val near = ok.minOfOrNull { abs(it.level - level) * 2 + if (it.level > level) 1 else 0 } ?: continue
            val band = ok.filter { abs(it.level - level) * 2 + (if (it.level > level) 1 else 0) == near }
            val solid = band.filter { it.confidence == Confidence.HIGH }.ifEmpty { band }
            return solid[solid.size / 2]
        }
        return null
    }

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
        /** Views per year. Below LOW nobody can be sure that the game knows the item. */
        const val LOW_VIEWS = 150
        const val MEDIUM_VIEWS = 600

        private val share = floatArrayOf(0.03f, 0.08f, 0.16f, 0.28f, 0.45f, 0.68f)
        private val cap = intArrayOf(6, 18, 40, 80, 160, 320)

        /** Players name famous items far more often, so the common levels are narrow and the rare ones wide. */
        fun level(rank: Int, size: Int): Int {
            if (rank >= size) return 7
            if (size <= 40) return rank * 7 / size + 1
            for (i in share.indices) if (rank < maxOf(i + 1, minOf((share[i] * size).roundToInt(), cap[i]))) return i + 1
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
