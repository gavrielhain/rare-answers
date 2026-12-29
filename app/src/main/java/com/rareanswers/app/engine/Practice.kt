package com.rareanswers.app.engine

import com.rareanswers.app.core.HebrewText
import kotlin.random.Random

/** Random questions from the local database and a check of what the player typed. */
class Practice(private val sql: Sql, private val engine: Engine, private val random: Random = Random.Default) {
    data class Question(val text: String, val set: AnswerSet)

    fun next(): Question {
        // Pick the subject first, so that large subjects do not take over.
        val groups = engine.parser.categories.filter { it.size >= 12 }.groupBy { it.group }.values.toList()
        repeat(20) {
            val category = groups.random(random).random(random)
            val plain = Understanding("", category, null, emptyList(), emptyList(), 1f, emptyList())
            var set = engine.answers(plain)
            var text = "תנו שם של ${category.name}"
            if (set.all.size >= 60 && random.nextInt(3) == 0) {
                val letter = letters.random(random)
                val filtered = engine.answers(plain.copy(filters = listOf(Filter.First(letter))))
                if (filtered.all.size >= 8) {
                    set = filtered
                    text += " שמתחיל באות $letter"
                }
            }
            if (set.all.size >= 8) return Question(text, set)
        }
        error("no practice question")
    }

    /** The matching answer, or null when what was typed is not a known correct answer. */
    fun check(question: Question, typed: String): Answer? {
        val norm = HebrewText.normalize(typed)
        if (norm.isEmpty()) return null
        val byId = question.set.all.associateBy { it.id }
        val variants = listOf(norm, "ה$norm", norm.removePrefix("ה")).distinct()
        sql.query("SELECT item FROM alias WHERE norm IN (?, ?, ?)", (variants + variants + variants).take(3)) { it.int(0) }
            .mapNotNull { byId[it] }.minByOrNull { it.rank }?.let { return it }
        if (norm.length < 4) return null
        val limit = if (norm.length >= 8) 2 else 1
        return question.set.all.firstOrNull { HebrewText.distance(HebrewText.normalize(it.name), norm, limit) <= limit }
    }

    private companion object {
        const val letters = "אבגדהחטיכלמנספצקרשת"
    }
}
