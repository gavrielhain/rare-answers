package com.rareanswers.app.core

/**
 * Lets a question through once it stopped changing: pages type it out letter by letter or load it in parts.
 * The clock is a parameter so that this can be tested.
 */
class Stability(private val quietMs: Long = 160, private val cutMs: Long = 900) {
    private var text = ""
    private var since = 0L

    /** True when a question is waiting to be seen again, so the next look should come soon. */
    var pending = false
        private set

    fun accept(question: String, now: Long): Boolean {
        val norm = HebrewText.normalize(question)
        if (norm != text) {
            text = norm
            since = now
        }
        val wait = if (QuestionDetector.isCut(norm)) cutMs else quietMs
        pending = now - since < wait
        return !pending
    }

    fun reset() {
        text = ""
        pending = false
    }
}
