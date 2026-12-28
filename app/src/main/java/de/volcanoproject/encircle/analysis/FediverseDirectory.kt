// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 The Encircle contributors

package de.volcanoproject.encircle.analysis

import android.content.Context
import de.volcanoproject.encircle.R

/** What an instance runs. Forks share the [family] whose clients work with them, e.g. Sharkey that of Misskey. */
data class FediverseSoftware(val name: String, val family: String)

/** An Android app and the software it is made for. */
class FediverseClient(val packageName: String, private val software: Set<String>) {
    fun supports(s: FediverseSoftware) = s.name in software || s.family in software
}

/** The bundled lists of known instances and Android clients, generated at build time by scripts/fediverse.py. */
class FediverseDirectory(private val instances: Map<String, FediverseSoftware>, private val clients: List<FediverseClient>) {

    fun softwareOf(instance: String): FediverseSoftware? = instances[instance]

    fun clientsFor(software: FediverseSoftware): List<FediverseClient> = clients.filter { it.supports(software) }

    companion object {
        @Volatile private var loaded: FediverseDirectory? = null

        /** Loaded ahead of time at app start; reading the lists takes too long for the main thread. */
        fun get(context: Context): FediverseDirectory = loaded ?: synchronized(this) {
            loaded ?: context.resources.run {
                openRawResource(R.raw.fediverse_instances).bufferedReader().useLines { instances ->
                    openRawResource(R.raw.fediverse_clients).bufferedReader().useLines { clients -> parse(instances, clients) }
                }
            }.also { loaded = it }
        }

        /** [instances] has a line "# software family" ahead of the hosts that run it; [clients] has "package software…". */
        fun parse(instances: Sequence<String>, clients: Sequence<String>): FediverseDirectory {
            val hosts = HashMap<String, FediverseSoftware>()
            var software: FediverseSoftware? = null
            for (line in instances) {
                if (line.startsWith("# ")) {
                    val (name, family) = line.substring(2).split(' ')
                    software = FediverseSoftware(name, family)
                } else {
                    software?.let { hosts[line] = it }
                }
            }
            return FediverseDirectory(hosts, clients.map { it.split(' ') }.map { FediverseClient(it.first(), it.drop(1).toSet()) }.toList())
        }
    }
}
