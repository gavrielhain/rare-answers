package com.rareanswers.app.live

import kotlinx.coroutines.flow.MutableStateFlow

enum class Source { PAGE_TEXT, SCREENSHOT, MANUAL }

enum class ReadStatus { WAITING, OTHER_APP, OTHER_SITE, NO_QUESTION, SCREENSHOT_BLOCKED, OK }

/** What the panel shows about reading. Kept in memory only. */
data class Reading(
    val status: ReadStatus = ReadStatus.WAITING,
    val question: String? = null,
    val source: Source = Source.PAGE_TEXT,
    val millis: Long = 0,
)

/** Process-wide state shared by the app screens, the accessibility service and the overlay. */
object LiveHub {
    val serviceConnected = MutableStateFlow(false)
    val bubbleOn = MutableStateFlow(false)
    val reading = MutableStateFlow(Reading())
}
