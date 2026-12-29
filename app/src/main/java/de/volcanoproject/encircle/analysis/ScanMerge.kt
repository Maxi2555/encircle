// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 The Encircle contributors

package de.volcanoproject.encircle.analysis

import androidx.compose.ui.geometry.Rect
import kotlin.math.max
import kotlin.math.min

/** Combines the results of a closer look at one area with what is already known about the whole screen. */
object ScanMerge {

    private const val MIN_CONFIDENCE = 0.4f
    private const val MAX_OVERLAP = 0.15f

    // Relative to the height of the word; MAX_MISSED is less than an "l".
    private const val MAX_MISSED = 0.15f
    private const val MIN_COMPLETED = 0.4f
    private const val PIECE_GAP = 0.35f

    /** Tiny print reads a little differently at every zoom; without a lead, right words are swapped for wrong ones by chance. */
    private const val REPLACING_LEAD = 0.03f
    private const val COMPLETING_SHARE = 0.8f

    /** [known] lines with the lines [found] in [area] worked in; [screen] is the whole screenshot. */
    fun text(known: List<RawLine>, found: List<RawLine>, area: Rect, screen: Rect): List<RawLine> {
        val lines = known.map { it.elements.toMutableList() }
        val old = known.flatMapIndexed { i, l -> l.elements.map { Piece(it, i) } }
        val new = found.flatMapIndexed { i, l -> l.elements.filterNot { it.box.isCut(area, screen) }.map { Piece(it, i) } }

        val home = HashMap<Int, MutableSet<Int>>()
        val added = ArrayList<Piece>()
        for ((olds, news) in groups(old, new)) {
            if (olds.isNotEmpty()) news.forEach { home.getOrPut(it.line) { HashSet() } += olds.first().line }
            when {
                olds.isEmpty() -> added += news.filter { n ->
                    n.element.confidence >= MIN_CONFIDENCE && old.none { it.element.box.covers(n.element.box, MAX_OVERLAP) }
                }
                olds.any { it.element.box.crosses(area) } || !isBetter(news, olds) -> Unit
                else -> {
                    olds.forEach { lines[it.line] -= it.element }
                    lines[olds.first().line] += news.map { it.element }
                }
            }
        }
        // The closer look may read two columns as one line, so a missed word goes to the nearest known line.
        val (continuing, separate) = added.partition { it.line in home }
        for (p in continuing) {
            home.getValue(p.line).minBy { i -> lines[i].minOf { it.box.gapTo(p.element.box) } }.let { lines[it] += p.element }
        }

        val nextBlock = (known.maxOfOrNull { it.sourceBlock } ?: -1) + 1
        return joinRows(
            known.mapIndexed { i, l -> RawLine(lines[i], l.sourceBlock) }.filter { it.elements.isNotEmpty() } +
                separate.groupBy { it.line }.map { (line, pieces) -> RawLine(pieces.map { it.element }, nextBlock + found[line].sourceBlock) },
        )
    }

    /** Zoomed in far, a missed word can be the only whole one of its line, so only its place tells where it belongs. */
    private fun joinRows(lines: List<RawLine>): List<RawLine> {
        val out = ArrayList<RawLine>()
        for (line in lines) {
            var joined = line
            while (true) {
                val box = joined.bounds()
                val i = out.indexOfFirst { it.bounds().sharesRow(box) }
                if (i < 0) break
                val other = out.removeAt(i)
                joined = RawLine(other.elements + joined.elements, other.sourceBlock)
            }
            out += joined
        }
        return out
    }

    fun codes(known: List<DetectedCode>, found: List<DetectedCode>): List<DetectedCode> {
        var id = (known.maxOfOrNull { it.id } ?: -1) + 1
        return known + found.filter { f -> known.none { it.bounds.covers(f.bounds) } }.map { it.withId(id++) }
    }

    fun freshWords(old: TextLayout, new: TextLayout): Set<Int> =
        new.words.filter { n -> old.words.none { it.text == n.text && it.box.covers(n.box) } }.mapTo(HashSet()) { it.index }

    /** The [selection] of [old] in [new], or null if nothing is left of it; [fresh] words inside an unbroken range join it. */
    fun carryOver(selection: TextSelection, old: TextLayout, new: TextLayout, fresh: Set<Int>): TextSelection? {
        if (selection.matches(old.words.indices)) return new.all
        val ids = carryOver(selection.ids, old, new, fresh)
        if (ids.isEmpty()) return null
        val whole = TextSelection(ids)
        if (selection.isWhole) return whole
        val start = carryOver(old.startOf(selection), old, new).takeIf { selection.cutStart > 0 } ?: new.startOf(whole)
        val end = carryOver(old.endOf(selection), old, new).takeIf { selection.cutEnd > 0 } ?: new.endOf(whole)
        // Both ends of a very short selection can land on the same place in a word that was read differently.
        return (new.between(start, end) ?: new.characterAt(start)).filter { it in whole } ?: whole
    }

    private fun carryOver(position: TextPosition, old: TextLayout, new: TextLayout): TextPosition? {
        val word = old.words[position.word]
        val x = word.edges[position.char]
        val covering = new.words.filter { word.box.covers(it.box) }
        covering.firstOrNull { it.text == word.text }?.let { return TextPosition(it.index, position.char) }
        return covering.minByOrNull { max(it.box.left - x, x - it.box.right) }?.let { TextPosition(it.index, it.charAt(x)) }
    }

    private fun carryOver(ids: IntArray, old: TextLayout, new: TextLayout, fresh: Set<Int>): IntArray {
        val boxes = ids.map { old.words[it].box }
        val kept = new.words.filter { n -> boxes.any { it.covers(n.box) } }.map { it.index }
        if (kept.isEmpty()) return IntArray(0)
        val unbroken = ids.last() - ids.first() + 1 == ids.size
        val span = kept.first()..kept.last()
        val keptSet = kept.toSet()
        return if (unbroken && span.all { it in keptSet || it in fresh }) span.toList().toIntArray() else kept.toIntArray()
    }

    private class Piece(val element: RawElement, val line: Int)

    /** Known and found pieces that cover each other, directly or through a shared piece. */
    private fun groups(old: List<Piece>, new: List<Piece>): List<Pair<List<Piece>, List<Piece>>> {
        val oldLeft = old.toMutableList()
        val newLeft = new.toMutableList()
        val out = ArrayList<Pair<List<Piece>, List<Piece>>>()
        while (newLeft.isNotEmpty()) {
            val olds = ArrayList<Piece>()
            val news = arrayListOf(newLeft.removeAt(0))
            var frontier: List<Piece> = news.toList()
            var fromNew = true
            while (frontier.isNotEmpty()) {
                val pool = if (fromNew) oldLeft else newLeft
                val hits = pool.filter { p -> frontier.any { it.element.box.covers(p.element.box) } }
                pool.removeAll(hits.toSet())
                (if (fromNew) olds else news) += hits
                frontier = hits
                fromNew = !fromNew
            }
            out += olds to news
        }
        return out
    }

    private fun isBetter(news: List<Piece>, olds: List<Piece>): Boolean {
        if (olds.any { it.element.box.missedBy(news) > MAX_MISSED }) return false
        val completes = news.any { it.element.box.missedBy(olds) >= MIN_COMPLETED }
        return confidence(news) >= if (completes) confidence(olds) * COMPLETING_SHARE else confidence(olds) + REPLACING_LEAD
    }

    private fun confidence(pieces: List<Piece>): Float {
        val length = pieces.sumOf { it.element.text.length }.coerceAtLeast(1)
        return pieces.sumOf { it.element.confidence.toDouble() * it.element.text.length }.toFloat() / length
    }

    private fun Rect.covers(o: Rect, share: Float = 0.5f): Boolean {
        val w = min(right, o.right) - max(left, o.left)
        val h = min(bottom, o.bottom) - max(top, o.top)
        return w > 0f && h > 0f && w * h >= share * min(width * height, o.width * o.height)
    }

    /** How much of this word's width [pieces] leave out, relative to its height. */
    private fun Rect.missedBy(pieces: List<Piece>): Float {
        val boxes = pieces.map { it.element.box }.filter { it.overlaps(this) }.sortedBy { it.left }
        if (boxes.isEmpty()) return width / height
        var end = boxes.first().right
        var missed = max(0f, boxes.first().left - left)
        for (box in boxes.drop(1)) {
            missed += max(0f, box.left - end - PIECE_GAP * height)
            end = max(end, box.right)
        }
        return (missed + max(0f, right - end)) / height
    }

    private fun Rect.sharesRow(o: Rect) =
        left < o.right && o.left < right && min(bottom, o.bottom) - max(top, o.top) >= 0.6f * min(height, o.height)

    private fun RawLine.bounds() = LayoutBuilder.union(elements.map { it.box })

    private fun Rect.gapTo(o: Rect) = max(left, o.left) - min(right, o.right)

    private fun Rect.crosses(area: Rect) =
        overlaps(area) && (left < area.left || top < area.top || right > area.right || bottom > area.bottom)

    /** The recognizer drops half letters, so a word cut off by the edge of [area] can end a little before it. */
    private fun Rect.isCut(area: Rect, screen: Rect): Boolean {
        val x = height * 0.6f
        val y = height * 0.15f
        return (area.left > screen.left && left < area.left + x) || (area.right < screen.right && right > area.right - x) ||
            (area.top > screen.top && top < area.top + y) || (area.bottom < screen.bottom && bottom > area.bottom - y)
    }
}
