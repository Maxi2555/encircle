// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 The Encircle contributors

package de.volcanoproject.encircle

import android.content.Context
import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.core.content.edit
import java.text.DateFormat
import java.util.Date

/** Remembers what the last overlay session received, so problems are visible in the setup screen. */
object Diagnostics {
    private const val PREFS = "diagnostics"
    private const val SEPARATOR = "\t"

    /** What is recorded, in display order. Stored under the enum name, shown with [label]. */
    enum class Key(@param:StringRes val label: Int) {
        Time(R.string.diag_time),
        Invocation(R.string.diag_invocation),
        Screenshot(R.string.diag_screenshot),
        TextRecognition(R.string.diag_ocr),
        Codes(R.string.diag_codes),
    }

    enum class Event {
        Started,
        ScreenshotRequested,
        WithoutScreenshot,
        ScreenshotNotRequested,
        ScreenshotNotArrived,
        ScreenshotEmpty,
        ScreenshotReceived,
        CodesFound,
        WordsFound,
        TimedOut,
        Failed,
    }

    /** Stored untranslated, so [text] follows the language the app is shown in. */
    data class Entry(val key: Key, val event: Event, val args: List<String>) {
        fun text(res: Resources): String = when (event) {
            Event.Started ->
                DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM, res.configuration.locales[0])
                    .format(Date(args[0].toLong()))
            Event.ScreenshotRequested -> res.getString(R.string.diag_flags, args[0], res.getString(R.string.diag_screenshot_requested))
            Event.WithoutScreenshot -> res.getString(R.string.diag_flags, args[0], res.getString(R.string.diag_without_screenshot))
            Event.ScreenshotNotRequested -> res.getString(R.string.diag_not_requested)
            Event.ScreenshotNotArrived -> res.getString(R.string.diag_not_arrived)
            Event.ScreenshotEmpty -> res.getString(R.string.diag_empty)
            Event.ScreenshotReceived -> args[0]
            Event.CodesFound -> res.getString(R.string.diag_codes_value, args[0].toInt(), args[1].toLong())
            Event.WordsFound -> args[0].toInt().let { res.getQuantityString(R.plurals.diag_words, it, it, args[1].toLong()) }
            Event.TimedOut -> res.getString(R.string.diag_timeout, args[0].toLong())
            Event.Failed -> res.getString(R.string.diag_error, args[0])
        }

        internal fun encode() = (listOf(event.name) + args).joinToString(SEPARATOR)
    }

    /** Returns null for values written by versions that stored finished text. */
    internal fun decode(key: Key, stored: String): Entry? {
        val parts = stored.split(SEPARATOR)
        val event = Event.entries.find { it.name == parts[0] } ?: return null
        return Entry(key, event, parts.drop(1))
    }

    fun start(context: Context, showFlags: Int, screenshotExpected: Boolean) {
        prefs(context).edit { clear() }
        put(context, Key.Time, Event.Started, System.currentTimeMillis())
        put(
            context,
            Key.Invocation,
            if (screenshotExpected) Event.ScreenshotRequested else Event.WithoutScreenshot,
            Integer.toHexString(showFlags),
        )
    }

    fun put(context: Context, key: Key, event: Event, vararg args: Any) {
        prefs(context).edit { putString(key.name, Entry(key, event, args.map { it.toString() }).encode()) }
    }

    fun putError(context: Context, key: Key, e: Exception) =
        put(context, key, Event.Failed, "${e.javaClass.simpleName} ${e.message.orEmpty()}")

    fun read(context: Context): List<Entry> {
        val p = prefs(context)
        return Key.entries.mapNotNull { k -> p.getString(k.name, null)?.let { decode(k, it) } }
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
