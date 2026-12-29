package com.rareanswers.app

import com.rareanswers.app.engine.Confidence
import com.rareanswers.app.engine.Filter
import com.rareanswers.app.engine.Kind
import com.rareanswers.app.engine.LiveSearch
import com.rareanswers.app.engine.Understanding
import java.net.URLDecoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Uses recorded answers, so that the build does not depend on the network. */
class LiveSearchTest {
    private val asked = java.util.Collections.synchronizedList(mutableListOf<String>())
    private val live = LiveSearch { url, _ ->
        asked += URLDecoder.decode(url, "UTF-8")
        if ("wbsearchentities" in url) {
            """{"search":[{"id":"Q1","match":{"text":"מגדלור בים"}},{"id":"Q39715","match":{"text":"מגדלור"}}]}"""
        } else if ("P31" in url) {
            """{"results":{"bindings":[
              {"i":{"value":"http://www.wikidata.org/entity/Q43244"},"l":{"value":"המגדלור של אלכסנדריה"},"s":{"value":"90"}},
              {"i":{"value":"http://www.wikidata.org/entity/Q5"},"l":{"value":"Pharos"},"s":{"value":"40"}},
              {"i":{"value":"http://www.wikidata.org/entity/Q7"},"l":{"value":"מגדלור יפו"},"s":{"value":"3"}}]}}"""
        } else {
            throw java.io.IOException("timeout")
        }
    }

    private fun question(unknown: List<String>, vararg f: Filter) = Understanding("", null, null, f.toList(), unknown, 0f, emptyList())

    @Test
    fun findsKindsThatAreNotInTheDatabase() {
        val got = live.search(question(listOf("מגדלור")))
        assertEquals(listOf("המגדלור של אלכסנדריה", "מגדלור יפו"), got.map { it.name })
        assertEquals(listOf(Confidence.MEDIUM, Confidence.LOW), got.map { it.confidence })
        assertTrue(got.all { it.live })
        assertTrue(asked.any { "wd:Q39715" in it })
    }

    @Test
    fun appliesLetterFiltersAndFacets() {
        val got = live.search(question(listOf("מגדלור"), Filter.First('מ'), Filter.Facet("ישראל", listOf(Kind.COUNTRY to 801))))
        assertEquals(listOf("מגדלור יפו"), got.map { it.name })
        assertTrue(asked.any { "wd:Q801" in it })
    }

    @Test
    fun givesNothingWhenItCannotCheckTheQuestion() {
        assertTrue(live.search(question(listOf("מגדלור"), Filter.Population(5, 10))).isEmpty())
        assertTrue(live.search(question(listOf("קשקוש"))).isEmpty())
        assertTrue(live.search(question(emptyList())).isEmpty())
    }
}
