// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 The Encircle contributors

package de.volcanoproject.encircle.actions

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri

object WebBrowsers {
    private const val MAX_QUERY = 500

    /** One line, cut at a word: search engines reject or ignore very long queries. */
    fun searchQuery(text: String): String {
        val line = text.trim().replace(Regex("\\s+"), " ")
        if (line.length <= MAX_QUERY) return line
        val cut = line.take(MAX_QUERY + 1).substringBeforeLast(' ')
        return if (cut.length <= MAX_QUERY) cut else line.take(MAX_QUERY)
    }

    fun search(context: Context, text: String): Boolean {
        val query = searchQuery(text)
        // No host, so it resolves to the default browser and not to an app for certain links.
        val anyPage = Intent(Intent.ACTION_VIEW, Uri.fromParts("https", "", null)).addCategory(Intent.CATEGORY_BROWSABLE)
        val browser = context.packageManager.resolveActivity(anyPage, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        // Uses the search engine set in the browser. Not every browser accepts it.
        return browser != null &&
            SystemActions.launch(context, Intent(Intent.ACTION_WEB_SEARCH).setPackage(browser).putExtra(SearchManager.QUERY, query)) ||
            SystemActions.openUri(context, "https://duckduckgo.com/?q=" + Uri.encode(query))
    }
}
