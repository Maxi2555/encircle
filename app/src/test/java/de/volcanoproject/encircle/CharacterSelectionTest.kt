// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 The Encircle contributors

package de.volcanoproject.encircle

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import de.volcanoproject.encircle.analysis.CharacterEdges
import de.volcanoproject.encircle.analysis.Ink
import de.volcanoproject.encircle.analysis.LayoutBuilder
import de.volcanoproject.encircle.analysis.RawElement
import de.volcanoproject.encircle.analysis.RawLine
import de.volcanoproject.encircle.analysis.RawSymbol
import de.volcanoproject.encircle.analysis.TextLayout
import de.volcanoproject.encircle.analysis.TextPosition
import de.volcanoproject.encircle.analysis.TextSelection
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CharacterSelectionTest {

    /** Lines of one paragraph, 30 px high and 40 px apart, with 10 px per character. */
    private fun layoutOf(vararg lines: String): TextLayout = LayoutBuilder.build(
        lines.mapIndexed { i, text ->
            var x = 0f
            RawLine(
                text.split(' ').map { w ->
                    RawElement(w, Rect(x, i * 40f, x + w.length * 10f, i * 40f + 30f)).also { x += w.length * 10f + 10f }
                },
                0,
            )
        },
    )

    private fun symbol(text: String, left: Float, right: Float) = RawSymbol(text, Rect(left, 0f, right, 30f))

    @Test
    fun edges_lieBetweenTheCharacters() {
        val box = Rect(0f, 0f, 40f, 30f)
        val edges = CharacterEdges.of("Wil", box, listOf(symbol("W", 1f, 24f), symbol("i", 26f, 30f), symbol("l", 34f, 39f)))
        assertArrayEquals(floatArrayOf(0f, 25f, 32f, 40f), edges, 0.01f)
    }

    @Test
    fun edges_canAllBeReachedWhenCharactersOverlap() {
        val box = Rect(0f, 0f, 30f, 30f)
        val edges = CharacterEdges.of("fij", box, listOf(symbol("f", 0f, 20f), symbol("i", 18f, 19f), symbol("j", 8f, 30f)))
        assertTrue(edges.toList().zipWithNext().all { (a, b) -> b - a > 2f })
        val word = LayoutBuilder.build(listOf(RawLine(listOf(RawElement("fij", box, 1f, edges)), 0))).words.single()
        assertEquals(setOf(0, 1, 2, 3), (0..30).map { word.charAt(it.toFloat()) }.toSet())
    }

    @Test
    fun edges_areEvenWhenTheSymbolsDoNotSpellTheText() {
        val box = Rect(0f, 0f, 30f, 30f)
        val even = floatArrayOf(0f, 10f, 20f, 30f)
        val misread = listOf(symbol("l", 0f, 4f), symbol("a", 5f, 18f), symbol("b", 19f, 30f))
        assertArrayEquals(even, CharacterEdges.of("!ab", box, misread), 0.01f)
        assertArrayEquals(even, CharacterEdges.of("abc", box, emptyList()), 0.01f)
    }

    @Test
    fun ink_isSplitAtEmptyColumns() {
        val rows = listOf("##.#..###", "#..#..#..", ".........")
        val dark = rows.flatMap { r -> r.map { if (it == '#') 20 else 240 } }.toIntArray()
        assertEquals(listOf(0..1, 3..3, 6..8), Ink.columns(dark, 9))
        assertEquals(listOf(0..1, 3..3, 6..8), Ink.columns(IntArray(dark.size) { 255 - dark[it] }, 9))
        assertTrue(Ink.columns(IntArray(18) { 200 }, 9).isEmpty())
    }

    @Test
    fun ink_matchesCharactersWithAndWithoutLigatures() {
        val columns = List(4) { it * 10..it * 10 + 8 }
        assertEquals(listOf("f", "i", "l", "e"), CharacterEdges.match("file", columns)?.map { it.first })
        assertEquals(listOf("fi", "l", "e"), CharacterEdges.match("file", columns.take(3))?.map { it.first })
        assertEquals(listOf("o", "ffi", "c", "e"), CharacterEdges.match("office", columns)?.map { it.first })
        assertNull(CharacterEdges.match("file", columns.take(2)))
    }

    @Test
    fun ink_countsBothStrokesOfAQuotationMark() {
        val columns = List(5) { it * 10..it * 10 + 8 }
        assertEquals(listOf("W" to 0..8, "i" to 10..18, "fi" to 20..28, "\"" to 30..48), CharacterEdges.match("Wifi\"", columns))
        assertNull(CharacterEdges.match("fi%", columns.take(3)))
    }

    @Test
    fun ink_isOnlyNeededWhereTheSymbolsAreUnreliable() {
        fun symbols(s: String) = s.mapIndexed { i, c -> symbol(c.toString(), i * 10f, i * 10f + 9f) }
        assertTrue(CharacterEdges.needInk("file", symbols("file")))
        assertTrue(CharacterEdges.needInk("!a@b.de", symbols("la@b.de")))
        assertFalse(CharacterEdges.needInk("font", symbols("font")))
    }

    @Test
    fun edges_continueAcrossGluedPieces() {
        val line = RawLine(listOf(RawElement("https://ab.", Rect(0f, 0f, 110f, 30f)), RawElement("org", Rect(114f, 0f, 144f, 30f))), 0)
        val word = LayoutBuilder.build(listOf(line)).words.single()
        assertEquals("https://ab.org", word.text)
        assertEquals(word.text.length + 1, word.edges.size)
        assertEquals(112f, word.edges[11], 0.01f)
        assertEquals(144f, word.edges.last(), 0.01f)
    }

    @Test
    fun nearestPosition_findsTheClosestGap() {
        val l = layoutOf("eins zwei drei")
        assertEquals(TextPosition(1, 2), l.nearestPosition(Offset(72f, 15f), 5f))
        assertEquals(TextPosition(1, 0), l.nearestPosition(Offset(47f, 15f), 5f))
        assertNull(l.nearestPosition(Offset(72f, 200f), 5f))
    }

    @Test
    fun nearestPosition_keepsSurrogatePairsTogether() {
        val l = layoutOf("a😀b")
        val word = l.words.single()
        assertTrue((0..40).none { word.charAt(it.toFloat()) == 2 })
        val a = l.moveEnd(TextSelection(intArrayOf(0), cutStart = 1), TextPosition(0, 1))
        assertEquals("😀", l.textOf(a))
        assertEquals("😀", l.textOf(l.moveStart(TextSelection(intArrayOf(0), cutEnd = 1), TextPosition(0, 3))))
    }

    @Test
    fun textOf_cutsTheFirstAndLastWord() {
        val l = layoutOf("eins zwei drei")
        assertEquals("ns zwei dr", l.textOf(TextSelection(intArrayOf(0, 1, 2), 2, 2)))
        assertEquals("we", l.textOf(TextSelection(intArrayOf(1), 1, 1)))
    }

    @Test
    fun textOf_joinsHyphenatedWordsThatAreCut() {
        val l = layoutOf("Das ist ein lan-", "ger Satz der geht")
        assertEquals("nge", l.textOf(TextSelection(intArrayOf(3, 4), 2, 1)))
        assertEquals("ger", l.textOf(TextSelection(intArrayOf(3, 4), 3)))
    }

    @Test
    fun handles_moveByCharacterAndCanPassEachOther() {
        val l = layoutOf("eins zwei drei")
        val zwei = TextSelection(intArrayOf(1))
        assertEquals("zw", l.textOf(l.moveEnd(zwei, TextPosition(1, 2))))
        assertEquals("zwei d", l.textOf(l.moveEnd(zwei, TextPosition(2, 1))))
        assertEquals("ei", l.textOf(l.moveStart(zwei, TextPosition(1, 2))))
        assertEquals("ns", l.textOf(l.moveEnd(zwei, TextPosition(0, 2))))
        assertEquals("dr", l.textOf(l.moveStart(zwei, TextPosition(2, 2))))
    }

    @Test
    fun handles_keepOneCharacterSelected() {
        val l = layoutOf("eins zwei drei")
        val zwei = TextSelection(intArrayOf(1))
        assertEquals("z", l.textOf(l.moveEnd(zwei, TextPosition(1, 0))))
        assertEquals("z", l.textOf(l.moveEnd(zwei, TextPosition(0, 4))))
        assertEquals("i", l.textOf(l.moveStart(zwei, TextPosition(1, 4))))
        assertEquals("i", l.textOf(l.moveStart(zwei, TextPosition(2, 0))))
    }

    @Test
    fun handles_keepTheGapsOfALasso() {
        val l = layoutOf("Ready", "Allow screen content", "Hold the navigation bar", "Try in the app")
        val circled = TextSelection(intArrayOf(0, 2, 3, 6, 7))
        fun ids(s: TextSelection) = s.ids.toList()
        val cut = l.moveEnd(circled, TextPosition(7, 2))
        assertEquals(listOf(0, 2, 3, 6, 7), ids(cut))
        assertEquals(1, cut.cutEnd)
        assertEquals(listOf(0, 2, 3, 6, 7, 8, 9), ids(l.moveEnd(circled, TextPosition(9, 2))))
        assertEquals(listOf(2, 3, 6, 7), ids(l.moveStart(circled, TextPosition(2, 3))))

        val inGap = l.moveEnd(circled, TextPosition(5, 2))
        assertEquals(listOf(0, 2, 3), ids(inGap))
        assertTrue(inGap.isWhole)
        assertEquals(listOf(6, 7), ids(l.moveStart(circled, TextPosition(4, 1))))
        assertEquals(listOf(8), ids(l.moveStart(circled, TextPosition(8, 2))))
    }

    @Test
    fun between_dropsWordsItOnlyTouches() {
        val l = layoutOf("eins zwei drei")
        val s = l.between(TextPosition(0, 4), TextPosition(2, 0))!!
        assertTrue(s.matches(1..1))
        assertNull(l.between(TextPosition(0, 4), TextPosition(1, 0)))
        assertNull(l.between(TextPosition(2, 4), TextPosition(2, 4)))
        assertNull(l.between(TextPosition(0, 0), TextPosition(0, 0)))
    }
}
