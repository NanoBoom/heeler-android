package dev.heeler.android.core

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class AppLocaleTest {
    @Test
    fun appLanguageStorageValuesAndLookup() {
        assertEquals("system", AppLanguage.SYSTEM.storageValue)
        assertEquals("en", AppLanguage.ENGLISH.storageValue)
        assertEquals("zh-Hans", AppLanguage.SIMPLIFIED_CHINESE.storageValue)

        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromStorageValue(null))
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromStorageValue(""))
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromStorageValue("system"))
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromStorageValue("unknown"))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.fromStorageValue("en"))
        assertEquals(AppLanguage.SIMPLIFIED_CHINESE, AppLanguage.fromStorageValue("zh-Hans"))
    }

    @Test
    fun resolveEffectiveLanguageTagHonorsExplicitSelection() {
        val zhCn = listOf(Locale.forLanguageTag("zh-CN"))
        val enUs = listOf(Locale.forLanguageTag("en-US"))

        assertEquals("en", AppLocale.resolveEffectiveLanguageTag(AppLanguage.ENGLISH, zhCn))
        assertEquals("en", AppLocale.resolveEffectiveLanguageTag(AppLanguage.ENGLISH, emptyList()))
        assertEquals("zh-Hans", AppLocale.resolveEffectiveLanguageTag(AppLanguage.SIMPLIFIED_CHINESE, enUs))
        assertEquals("zh-Hans", AppLocale.resolveEffectiveLanguageTag(AppLanguage.SIMPLIFIED_CHINESE, emptyList()))
    }

    @Test
    fun resolveEffectiveLanguageTagDistinguishesSimplifiedAndTraditionalChinese() {
        val simplified = listOf("zh-CN", "zh-SG", "zh-Hans", "zh-Hans-CN", "zh-Hans-US", "zh-Hans-SG")
        for (tag in simplified) {
            assertEquals(
                "expected zh-Hans for $tag",
                "zh-Hans",
                AppLocale.resolveEffectiveLanguageTag(AppLanguage.SYSTEM, listOf(Locale.forLanguageTag(tag))),
            )
        }

        val fallbackToEnglish = listOf(
            "zh-TW",
            "zh-HK",
            "zh-MO",
            "zh-Hant",
            "zh-Hant-CN",
            "zh-Hant-TW",
            "zh",
            "ja-JP",
            "fr-FR",
        )
        for (tag in fallbackToEnglish) {
            assertEquals(
                "expected en fallback for $tag",
                "en",
                AppLocale.resolveEffectiveLanguageTag(AppLanguage.SYSTEM, listOf(Locale.forLanguageTag(tag))),
            )
        }

        assertEquals("en", AppLocale.resolveEffectiveLanguageTag(AppLanguage.SYSTEM, emptyList()))
    }

    @Test
    fun resolveEffectiveLanguageTagFollowsSystemLocalePriority() {
        fun tags(vararg values: String) = values.map(Locale::forLanguageTag)

        assertEquals("en", AppLocale.resolveEffectiveLanguageTag(AppLanguage.SYSTEM, tags("en-US", "zh-CN")))
        assertEquals("zh-Hans", AppLocale.resolveEffectiveLanguageTag(AppLanguage.SYSTEM, tags("ja-JP", "zh-CN")))
        assertEquals("en", AppLocale.resolveEffectiveLanguageTag(AppLanguage.SYSTEM, tags("zh-TW", "en-US")))
        assertEquals("zh-Hans", AppLocale.resolveEffectiveLanguageTag(AppLanguage.SYSTEM, tags("zh-HK", "zh-CN")))
        assertEquals("en", AppLocale.resolveEffectiveLanguageTag(AppLanguage.SYSTEM, tags("fr-FR", "de-DE")))
    }

    @Test
    fun parseLocaleManagerTagMapsSupportedTags() {
        assertEquals(AppLanguage.SYSTEM, AppLocale.parseLocaleManagerTag(null))
        assertEquals(AppLanguage.SYSTEM, AppLocale.parseLocaleManagerTag(""))
        assertEquals(AppLanguage.SYSTEM, AppLocale.parseLocaleManagerTag("   "))

        for (tag in listOf("zh-Hans", "zh-CN", "zh-SG", "zh-Hans-CN", "zh-Hans-US", "zh-Hans,en", "zh_CN")) {
            assertEquals(
                "expected SIMPLIFIED_CHINESE for $tag",
                AppLanguage.SIMPLIFIED_CHINESE,
                AppLocale.parseLocaleManagerTag(tag),
            )
        }

        for (tag in listOf("en", "en-US", "zh-TW", "zh-Hant", "ja-JP")) {
            assertEquals(
                "expected ENGLISH for $tag",
                AppLanguage.ENGLISH,
                AppLocale.parseLocaleManagerTag(tag),
            )
        }
    }

    @Test
    fun toPosixLangEnvMapsLanguageTags() {
        assertEquals("zh_CN.UTF-8", AppLocale.toPosixLangEnv("zh-Hans"))
        assertEquals("en_US.UTF-8", AppLocale.toPosixLangEnv("en"))
        assertEquals("en_US.UTF-8", AppLocale.toPosixLangEnv("ja-JP"))
    }
}
