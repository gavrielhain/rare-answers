package com.rareanswers.app

import com.rareanswers.app.core.Box
import com.rareanswers.app.core.HebrewText
import com.rareanswers.app.core.QuestionDetector
import com.rareanswers.app.core.ScreenText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QuestionDetectorTest {
    private val screen = Box(0, 0, 1080, 2340)
    private val detector = QuestionDetector()

    private fun t(text: String, top: Int, h: Int = 60, editable: Boolean = false, clickable: Boolean = false) =
        ScreenText(text, Box(100, top, 980, top + h), editable, clickable)

    @Test
    fun picksQuestionAmongMenusTimersAndAnswers() {
        val page = listOf(
            t("ווזארי!", 200, clickable = true), t("איך משחקים", 200, clickable = true),
            t("סיבוב 3 מתוך 7", 320), t("27", 400), t("תנו שם של מדינה באפריקה", 520, 80),
            t("", 800, editable = true), t("שלחו", 900, clickable = true),
            t("אתם", 1100), t("דני", 1100), t("קניה", 1200), t("מצרים", 1300),
        )
        assertEquals("תנו שם של מדינה באפריקה", detector.detect(page, screen)?.text)
    }

    @Test
    fun joinsAQuestionThatIsSplitIntoPieces() {
        val page = listOf(
            t("30", 300), t("תנו שם של", 500), t("עיר בישראל", 570), t("שמתחילה באות ק", 640),
            t("", 900, editable = true), t("ניקוד", 1000),
        )
        assertEquals("תנו שם של עיר בישראל שמתחילה באות ק", detector.detect(page, screen)?.text)
    }

    @Test
    fun understandsBareCategoriesOnlyWhenTheParserDoes() {
        val page = listOf(t("נהר באירופה", 500, 90), t("", 800, editable = true), t("שלחו", 900, clickable = true))
        assertNull(QuestionDetector().detect(listOf(t("דף הבית", 500)), screen))
        val smart = QuestionDetector { if (it.startsWith("נהר")) 1f else 0f }
        assertEquals("נהר באירופה", smart.detect(page, screen)?.text)
    }

    @Test
    fun ignoresPagesWithoutAQuestion() {
        val page = listOf(t("ווזארי!", 200), t("שחקו", 500, clickable = true), t("ממתינים ליריב", 700), t("00:12", 800))
        assertNull(detector.detect(page, screen))
    }

    @Test
    fun usesOnlyTheMarkedRegion() {
        val page = listOf(t("מה חדש באתר?", 300), t("צבע", 700, 90), t("אדום", 1500))
        assertEquals("צבע", detector.detect(page, screen, Box(0, 600, 1080, 900))?.text)
    }

    @Test
    fun normalizesHebrew() {
        assertEquals("שלום עולם", HebrewText.normalize("שָׁלוֹם־עולם!"))
        assertEquals("צהל", HebrewText.normalize("צה\"ל"))
        assertEquals("גורג", HebrewText.normalize("ג'ורג'"))
        assertEquals(1, HebrewText.distance("אפריקה", "אפירקה", 2))
    }

    @Test
    fun joinsSingleLettersOfAnAnimatedQuestion() {
        val q = "תנו שם של מדינה באפריקה"
        // Right to left, 30 pixels a letter; spaces are not reported by the browser.
        val letters = q.mapIndexedNotNull { i, ch -> if (ch == ' ') null else ScreenText("$ch", Box(970 - i * 30, 500, 1000 - i * 30, 560)) }
        val page = listOf(t("27", 300)) + letters + t("", 800, editable = true) + t("שלחו", 900, clickable = true)
        assertEquals(q, detector.detect(page, screen)?.text)
    }

    @Test
    fun keepsTheSpacesBetweenWordsOfSingleLetters() {
        val q = "תנו שם של מדינה באפריקה"
        // Measured in Chrome: a space of 19 pixels. Lines are 81 to 110 pixels high, depending on the font.
        for (high in listOf(81, 95, 110)) for (space in listOf(17, 19)) {
            var right = 963
            val letters = q.mapNotNull { ch ->
                if (ch == ' ') { right -= space; null } else ScreenText("$ch", Box(right - 42, 389, right, 389 + high)).also { right -= 42 }
            }
            val page = listOf(t("27", 200)) + letters + t("", 800, editable = true)
            assertEquals("line $high space $space", q, detector.detect(page, screen)?.text)
        }
    }

    @Test
    fun joinsWordsThatAreSeparatePieces() {
        val words = "תנו שם של עיר בישראל שמתחילה באות ק".split(' ')
        var right = 1000
        val pieces = words.map { w -> ScreenText(w, Box(right - w.length * 28, 500, right, 560)).also { right -= w.length * 28 + 14 } }
        val page = listOf(t("סיבוב 2", 200)) + pieces + t("", 800, editable = true)
        assertEquals("תנו שם של עיר בישראל שמתחילה באות ק", detector.detect(page, screen)?.text)
    }
}
