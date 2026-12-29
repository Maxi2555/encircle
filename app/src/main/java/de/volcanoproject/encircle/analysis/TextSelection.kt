// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 The Encircle contributors

package de.volcanoproject.encircle.analysis

/** A place between two characters: [char] characters into the word with the index [word]. */
data class TextPosition(val word: Int, val char: Int) : Comparable<TextPosition> {
    override fun compareTo(other: TextPosition) = compareValuesBy(this, other, { it.word }, { it.char })
}

/** Selected words as sorted indices, without the first [cutStart] characters of the first and the last [cutEnd] of the last word. */
class TextSelection(val ids: IntArray, val cutStart: Int = 0, val cutEnd: Int = 0) {
    constructor(range: IntRange) : this(range.toList().toIntArray())

    val first get() = ids.first()
    val last get() = ids.last()
    val isRange get() = last - first + 1 == ids.size
    val isWhole get() = cutStart == 0 && cutEnd == 0

    operator fun contains(word: Int) = ids.binarySearch(word) >= 0

    /** Whether exactly the words of [range] are selected, all of them whole. */
    fun matches(range: IntRange) = isWhole && isRange && first == range.first && last == range.last

    /** Only the words that [keep] accepts, or null if there are none; a cut goes with its word. */
    fun filter(keep: (Int) -> Boolean): TextSelection? {
        val kept = ids.filter(keep).toIntArray()
        if (kept.isEmpty()) return null
        return TextSelection(kept, if (kept.first() == first) cutStart else 0, if (kept.last() == last) cutEnd else 0)
    }

    fun sameAs(other: TextSelection) = ids.contentEquals(other.ids) && cutStart == other.cutStart && cutEnd == other.cutEnd
}
