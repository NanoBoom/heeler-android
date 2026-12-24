package dev.heeler.android.core

import dev.heeler.android.ui.formatFatalMessage
import dev.heeler.android.ui.formatWarningMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AppStateStatusTest {
    @Before
    @After
    fun clearState() {
        AppState.warnings.value.keys.toList().forEach(AppState::dismissWarning)
        AppState.setLocaleStateForTest(coreStarted = false, lastSyncedLocale = null)
    }
    @Test
    fun fatalReasonFormatsLocalizedFallbackMessages() {
        assertEquals(
            "Heeler could not read its secret key: permission denied",
            formatFatalMessage(CoreFatalReason.SecretKeyRead("permission denied")),
        )
        assertEquals(
            "Heeler could not read its secret key.",
            formatFatalMessage(CoreFatalReason.SecretKeyRead(null)),
        )
        assertEquals(
            "Heeler could not read its secret key.",
            formatFatalMessage(CoreFatalReason.SecretKeyRead("   ")),
        )
        assertEquals(
            "Heeler's core did not load: dlopen failed",
            formatFatalMessage(CoreFatalReason.CoreLoad("dlopen failed")),
        )
        assertEquals(
            "Heeler's core did not load.",
            formatFatalMessage(CoreFatalReason.CoreLoad(null)),
        )
        assertEquals(
            "Heeler's core did not start (code 42).",
            formatFatalMessage(CoreFatalReason.CoreStart(42)),
        )
        assertEquals(
            "bridge died",
            formatFatalMessage(CoreFatalReason.BridgeMessage("bridge died")),
        )
    }

    @Test
    fun fatalEventStoresStructuredBridgeMessage() {
        AppState.onEvent("""{"type":"fatal","message":"socket init failed"}""")
        val state = AppState.core.value as CoreState.Fatal
        assertEquals(CoreFatalReason.BridgeMessage("socket init failed"), state.reason)
        assertEquals("socket init failed", formatFatalMessage(state.reason))
    }

    @Test
    fun readyEventUpdatesCoreState() {
        AppState.onEvent("""{"type":"ready","devicePublicKey":"ssh-ed25519 AAAA"}""")
        assertEquals(CoreState.Ready("ssh-ed25519 AAAA"), AppState.core.value)
    }

    @Test
    fun warningCodeParsesKnownAndUnknownValues() {
        assertEquals(AppWarningCode.SettingsNotPersisted, AppWarningCode.fromRaw("settingsNotPersisted"))
        assertEquals(AppWarningCode.Unknown("diskFull"), AppWarningCode.fromRaw("diskFull"))
    }

    @Test
    fun warningEventsStoreStructuredWarningsAndFormatInUi() {
        AppState.onEvent("""{"type":"warning","code":"settingsNotPersisted"}""")
        val settingsWarning = AppState.warnings.value["settingsNotPersisted"]
        assertEquals(AppWarning(AppWarningCode.SettingsNotPersisted, null), settingsWarning)
        assertEquals(
            "Heeler could not save its settings. Hosts added now may be gone after a restart.",
            formatWarningMessage(settingsWarning!!),
        )

        AppState.onEvent("""{"type":"warning","code":"customCode"}""")
        val customWarning = AppState.warnings.value["customCode"]
        assertEquals(AppWarning(AppWarningCode.Unknown("customCode"), null), customWarning)
        assertEquals(
            "Heeler reported a problem (customCode).",
            formatWarningMessage(customWarning!!),
        )
    }

    @Test
    fun warningEventPrefersNonBlankBridgeMessageAndNormalizesBlankOrNull() {
        AppState.onEvent("""{"type":"warning","code":"settingsNotPersisted","message":"Custom disk error"}""")
        val withMessage = AppState.warnings.value["settingsNotPersisted"]
        assertEquals(AppWarning(AppWarningCode.SettingsNotPersisted, "Custom disk error"), withMessage)
        assertEquals("Custom disk error", formatWarningMessage(withMessage!!))

        AppState.onEvent("""{"type":"warning","code":"settingsNotPersisted","message":""}""")
        val withBlank = AppState.warnings.value["settingsNotPersisted"]
        assertEquals(AppWarning(AppWarningCode.SettingsNotPersisted, null), withBlank)
        assertEquals(
            "Heeler could not save its settings. Hosts added now may be gone after a restart.",
            formatWarningMessage(withBlank!!),
        )

        AppState.onEvent("""{"type":"warning","code":"settingsNotPersisted","message":null}""")
        val withNull = AppState.warnings.value["settingsNotPersisted"]
        assertEquals(AppWarning(AppWarningCode.SettingsNotPersisted, null), withNull)
        assertEquals(
            "Heeler could not save its settings. Hosts added now may be gone after a restart.",
            formatWarningMessage(withNull!!),
        )
    }

    @Test
    fun warningDeduplicatesByCodeAndDismissRemovesOnlyTarget() {
        AppState.onEvent("""{"type":"warning","code":"settingsNotPersisted","message":"first"}""")
        AppState.onEvent("""{"type":"warning","code":"customCode","message":"keep"}""")
        AppState.onEvent("""{"type":"warning","code":"settingsNotPersisted","message":"second"}""")

        assertEquals(2, AppState.warnings.value.size)
        assertEquals("second", AppState.warnings.value["settingsNotPersisted"]?.bridgeMessage)

        AppState.dismissWarning("settingsNotPersisted")
        assertFalse("settingsNotPersisted" in AppState.warnings.value)
        assertTrue("customCode" in AppState.warnings.value)
        assertEquals("keep", AppState.warnings.value["customCode"]?.bridgeMessage)
    }

    @Test
    fun buildStartConfigJsonIncludesLocaleAndNullableResourcesDir() {
        val withResources = AppState.buildStartConfigJson(
            filesDir = "/data/files",
            cacheDir = "/data/cache",
            secretKey = "secret",
            resourcesDir = "/data/no_backup/resources",
            locale = "zh-Hans",
        )
        assertEquals(1, withResources.getInt("protocol"))
        assertEquals("/data/files", withResources.getString("filesDir"))
        assertEquals("/data/cache", withResources.getString("cacheDir"))
        assertEquals("secret", withResources.getString("secretKey"))
        assertEquals("/data/no_backup/resources", withResources.getString("resourcesDir"))
        assertEquals("zh-Hans", withResources.getString("locale"))

        val withoutResources = AppState.buildStartConfigJson(
            filesDir = "/data/files",
            cacheDir = "/data/cache",
            secretKey = "secret",
            resourcesDir = null,
            locale = "en",
        )
        assertTrue(withoutResources.isNull("resourcesDir"))
        assertEquals("en", withoutResources.getString("locale"))
    }

    @Test
    fun syncLocaleIfNeededDispatchesOnlyAfterStartAndOnChange() {
        val sent = mutableListOf<String>()
        assertFalse(AppState.syncLocaleIfNeeded("zh-Hans") { sent += it })
        assertTrue(sent.isEmpty())

        AppState.setLocaleStateForTest(coreStarted = true, lastSyncedLocale = "en")
        assertFalse(AppState.syncLocaleIfNeeded("en") { sent += it })
        assertTrue(sent.isEmpty())

        assertTrue(AppState.syncLocaleIfNeeded("zh-Hans") { sent += it })
        assertEquals(listOf("zh-Hans"), sent)

        assertFalse(AppState.syncLocaleIfNeeded("zh-Hans") { sent += it })
        assertEquals(listOf("zh-Hans"), sent)
    }

    @Test
    fun setLocaleUpdatesSyncedLocaleAndRollsBackOnFailure() = runBlocking {
        AppState.setLocaleStateForTest(coreStarted = true, lastSyncedLocale = "en")
        val requests = mutableListOf<Pair<String, String>>()

        AppState.setLocale("zh-Hans") { cmd, args ->
            requests += cmd to args.getString("locale")
            JSONObject()
        }
        assertEquals(listOf("app.locale" to "zh-Hans"), requests)
        val dispatches = mutableListOf<String>()
        assertFalse(AppState.syncLocaleIfNeeded("zh-Hans") { dispatches += it })
        assertTrue(dispatches.isEmpty())

        var threw = false
        try {
            AppState.setLocale("en") { _, _ -> throw BridgeException("failed", "boom") }
        } catch (_: BridgeException) {
            threw = true
        }
        assertTrue(threw)
        assertTrue(AppState.syncLocaleIfNeeded("en") { dispatches += it })
        assertEquals(listOf("en"), dispatches)
    }

    @Test
    fun setLocaleKeepsTargetOnCancellationAndBlocksCompetingSyncWhileInFlight() = runBlocking {
        AppState.setLocaleStateForTest(coreStarted = true, lastSyncedLocale = "en")
        val entered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<JSONObject>()
        val inFlight = async {
            AppState.setLocale("zh-Hans") { _, _ ->
                entered.complete(Unit)
                gate.await()
            }
        }
        entered.await()
        val competing = mutableListOf<String>()
        assertFalse(AppState.syncLocaleIfNeeded("en") { competing += it })
        assertTrue(competing.isEmpty())

        gate.complete(JSONObject())
        inFlight.await()

        // Cancellation after dispatch must NOT roll back lastSyncedLocale.
        var cancelled = false
        try {
            AppState.setLocale("en") { _, _ -> throw CancellationException("left screen") }
        } catch (_: CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
        // Reconciling back to the actual Android locale ("zh-Hans") must dispatch.
        val reconciled = mutableListOf<String>()
        assertTrue(AppState.syncLocaleIfNeeded("zh-Hans") { reconciled += it })
        assertEquals(listOf("zh-Hans"), reconciled)
    }
}
