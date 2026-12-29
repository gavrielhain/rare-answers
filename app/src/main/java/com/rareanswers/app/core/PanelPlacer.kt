package com.rareanswers.app.core

/** Panel sizes, from the richest to the smallest. */
enum class PanelSize { FULL, COMPACT, SMALL, MINI }

data class Placement(val size: PanelSize, val top: Int)

/** Finds a place for the panel that never covers the question, the answer box or the keyboard. */
object PanelPlacer {
    /**
     * @param screenTop first usable pixel, [screenBottom] last usable pixel (keyboard top when open).
     * @param avoid boxes that must stay visible.
     * @param heights panel height in pixels for each size.
     * @param preferredTop where the user last dragged the panel, or null.
     * @param current keep this placement when it is still good, so that the panel does not jump.
     */
    fun place(
        screenTop: Int,
        screenBottom: Int,
        avoid: List<Box>,
        heights: Map<PanelSize, Int>,
        margin: Int,
        maxSize: PanelSize = PanelSize.FULL,
        preferredTop: Int? = null,
        current: Placement? = null,
    ): Placement? {
        val bands = freeBands(screenTop, screenBottom, avoid, margin)
        for (size in PanelSize.entries) {
            if (size < maxSize) continue
            val h = heights.getValue(size)
            val fitting = bands.filter { it.last - it.first >= h }
            if (fitting.isEmpty()) continue
            if (current != null && current.size == size && preferredTop == null &&
                fitting.any { current.top >= it.first && current.top + h <= it.last }
            ) return current
            if (preferredTop != null) {
                val top = fitting.map { preferredTop.coerceIn(it.first, it.last - h) }
                    .minBy { kotlin.math.abs(it - preferredTop) }
                return Placement(size, top)
            }
            // Prefer the lowest free band (closest to the thumbs), aligned to its bottom.
            val band = fitting.maxBy { it.last - it.first }
            val top = if (band.first == screenTop) band.last - h else band.first
            return Placement(size, top.coerceIn(band.first, band.last - h))
        }
        return null
    }

    private fun freeBands(top: Int, bottom: Int, avoid: List<Box>, margin: Int): List<IntRange> {
        val out = mutableListOf<IntRange>()
        var y = top
        for (b in avoid.filter { !it.isEmpty }.sortedBy { it.top }) {
            if (b.top - margin > y) out += y..minOf(b.top - margin, bottom)
            y = maxOf(y, b.bottom + margin)
        }
        if (bottom > y) out += y..bottom
        return out.filter { it.last > it.first }
    }
}
