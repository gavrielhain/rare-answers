package com.rareanswers.app

import com.rareanswers.app.core.QuestionDetector
import com.rareanswers.app.core.Stability
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StabilityTest {
    @Test
    fun answersOnlyWhenTheTextStopsGrowing() {
        val s = Stability()
        val full = "תנו שם של מדינה באפריקה"
        var at = 0L
        // Typed out, a letter every 60 ms.
        for (n in 12..full.length) {
            assertFalse(s.accept(full.take(n), at))
            assertTrue(s.pending)
            at += 60
        }
        assertTrue(s.accept(full, at + 160))
        assertFalse(s.pending)
        assertTrue(s.accept(full, at + 5000))
    }

    @Test
    fun waitsLongerForAQuestionThatIsClearlyCut() {
        val s = Stability()
        assertFalse(s.accept("תנו שם של עיר שמתחילה באות", 0))
        assertFalse(s.accept("תנו שם של עיר שמתחילה באות", 500))
        assertTrue(s.accept("תנו שם של עיר שמתחילה באות", 950)) // Then shown anyway, never silence.
    }

    @Test
    fun knowsWhatACutQuestionLooksLike() {
        for (t in listOf("תנו שם של", "עיר שמתחילה באות", "תנו שם של סופר שזכה", "סרט שיצא בשנת")) assertTrue(t, QuestionDetector.isCut(t))
        for (t in listOf("תנו שם של צבע", "עיר שמתחילה באות ק", "סרט שיצא בשנת 1994")) assertFalse(t, QuestionDetector.isCut(t))
        assertEquals(true, QuestionDetector.isCut("תנו שם של עיר שנגמרת ב אות".replace("ב אות", "באות")))
    }
}
