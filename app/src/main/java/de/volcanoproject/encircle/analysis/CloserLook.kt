// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 The Encircle contributors

package de.volcanoproject.encircle.analysis

import androidx.compose.ui.geometry.Rect

/**
 * Finds addresses the OCR engine garbled, such as "linux(@lemmy.ml" or "linux®lemmy.ml", so that they can
 * be enlarged and read again. The second reading only counts if it is a complete address.
 */
object CloserLook {

    /** A garbled address in the line with the index [line]; [area] reaches from its start to the end of the line. */
    class Spot(val line: Int, val word: Rect, val area: Rect)

    private val AT_SIGN = Regex("""\w[(\[{]?[@®©][)\]}]?\w""")

    fun spots(lines: List<RawLine>): List<Spot> = lines.flatMapIndexed { i, line ->
        if (line.elements.none { e -> e.text.any { it in "@®©" } }) return@flatMapIndexed emptyList()
        val layout = LayoutBuilder.build(listOf(line))
        val known = EntityFinder.find(layout).filter { '@' in it.value }.flatMapTo(HashSet()) { it.words.asList() }
        layout.words.filter { AT_SIGN.containsMatchIn(it.text) && it.index !in known }.map { word ->
            val row = LayoutBuilder.union(line.elements.map { it.box })
            val margin = word.box.height / 2
            Spot(i, word.box, Rect(word.box.left - margin, row.top - margin, row.right + margin, row.bottom + margin))
        }
    }

    fun correct(lines: List<RawLine>, spot: Spot, found: List<RawLine>): List<RawLine> {
        val layout = LayoutBuilder.build(found)
        val address = EntityFinder.find(layout).firstOrNull {
            (it.kind == EntityKind.Email || it.kind == EntityKind.Fediverse) && it.bounds.overlaps(spot.word)
        } ?: return lines
        val line = lines[spot.line]
        val kept = line.elements.filterNot { it.box.center.x in address.bounds.left..address.bounds.right }
        val read = found.flatMap { it.elements }.filter { address.bounds.contains(it.box.center) }
        return lines.toMutableList().also { it[spot.line] = RawLine((kept + read).sortedBy { e -> e.box.left }, line.sourceBlock) }
    }
}
