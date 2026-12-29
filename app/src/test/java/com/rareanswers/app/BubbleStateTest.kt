package com.rareanswers.app

import com.rareanswers.app.engine.Answer
import com.rareanswers.app.engine.Confidence
import com.rareanswers.app.live.PanelState
import com.rareanswers.app.live.ReadStatus
import com.rareanswers.app.live.Reading
import com.rareanswers.app.live.bubbleState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The bubble must never be silent. */
class BubbleStateTest {
    private fun text(r: Reading, p: PanelState = PanelState(), db: Boolean? = true) = bubbleState(r, p, db).text
    private val read = Reading(ReadStatus.OK, "תנו שם של מדינה באפריקה")

    @Test
    fun saysWhatIsGoingOn() {
        val clear = TestDb.engine.parser.parse(read.question!!)
        val unclear = TestDb.engine.parser.parse("תנו שם של בלהבלה")
        assertEquals("מחפש שאלה", text(Reading()))
        assertEquals("קורא...", text(Reading(ReadStatus.READING)))
        assertEquals("לא הבנתי את השאלה", text(read, PanelState(read.question, unclear)))
        assertEquals("אין תשובה בטוחה", text(read, PanelState(read.question, clear)))
        assertEquals("גאנה", text(read, PanelState(read.question, clear, Answer(1, "גאנה", 5, Confidence.HIGH, 0, 1))))
        assertEquals("המאגר לא נפתח", text(read, db = false))
        assertEquals("טוען תשובות...", text(read, PanelState(read.question), db = null))
    }

    @Test
    fun hasTextInEveryState() {
        for (s in ReadStatus.entries) for (db in listOf(true, false, null)) assertTrue(text(Reading(s), db = db).isNotBlank())
    }
}
