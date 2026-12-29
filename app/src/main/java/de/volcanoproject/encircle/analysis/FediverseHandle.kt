// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 The Encircle contributors

package de.volcanoproject.encircle.analysis

import java.util.Locale

/** A Fediverse account (`@name@instance`) or community (`!name@instance`). */
data class FediverseHandle(val name: String, val instance: String, val isCommunity: Boolean) {

    /** The page of the account or community on its instance; Mastodon's form if [software] is unknown. */
    fun url(software: FediverseSoftware?): String = "https://$instance/" + when (software?.family) {
        "lemmy", "piefed" -> if (isCommunity) "c/$name" else "u/$name"
        "mbin" -> if (isCommunity) "m/$name" else "u/$name"
        "peertube" -> if (isCommunity) "c/$name" else "a/$name"
        "friendica" -> "profile/$name"
        "pleroma" -> "users/$name"
        "pixelfed" -> name
        else -> if (isCommunity) "c/$name" else "@$name"
    }

    override fun toString() = (if (isCommunity) "!" else "@") + "$name@$instance"

    companion object {
        private val HANDLE = Regex("""([@!])([^@]+)@([^@]+)""")

        fun parse(text: String): FediverseHandle? = HANDLE.matchEntire(text)?.destructured?.let { (sigil, name, instance) ->
            FediverseHandle(name, instance.lowercase(Locale.ROOT), isCommunity = sigil == "!")
        }
    }
}
