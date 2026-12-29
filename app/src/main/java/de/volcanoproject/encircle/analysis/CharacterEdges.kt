// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 The Encircle contributors

package de.volcanoproject.encircle.analysis

import androidx.compose.ui.geometry.Rect

/** One character as the OCR engine reports it. */
class RawSymbol(val text: String, val box: Rect)

/**
 * The x positions between the characters of a word: entry i is the left edge of character i, the last entry
 * the right edge of the word. They always increase, so a finger can reach every one of them.
 */
object CharacterEdges {

    private val LIGATURE = Regex("ff[il]?|f[il]")
    private val GLYPH = Regex("${LIGATURE.pattern}|.")

    /** Relative to the average character of the word; even a "." or "l" is wider. */
    private const val MIN_WIDTH = 0.15f

    /** How far edges move towards even ones if one falls short of [MIN_WIDTH]; enough to hit each with a finger. */
    private const val EVENED_OUT = 0.3f

    /**
     * ML Kit misplaces the characters of a whole word when the font draws "fi" and the like as one glyph,
     * and does not know the ones a correction added.
     */
    fun needInk(text: String, symbols: List<RawSymbol>) = LIGATURE.containsMatchIn(text) || !symbols.spell(text)

    /** Assigns [columns] of ink to the characters of [text], or returns null if their numbers do not fit. */
    fun match(text: String, columns: List<IntRange>): List<Pair<String, IntRange>>? {
        // How many pieces "%" falls into depends on the font.
        if ('%' in text) return null
        val single = text.map { it.toString() }
        val ligated = GLYPH.findAll(text).map { it.value }.toList()
        val glyphs = listOf(single, ligated).firstOrNull { g -> g.sumOf(::pieces) == columns.size } ?: return null
        var at = 0
        return glyphs.map { glyph ->
            val first = columns[at]
            at += pieces(glyph)
            glyph to first.first..columns[at - 1].last
        }
    }

    /** The number of strokes side by side that a glyph is drawn with. */
    private fun pieces(glyph: String) = when (glyph) {
        "\"", "“", "”", "„", "«", "»" -> 2
        "…" -> 3
        else -> 1
    }

    private fun List<RawSymbol>.spell(text: String) = joinToString("") { it.text } == text

    /** Falls back to equally wide characters if [symbols] do not spell [text], e.g. after a correction. */
    fun of(text: String, box: Rect, symbols: List<RawSymbol>): FloatArray {
        if (symbols.isEmpty() || !symbols.spell(text)) return even(text, box)
        val edges = FloatArray(text.length + 1)
        var at = 0
        var left = box.left
        symbols.forEachIndexed { i, s ->
            val next = symbols.getOrNull(i + 1)
            val right = if (next == null) box.right else ((s.box.right + next.box.left) / 2).coerceIn(left, box.right)
            for (k in s.text.indices) edges[at + k] = left + (right - left) * k / s.text.length
            at += s.text.length
            left = right
        }
        edges[at] = box.right
        return separated(edges)
    }

    fun even(text: String, box: Rect) = even(box.left, box.right, text.length)

    private fun even(left: Float, right: Float, count: Int) =
        FloatArray(count + 1) { left + (right - left) * it / count.coerceAtLeast(1) }

    /** The edges of two pieces of one string that lie next to each other. */
    fun join(a: FloatArray, b: FloatArray): FloatArray {
        val seam = (a.last() + b.first()) / 2
        val joined = a.copyOf(a.size - 1) + seam + b.copyOfRange(1, b.size)
        for (i in 1 until joined.size) joined[i] = maxOf(joined[i], joined[i - 1])
        return separated(joined)
    }

    /** Overlapping boxes leave no room for a character; shifting all edges towards even ones makes some. */
    private fun separated(edges: FloatArray): FloatArray {
        val count = edges.size - 1
        val minWidth = (edges.last() - edges.first()) / count.coerceAtLeast(1) * MIN_WIDTH
        if ((0 until count).all { edges[it + 1] - edges[it] >= minWidth }) return edges
        val even = even(edges.first(), edges.last(), count)
        return FloatArray(edges.size) { edges[it] + (even[it] - edges[it]) * EVENED_OUT }
    }
}
