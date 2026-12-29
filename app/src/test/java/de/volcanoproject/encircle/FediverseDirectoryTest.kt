// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 The Encircle contributors

package de.volcanoproject.encircle

import de.volcanoproject.encircle.analysis.FediverseDirectory
import de.volcanoproject.encircle.analysis.FediverseHandle
import de.volcanoproject.encircle.analysis.FediverseSoftware
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FediverseDirectoryTest {
    private val directory = FediverseDirectory.parse(
        sequenceOf("# lemmy lemmy", "feddit.example", "# sharkey misskey", "key.example"),
        sequenceOf("org.lemmy lemmy piefed", "org.misskey misskey", "org.sharkey sharkey"),
    )

    private fun url(handle: String, software: String? = null) =
        FediverseHandle.parse(handle)?.url(software?.let { FediverseSoftware(it, it) })

    private fun clients(instance: String) =
        directory.softwareOf(instance)?.let(directory::clientsFor)?.map { it.packageName }

    @Test
    fun clientsMatchTheSoftwareOrItsFamily() {
        assertEquals(listOf("org.lemmy"), clients("feddit.example"))
        assertEquals(listOf("org.misskey", "org.sharkey"), clients("key.example"))
        assertEquals(null, clients("unknown.example"))
    }

    @Test
    fun linksFollowTheSoftware() {
        assertEquals("https://example.org/@max", url("@max@Example.org"))
        assertEquals("https://example.org/u/max", url("@max@example.org", "lemmy"))
        assertEquals("https://example.org/c/android", url("!android@example.org", "lemmy"))
        assertEquals("https://example.org/m/android", url("!android@example.org", "mbin"))
        assertEquals("https://example.org/max", url("@max@example.org", "pixelfed"))
        assertEquals(null, url("max@example.org"))
    }

    @Test
    fun bundledListsAreReadable() {
        fun lines(name: String) = File(System.getProperty("fediverse.res"), "raw/$name.txt").readLines().asSequence()
        val bundled = FediverseDirectory.parse(lines("fediverse_instances"), lines("fediverse_clients"))
        assertEquals("mastodon", bundled.softwareOf("mastodon.social")?.name)
        val lemmy = bundled.softwareOf("lemmy.world")!!
        assertEquals("lemmy", lemmy.name)
        assertTrue(bundled.clientsFor(lemmy).any { it.packageName == "com.jerboa" })
    }
}
