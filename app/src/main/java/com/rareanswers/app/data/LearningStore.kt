package com.rareanswers.app.data

import android.content.Context
import com.rareanswers.app.engine.Learning
import com.rareanswers.app.engine.Mark
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Stores on the phone what the user taught: marked answers, and phrasings that were assigned to a category. */
class LearningStore(context: Context) {
    private val file = File(context.filesDir, "marks.json")
    private val state = MutableStateFlow(Learning(runCatching { parse(file.readText()) }.getOrDefault(emptyList())))
    val learning: StateFlow<Learning> = state
    private val phraseFile = File(context.filesDir, "phrases.json")
    private val phraseState = MutableStateFlow(runCatching { parsePhrases(JSONObject(phraseFile.readText())) }.getOrDefault(emptyMap()))

    /** Normalized phrasing to the key of the category that the user picked for it. */
    val phrases: StateFlow<Map<String, String>> = phraseState

    @Synchronized
    fun learn(phrases: List<String>, category: String) = savePhrases(phraseState.value + phrases.associateWith { category })

    @Synchronized
    fun forget(phrase: String) = savePhrases(phraseState.value - phrase)

    private fun savePhrases(phrases: Map<String, String>) {
        val tmp = File(phraseFile.path + ".tmp")
        tmp.writeText(JSONObject(phrases).toString())
        tmp.renameTo(phraseFile)
        phraseState.value = phrases
    }

    @Synchronized
    fun add(mark: Mark) = save(state.value.marks.filterNot { it.category == mark.category && it.answer == mark.answer } + mark)

    @Synchronized
    fun remove(mark: Mark) = save(state.value.marks - mark)

    @Synchronized
    fun clear() = save(emptyList())

    fun export(): String = toJson(state.value.marks).put("phrases", JSONObject(phraseState.value)).toString(1)

    /** Adds the marks and phrasings of a file to the existing ones; the newer mark of each answer wins. Returns how many were read. */
    @Synchronized
    fun import(text: String): Int {
        val read = parse(text)
        val phrases = JSONObject(text).optJSONObject("phrases")?.let(::parsePhrases).orEmpty()
        if (phrases.isNotEmpty()) savePhrases(phrases + phraseState.value)
        save((state.value.marks + read).sortedBy { it.time }.associateBy { it.category to it.answer }.values.sortedBy { it.time })
        return read.size + phrases.size
    }

    private fun save(marks: List<Mark>) {
        val tmp = File(file.path + ".tmp")
        tmp.writeText(toJson(marks).toString())
        tmp.renameTo(file)
        state.value = Learning(marks)
    }

    companion object {
        fun toJson(marks: List<Mark>): JSONObject = JSONObject().put("app", "rare-answers").put("version", 1).put(
            "marks",
            JSONArray().apply {
                marks.forEach {
                    put(
                        JSONObject().put("category", it.category).put("answer", it.answer).put("accepted", it.accepted)
                            .put("belt", it.belt ?: 0).put("predicted", it.predicted).put("time", it.time),
                    )
                }
            },
        )

        fun parsePhrases(json: JSONObject): Map<String, String> = json.keys().asSequence().associateWith { json.getString(it) }

        fun parse(text: String): List<Mark> {
            val root = JSONObject(text)
            require(root.optString("app") == "rare-answers") { "not an export of this app" }
            val list = root.getJSONArray("marks")
            return (0 until list.length()).map { list.getJSONObject(it) }.map {
                Mark(
                    it.getString("category"), it.getString("answer"), it.getBoolean("accepted"),
                    it.optInt("belt").takeIf { b -> b in 1..7 }, it.optInt("predicted"), it.optLong("time"),
                )
            }
        }
    }
}
