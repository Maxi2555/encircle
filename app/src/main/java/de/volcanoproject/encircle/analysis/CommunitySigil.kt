// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 The Encircle contributors

package de.volcanoproject.encircle.analysis

import kotlin.math.abs

/**
 * Restores the "!" of a Fediverse community. The OCR engine mostly reads "!android@lemmy.world" as
 * "landroid@…" and "!linux@lemmy.world" as "linux@…", which look like e-mail addresses. The pixels
 * tell them apart: only "!" is a stroke with a separate dot below it.
 */
object CommunitySigil {

    /** How much of the text to look at, in multiples of its height: enough for "!" and the letter after it. */
    const val WIDTH = 1.6f

    private const val LOOKALIKES = "lI1i|"

    fun mayBeMissing(text: String) = '@' in text && text[0] != '!' && text[0] != '@'

    /** [luminance] (0..255) holds the start of the image of [text], row by row, [width] pixels wide. */
    fun restore(text: String, luminance: IntArray, width: Int): String {
        if (!mayBeMissing(text) || width == 0) return text
        val height = luminance.size / width
        // Anything wider than the line is high is no letter but, for example, the underline of a link.
        val shapes = shapes(luminance, width, height).filter { it.width <= height }.sortedBy { it.left }
        if (shapes.size < 3) return text
        val (stroke, dot) = shapes.take(2).sortedByDescending { it.height }
        if (!isExclamationMark(stroke, dot, height)) return text

        val next = shapes[2]
        val above = shapes.getOrNull(3)?.takeIf { it.left < next.right }
        val letters = when {
            above != null && minOf(next.height, above.height) * 2 < maxOf(next.height, above.height) -> "ij"
            above == null && next.width <= next.height * 0.45f && next.height >= (dot.bottom - stroke.top) * 0.9f -> "lI1|tf"
            else -> null
        }
        // "!l" and "!i" may be read as a single letter. The text then goes on with the letter after that.
        val swallowed = letters != null && text[1] !in letters
        return "!" + if (text[0] in LOOKALIKES && !swallowed) text.drop(1) else text
    }

    private fun isExclamationMark(stroke: Shape, dot: Shape, height: Int) =
        stroke.height >= height * 0.35f && stroke.width <= stroke.height * 0.45f &&
            dot.height <= stroke.height * 0.45f && dot.width <= stroke.height * 0.6f &&
            dot.top >= stroke.bottom && dot.top - stroke.bottom <= stroke.height * 0.4f &&
            // In italics the dot sits left of the stroke.
            dot.right >= stroke.left && dot.left <= stroke.right

    private class Shape(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width get() = right - left
        val height get() = bottom - top
    }

    private fun shapes(luminance: IntArray, width: Int, height: Int): List<Shape> {
        val histogram = IntArray(32)
        for (v in luminance) histogram[v shr 3]++
        val background = histogram.indices.maxBy { histogram[it] } * 8 + 4
        val contrast = luminance.maxOf { abs(it - background) }
        if (contrast < 32) return emptyList()
        val ink = BooleanArray(luminance.size) { abs(luminance[it] - background) * 2 > contrast }

        val out = ArrayList<Shape>()
        val open = ArrayDeque<Int>()
        for (start in ink.indices) {
            if (!ink[start]) continue
            var left = width
            var right = 0
            var top = height
            var bottom = 0
            var pixels = 0
            ink[start] = false
            open += start
            while (open.isNotEmpty()) {
                val i = open.removeLast()
                val x = i % width
                val y = i / width
                left = minOf(left, x)
                right = maxOf(right, x + 1)
                top = minOf(top, y)
                bottom = maxOf(bottom, y + 1)
                pixels++
                for (ny in maxOf(y - 1, 0)..minOf(y + 1, height - 1)) {
                    for (nx in maxOf(x - 1, 0)..minOf(x + 1, width - 1)) {
                        val n = ny * width + nx
                        if (ink[n]) {
                            ink[n] = false
                            open += n
                        }
                    }
                }
            }
            if (pixels >= 3) out += Shape(left, top, right, bottom)
        }
        return out
    }
}
