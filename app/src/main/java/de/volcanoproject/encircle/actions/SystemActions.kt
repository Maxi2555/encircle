// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 The Encircle contributors

package de.volcanoproject.encircle.actions

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.net.wifi.WifiNetworkSuggestion
import android.os.Build
import android.os.PersistableBundle
import android.provider.CalendarContract
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import de.volcanoproject.encircle.R
import de.volcanoproject.encircle.analysis.CodeContent
import de.volcanoproject.encircle.analysis.FediverseClient
import java.io.File

/** Thin wrappers around the system intents the overlay can fire. Each returns false if nothing handled it. */
object SystemActions {
    private const val TAG = "SystemActions"
    private const val SHARED_DIR = "shared"
    private const val MASTODON = "org.joinmastodon.android"
    private const val SHARED_MAX_AGE_MS = 60 * 60 * 1000L

    fun copyText(context: Context, text: String, label: String = context.getString(R.string.clip_text), sensitive: Boolean = false) {
        val clip = ClipData.newPlainText(label, text)
        if (sensitive && Build.VERSION.SDK_INT >= 33) {
            clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        }
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    }

    fun launch(context: Context, intent: Intent): Boolean = try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: ActivityNotFoundException) {
        Log.w(TAG, "No activity for $intent", e); false
    } catch (e: SecurityException) {
        Log.w(TAG, "Not allowed to start $intent", e); false
    }

    fun shareText(context: Context, text: String): Boolean =
        launch(context, Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))

    fun openUri(context: Context, uri: String): Boolean =
        launch(context, Intent(Intent.ACTION_VIEW, Uri.parse(uri)))

    class AppTarget(val label: String, val intent: Intent)

    /** Installed apps from [clients] that open [url]; Mastodon if there are none or if [preferMastodon] is set. */
    fun fediverseApps(context: Context, url: String, clients: List<FediverseClient>, preferMastodon: Boolean): List<AppTarget> {
        val view = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        // Mastodon declares links to its own instances only, but looks up any profile link it is handed.
        val mastodon = Intent(view).setClassName(MASTODON, "$MASTODON.MainActivity")
        val matching = clients.filter { it.packageName != MASTODON }.mapNotNull { target(context, Intent(view).setPackage(it.packageName)) }
        return when {
            preferMastodon -> listOfNotNull(target(context, mastodon)) + matching
            else -> matching.ifEmpty { listOfNotNull(target(context, mastodon)) }
        }
    }

    /** Installed apps from [clients] that cannot open [url], such as Tusky, but start a post with [handle]. */
    fun mentionApps(context: Context, handle: String, url: String, clients: List<FediverseClient>): List<AppTarget> {
        val view = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "$handle ")
        return clients
            .filter { it.packageName != MASTODON && target(context, Intent(view).setPackage(it.packageName)) == null }
            .mapNotNull { target(context, Intent(send).setPackage(it.packageName)) }
    }

    private fun target(context: Context, intent: Intent): AppTarget? {
        val pm = context.packageManager
        val activity = pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo ?: return null
        return AppTarget(activity.applicationInfo.loadLabel(pm).toString(), intent)
    }

    fun email(context: Context, to: String, subject: String? = null, body: String? = null): Boolean =
        launch(
            context,
            Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + Uri.encode(to, "@.+-_")))
                .apply { subject?.let { putExtra(Intent.EXTRA_SUBJECT, it) }; body?.let { putExtra(Intent.EXTRA_TEXT, it) } },
        )

    fun dial(context: Context, number: String): Boolean =
        launch(context, Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(number.filter { it.isDigit() || it == '+' || it == '*' || it == '#' }))))

    fun sms(context: Context, number: String, body: String?): Boolean =
        launch(context, Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(number))).apply { body?.let { putExtra("sms_body", it) } })

    fun addContact(context: Context, vcard: String): Boolean {
        val uri = writeShared(context, "contact.vcf") { it.writeText(vcard) } ?: return false
        return launch(
            context,
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "text/x-vcard").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
        )
    }

    fun addEvent(context: Context, e: CodeContent.Event): Boolean = launch(
        context,
        Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI).apply {
            e.title?.let { putExtra(CalendarContract.Events.TITLE, it) }
            e.location?.let { putExtra(CalendarContract.Events.EVENT_LOCATION, it) }
            e.description?.let { putExtra(CalendarContract.Events.DESCRIPTION, it) }
            e.start?.let { putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, it) }
            e.end?.let { putExtra(CalendarContract.EXTRA_EVENT_END_TIME, it) }
            putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, e.allDay)
        },
    )

    /** Hands the network to the system "add Wi-Fi" sheet (Android 11+). */
    fun connectWifi(context: Context, w: CodeContent.Wifi): Boolean {
        if (Build.VERSION.SDK_INT < 30) return false
        val builder = WifiNetworkSuggestion.Builder().setSsid(w.ssid)
        val pw = w.password
        when {
            w.security == "NOPASS" -> Unit
            pw == null || w.security.contains("EAP") -> return false
            w.security.contains("SAE") || w.security.contains("WPA3") -> builder.setWpa3Passphrase(pw)
            w.security.startsWith("WPA") || w.security.isEmpty() -> builder.setWpa2Passphrase(pw)
            else -> return false // WEP networks cannot be suggested.
        }
        if (w.hidden) builder.setIsHiddenSsid(true)
        val suggestion = try { builder.build() } catch (e: IllegalArgumentException) { return false }
        return launch(
            context,
            Intent(Settings.ACTION_WIFI_ADD_NETWORKS)
                .putParcelableArrayListExtra(Settings.EXTRA_WIFI_NETWORK_LIST, arrayListOf(suggestion)),
        )
    }

    fun openWifiSettings(context: Context): Boolean = launch(context, Intent(Settings.ACTION_WIFI_SETTINGS))

    /** Opens the first settings page this device knows, falling back to the main settings screen. */
    fun openSettings(context: Context, actions: List<String>): Boolean =
        actions.any { launch(context, Intent(it)) } || launch(context, Intent(Settings.ACTION_SETTINGS))

    fun openAssistSettings(context: Context): Boolean =
        launch(context, Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)) ||
            launch(context, Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))

    /** Writes [bitmap] as PNG into the shared cache. Call off the main thread. */
    fun saveImage(context: Context, bitmap: Bitmap): Uri? =
        writeShared(context, "encircle-${System.currentTimeMillis()}.png") { f ->
            f.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }

    fun shareImage(context: Context, uri: Uri): Boolean {
        val send = Intent(Intent.ACTION_SEND)
            .setType("image/png")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .apply { clipData = ClipData.newRawUri(null, uri) }
        return launch(context, Intent.createChooser(send, null).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }

    fun pruneShared(context: Context) {
        val cutoff = System.currentTimeMillis() - SHARED_MAX_AGE_MS
        File(context.cacheDir, SHARED_DIR).listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
    }

    private fun writeShared(context: Context, name: String, write: (File) -> Unit): Uri? = try {
        val dir = File(context.cacheDir, SHARED_DIR).apply { mkdirs() }
        val file = File(dir, name)
        write(file)
        FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    } catch (e: Exception) {
        Log.w(TAG, "Could not write $name", e); null
    }
}
