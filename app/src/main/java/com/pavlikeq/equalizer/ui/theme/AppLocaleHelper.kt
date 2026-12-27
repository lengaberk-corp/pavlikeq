package com.pavlikeq.equalizer.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.content.res.Resources
import com.pavlikeq.equalizer.data.ConfigStore
import java.util.Locale

/**
 * Helper for resolving and applying the selected [AppLanguage] on API 28+.
 *
 * Uses [Resources.getSystem] so default resolution always reflects the true
 * device locale even after a per-app override has been applied.
 */
object AppLocaleHelper {
    fun systemLocale(): Locale {
        val locales = Resources.getSystem().configuration.locales
        return if (locales.isEmpty) Locale.getDefault() else locales[0]
    }

    fun readEffectiveLanguage(context: Context): AppLanguage {
        val stored = runCatching {
            context.getSharedPreferences(ConfigStore.PREFS_NAME, Context.MODE_PRIVATE)
                .getString(ConfigStore.KEY_APP_LANGUAGE, null)
        }.getOrNull()
        return AppLanguage.resolve(stored, systemLocale())
    }

    fun wrapContext(base: Context, language: AppLanguage = readEffectiveLanguage(base)): Context {
        val locale = language.toLocale()
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        return base.createConfigurationContext(config)
    }
}

tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext?.findActivity()
    else -> null
}
