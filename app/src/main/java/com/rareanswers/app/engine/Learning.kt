package com.rareanswers.app.engine

import com.rareanswers.app.core.HebrewText

/** What the player marked after a question. Only the category and the answer are kept, never screen text. */
data class Mark(val category: String, val answer: String, val accepted: Boolean, val belt: Int?, val predicted: Int, val time: Long)

/** Corrections learned from marks. Immutable; rebuilt when a mark is added. */
class Learning(val marks: List<Mark> = emptyList()) {
    private val latest = marks.associateBy { it.category to HebrewText.normalize(it.answer) }
    private val measured = marks.filter { it.accepted && it.belt != null && it.predicted in 1..7 }
    private val total = measured.sumOf { it.belt!! - it.predicted }.toFloat() / (measured.size + 8)
    private val byCategory = measured.groupBy { it.category }
        .mapValues { (_, l) -> l.sumOf { it.belt!! - it.predicted }.toFloat() / (l.size + 3) }

    private val categories = marks.mapTo(HashSet()) { it.category }

    fun knows(category: String) = category in categories
    fun rejected(category: String, norm: String) = latest[category to norm]?.accepted == false
    fun accepted(category: String, norm: String) = latest[category to norm]?.accepted == true
    fun belt(category: String, norm: String): Int? = latest[category to norm]?.takeIf { it.accepted }?.belt

    /** How far real belts in this category are from the prediction; grows slowly with evidence. */
    fun shift(category: String): Float = byCategory[category] ?: total
}
