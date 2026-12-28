// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 The Encircle contributors

package de.volcanoproject.encircle

import de.volcanoproject.encircle.actions.WebBrowsers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WebBrowsersTest {
    @Test
    fun searchQueryIsOneShortLine() {
        assertEquals("two lines of text", WebBrowsers.searchQuery("  two lines\n of\ttext "))
        val long = WebBrowsers.searchQuery("word ".repeat(300))
        assertTrue(long.length <= 500 && long.endsWith("word"))
        assertEquals(500, WebBrowsers.searchQuery("x".repeat(900)).length)
    }
}
