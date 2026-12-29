// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 The Encircle contributors

package de.volcanoproject.encircle

import de.volcanoproject.encircle.analysis.CommunitySigil
import org.junit.Assert.assertEquals
import org.junit.Test

/** ML Kit really returned "landroid", "Itechnology" and "linux"; the other misreadings are made up. */
class CommunitySigilTest {
    private val mark = glyph("##", "##", "##", "##", "##", "##", "##", "..", "##", "##")
    private val l = glyph("##", "##", "##", "##", "##", "##", "##", "##", "##", "##")
    private val i = glyph("##", "##", "..", "##", "##", "##", "##", "##", "##", "##")
    private val t = glyph(".##.", ".##.", "####", ".##.", ".##.", ".##.", ".##.", ".##.", ".##.", ".###")
    private val a = glyph("......", "......", "......", ".####.", "....##", ".#####", "##..##", "##..##", "##..##", ".#####")
    private val slantedMark = glyph(".##", ".##", ".##", ".##", "##.", "##.", "##.", "...", "##.", "##.")

    private fun glyph(vararg rows: String) = rows.toList()

    private fun restore(text: String, vararg glyphs: List<String>, ink: Int = 0, paper: Int = 255, underline: Boolean = false): String {
        val rows = (0 until 10).map { y -> "." + glyphs.joinToString("..") { it[y] } + "." }.toMutableList()
        rows.add(0, ".".repeat(rows[0].length))
        rows += ".".repeat(rows[0].length)
        rows += (if (underline) "#" else ".").repeat(rows[0].length)
        val pixels = rows.joinToString("").map { if (it == '#') ink else paper }.toIntArray()
        return CommunitySigil.restore(text, pixels, rows[0].length)
    }

    @Test
    fun misreadMarkIsReplaced() {
        assertEquals("!android@lemmy.world", restore("landroid@lemmy.world", mark, a, a))
        assertEquals("!technology@lemmy.world", restore("Itechnology@lemmy.world", mark, t, a))
        assertEquals("!linux@lemmy.ml", restore("llinux@lemmy.ml", mark, l, i))
        assertEquals("!android@lemdro.id", restore("landroid@lemdro.id", slantedMark, a, a))
    }

    @Test
    fun swallowedMarkIsAdded() {
        assertEquals("!linux@lemmy.ml", restore("linux@lemmy.ml", mark, l, i))
        assertEquals("!ideas@lemmy.ml", restore("ideas@lemmy.ml", mark, i, a))
        assertEquals("!android@lemmy.ml", restore("android@lemmy.ml", mark, a, a))
    }

    @Test
    fun coloursAndUnderlinesDoNotMatter() {
        assertEquals("!android@lemmy.world", restore("landroid@lemmy.world", mark, a, a, ink = 220, paper = 30))
        assertEquals("!android@lemmy.world", restore("landroid@lemmy.world", mark, a, a, underline = true))
    }

    @Test
    fun otherTextStaysAsItIs() {
        assertEquals("lena@example.org", restore("lena@example.org", l, a, a))
        assertEquals("ina@example.org", restore("ina@example.org", i, a, a))
        assertEquals("anna@example.org", restore("anna@example.org", a, a, a))
        assertEquals("!android@lemmy.world", restore("!android@lemmy.world", mark, a, a))
        assertEquals("lwow", restore("lwow", mark, a, a))
        assertEquals("l@example.org", CommunitySigil.restore("l@example.org", IntArray(100) { 255 }, 10))
    }
}
