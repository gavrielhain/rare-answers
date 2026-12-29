package com.rareanswers.app.live

enum class Tone { BUSY, GOOD, WARN }

/** The one short line that the bubble always shows. */
data class BubbleState(val text: String, val tone: Tone)

/** @param database null while loading, false when it could not be opened. */
fun bubbleState(r: Reading, p: PanelState, database: Boolean?): BubbleState {
    if (database == false) return BubbleState("המאגר לא נפתח", Tone.WARN)
    when (r.status) {
        ReadStatus.OTHER_APP -> return BubbleState("עברו לדפדפן", Tone.WARN)
        ReadStatus.OTHER_SITE -> return BubbleState("זה לא אתר המשחק", Tone.WARN)
        ReadStatus.SCREENSHOT_BLOCKED -> return BubbleState("צילום המסך חסום", Tone.WARN)
        ReadStatus.READING -> return BubbleState("קורא...", Tone.BUSY)
        ReadStatus.WAITING, ReadStatus.NO_QUESTION -> if (r.source != Source.MANUAL || p.question == null) return BubbleState("מחפש שאלה", Tone.BUSY)
        ReadStatus.OK -> Unit
    }
    val main = p.main
    return when {
        main != null -> BubbleState(main.name, Tone.GOOD)
        database == null -> BubbleState("טוען תשובות...", Tone.BUSY)
        p.question == null -> BubbleState("מחפש שאלה", Tone.BUSY)
        p.searching -> BubbleState("מחפש תשובה", Tone.BUSY)
        p.understanding == null || !p.understanding.understood -> BubbleState("לא הבנתי את השאלה", Tone.WARN)
        else -> BubbleState("אין תשובה בטוחה", Tone.WARN)
    }
}
