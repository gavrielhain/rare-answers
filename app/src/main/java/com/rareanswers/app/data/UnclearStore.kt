package com.rareanswers.app.data

import android.content.Context
import com.rareanswers.app.core.HebrewText
import com.rareanswers.app.engine.QuestionCleaner
import com.rareanswers.app.engine.Understanding
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** A question that was not fully understood. [picked] is the category that the user chose for it. */
data class Unclear(val question: String, val unknown: String, val missing: Boolean, val picked: String? = null)

/**
 * Questions that were not understood, so that the user can copy them and send them for improvement.
 * Only the wording of the question is kept, only on the phone, and nothing sends it anywhere.
 */
class UnclearStore(context: Context) {
    private val file = File(context.filesDir, "unclear.json")
    private val state = MutableStateFlow(runCatching { read() }.getOrDefault(emptyList()))
    val questions: StateFlow<List<Unclear>> = state

    @Synchronized
    fun add(u: Understanding) {
        val question = QuestionCleaner.clean(u.question).trim().take(MAX_LENGTH)
        if (HebrewText.hebrewLetters(question) < 3) return
        val old = state.value.firstOrNull { key(it.question) == key(question) }
        save(state.value - listOfNotNull(old).toSet() + Unclear(question, u.unknown.joinToString(" "), u.missing, old?.picked))
    }

    @Synchronized
    fun picked(question: String, category: String) {
        val k = key(QuestionCleaner.clean(question))
        if (state.value.any { key(it.question) == k }) save(state.value.map { if (key(it.question) == k) it.copy(picked = category) else it })
    }

    @Synchronized
    fun remove(u: Unclear) = save(state.value - u)

    @Synchronized
    fun clear() = save(emptyList())

    private fun key(question: String) = HebrewText.normalize(question)

    private fun save(list: List<Unclear>) {
        val kept = list.takeLast(MAX)
        val json = JSONArray()
        kept.forEach { json.put(JSONObject().put("question", it.question).put("unknown", it.unknown).put("missing", it.missing).put("picked", it.picked ?: "")) }
        val tmp = File(file.path + ".tmp")
        tmp.writeText(json.toString())
        tmp.renameTo(file)
        state.value = kept
    }

    private fun read(): List<Unclear> {
        val json = JSONArray(file.readText())
        return (0 until json.length()).map { json.getJSONObject(it) }
            .map { Unclear(it.getString("question"), it.optString("unknown"), it.optBoolean("missing"), it.optString("picked").ifEmpty { null }) }
    }

    companion object {
        private const val MAX = 300
        private const val MAX_LENGTH = 200

        fun asText(list: List<Unclear>): String = list.joinToString("\n") { u ->
            listOfNotNull(
                "- " + u.question, u.unknown.takeIf { it.isNotEmpty() }?.let { "לא הובן: $it" },
                if (u.missing) "הקטגוריה חסרה" else null, u.picked?.let { "בחרתי: $it" },
            ).joinToString(" | ")
        }
    }
}
