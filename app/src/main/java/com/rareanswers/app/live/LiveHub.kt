package com.rareanswers.app.live

import kotlinx.coroutines.flow.MutableStateFlow

enum class Source { PAGE_TEXT, SCREENSHOT, MANUAL }

enum class ReadStatus { WAITING, OTHER_APP, OTHER_SITE, NO_QUESTION, READING, SCREENSHOT_BLOCKED, OK }

/** What the panel shows about reading. Kept in memory only. */
data class Reading(
    val status: ReadStatus = ReadStatus.WAITING,
    val question: String? = null,
    val source: Source = Source.PAGE_TEXT,
    val millis: Long = 0,
    /** False when recognition hesitated and the user should glance at the question. */
    val sure: Boolean = true,
)

/** Process-wide state shared by the app screens, the accessibility service and the overlay. */
object LiveHub {
    val serviceConnected = MutableStateFlow(false)
    val bubbleOn = MutableStateFlow(false)
    val reading = MutableStateFlow(Reading())

    /** Why the bubble turned off by itself; shown on the home screen. */
    val problem = MutableStateFlow<String?>(null)

    /** The last looks at the page, newest first. For the check screen; never written to a file. */
    val traces = MutableStateFlow<List<Trace>>(emptyList())

    /** Result of the last check on a picture. */
    val imageCheck = MutableStateFlow<String?>(null)

    private const val KEEP = 4

    fun trace(t: Trace) {
        val old = traces.value
        // Looks that found the same thing replace each other, so that the list shows different questions.
        val same = old.firstOrNull()?.let { it.question == t.question && it.source == t.source } == true
        traces.value = (listOf(t) + if (same) old.drop(1) else old).take(KEEP)
    }
}
