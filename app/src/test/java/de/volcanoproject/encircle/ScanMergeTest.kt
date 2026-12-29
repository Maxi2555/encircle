// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 The Encircle contributors

package de.volcanoproject.encircle

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import de.volcanoproject.encircle.analysis.CodeContent
import de.volcanoproject.encircle.analysis.DetectedCode
import de.volcanoproject.encircle.analysis.LayoutBuilder
import de.volcanoproject.encircle.analysis.RawElement
import de.volcanoproject.encircle.analysis.RawLine
import de.volcanoproject.encircle.analysis.ScanMerge
import de.volcanoproject.encircle.analysis.TextLayout
import de.volcanoproject.encircle.analysis.TextSelection
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ScanMergeTest {
    private val screen = Rect(0f, 0f, 1000f, 2000f)
    private val area = Rect(200f, 200f, 800f, 1000f)

    private fun el(text: String, l: Float, t: Float, r: Float, c: Float = 0.8f) = RawElement(text, Rect(l, t, r, t + 40f), c)
    private fun line(vararg e: RawElement, block: Int = 0) = RawLine(e.toList(), block)
    private fun merged(known: List<RawLine>, found: List<RawLine>): TextLayout = LayoutBuilder.build(ScanMerge.text(known, found, area, screen))
    private fun TextLayout.lineTexts() = lines.map { l -> words.subList(l.first, l.last + 1).joinToString(" ") { it.text } }

    @Test
    fun text_replacesOnlyWithClearlyBetterConfidence() {
        val known = listOf(line(el("Hallo", 300f, 400f, 400f), el("We1t", 420f, 400f, 500f), el("heute", 520f, 400f, 620f)))
        val better = listOf(line(el("Welt", 421f, 401f, 499f, 0.9f)))
        val worse = listOf(line(el("Wclt", 421f, 401f, 499f, 0.5f)))
        assertEquals(listOf("Hallo Welt heute"), merged(known, better).lineTexts())
        val hardlyBetter = listOf(line(el("Wclt", 421f, 401f, 499f, 0.81f)))
        assertEquals(listOf("Hallo We1t heute"), merged(known, worse).lineTexts())
        assertEquals(listOf("Hallo We1t heute"), merged(known, hardlyBetter).lineTexts())
    }

    @Test
    fun text_putsAMissedWordIntoItsLine() {
        val known = listOf(line(el("eins", 300f, 400f, 380f), el("drei", 520f, 400f, 600f)))
        val found = listOf(line(el("eins", 300f, 400f, 380f), el("zwei", 410f, 400f, 490f), el("drei", 520f, 400f, 600f)))
        assertEquals(listOf("eins zwei drei"), merged(known, found).lineTexts())
    }

    @Test
    fun text_putsAWordIntoItsLineWithoutItsNeighbours() {
        val known = listOf(line(el("eins", 210f, 400f, 290f), el("vier", 700f, 400f, 780f)))
        val found = listOf(line(el("zwei", 310f, 402f, 390f)))
        assertEquals(listOf("eins zwei vier"), merged(known, found).lineTexts())
    }

    @Test
    fun text_addsNewLinesAndKeepsTheRest() {
        val known = listOf(line(el("oben", 10f, 20f, 100f)))
        val found = listOf(line(el("klein", 300f, 600f, 400f)))
        assertEquals(listOf("oben", "klein"), merged(known, found).lineTexts())
    }

    @Test
    fun text_leavesOutGuessesAndFragmentsOfKnownWords() {
        val known = listOf(line(el("example.org", 300f, 400f, 500f, 0.9f)))
        val found = listOf(line(el("gtor", 470f, 400f, 570f, 0.5f)), line(el("X71", 300f, 700f, 400f, 0.23f)))
        assertEquals(listOf("example.org"), merged(known, found).lineTexts())
    }

    @Test
    fun text_ignoresWordsCutOffByTheArea() {
        val known = listOf(line(el("Donaudampfschiff", 600f, 400f, 900f, 0.3f)))
        val cut = listOf(line(el("Donaudam", 600f, 400f, 795f, 1f)), line(el("ohne", 200f, 700f, 280f, 1f)))
        assertEquals(listOf("Donaudampfschiff"), merged(known, cut).lineTexts())
        // The recognizer may drop more than one letter of a cut word.
        val short = listOf(line(el("Donau", 600f, 400f, 700f, 1f)))
        assertEquals(listOf("Donaudampfschiff"), merged(known, short).lineTexts())
    }

    @Test
    fun text_readsUpToTheEdgeOfTheScreen() {
        val corner = Rect(0f, 0f, 500f, 1000f)
        val found = listOf(line(el("Rand", 0f, 0f, 80f)))
        assertEquals(listOf("Rand"), LayoutBuilder.build(ScanMerge.text(emptyList(), found, corner, screen)).lineTexts())
    }

    @Test
    fun text_mergesPiecesSplitDifferently() {
        val known = listOf(line(el("Haus", 300f, 400f, 380f, 0.5f), el("tür", 385f, 400f, 440f, 0.5f)))
        val found = listOf(line(el("Haustür", 300f, 400f, 440f, 0.9f)))
        assertEquals(listOf("Haustür"), merged(known, found).lineTexts())
    }

    @Test
    fun freshWords_areNewOrCorrected() {
        val known = listOf(line(el("Hallo", 300f, 400f, 400f), el("We1t", 420f, 400f, 500f)))
        val found = listOf(line(el("Hallo", 301f, 401f, 399f), el("Welt", 420f, 400f, 500f, 0.9f)), line(el("neu", 300f, 800f, 380f)))
        val old = LayoutBuilder.build(known)
        val new = merged(known, found)
        assertEquals(setOf("Welt", "neu"), ScanMerge.freshWords(old, new).map { new.words[it].text }.toSet())
        assertEquals(emptySet<Int>(), ScanMerge.freshWords(old, merged(known, known)))
    }

    @Test
    fun carryOver_followsTheSelectionToItsNewIndices() {
        val known = listOf(line(el("eins", 300f, 400f, 380f), el("drei", 520f, 400f, 600f)), line(el("danach", 300f, 900f, 420f)))
        val found = listOf(
            line(el("davor", 300f, 210f, 400f)),
            line(el("eins", 300f, 400f, 380f), el("zwei", 410f, 400f, 490f), el("drei", 520f, 400f, 600f)),
        )
        val old = LayoutBuilder.build(known)
        val new = merged(known, found)
        val fresh = ScanMerge.freshWords(old, new)
        assertArrayEquals(intArrayOf(1, 2, 3), ScanMerge.carryOver(TextSelection(intArrayOf(0, 1)), old, new, fresh)?.ids)
        assertArrayEquals(intArrayOf(3), ScanMerge.carryOver(TextSelection(intArrayOf(1)), old, new, fresh)?.ids)
    }

    @Test
    fun text_neverSwapsAWordForAPartOfIt() {
        val known = listOf(line(el("hidebetween", 300f, 400f, 520f, 0.5f)))
        assertEquals(listOf("hidebetween"), merged(known, listOf(line(el("hide", 300f, 400f, 380f, 0.9f)))).lineTexts())
        assertEquals(listOf("hidebetween"), merged(known, listOf(line(el("between", 390f, 400f, 520f, 0.9f)))).lineTexts())
        val lines = listOf(line(el("lines", 300f, 400f, 380f, 0.82f)))
        assertEquals(listOf("lines"), merged(lines, listOf(line(el("ines", 309f, 400f, 380f, 0.89f)))).lineTexts())
        val whole = listOf(line(el("hide", 300f, 400f, 380f, 0.9f), el("between", 390f, 400f, 520f, 0.9f)))
        assertEquals(listOf("hide between"), merged(known, whole).lineTexts())
    }

    @Test
    fun text_completesAWordReadInPart() {
        val known = listOf(line(el("Haus", 300f, 400f, 380f, 0.9f)))
        assertEquals(listOf("Haustür"), merged(known, listOf(line(el("Haustür", 300f, 400f, 440f, 0.8f)))).lineTexts())
        assertEquals(listOf("Haus"), merged(known, listOf(line(el("Hanstor", 300f, 400f, 440f, 0.5f)))).lineTexts())
    }

    @Test
    fun text_keepsColumnsApart() {
        val known = listOf(line(el("links", 220f, 400f, 300f)), line(el("rechts", 600f, 400f, 700f)))
        val found = listOf(line(el("links", 220f, 400f, 300f), el("rechts", 600f, 400f, 700f), el("aussen", 710f, 400f, 770f)))
        assertEquals(listOf("links", "rechts aussen"), merged(known, found).lineTexts())
    }

    @Test
    fun text_correctsAWordInsideAParagraph() {
        val known = listOf(
            line(el("Please", 300f, 400f, 400f), el("write", 410f, 400f, 560f), el("to", 570f, 400f, 660f)),
            line(el("suppart@", 300f, 450f, 430f, 0.65f), el("example.org", 431f, 450f, 580f), el("today", 595f, 450f, 670f)),
            line(el("or", 300f, 500f, 330f), el("call", 340f, 500f, 390f), el("us.", 400f, 500f, 440f)),
        )
        val found = listOf(line(el("support@", 301f, 451f, 430f, 0.7f), el("example.org", 431f, 450f, 581f, 0.7f)))
        val old = LayoutBuilder.build(known)
        val new = merged(known, found)
        assertEquals("Please write to support@example.org today or call us.", new.textOf(new.all))
        assertEquals(1, new.blocks.size)
        val all = ScanMerge.carryOver(old.all, old, new, ScanMerge.freshWords(old, new))!!
        assertEquals("Please write to support@example.org today or call us.", new.textOf(all))
    }

    @Test
    fun carryOver_keepsCutWords() {
        val known = listOf(line(el("eins", 300f, 400f, 380f), el("drei", 520f, 400f, 600f)))
        val found = listOf(line(el("eins", 300f, 400f, 380f), el("zwei", 410f, 400f, 490f), el("drei", 520f, 400f, 600f)))
        val old = LayoutBuilder.build(known)
        val new = merged(known, found)
        val carried = ScanMerge.carryOver(TextSelection(intArrayOf(0, 1), 1, 2), old, new, ScanMerge.freshWords(old, new))!!
        assertEquals("ins zwei dr", new.textOf(carried))
    }

    @Test
    fun carryOver_keepsGapsAndCuts() {
        val known = listOf(line(el("eins", 300f, 400f, 380f), el("zwei", 410f, 400f, 490f), el("drei", 520f, 400f, 600f)))
        val found = listOf(line(el("davor", 300f, 300f, 400f)))
        val old = LayoutBuilder.build(known)
        val new = merged(known, found)
        val carried = ScanMerge.carryOver(TextSelection(intArrayOf(0, 2), 1, 2), old, new, ScanMerge.freshWords(old, new))!!
        assertEquals("ins dr", new.textOf(carried))
    }

    @Test
    fun carryOver_doesNotGrowWhenTheOnlyWordIsCut() {
        val known = listOf(line(el("mitte", 300f, 600f, 400f)))
        val found = listOf(line(el("davor", 300f, 300f, 400f)), line(el("danach", 300f, 900f, 400f)))
        val old = LayoutBuilder.build(known)
        val new = merged(known, found)
        val fresh = ScanMerge.freshWords(old, new)
        assertEquals("mit", new.textOf(ScanMerge.carryOver(TextSelection(intArrayOf(0), cutEnd = 2), old, new, fresh)!!))
        assertEquals("tte", new.textOf(ScanMerge.carryOver(TextSelection(intArrayOf(0), cutStart = 2), old, new, fresh)!!))
    }

    @Test
    fun carryOver_keepsASingleCharacterOfAWordThatWasReadDifferently() {
        val known = listOf(line(el("rnrnrn", 300f, 400f, 420f, 0.5f)))
        val old = LayoutBuilder.build(known)
        val new = merged(known, listOf(line(el("mmm", 300f, 400f, 420f, 0.9f))))
        val fresh = ScanMerge.freshWords(old, new)
        for (i in 0..5) {
            val carried = ScanMerge.carryOver(TextSelection(intArrayOf(0), i, 5 - i), old, new, fresh)!!
            assertEquals("character $i", "m", new.textOf(carried))
        }
    }

    @Test
    fun carryOver_findsTheCutInAWordThatWasReadDifferently() {
        val known = listOf(line(el("hidebetween", 300f, 400f, 520f, 0.5f)))
        val found = listOf(line(el("hide", 300f, 400f, 375f, 0.9f), el("between", 385f, 400f, 520f, 0.9f)))
        val old = LayoutBuilder.build(known)
        val new = merged(known, found)
        val fresh = ScanMerge.freshWords(old, new)
        assertEquals("between", new.textOf(ScanMerge.carryOver(TextSelection(intArrayOf(0), cutStart = 4), old, new, fresh)!!))
        assertEquals("hide", new.textOf(ScanMerge.carryOver(TextSelection(intArrayOf(0), cutEnd = 7), old, new, fresh)!!))
    }

    @Test
    fun carryOver_keepsAllTextSelected() {
        val known = listOf(line(el("mitte", 300f, 600f, 400f)))
        val found = listOf(line(el("davor", 300f, 300f, 400f)), line(el("danach", 300f, 900f, 400f)))
        val old = LayoutBuilder.build(known)
        val new = merged(known, found)
        val all = ScanMerge.carryOver(old.all, old, new, ScanMerge.freshWords(old, new))!!
        assertEquals("davor\n\nmitte\n\ndanach", new.textOf(all))
    }

    /** A wrong word is always less certain than the right one here; half a word may not be. */
    @Test
    fun text_onlyGetsBetterOverManyCloserLooks() {
        repeat(300) { seed ->
            val random = Random(seed)
            val truth = page(random)
            var raw = read(truth, screen, random, errors = 0.35f)
            var layout = LayoutBuilder.build(raw)
            var right = correct(layout, truth)
            repeat(12) { look ->
                val w = 250f + random.nextFloat() * 500f
                val h = w * 2f
                val x = random.nextFloat() * (screen.width - w)
                val y = random.nextFloat() * (screen.height - h).coerceAtLeast(0f)
                val part = Rect(x, y, x + w, (y + h).coerceAtMost(screen.height))
                raw = ScanMerge.text(raw, read(truth, part, random, errors = 0.1f), part, screen)
                val next = LayoutBuilder.build(raw)
                val where = "seed $seed, look $look"
                val nowRight = correct(next, truth)
                assertTrue("$where lost ${right - nowRight}", nowRight.containsAll(right))
                val overlapping = next.words.any { a -> next.words.any { b -> a.index < b.index && a.box.deflate(3f).overlaps(b.box.deflate(3f)) } }
                assertFalse("$where has a word twice", overlapping)
                for (l in next.lines) {
                    val texts = next.words.subList(l.first, l.last + 1).map { it.text }.filter { it in nowRight }
                    assertEquals("$where changed the order", texts.sortedBy { it.drop(1).toInt() }, texts)
                }
                val all = ScanMerge.carryOver(layout.all, layout, next, ScanMerge.freshWords(layout, next))!!
                assertEquals(where, next.words.size, all.ids.size)
                layout = next
                right = nowRight
            }
            raw = ScanMerge.text(raw, read(truth, screen, random, errors = 0f), screen, screen)
            assertEquals("seed $seed", truth.flatten().map { it.text }, LayoutBuilder.build(raw).words.map { it.text })
        }
    }

    private fun page(random: Random): List<List<RawElement>> {
        var n = 0
        var y = 20f
        return List(30) {
            var x = 40f + random.nextInt(3) * 10f
            val words = List(random.nextInt(3, 9)) {
                val width = random.nextInt(30, 110).toFloat()
                RawElement("w${n++}", Rect(x, y, x + width, y + 24f)).also { x += width + 9f }
            }
            y += if (random.nextInt(5) == 0) 80f else 34f
            words
        }
    }

    private fun read(truth: List<List<RawElement>>, part: Rect, random: Random, errors: Float): List<RawLine> =
        truth.mapIndexedNotNull { i, words ->
            val seen = words.filter { it.box.overlaps(part) }.flatMap { w ->
                val b = w.box.intersect(part)
                val cut = b != w.box
                fun jitter() = if (errors == 0f) 0f else random.nextInt(-1, 2).toFloat()
                val box = Rect(b.left + jitter(), b.top + jitter(), b.right + jitter(), b.bottom + jitter())
                when {
                    b.width < 4f || b.height < 12f -> emptyList()
                    cut -> listOf(RawElement("cut", box, 0.99f))
                    errors == 0f -> listOf(RawElement(w.text, box, 1f))
                    random.nextFloat() >= errors -> listOf(RawElement(w.text, box, 0.7f + random.nextFloat() * 0.3f))
                    else -> when (random.nextInt(4)) {
                        0 -> emptyList()
                        1 -> listOf(RawElement("part", box.copy(right = box.left + box.width * 0.5f), 0.85f))
                        2 -> {
                            val middle = box.center.x
                            listOf(RawElement("a", box.copy(right = middle - 1f), 0.5f), RawElement("b", box.copy(left = middle + 1f), 0.5f))
                        }
                        else -> listOf(RawElement("wrong", box, 0.4f + random.nextFloat() * 0.25f))
                    }
                }
            }
            if (seen.isEmpty()) null else RawLine(seen, i)
        }

    private fun correct(layout: TextLayout, truth: List<List<RawElement>>): Set<String> {
        val texts = truth.flatten().mapTo(HashSet()) { it.text }
        return layout.words.map { it.text }.filterTo(HashSet()) { it in texts }
    }

    private fun code(id: Int, raw: String, l: Float, t: Float) = DetectedCode(
        id, "QR", true, raw, listOf(Offset(l, t), Offset(l + 50f, t), Offset(l + 50f, t + 50f), Offset(l, t + 50f)), CodeContent.Text(raw),
    )

    @Test
    fun codes_keepKnownOnesAndNumberNewOnes() {
        val known = listOf(code(0, "a", 300f, 300f), code(3, "b", 300f, 600f))
        val merged = ScanMerge.codes(known, listOf(code(0, "a", 302f, 301f), code(1, "a", 500f, 300f), code(2, "c", 500f, 600f)))
        assertSame(known[0], merged[0])
        assertSame(known[1], merged[1])
        assertEquals(listOf("a" to 4, "c" to 5), merged.drop(2).map { it.raw to it.id })
    }
}
