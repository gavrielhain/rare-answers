package com.rareanswers.app

import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Kotlin version must do exactly what the Python version did when the examples were turned into vectors. */
class ModelTest {
    private val rows = javaClass.getResource("/model_check.tsv")!!.readText().lines().filter { it.isNotEmpty() }.map { it.split('\t') }

    @Test
    fun splitsTextLikeThePythonVersion() {
        for ((text, ids) in rows) assertEquals(text, ids, TestDb.model.tokens(text).joinToString(" "))
    }

    @Test
    fun givesTheSameVectors() {
        // Processors round the 8-bit numbers a little differently, so the directions are compared.
        val same = rows.filter { it[2].isNotEmpty() }.map { (text, _, values) ->
            val v = TestDb.model.vector(text)
            val w = values.split(' ').map { it.toFloat() }
            v.indices.sumOf { (v[it] * w[it]).toDouble() } / sqrt(w.sumOf { (it * it).toDouble() }) to text
        }
        println("least similar vector: ${same.minBy { it.first }}")
        assertTrue(same.all { it.first > 0.99 })
    }

    @Test
    fun understandsWordsThatAreInNoTable() {
        val names = TestDb.engine.parser.categories.associate { it.id to it.key }
        fun best(q: String) = TestDb.model.nearest(q).take(4).map { names[it.first] }
        assertTrue("dog_breed" in best("גזע של כלב קטן"))
        assertTrue("volcano" in best("הר שיורק לבה"))
    }

    @Test
    fun isFast() {
        TestDb.model.nearest("חימום")
        val times = rows.take(100).map { (t) -> System.nanoTime().let { s -> TestDb.model.nearest(t); (System.nanoTime() - s) / 1e6 } }.sorted()
        println("sentence model: median ${times[50]} ms, slowest ${times.last()} ms")
        assertTrue(times[50] < 100)
    }
}
