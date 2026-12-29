package com.rareanswers.app

import com.rareanswers.app.engine.Corrector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CorrectorTest {
    private val c = Corrector.of(TestDb.engine.parser)

    /** Mistakes that the recognition really made on pictures in the style of the game. */
    @Test
    fun repairsRecognitionMistakes() {
        val cases = mapOf(
            "חנו שס של מלחין איטלקי" to "תנו שם של מלחין איטלקי",
            "תגושם של מטבע" to "תנו שם של מטבע",
            "תנו שם של צבצ" to "תנו שם של צבע",
            "ן חנו שם של דינוואור ן" to "תנו שם של דינוזאור",
            "תגו שם של זוכה פרס גובל לספרות" to "תנו שם של זוכה פרס נובל לספרות",
            "חנו שם של עיר בישראל שמהחילה באות ק" to "תנו שם של עיר בישראל שמתחילה באות ק",
        )
        for ((raw, want) in cases) assertTrue("$raw -> ${c.options(raw)}", c.options(raw).any { it.text == want })
    }

    @Test
    fun leavesCorrectQuestionsAlone() {
        val all = javaClass.getResource("/questions.txt")!!.readText().lines().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.substringBefore(";") }.map { com.rareanswers.app.core.HebrewText.normalize(it) }
        val same = all.count { q -> c.options(q).any { it.text == q } }
        println("questions kept as they are: $same of ${all.size}")
        assertTrue(same * 100 >= all.size * 97)
        assertEquals("תנו שם של נהר באירופה", c.fix("תנו שם של נהר באירופה").text)
    }
}
