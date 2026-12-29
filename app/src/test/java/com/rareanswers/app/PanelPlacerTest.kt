package com.rareanswers.app

import com.rareanswers.app.core.Box
import com.rareanswers.app.core.PanelPlacer
import com.rareanswers.app.core.PanelSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PanelPlacerTest {
    private val heights = mapOf(PanelSize.FULL to 700, PanelSize.COMPACT to 380, PanelSize.SMALL to 280, PanelSize.MINI to 160)

    /** Tries many layouts: whatever is returned must not cover anything important. */
    @Test
    fun neverCoversImportantAreas() {
        for (questionTop in 150..1400 step 50) for (gap in 0..600 step 100) for (keyboardTop in listOf(1400, 1500, 2340)) {
            val question = Box(50, questionTop, 1030, questionTop + 160)
            val input = Box(50, question.bottom + gap, 1030, question.bottom + gap + 140)
            val p = PanelPlacer.place(80, keyboardTop, listOf(question, input), heights, 16) ?: continue
            val panel = Box(20, p.top, 1060, p.top + heights.getValue(p.size))
            assertTrue(!panel.intersects(question) && !panel.intersects(input))
            assertTrue(panel.top >= 80 && panel.bottom <= keyboardTop)
        }
    }

    @Test
    fun shrinksWhenTheKeyboardOpens() {
        val q = Box(50, 500, 1030, 660)
        val input = Box(50, 760, 1030, 900)
        assertEquals(PanelSize.FULL, PanelPlacer.place(80, 2300, listOf(q, input), heights, 16)?.size)
        assertEquals(PanelSize.COMPACT, PanelPlacer.place(80, 1450, listOf(q, input), heights, 16)?.size)
        assertNull(PanelPlacer.place(480, 700, listOf(q, input), heights, 16))
    }

    @Test
    fun followsTheUsersDrag() {
        val q = Box(50, 1000, 1030, 1160)
        val p = PanelPlacer.place(80, 2300, listOf(q), heights, 16, preferredTop = 90)
        assertNotNull(p)
        assertEquals(90, p!!.top)
    }
}
