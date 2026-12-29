// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 The Encircle contributors

package de.volcanoproject.encircle.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.util.lerp
import kotlin.math.abs

/**
 * How the frozen screen is zoomed and moved. [pan] is the position of its top-left corner; that and every
 * other coordinate here is in display pixels, and `frame` is the size of the screen at zoom 1.
 */
internal data class Viewport(val zoom: Float = 1f, val pan: Offset = Offset.Zero) {

    val isNearHome get() = zoom in HOME_ZOOM

    /** Share of the full corner radius; it grows from 0 so that nothing jumps on displays with other corners. */
    val rounding get() = (abs(zoom - 1f) / FULL_ROUNDING_ZOOM).coerceIn(0f, 1f)

    /** Zooms by [factor] while the content under [from] moves to [to], as far as the limits allow. */
    fun transform(from: Offset, to: Offset, factor: Float, frame: Size): Viewport {
        val next = (zoom * factor).coerceIn(MIN_ZOOM, MAX_ZOOM)
        val moved = to - (from - pan) * (next / zoom)
        return Viewport(next, Offset(limit(moved.x, frame.width, next), limit(moved.y, frame.height, next)))
    }

    fun visible(frame: Size): Rect =
        Rect(-pan / zoom, frame / zoom).intersect(Rect(Offset.Zero, frame))

    /** Zoomed in, the edges can be pulled clear of the bezel and the bar; the margin grows so nothing jumps at zoom 1. */
    private fun limit(pan: Float, length: Float, zoom: Float): Float {
        val slack = length * (1f - zoom)
        val margin = length * EDGE_MARGIN * ((zoom - 1f) / FULL_MARGIN_ZOOM).coerceIn(0f, 1f)
        return pan.coerceIn(minOf(slack, 0f) - margin, maxOf(slack, 0f) + margin)
    }

    companion object {
        const val MIN_ZOOM = 0.8f
        const val MAX_ZOOM = 6f
        private val HOME_ZOOM = 0.93f..1.08f
        private const val EDGE_MARGIN = 0.25f
        private const val FULL_MARGIN_ZOOM = 0.5f
        private const val FULL_ROUNDING_ZOOM = 0.07f

        fun between(a: Viewport, b: Viewport, t: Float) = Viewport(lerp(a.zoom, b.zoom, t), lerp(a.pan, b.pan, t))
    }
}
