// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 The Encircle contributors

package de.volcanoproject.encircle.analysis

import kotlin.math.abs

/** Tells the strokes of text from its background, given luminance values (0..255) row by row. */
internal object Ink {
    private const val MIN_CONTRAST = 32

    /** Which pixels belong to strokes, or null if nothing stands out. */
    fun mask(luminance: IntArray): BooleanArray? {
        if (luminance.isEmpty()) return null
        val histogram = IntArray(32)
        for (v in luminance) histogram[v shr 3]++
        val background = histogram.indices.maxBy { histogram[it] } * 8 + 4
        val contrast = luminance.maxOf { abs(it - background) }
        if (contrast < MIN_CONTRAST) return null
        return BooleanArray(luminance.size) { abs(luminance[it] - background) * 2 > contrast }
    }

    /** The columns covered by strokes, split wherever a column is empty. */
    fun columns(luminance: IntArray, width: Int): List<IntRange> {
        val mask = mask(luminance) ?: return emptyList()
        val inked = BooleanArray(width)
        for (i in mask.indices) if (mask[i]) inked[i % width] = true
        val out = ArrayList<IntRange>()
        var start = -1
        for (x in 0..width) {
            val on = x < width && inked[x]
            if (on && start < 0) start = x
            if (!on && start >= 0) {
                out += start until x
                start = -1
            }
        }
        return out
    }
}
