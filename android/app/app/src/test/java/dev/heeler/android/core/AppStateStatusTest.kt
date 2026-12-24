package dev.heeler.android.core

import dev.heeler.android.R
import dev.heeler.android.ui.HomeTab
import dev.heeler.android.ui.UiText
import dev.heeler.android.ui.fatalMessage
import dev.heeler.android.ui.labelRes
import dev.heeler.android.ui.readinessRes
import dev.heeler.android.ui.warningMessage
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
        AppState.setSyncedLocaleForTest(null)
    }
    @Test
    fun fatalReasonMapsToLocalizedResources() {
        assertEquals(
            UiText.Resource(R.string.fatal_secret_key_read_detail, listOf("permission denied")),
            fatalMessage(CoreFatalReason.SecretKeyRead("permission denied")),
        )
        assertEquals(
            UiText.Resource(R.string.fatal_secret_key_read),
            fatalMessage(CoreFatalReason.SecretKeyRead(null)),
        )
        assertEquals(
            UiText.Resource(R.string.fatal_secret_key_read),
            fatalMessage(CoreFatalReason.SecretKeyRead("   ")),
        )
        assertEquals(
            UiText.Resource(R.string.fatal_core_load_detail, listOf("dlopen failed")),
            fatalMessage(CoreFatalReason.CoreLoad("dlopen failed")),
        )
        assertEquals(
            UiText.Resource(R.string.fatal_core_load),
            fatalMessage(CoreFatalReason.CoreLoad(null)),
        )
        assertEquals(
            UiText.Resource(R.string.fatal_core_load),
            fatalMessage(CoreFatalReason.CoreLoad("   ")),
        )
        assertEquals(
            UiText.Resource(R.string.fatal_core_start, listOf(42)),
            fatalMessage(CoreFatalReason.CoreStart(42)),
        )
        assertEquals(
            UiText.Literal("bridge died"),
            fatalMessage(CoreFatalReason.BridgeMessage("bridge died")),
        )
    }

    @Test
    fun fatalEventStoresStructuredBridgeMessage() {
        AppState.onEvent("""{"type":"fatal","message":"socket init failed"}""")
        val state = AppState.core.value as CoreState.Fatal
        assertEquals(CoreFatalReason.BridgeMessage("socket init failed"), state.reason)
        assertEquals(UiText.Literal("socket init failed"), fatalMessage(state.reason))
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
    fun warningEventsStoreStructuredWarningsAndMapToResources() {
        AppState.onEvent("""{"type":"warning","code":"settingsNotPersisted"}""")
        val settingsWarning = AppState.warnings.value["settingsNotPersisted"]
        assertEquals(AppWarning(AppWarningCode.SettingsNotPersisted, null), settingsWarning)
        assertEquals(
            UiText.Resource(R.string.warning_settings_not_persisted),
            warningMessage(settingsWarning!!),
        )

        AppState.onEvent("""{"type":"warning","code":"customCode"}""")
        val customWarning = AppState.warnings.value["customCode"]
        assertEquals(AppWarning(AppWarningCode.Unknown("customCode"), null), customWarning)
        assertEquals(
            UiText.Resource(R.string.warning_unknown_problem, listOf("customCode")),
            warningMessage(customWarning!!),
        )
    }

    @Test
    fun warningEventPrefersNonBlankBridgeMessageAndNormalizesBlankOrNull() {
        AppState.onEvent("""{"type":"warning","code":"settingsNotPersisted","message":"Custom disk error"}""")
        val withMessage = AppState.warnings.value["settingsNotPersisted"]
        assertEquals(AppWarning(AppWarningCode.SettingsNotPersisted, "Custom disk error"), withMessage)
        assertEquals(UiText.Literal("Custom disk error"), warningMessage(withMessage!!))

        AppState.onEvent("""{"type":"warning","code":"settingsNotPersisted","message":""}""")
        val withBlank = AppState.warnings.value["settingsNotPersisted"]
        assertEquals(AppWarning(AppWarningCode.SettingsNotPersisted, null), withBlank)
        assertEquals(
            UiText.Resource(R.string.warning_settings_not_persisted),
            warningMessage(withBlank!!),
        )

        AppState.onEvent("""{"type":"warning","code":"settingsNotPersisted","message":null}""")
        val withNull = AppState.warnings.value["settingsNotPersisted"]
        assertEquals(AppWarning(AppWarningCode.SettingsNotPersisted, null), withNull)
        assertEquals(
            UiText.Resource(R.string.warning_settings_not_persisted),
            warningMessage(withNull!!),
        )
    }

    @Test
    fun homeTabAndHostGroupMapToStringResources() {
        assertEquals(R.string.tab_agents, HomeTab.AGENTS.titleRes)
        assertEquals(R.string.tab_terminals, HomeTab.TERMINALS.titleRes)
        assertEquals(R.string.tab_usage, HomeTab.USAGE.titleRes)
        assertEquals(R.string.tab_hosts, HomeTab.HOSTS.titleRes)

        assertEquals(R.string.host_group_cannot_connect, HostGroup.CANNOT_CONNECT.titleRes)
        assertEquals(R.string.host_group_trying, HostGroup.TRYING.titleRes)
        assertEquals(R.string.host_group_connected, HostGroup.CONNECTED.titleRes)
        assertEquals(R.string.host_group_not_connected, HostGroup.NOT_CONNECTED.titleRes)
    }

    @Test
    fun agentStatusAndMachineReadinessMapToStringResources() {
        assertEquals(R.string.agent_status_idle, AgentStatus.IDLE.labelRes())
        assertEquals(R.string.agent_status_working, AgentStatus.WORKING.labelRes())
        assertEquals(R.string.agent_status_blocked, AgentStatus.BLOCKED.labelRes())
        assertEquals(R.string.agent_status_done, AgentStatus.DONE.labelRes())
        assertEquals(R.string.agent_status_error, AgentStatus.ERROR.labelRes())
        assertEquals(null, AgentStatus.UNKNOWN.labelRes())

        fun machine(tone: Tone, keyIssue: HostKeyIssue? = null) = Machine(
            records = listOf(
                HostRecord(
                    hostId = "h1",
                    machine = "m1",
                    name = "Host",
                    displayName = "Host",
                    kind = "herdrCore",
                    sessionName = "main",
                    status = HostStatus(HostState.IDLE, null, null, keyIssue),
                ),
            ),
            name = "Host",
            icon = "server",
            group = HostGroup.CONNECTED,
            tone = tone,
            subtitle = null,
            isProblem = false,
            trailing = null,
            servers = emptyList(),
            chips = emptyList(),
            metrics = emptyList(),
        )

        assertEquals(R.string.host_status_connected, machine(Tone.CONNECTED).readinessRes())
        assertEquals(R.string.host_status_sync_issue, machine(Tone.WARNING).readinessRes())
        assertEquals(R.string.host_status_connecting, machine(Tone.PENDING).readinessRes())
        assertEquals(R.string.host_status_reconnecting, machine(Tone.RECONNECTING).readinessRes())
        assertEquals(R.string.host_status_cannot_connect, machine(Tone.UNAVAILABLE).readinessRes())
        assertEquals(
            R.string.host_status_host_key_changed,
            machine(Tone.UNAVAILABLE, HostKeyIssue("old", "new")).readinessRes(),
        )
        assertEquals(R.string.host_status_paused, machine(Tone.PAUSED).readinessRes())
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

        AppState.setSyncedLocaleForTest("en")
        assertFalse(AppState.syncLocaleIfNeeded("en") { sent += it })
        assertTrue(sent.isEmpty())

        assertTrue(AppState.syncLocaleIfNeeded("zh-Hans") { sent += it })
        assertEquals(listOf("zh-Hans"), sent)

        assertFalse(AppState.syncLocaleIfNeeded("zh-Hans") { sent += it })
        assertEquals(listOf("zh-Hans"), sent)
    }

    @Test
    fun setLocaleUpdatesSyncedLocaleAndRollsBackOnFailure() = runBlocking {
        AppState.setSyncedLocaleForTest("en")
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
        AppState.setSyncedLocaleForTest("en")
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
