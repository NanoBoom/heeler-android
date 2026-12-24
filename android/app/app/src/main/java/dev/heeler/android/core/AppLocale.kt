package dev.heeler.android.core

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import java.util.Locale

enum class AppLanguage(val storageValue: String) {
    SYSTEM("system"),
    ENGLISH("en"),
    SIMPLIFIED_CHINESE("zh-Hans"),
    ;

    companion object {
        fun fromStorageValue(value: String?): AppLanguage = when (value) {
            ENGLISH.storageValue -> ENGLISH
            SIMPLIFIED_CHINESE.storageValue -> SIMPLIFIED_CHINESE
            else -> SYSTEM
        }
    }
}

/**
 * Single-source-of-truth locale manager without androidx.appcompat:
 * - API 33+: delegates directly to platform [LocaleManager].
 * - API 28–32: persists [AppLanguage] in SharedPreferences and wraps Context via
 *   [wrapContext] in Application/Activity `attachBaseContext`.
 */
object AppLocale {
    private const val PREFS_NAME = "heeler_locale"
    private const val KEY_LANGUAGE = "language"

    private fun isSimplifiedChinese(locale: Locale): Boolean {
        if (!locale.language.equals("zh", ignoreCase = true)) return false
        val script = locale.script
        if (script.equals("Hant", ignoreCase = true)) return false
        if (script.equals("Hans", ignoreCase = true)) return true
        val country = locale.country.uppercase(Locale.ROOT)
        return script.isEmpty() && (country == "CN" || country == "SG")
    }

    fun resolveEffectiveLanguageTag(selected: AppLanguage, systemLocales: List<Locale>): String {
        return when (selected) {
            AppLanguage.ENGLISH -> AppLanguage.ENGLISH.storageValue
            AppLanguage.SIMPLIFIED_CHINESE -> AppLanguage.SIMPLIFIED_CHINESE.storageValue
            AppLanguage.SYSTEM -> {
                for (locale in systemLocales) {
                    when {
                        locale.language.equals("en", ignoreCase = true) -> return AppLanguage.ENGLISH.storageValue
                        isSimplifiedChinese(locale) -> return AppLanguage.SIMPLIFIED_CHINESE.storageValue
                    }
                }
                AppLanguage.ENGLISH.storageValue
            }
        }
    }

    fun parseLocaleManagerTag(tag: String?): AppLanguage {
        if (tag.isNullOrBlank()) return AppLanguage.SYSTEM
        val firstTag = tag.substringBefore(',').trim().replace('_', '-')
        if (firstTag.isEmpty()) return AppLanguage.SYSTEM
        val locale = Locale.forLanguageTag(firstTag)
        return if (isSimplifiedChinese(locale)) AppLanguage.SIMPLIFIED_CHINESE else AppLanguage.ENGLISH
    }

    fun toPosixLangEnv(languageTag: String): String =
        if (languageTag == AppLanguage.SIMPLIFIED_CHINESE.storageValue) "zh_CN.UTF-8" else "en_US.UTF-8"

    fun selectedLanguage(context: Context): AppLanguage {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val locales = context.getSystemService(LocaleManager::class.java)?.applicationLocales
            return if (locales == null || locales.isEmpty) {
                AppLanguage.SYSTEM
            } else {
                parseLocaleManagerTag(locales.toLanguageTags())
            }
        }
        val stored = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LANGUAGE, null)
        return AppLanguage.fromStorageValue(stored)
    }

    fun systemLocales(context: Context): List<Locale> {
        val localeList = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.getSystemService(LocaleManager::class.java)?.systemLocales
                ?.takeUnless { it.isEmpty }
                ?: Resources.getSystem().configuration.locales
        } else {
            Resources.getSystem().configuration.locales
        }
        return List(localeList.size()) { index -> localeList[index] }
    }

    fun effectiveLanguageTag(
        context: Context,
        selected: AppLanguage = selectedLanguage(context),
    ): String = resolveEffectiveLanguageTag(selected, systemLocales(context))

    /**
     * Persists [language] if different from the current selection.
     * Returns `true` when the selection changed; on API 33+, `LocaleManager`
     * delivers a configuration change handled in-place by `MainActivity`
     * without Window recreation, while API 28–32 uses [requiresManualRecreate].
     */
    fun applySelection(context: Context, language: AppLanguage): Boolean {
        if (selectedLanguage(context) == language) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val manager = context.getSystemService(LocaleManager::class.java) ?: return false
            manager.applicationLocales = when (language) {
                AppLanguage.SYSTEM -> LocaleList.getEmptyLocaleList()
                AppLanguage.ENGLISH -> LocaleList.forLanguageTags(AppLanguage.ENGLISH.storageValue)
                AppLanguage.SIMPLIFIED_CHINESE -> LocaleList.forLanguageTags(AppLanguage.SIMPLIFIED_CHINESE.storageValue)
            }
            return true
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LANGUAGE, language.storageValue)
            .commit()
        return true
    }

    fun requiresManualRecreate(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU

    fun wrapContext(base: Context): Context {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return base
        val selected = runCatching { selectedLanguage(base) }.getOrDefault(AppLanguage.SYSTEM)
        if (selected == AppLanguage.SYSTEM) return base
        val locale = Locale.forLanguageTag(selected.storageValue)
        val config = Configuration(base.resources.configuration).apply {
            setLocales(LocaleList(locale))
            setLayoutDirection(locale)
        }
        return base.createConfigurationContext(config)
    }
}
