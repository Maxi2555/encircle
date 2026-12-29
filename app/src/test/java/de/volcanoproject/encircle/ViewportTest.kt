// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 The Encircle contributors

package de.volcanoproject.encircle

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import de.volcanoproject.encircle.ui.Viewport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewportTest {
    private val frame = Size(1000f, 2000f)
    private val middle = Offset(500f, 1000f)

    private fun Viewport.contentAt(p: Offset) = (p - pan) / zoom

    @Test
    fun transform_keepsContentUnderTheFingers() {
        val from = Offset(300f, 700f)
        val to = Offset(340f, 760f)
        val before = Viewport().transform(middle, middle, 2f, frame)
        val after = before.transform(from, to, 1.5f, frame)
        assertEquals(3f, after.zoom, 0.001f)
        assertEquals(before.contentAt(from).x, after.contentAt(to).x, 0.01f)
        assertEquals(before.contentAt(from).y, after.contentAt(to).y, 0.01f)
    }

    @Test
    fun transform_limitsZoom() {
        assertEquals(Viewport.MAX_ZOOM, Viewport().transform(middle, middle, 100f, frame).zoom, 0f)
        assertEquals(Viewport.MIN_ZOOM, Viewport().transform(middle, middle, 0.01f, frame).zoom, 0f)
    }

    @Test
    fun transform_keepsTheShrunkScreenOnTheDisplay() {
        val small = Viewport().transform(middle, middle, 0.8f, frame)
        assertEquals(Offset(0f, 0f), small.transform(middle, middle - Offset(900f, 900f), 1f, frame).pan)
        val far = small.transform(middle, middle + Offset(900f, 900f), 1f, frame).pan
        assertEquals(200f, far.x, 0.01f)
        assertEquals(400f, far.y, 0.01f)
    }

    @Test
    fun transform_letsEdgesInwardsOnlyWhenZoomedIn() {
        val pulled = Offset(5000f, 5000f)
        assertEquals(Offset.Zero, Viewport().transform(middle, pulled, 1f, frame).pan)
        assertEquals(Offset(250f, 500f), Viewport(2f).transform(middle, pulled, 1f, frame).pan)
    }

    @Test
    fun visible_isThePartOnTheDisplay() {
        assertEquals(Rect(Offset.Zero, frame), Viewport(0.8f, Offset(100f, 200f)).visible(frame))
        assertEquals(Rect(250f, 500f, 750f, 1500f), Viewport(2f, Offset(-500f, -1000f)).visible(frame))
        assertEquals(Rect(0f, 0f, 400f, 900f), Viewport(2f, Offset(200f, 200f)).visible(frame))
    }

    @Test
    fun isNearHome_onlyAroundTheOriginalSize() {
        assertTrue(Viewport(1.05f).isNearHome)
        assertTrue(Viewport(0.95f).isNearHome)
        assertFalse(Viewport(1.3f).isNearHome)
        assertFalse(Viewport(0.8f).isNearHome)
    }

    @Test
    fun rounding_growsFromNothingAtTheOriginalSize() {
        assertEquals(0f, Viewport().rounding, 0f)
        assertEquals(0.5f, Viewport(0.965f).rounding, 0.01f)
        assertEquals(1f, Viewport(0.8f).rounding, 0f)
        assertEquals(1f, Viewport(2f).rounding, 0f)
    }
}
