package dev.heeler.android.core

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import androidx.annotation.RequiresApi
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
    private val SIMPLIFIED_CHINESE_COUNTRIES = setOf("CN", "SG")

    private fun isSimplifiedChinese(locale: Locale): Boolean {
        if (!locale.language.equals("zh", ignoreCase = true)) return false
        return when {
            locale.script.equals("Hans", ignoreCase = true) -> true
            locale.script.isEmpty() -> locale.country.uppercase(Locale.ROOT) in SIMPLIFIED_CHINESE_COUNTRIES
            else -> false
        }
    }

    fun resolveEffectiveLanguageTag(selected: AppLanguage, systemLocales: List<Locale>): String = when (selected) {
        AppLanguage.ENGLISH -> AppLanguage.ENGLISH.storageValue
        AppLanguage.SIMPLIFIED_CHINESE -> AppLanguage.SIMPLIFIED_CHINESE.storageValue
        AppLanguage.SYSTEM -> systemLocales.firstNotNullOfOrNull { locale ->
            when {
                locale.language.equals("en", ignoreCase = true) -> AppLanguage.ENGLISH.storageValue
                isSimplifiedChinese(locale) -> AppLanguage.SIMPLIFIED_CHINESE.storageValue
                else -> null
            }
        } ?: AppLanguage.ENGLISH.storageValue
    }

    fun parseLocaleManagerTag(tag: String?): AppLanguage {
        val firstTag = tag?.substringBefore(',')?.trim()?.replace('_', '-').orEmpty()
        if (firstTag.isEmpty()) return AppLanguage.SYSTEM
        return if (isSimplifiedChinese(Locale.forLanguageTag(firstTag))) {
            AppLanguage.SIMPLIFIED_CHINESE
        } else {
            AppLanguage.ENGLISH
        }
    }

    fun toPosixLangEnv(languageTag: String): String =
        if (languageTag == AppLanguage.SIMPLIFIED_CHINESE.storageValue) "zh_CN.UTF-8" else "en_US.UTF-8"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun selectedLanguage(context: Context): AppLanguage {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return Api33.selectedLanguage(context)
        }
        return AppLanguage.fromStorageValue(prefs(context).getString(KEY_LANGUAGE, null))
    }

    fun systemLocales(context: Context): List<Locale> {
        val localeList = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Api33.systemLocales(context)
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
     * without Window recreation, while API 28–32 callers invoke [recreateIfNeeded].
     */
    fun applySelection(context: Context, language: AppLanguage): Boolean {
        if (selectedLanguage(context) == language) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return Api33.applySelection(context, language)
        }
        prefs(context).edit().putString(KEY_LANGUAGE, language.storageValue).commit()
        return true
    }

    fun recreateIfNeeded(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            context.findActivity()?.recreate()
        }
    }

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

    private tailrec fun Context.findActivity(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private object Api33 {
        private fun manager(context: Context): LocaleManager? =
            context.getSystemService(LocaleManager::class.java)

        fun selectedLanguage(context: Context): AppLanguage {
            val locales = manager(context)?.applicationLocales
            return if (locales == null || locales.isEmpty) {
                AppLanguage.SYSTEM
            } else {
                parseLocaleManagerTag(locales.toLanguageTags())
            }
        }

        fun systemLocales(context: Context): LocaleList =
            manager(context)?.systemLocales?.takeUnless { it.isEmpty }
                ?: Resources.getSystem().configuration.locales

        fun applySelection(context: Context, language: AppLanguage): Boolean {
            val manager = manager(context) ?: return false
            manager.applicationLocales = if (language == AppLanguage.SYSTEM) {
                LocaleList.getEmptyLocaleList()
            } else {
                LocaleList.forLanguageTags(language.storageValue)
            }
            return true
        }
    }
}
