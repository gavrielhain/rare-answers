package com.rareanswers.app.engine

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.LongBuffer
import kotlin.math.sqrt

/** How near a question is to the example questions of every category. */
interface Meaning {
    /** Category id to similarity (0..1), best first. Id 0 stands for "no such category". */
    fun nearest(text: String): List<Pair<Int, Float>>
}

/**
 * A small multilingual sentence model that runs on the phone: intfloat/multilingual-e5-small (MIT license),
 * quantized to 8 bits, with the vocabulary cut down to Hebrew. See tools/model.
 */
class SentenceModel(pieces: InputStream, examples: ByteBuffer, model: ByteBuffer) : Meaning, AutoCloseable {
    private class Piece(val id: Int, val score: Float)

    private val prefix: List<Long>
    private val pieces = HashMap<String, Piece>(16_000)
    private val longest: Int
    private val unknownScore: Float
    private val size: Int
    private val categories: ShortArray
    private val vectors: ByteArray
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession

    init {
        val lines = pieces.bufferedReader().readLines()
        prefix = lines[0].substringAfter('\t').split(' ').map { it.toLong() }
        for (i in 1 until lines.size) {
            val tab = lines[i].lastIndexOf('\t')
            if (tab > 0) this.pieces[lines[i].substring(0, tab)] = Piece(i - 1, lines[i].substring(tab + 1).toFloat())
        }
        longest = this.pieces.keys.maxOf { it.length }
        unknownScore = this.pieces.values.minOf { it.score } - 10f

        val b = examples.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val count = b.getInt()
        size = b.getInt()
        categories = ShortArray(count) { b.getShort() }
        vectors = ByteArray(count * size).also { b.get(it) }
        session = OrtSession.SessionOptions().use {
            it.setIntraOpNumThreads(2)
            // The model file is mapped into memory, so it is not read into the heap as well.
            env.createSession(model, it)
        }
    }

    /** Splits text into the most probable pieces of the vocabulary (Viterbi), like the tokenizer the model was trained with. */
    internal fun tokens(text: String): LongArray {
        val t = "\u2581" + text.replace(' ', '\u2581')
        val n = t.length
        val best = FloatArray(n + 1) { if (it == 0) 0f else -1e9f }
        val from = IntArray(n + 1)
        val id = LongArray(n + 1)
        for (i in 0 until n) {
            for (len in 1..minOf(longest, n - i)) {
                val p = pieces[t.substring(i, i + len)] ?: continue
                if (p.id > UNKNOWN && best[i] + p.score > best[i + len]) {
                    best[i + len] = best[i] + p.score
                    from[i + len] = i
                    id[i + len] = p.id.toLong()
                }
            }
            if (best[i] + unknownScore > best[i + 1]) {
                best[i + 1] = best[i] + unknownScore
                from[i + 1] = i
                id[i + 1] = UNKNOWN.toLong()
            }
        }
        val out = ArrayDeque<Long>()
        var i = n
        while (i > 0) {
            if (id[i] != UNKNOWN.toLong() || out.firstOrNull() != UNKNOWN.toLong()) out.addFirst(id[i])
            i = from[i]
        }
        return longArrayOf(0L, *prefix.toLongArray(), *out.toLongArray(), 2L)
    }

    /** The meaning of the text as a vector of length 1. */
    internal fun vector(text: String): FloatArray {
        val ids = tokens(text)
        val shape = longArrayOf(1, ids.size.toLong())
        fun tensor(a: LongArray) = OnnxTensor.createTensor(env, LongBuffer.wrap(a), shape)
        val feed = mapOf(
            "input_ids" to tensor(ids), "attention_mask" to tensor(LongArray(ids.size) { 1 }), "token_type_ids" to tensor(LongArray(ids.size)),
        ).filterKeys { it in session.inputNames }
        try {
            session.run(feed).use { r ->
                val out = (r[0] as OnnxTensor).floatBuffer
                val v = FloatArray(size)
                for (i in ids.indices) for (k in 0 until size) v[k] += out.get()
                val length = sqrt(v.fold(0f) { s, x -> s + x * x })
                for (k in v.indices) v[k] /= length
                return v
            }
        } finally {
            feed.values.forEach { it.close() }
        }
    }

    override fun nearest(text: String): List<Pair<Int, Float>> {
        val q = vector(text)
        val best = HashMap<Int, Float>()
        for (row in categories.indices) {
            var s = 0f
            val at = row * size
            for (k in 0 until size) s += q[k] * vectors[at + k]
            val c = categories[row].toInt()
            if (s > (best[c] ?: -1e9f)) best[c] = s
        }
        return best.entries.sortedByDescending { it.value }.map { it.key to it.value / SCALE }
    }

    override fun close() = session.close()

    private companion object {
        const val UNKNOWN = 3
        const val SCALE = 400f
    }
}
