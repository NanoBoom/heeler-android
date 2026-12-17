package dev.heeler.android.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

// The Server page (BRIDGE.md, `serverPage`): HostOnboardingView section by
// section, every word as Swift wrote it.

data class PluginNoticeAction(
    val title: String,
    /** install, enable or remove */
    val icon: String,
    val running: Boolean,
    val runningTitle: String,
    val failureMessage: String?,
    val failureDetail: String?,
)

/** What to run on the Host for the plugin (PluginNoticeSheet). */
data class PluginNotice(
    val title: String,
    val done: String,
    val message: String,
    /** warning or info */
    val tone: String,
    val commands: List<String>,
    val notes: List<String>,
    val action: PluginNoticeAction?,
    val runChecksTitle: String?,
    val runChecksFooter: String?,
    val runChecksEnabled: Boolean,
)

/** The Heeler Plugin row; [mark] is progress, update, warning or info, and the row opens [notice]. */
data class PluginRow(val title: String, val value: String, val mark: String?, val notice: PluginNotice?)

/** Where a paired herdr lives, the plugin row, and whether the Host Helper row shows. */
data class ServerIntegration(val rows: List<Pair<String, String>>, val plugin: PluginRow?, val hostHelper: Boolean)

data class PreflightRow(
    val title: String,
    /** passed, failed, blocked or pending */
    val status: String,
    val hint: String?,
)

data class PreflightSection(
    val header: String,
    val running: Boolean,
    val actionTitle: String,
    /** The header's action is Cancel Checks. */
    val actionCancels: Boolean,
    val actionEnabled: Boolean,
    val rows: List<PreflightRow>,
    val footer: String?,
)

/** A value row when [value] is set, else a line of text. */
data class RexRow(val text: String, val value: String?, val secondary: Boolean)

data class RexSection(val header: String, val rows: List<RexRow>)

data class StartButton(val title: String, val running: Boolean, val confirmation: Confirmation)

/** A core's or tmux's Start, or what to run instead, and the last Start's [note]. */
data class StartSection(val id: String, val button: StartButton?, val explanation: String?, val command: String?, val note: String?)

data class EnvironmentSection(val header: String, val rows: List<Pair<String, String>>, val footer: String)

data class HookLine(val added: Boolean, val text: String, val noNewline: String?)

data class HooksRoot(
    val id: String,
    val title: String,
    val path: String,
    /** busy, read, review or message */
    val state: String,
    val status: String?,
    val add: String?,
    val remove: String?,
    val changePath: String?,
    val lines: List<HookLine>,
    val folderPath: String?,
    val folderFiles: List<String>,
    val apply: String?,
    val cancel: String?,
    val message: String?,
    val ok: String?,
)

data class HooksSection(
    val header: String,
    val footer: String,
    val loading: Boolean,
    val failure: String?,
    val tryAgain: String,
    val roots: List<HooksRoot>,
    val accountsUnreadable: String?,
)

data class UsageRefreshNote(val title: String, val message: String, val note: String)

/** The Host's 30 days; without [cost] the figures are redacted while the first read runs. */
data class ServerUsageSummary(
    val caption: String,
    val cost: String?,
    val tokens: String?,
    val days: List<Int>,
    val first: String?,
    val today: String,
    val refreshing: String?,
    val failure: UsageRefreshNote?,
)

data class ServerUsageLimit(
    val title: String,
    val subtitle: String,
    val percent: Double?,
    val percentText: String?,
    val color: UsageColor,
    val loading: Boolean,
)

data class ServerUsageSection(
    val header: String,
    val summary: ServerUsageSummary?,
    val message: String?,
    val messageLoading: Boolean,
    val limit: ServerUsageLimit?,
    val open: String,
)

data class SessionRow(val name: String, val line: String, val selected: Boolean, val enabled: Boolean)

data class SessionsSection(val header: String, val rows: List<SessionRow>, val error: String?, val footer: String)

data class SignInSection(val title: String, val url: String, val footer: String)

data class ServerPage(
    val title: String,
    val syncIssue: String?,
    val keyReplacement: KeyReplacement?,
    val integration: ServerIntegration?,
    val preflight: PreflightSection,
    val rex: RexSection?,
    val start: List<StartSection>,
    val environment: EnvironmentSection?,
    val hooks: HooksSection?,
    val usage: ServerUsageSection?,
    val sessions: SessionsSection?,
    val signIn: SignInSection?,
)

/** The open Server page; [page] null once its Server is gone. */
data class ServerPageState(val hostId: String?, val page: ServerPage?, val trust: HostTrustPrompt?, val alert: HostDetailAlert?)

object ServerPages {
    private val _state = MutableStateFlow(ServerPageState(null, null, null, null))
    val state: StateFlow<ServerPageState> = _state.asStateFlow()

    fun onSnapshot(event: JSONObject) {
        _state.value = ServerPageState(
            hostId = event.str("hostId"),
            page = event.obj("page")?.let(::page),
            trust = HostDetails.trust(event.obj("trust")),
            alert = HostDetails.alert(event.obj("alert")),
        )
    }

    private fun page(o: JSONObject): ServerPage {
        val preflight = o.obj("preflight") ?: JSONObject()
        val action = preflight.obj("action") ?: JSONObject()
        return ServerPage(
            title = o.optString("title"),
            syncIssue = o.str("syncIssue"),
            keyReplacement = o.obj("keyReplacement")?.let(HostDetails::keyReplacement),
            integration = o.obj("integration")?.let { i ->
                ServerIntegration(
                    i.optJSONArray("rows").items { it.optString("title") to it.optString("value") },
                    i.obj("plugin")?.let(::plugin),
                    i.optBoolean("hostHelper"),
                )
            },
            preflight = PreflightSection(
                preflight.optString("header"), preflight.optBoolean("running"),
                action.optString("title"), action.optBoolean("cancels"), action.optBoolean("enabled", true),
                preflight.optJSONArray("rows").items { PreflightRow(it.optString("title"), it.optString("status"), it.str("hint")) },
                preflight.str("footer"),
            ),
            rex = o.obj("rex")?.let { r ->
                RexSection(r.optString("header"), r.optJSONArray("rows").items { RexRow(it.optString("text"), it.str("value"), it.optBoolean("secondary")) })
            },
            start = o.optJSONArray("start").items { s ->
                StartSection(
                    s.optString("id"),
                    s.obj("button")?.let { StartButton(it.optString("title"), it.optBoolean("running"), HostDetails.confirmation(it.obj("confirmation"))) },
                    s.str("explanation"), s.str("command"), s.str("note"),
                )
            },
            environment = o.obj("environment")?.let { e ->
                EnvironmentSection(e.optString("header"), e.optJSONArray("rows").items { it.optString("name") to it.optString("breaks") }, e.optString("footer"))
            },
            hooks = o.obj("hooks")?.let(::hooks),
            usage = o.obj("usage")?.let(::usage),
            sessions = o.obj("sessions")?.let { s ->
                SessionsSection(
                    s.optString("header"),
                    s.optJSONArray("rows").items { SessionRow(it.optString("name"), it.optString("line"), it.optBoolean("selected"), it.optBoolean("enabled")) },
                    s.str("error"), s.optString("footer"),
                )
            },
            signIn = o.obj("signIn")?.let { SignInSection(it.optString("title"), it.optString("url"), it.optString("footer")) },
        )
    }

    private fun plugin(p: JSONObject) = PluginRow(
        p.optString("title"), p.optString("value"), p.str("mark"),
        p.obj("notice")?.let { n ->
            val run = n.obj("runChecks")
            PluginNotice(
                n.optString("title"), n.optString("done"), n.optString("message"), n.optString("tone"),
                n.optJSONArray("commands").strings(), n.optJSONArray("notes").strings(),
                n.obj("action")?.let { a ->
                    val failure = a.obj("failure")
                    PluginNoticeAction(
                        a.optString("title"), a.optString("icon"), a.optBoolean("running"), a.optString("runningTitle"),
                        failure?.str("message"), failure?.str("detail"),
                    )
                },
                run?.str("title"), run?.str("footer"), run?.optBoolean("enabled", true) ?: true,
            )
        },
    )

    private fun hooks(h: JSONObject) = HooksSection(
        h.optString("header"), h.optString("footer"), h.optBoolean("loading"), h.str("failure"), h.optString("tryAgain"),
        h.optJSONArray("roots").items { r ->
            val change = r.obj("change")
            val folder = r.obj("folder")
            HooksRoot(
                r.optString("id"), r.optString("title"), r.optString("path"), r.optString("state"), r.str("status"),
                r.str("add"), r.str("remove"), change?.str("path"),
                change?.optJSONArray("lines").items { HookLine(it.optBoolean("added"), it.optString("text"), it.str("noNewline")) },
                folder?.str("path"), folder?.optJSONArray("files").strings(),
                r.str("apply"), r.str("cancel"), r.str("message"), r.str("ok"),
            )
        },
        h.str("accountsUnreadable"),
    )

    private fun usage(u: JSONObject): ServerUsageSection {
        val message = u.obj("message")
        return ServerUsageSection(
            header = u.optString("header"),
            summary = u.obj("summary")?.let { s ->
                val days = s.optJSONArray("days")
                ServerUsageSummary(
                    s.optString("caption"), s.str("cost"), s.str("tokens"),
                    List(days?.length() ?: 0) { days!!.optInt(it) },
                    s.str("first"), s.optString("today"), s.str("refreshing"),
                    s.obj("failure")?.let { UsageRefreshNote(it.optString("title"), it.optString("message"), it.optString("note")) },
                )
            },
            message = message?.str("text"),
            messageLoading = message?.optBoolean("loading") == true,
            limit = u.obj("limit")?.let { l ->
                ServerUsageLimit(
                    l.optString("title"), l.optString("subtitle"), if (l.isNull("percent")) null else l.optDouble("percent"),
                    l.str("percentText"), ParseUsage.color(l.obj("color")), l.optBoolean("loading"),
                )
            },
            open = u.optString("open"),
        )
    }
}
