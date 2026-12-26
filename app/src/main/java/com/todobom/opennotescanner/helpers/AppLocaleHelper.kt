package com.todobom.opennotescanner.helpers

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import java.util.Locale

/**
 * Resolves the UI language strictly from the FIRST item of the system language priority list:
 * - Any `zh` primary language subtag (zh, zh-CN, zh-SG, zh-TW, zh-HK, zh-MO, zh-Hans, zh-Hant, ...) -> Simplified Chinese (`zh-CN`).
 * - `en` and ANY non-`zh` primary language (including [en-US, zh-CN] or [ja-JP, zh-TW]) -> English (`en`).
 *
 * Uses a fresh empty Configuration() when creating the wrapped context so uiMode (DayNight) is never frozen.
 */
object AppLocaleHelper {
    const val TAG_ZH_CN = "zh-CN"
    const val TAG_EN = "en"

    @JvmStatic
    fun resolveTargetLanguageTag(primaryLocaleTag: String?): String {
        if (primaryLocaleTag.isNullOrBlank()) {
            return TAG_EN
        }
        val normalized = primaryLocaleTag.trim().replace('_', '-').lowercase(Locale.ROOT)
        val primarySubtag = normalized.substringBefore('-')
        return if (primarySubtag == "zh") TAG_ZH_CN else TAG_EN
    }

    @JvmStatic
    fun resolveTargetLocale(primaryLocaleTag: String?): Locale {
        return if (resolveTargetLanguageTag(primaryLocaleTag) == TAG_ZH_CN) {
            Locale.SIMPLIFIED_CHINESE
        } else {
            Locale.ENGLISH
        }
    }

    @JvmStatic
    fun getSystemPrimaryLocaleTag(): String {
        val sysConfig = Resources.getSystem().configuration
        val firstLocale: Locale? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val locales = sysConfig.locales
            if (!locales.isEmpty) locales[0] else null
        } else {
            @Suppress("DEPRECATION")
            sysConfig.locale
        }
        return firstLocale?.toLanguageTag() ?: ""
    }

    @JvmStatic
    fun currentTargetLanguageTag(): String {
        return resolveTargetLanguageTag(getSystemPrimaryLocaleTag())
    }

    @JvmStatic
    fun isSimplifiedChinese(): Boolean {
        return currentTargetLanguageTag() == TAG_ZH_CN
    }

    @JvmStatic
    fun wrapContext(base: Context): Context {
        val targetLocale = resolveTargetLocale(getSystemPrimaryLocaleTag())
        Locale.setDefault(targetLocale)
        // Fresh Configuration preserves uiMode = 0 so system DayNight switching stays live.
        val overrideConfig = Configuration()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            overrideConfig.setLocales(LocaleList(targetLocale))
        } else {
            @Suppress("DEPRECATION")
            overrideConfig.setLocale(targetLocale)
        }
        return base.createConfigurationContext(overrideConfig)
    }
}
