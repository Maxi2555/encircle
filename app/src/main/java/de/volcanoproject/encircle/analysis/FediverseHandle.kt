// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 The Encircle contributors

package de.volcanoproject.encircle.analysis

import java.util.Locale

/** A Fediverse account (`@name@instance`) or community (`!name@instance`). */
data class FediverseHandle(val name: String, val instance: String, val isCommunity: Boolean) {

    /** Whether the instance runs Lemmy or something compatible, as far as its name tells; there is no network to ask. */
    val isThreadiverse get() = isCommunity || instance in LEMMY_INSTANCES || LEMMY_PREFIXES.any { instance.startsWith(it) }

    val url get() = "https://$instance/" + when {
        isCommunity -> "c/$name"
        isThreadiverse -> "u/$name"
        else -> "@$name"
    }

    override fun toString() = (if (isCommunity) "!" else "@") + "$name@$instance"

    companion object {
        private val HANDLE = Regex("""([@!])([^@]+)@([^@]+)""")

        fun parse(text: String): FediverseHandle? = HANDLE.matchEntire(text)?.destructured?.let { (sigil, name, instance) ->
            FediverseHandle(name, instance.lowercase(Locale.ROOT), isCommunity = sigil == "!")
        }

        private val LEMMY_PREFIXES = listOf("lemmy.", "feddit.")
        private val LEMMY_INSTANCES = setOf(
            "ani.social", "aussie.zone", "awful.systems", "beehaw.org", "discuss.online", "discuss.tchncs.de", "hexbear.net",
            "infosec.pub", "jlai.lu", "lemdro.id", "leminal.space", "lemmings.world", "lemmygrad.ml", "lemy.lol", "mander.xyz",
            "midwest.social", "pawb.social", "programming.dev", "reddthat.com", "sh.itjust.works", "slrpnk.net", "sopuli.xyz",
            "startrek.website", "szmer.info", "thelemmy.club", "ttrpg.network",
        )
    }
}
