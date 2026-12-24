package dev.heeler.android.core

import android.content.Context
import android.system.Os
import android.util.Log
import dev.heeler.android.BuildConfig
import dev.heeler.android.chat.ChatSnapshotDecoderPipeline
import dev.heeler.android.chat.ChatStreamState
import dev.heeler.android.chat.PerChatStreamReducer
import dev.heeler.android.chat.StreamingMarkdownParser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

sealed interface CoreFatalReason {
    data class SecretKeyRead(val detail: String?) : CoreFatalReason
    data class CoreLoad(val detail: String?) : CoreFatalReason
    data class CoreStart(val code: Int) : CoreFatalReason
    data class BridgeMessage(val message: String) : CoreFatalReason
}

sealed interface CoreState {
    data object Starting : CoreState
    data class Ready(val devicePublicKey: String) : CoreState
    data class Fatal(val reason: CoreFatalReason) : CoreState
}

sealed interface AppWarningCode {
    data object SettingsNotPersisted : AppWarningCode
    data class Unknown(val rawCode: String) : AppWarningCode

    companion object {
        fun fromRaw(code: String): AppWarningCode = when (code) {
            "settingsNotPersisted" -> SettingsNotPersisted
            else -> Unknown(code)
        }
    }
}

data class AppWarning(
    val code: AppWarningCode,
    val bridgeMessage: String? = null,
)

/** A reply with `ok: false` (BRIDGE.md, "Wire format"). */
class BridgeException(val code: String, override val message: String) : Exception(message)

/**
 * The app's one view of the core: it starts the core, turns every snapshot
 * into a [StateFlow], pairs replies with their commands, and routes terminal
 * output to the open terminal views. Everything here runs on the main thread,
 * where the core calls back.
 */
object AppState : HeelerListener {
    private const val TAG = "HeelerApp"

    private val _core = MutableStateFlow<CoreState>(CoreState.Starting)
    val core: StateFlow<CoreState> = _core.asStateFlow()
    private val _hosts = MutableStateFlow<List<HostRecord>>(emptyList())
    val hosts: StateFlow<List<HostRecord>> = _hosts.asStateFlow()
    private val _machines = MutableStateFlow<List<Machine>>(emptyList())
    /** The Hosts as the Hosts list shows them, one per machine. */
    val machines: StateFlow<List<Machine>> = _machines.asStateFlow()
    private val _hostSort = MutableStateFlow<HostSort?>(null)
    /** Sort Hosts, while the list offers it. */
    val hostSort: StateFlow<HostSort?> = _hostSort.asStateFlow()
    private val _console = MutableStateFlow<List<ConsoleHost>>(emptyList())
    val console: StateFlow<List<ConsoleHost>> = _console.asStateFlow()
    private val _terminalWorkspaces = MutableStateFlow<List<TerminalWorkspace>>(emptyList())
    /** The Terminals list's workspace cards, named as on iOS. */
    val terminalWorkspaces: StateFlow<List<TerminalWorkspace>> = _terminalWorkspaces.asStateFlow()
    private val _switcher = MutableStateFlow<List<SwitcherChip>>(emptyList())
    /** The agent switcher's chips, in the Console's order. */
    val switcher: StateFlow<List<SwitcherChip>> = _switcher.asStateFlow()
    private val _agentList = MutableStateFlow<AgentList?>(null)
    /** The Agents list's rows in iOS's order, mode and filters. */
    val agentList: StateFlow<AgentList?> = _agentList.asStateFlow()
    private val _terminalList = MutableStateFlow<TerminalList?>(null)
    /** The Terminals list's rows in iOS's order and mode. */
    val terminalList: StateFlow<TerminalList?> = _terminalList.asStateFlow()
    private val _newTerminal = MutableStateFlow<NewTerminalForm?>(null)
    val newTerminal: StateFlow<NewTerminalForm?> = _newTerminal.asStateFlow()
    private val _newAgent = MutableStateFlow<NewAgentForm?>(null)
    val newAgent: StateFlow<NewAgentForm?> = _newAgent.asStateFlow()
    private val _terminals = MutableStateFlow<Map<Int, TerminalState>>(emptyMap())
    val terminals: StateFlow<Map<Int, TerminalState>> = _terminals.asStateFlow()
    private val _chats = MutableStateFlow<Map<Int, ChatState>>(emptyMap())
    val chats: StateFlow<Map<Int, ChatState>> = _chats.asStateFlow()
    private val streamReducer = PerChatStreamReducer()
    /** Per-chat live streaming draft & handoff state merged with `"chat"` snapshots. */
    val chatStreams: StateFlow<Map<Int, ChatStreamState>> = streamReducer.streams
    /** Enriches decoded `ChatState` with off-main-thread Markdown AST blocks. */
    internal var chatMarkdownEnricher: (ChatState) -> ChatState = StreamingMarkdownParser::enrich
    private val chatDecoder = ChatSnapshotDecoderPipeline(
        decode = { rawJson -> chatMarkdownEnricher(Parse.chat(JSONObject(rawJson))) },
        onDecoded = { state ->
            streamReducer.onSnapshotCommitted(state.chat, state.rows.mapTo(mutableSetOf()) { it.id })
            _chats.update { it + (state.chat to state) }
        },
    )
    private val _usage = MutableStateFlow<UsageState?>(null)
    /** The Usage tab, as the core writes it (BRIDGE.md, "Usage"). */
    val usage: StateFlow<UsageState?> = _usage.asStateFlow()
    /** `warning` events not yet dismissed, one per code. */
    private val _warnings = MutableStateFlow<Map<String, AppWarning>>(emptyMap())
    val warnings: StateFlow<Map<String, AppWarning>> = _warnings.asStateFlow()

    private val nextId = AtomicInteger(1)
    private val pending = mutableMapOf<Int, CompletableDeferred<JSONObject>>()
    private val sinks = mutableMapOf<Int, (ByteArray) -> Unit>()
    /** Output that came before its view was bound, kept until it is. */
    private val early = mutableMapOf<Int, MutableList<ByteArray>>()
    private var started = false
    /** Effective locale last synced to the core; null until [HeelerCore.start] succeeds. */
    @Volatile
    private var lastSyncedLocale: String? = null
    private val localeSwitchInFlight = AtomicInteger(0)

    internal fun buildStartConfigJson(
        filesDir: String,
        cacheDir: String,
        secretKey: String,
        resourcesDir: String?,
        locale: String,
    ): JSONObject = JSONObject()
        .put("protocol", 1)
        .put("filesDir", filesDir)
        .put("cacheDir", cacheDir)
        .put("secretKey", secretKey)
        .put("resourcesDir", resourcesDir ?: JSONObject.NULL)
        .put("locale", locale)

    /** Starts the core. Main thread, once per process. */
    fun start(context: Context) {
        if (started) return
        started = true
        // BRIDGE.md "Start": CoreFoundation reads these once, when libheelerandroid.so
        // loads, so they go into the environment before HeelerCore is first touched.
        // The Host catalog does not depend on them; Swift saves its settings itself.
        val tmp = File(context.cacheDir, "tmp")
        val directories = mapOf(
            "XDG_CONFIG_HOME" to File(context.filesDir, "config"),
            "XDG_DATA_HOME" to File(context.filesDir, "data"),
            "XDG_CACHE_HOME" to context.cacheDir,
            "TMPDIR" to tmp,
        )
        for ((name, directory) in directories) {
            directory.mkdirs()
            Os.setenv(name, directory.absolutePath, true)
        }
        // Android keeps the device's zone and language in system properties,
        // which Swift does not read: without these it guesses a zone from
        // the abbreviation ("CST") and formats in en_001.
        Os.setenv("TZ", java.util.TimeZone.getDefault().id, true)
        val effectiveLocale = AppLocale.effectiveLanguageTag(context)
        Os.setenv("LANG", AppLocale.toPosixLangEnv(effectiveLocale), true)
        val config = try {
            val resourcesDir = runCatching { AppResources.extractResources(context) }
                .onFailure { Log.e(TAG, "resources", it) }
                .getOrNull()
            buildStartConfigJson(
                filesDir = context.filesDir.absolutePath,
                cacheDir = context.cacheDir.absolutePath,
                secretKey = SecretKeyFile.load(context.filesDir),
                resourcesDir = resourcesDir,
                locale = effectiveLocale,
            )
        } catch (error: Exception) {
            Log.e(TAG, "secret key", error)
            _core.value = CoreState.Fatal(CoreFatalReason.SecretKeyRead(error.message))
            return
        }
        val code = try {
            HeelerCore.start(config.toString(), this)
        } catch (error: Throwable) {
            Log.e(TAG, "start", error)
            _core.value = CoreState.Fatal(CoreFatalReason.CoreLoad(error.message))
            return
        }
        if (code != 0) {
            _core.value = CoreState.Fatal(CoreFatalReason.CoreStart(code))
            return
        }
        lastSyncedLocale = effectiveLocale
        NetworkMonitor(context) { send("network.path", it) }.start()
        Bonjour.install(context)
    }

    /** Sends `app.locale` when the effective locale changed since the last sync. */
    fun syncLocaleIfNeeded(context: Context) {
        if (lastSyncedLocale == null) return
        val effective = AppLocale.effectiveLanguageTag(context)
        syncLocaleIfNeeded(effective) { locale ->
            send("app.locale", JSONObject().put("locale", locale))
        }
    }

    internal fun syncLocaleIfNeeded(effectiveLocale: String, dispatch: (String) -> Unit): Boolean {
        val synced = lastSyncedLocale ?: return false
        if (localeSwitchInFlight.get() > 0 || effectiveLocale == synced) return false
        lastSyncedLocale = effectiveLocale
        dispatch(effectiveLocale)
        return true
    }

    /** Requests a live locale switch in Swift without tearing down SSH/terminal sessions. */
    suspend fun setLocale(localeTag: String) {
        setLocale(localeTag, ::request)
    }

    internal suspend fun setLocale(
        localeTag: String,
        requester: suspend (String, JSONObject) -> JSONObject,
    ) {
        val previous = lastSyncedLocale ?: return
        localeSwitchInFlight.incrementAndGet()
        lastSyncedLocale = localeTag
        try {
            requester("app.locale", JSONObject().put("locale", localeTag))
        } catch (error: kotlinx.coroutines.CancellationException) {
            // Once dispatched, Swift may already have processed app.locale;
            // keep lastSyncedLocale so a later syncLocaleIfNeeded reconciles it.
            throw error
        } catch (error: Throwable) {
            lastSyncedLocale = previous
            throw error
        } finally {
            localeSwitchInFlight.decrementAndGet()
        }
    }

    internal fun setSyncedLocaleForTest(locale: String?) {
        lastSyncedLocale = locale
        localeSwitchInFlight.set(0)
    }

    /** Sends a command and waits for its reply's `result`; throws [BridgeException] on `ok: false`. */
    suspend fun request(cmd: String, args: JSONObject = JSONObject()): JSONObject {
        val id = nextId.getAndIncrement()
        val reply = CompletableDeferred<JSONObject>()
        synchronized(pending) { pending[id] = reply }
        HeelerCore.send(JSONObject(args.toString()).put("cmd", cmd).put("id", id).toString())
        val body = reply.await()
        if (body.optBoolean("ok")) return body.optJSONObject("result") ?: JSONObject()
        val error = body.optJSONObject("error")
        throw BridgeException(error?.optString("code") ?: "failed", error?.optString("message") ?: "unknown error")
    }

    /** Sends a command without an id: no reply, even on failure. */
    fun send(cmd: String, args: JSONObject = JSONObject()) {
        HeelerCore.send(JSONObject(args.toString()).put("cmd", cmd).toString())
    }

    /** Routes terminal [terminal]'s output to [sink], starting with what already came. */
    fun bindTerminal(terminal: Int, sink: (ByteArray) -> Unit) {
        sinks[terminal] = sink
        early.remove(terminal)?.forEach(sink)
    }

    fun unbindTerminal(terminal: Int) {
        sinks.remove(terminal)
        early.remove(terminal)
    }

    override fun onTerminalOutput(terminal: Int, bytes: ByteArray) {
        val sink = sinks[terminal]
        if (sink != null) {
            sink(bytes)
            return
        }
        val queue = early.getOrPut(terminal) { mutableListOf() }
        if (queue.sumOf { it.size } < 4 shl 20) queue.add(bytes)
    }

    private val chatIdRegex = Regex(""""chat"\s*:\s*(\d+)""")

    override fun onChatDelta(chat: Int, bytes: ByteArray) {
        val delta = PerChatStreamReducer.decodeDelta(bytes) ?: return
        streamReducer.applyDelta(chat, delta)
    }

    /** Detects top-level `"chat"` events without allocating a full `JSONObject` tree on the main thread. */
    private fun extractChatEventId(json: String): Int? {
        val isChat = json.endsWith(""","type":"chat"}""") ||
            json.startsWith("""{"type":"chat",""") ||
            json.startsWith("""{"type": "chat",""")
        if (!isChat) return null
        val match = chatIdRegex.find(json.take(512)) ?: chatIdRegex.find(json)
        return match?.groupValues?.get(1)?.toIntOrNull()
    }

    override fun onEvent(json: String) {
        if (BuildConfig.DEBUG) Log.d(TAG, json.take(400))
        // Fast path: only large `"chat"` snapshots go through per-chat conflated
        // background decoding; every other event stays synchronous on the main thread.
        extractChatEventId(json)?.let { chatId ->
            chatDecoder.submit(chatId, json)
            return
        }
        val event = JSONObject(json)
        when (event.optString("type")) {
            "reply" -> synchronized(pending) { pending.remove(event.optInt("id")) }?.complete(event)
            "ready" -> _core.value = CoreState.Ready(event.optString("devicePublicKey"))
            "fatal" -> _core.value = CoreState.Fatal(CoreFatalReason.BridgeMessage(event.optString("message")))
            "hosts" -> {
                val records = event.optJSONArray("hosts").items(Parse::host)
                val byId = records.associateBy { it.hostId }
                _hosts.value = records
                _machines.value = event.optJSONArray("machines").items { Parse.machine(it, byId) }.filterNotNull()
                _hostSort.value = event.obj("sort")?.let { sort ->
                    HostSort(sort.optString("order"), sort.optJSONArray("orders").items { it.optString("order") to it.optString("title") })
                }
            }
            "onboarding" -> NewHosts.onSnapshot(event)
            "console" -> {
                _console.value = event.optJSONArray("hosts").items(Parse::consoleHost)
                _terminalWorkspaces.value = event.optJSONArray("terminalWorkspaces").items(Parse::terminalWorkspace)
                _switcher.value = event.optJSONArray("switcher").items(Parse::switcherChip)
            }
            "agentList" -> _agentList.value = Parse.agentList(event)
            "newAgent" -> _newAgent.value = Parse.newAgent(event)
            "terminalList" -> _terminalList.value = Parse.terminalList(event)
            "newTerminal" -> _newTerminal.value = Parse.newTerminal(event)
            "terminal" -> Parse.terminal(event).let { state ->
                _terminals.update { if (state.status == TerminalStatus.CLOSED) it - state.terminal else it + (state.terminal to state) }
            }
            "chat" -> {
                val state = chatMarkdownEnricher(Parse.chat(event))
                streamReducer.onSnapshotCommitted(state.chat, state.rows.mapTo(mutableSetOf()) { it.id })
                _chats.update { it + (state.chat to state) }
            }
            "overlays" -> Overlays.onSnapshot(event)
            "hostHelper" -> HostHelpers.onSnapshot(event)
            "hostDetail" -> HostDetails.onSnapshot(event)
            "serverPage" -> ServerPages.onSnapshot(event)
            "hostUpdates" -> HostUpdates.onSnapshot(event)
            "hostForm" -> HostForms.onSnapshot(event)
            "localNetwork" -> LocalNetworkSearch.onSnapshot(event)
            "overlayPeers" -> OverlayPeers.onSnapshot(event)
            "bonjour" -> Bonjour.onSearch(event.optBoolean("searching"))
            "bonjourResolve" -> Bonjour.resolve(event)
            "usage" -> _usage.value = ParseUsage.state(event)
            "warning" -> {
                val code = event.optString("code")
                val message = event.str("message")?.takeIf { it.isNotBlank() }
                _warnings.update { it + (code to AppWarning(AppWarningCode.fromRaw(code), message)) }
            }
            else -> Log.i(TAG, "ignored event ${event.optString("type")}")
        }
    }

    fun dismissWarning(code: String) = _warnings.update { it - code }

    /** Consumes a committed handoff once the UI typewriter engine adopts its offset. */
    fun consumeCommittedHandoff(chat: Int, targetRowId: String) {
        streamReducer.consumeCommittedHandoff(chat, targetRowId)
    }

    /** Forgets a chat's last snapshot once its screen closed it. */
    fun forgetChat(chat: Int) {
        chatDecoder.forget(chat)
        streamReducer.forgetChat(chat)
        _chats.update { it - chat }
    }
}
