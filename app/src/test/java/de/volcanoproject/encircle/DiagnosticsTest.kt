// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 The Encircle contributors

package de.volcanoproject.encircle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DiagnosticsTest {
    @Test
    fun entriesSurviveStorage() {
        listOf(
            Diagnostics.Entry(Diagnostics.Key.Screenshot, Diagnostics.Event.ScreenshotEmpty, emptyList()),
            Diagnostics.Entry(Diagnostics.Key.TextRecognition, Diagnostics.Event.WordsFound, listOf("12", "340")),
            Diagnostics.Entry(Diagnostics.Key.Codes, Diagnostics.Event.Failed, listOf("IOException first line\nsecond line")),
        ).forEach { assertEquals(it, Diagnostics.decode(it.key, it.encode())) }
    }

    @Test
    fun textFromOlderVersionsIsIgnored() {
        assertNull(Diagnostics.decode(Diagnostics.Key.Codes, "2 in 35 ms"))
    }
}
