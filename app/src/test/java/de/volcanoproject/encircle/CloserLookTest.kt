// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 The Encircle contributors

package de.volcanoproject.encircle

import androidx.compose.ui.geometry.Rect
import de.volcanoproject.encircle.analysis.CloserLook
import de.volcanoproject.encircle.analysis.RawElement
import de.volcanoproject.encircle.analysis.RawLine
import org.junit.Assert.assertEquals
import org.junit.Test

class CloserLookTest {
    private fun el(text: String, l: Float, r: Float) = RawElement(text, Rect(l, 100f, r, 140f))

    private fun line(vararg e: RawElement) = RawLine(e.toList(), 0)

    private fun spots(text: String) = CloserLook.spots(listOf(line(el(text, 0f, 300f)))).size

    private fun texts(lines: List<RawLine>) = lines.single().elements.map { it.text }

    @Test
    fun onlyGarbledAddressesAreRead() {
        for (t in listOf("!linux(@lemmy.ml", "!linux®lemmy.ml", "max©example.org", "!technology@l")) assertEquals(t, 1, spots(t))
        for (t in listOf("!linux@lemmy.ml", "max@example.org", "@max", "©2026", "Encircle®", "https://example.social/@max", "Text")) {
            assertEquals(t, 0, spots(t))
        }
    }

    @Test
    fun completeAddressReplacesTheGarbledOne() {
        val known = listOf(line(el("Join", 0f, 80f), el("!technology@l", 100f, 300f), el("emmy", 310f, 380f), el(".world", 390f, 480f), el("now", 500f, 560f)))
        val spot = CloserLook.spots(known).single()
        assertEquals(Rect(80f, 80f, 580f, 160f), spot.area)
        val found = listOf(line(el("!technology@lemmy.world", 101f, 479f), el("n0w", 500f, 560f)))
        assertEquals(listOf("Join", "!technology@lemmy.world", "now"), texts(CloserLook.correct(known, spot, found)))
    }

    @Test
    fun incompleteSecondReadingIsIgnored() {
        val known = listOf(line(el("linux®lemmy.ml", 0f, 300f)))
        val spot = CloserLook.spots(known).single()
        assertEquals(listOf("linux®lemmy.ml"), texts(CloserLook.correct(known, spot, listOf(line(el("linux®lemmy", 0f, 300f))))))
        assertEquals(listOf("linux®lemmy.ml"), texts(CloserLook.correct(known, spot, emptyList())))
    }
}
