// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 The Encircle contributors

package de.volcanoproject.encircle.assist

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build

/** Android applies the per-app language to activities only, so services have to look it up. */
internal fun Context.withAppLanguage(): Context {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return this
    val locales = getSystemService(LocaleManager::class.java).applicationLocales
    if (locales.isEmpty) return this
    return createConfigurationContext(Configuration().apply { setLocales(locales) })
}
