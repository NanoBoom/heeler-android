package dev.heeler.android.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

// Host detail (BRIDGE.md, `hostDetail`): HostMachineDetailView section by
// section, every word as Swift wrote it.

data class HostServerRow(
    val id: String,
    val kind: String,
    val name: String,
    val title: String,
    val line: String?,
    val problem: Boolean,
    val newTag: String?,
    /** The Server's record while it is on: the row opens its page. */
    val hostId: String?,
    val on: Boolean,
    val busy: Boolean,
)

data class SetupGuideLink(val title: String, val backend: String, val platform: String)

data class MissingServerRow(val title: String, val note: String?, val guide: SetupGuideLink?)

data class LookFailure(
    val summary: String,
    val brief: String,
    val detail: String?,
    val details: String,
    val hideDetails: String,
    val signInTitle: String?,
    val signInUrl: String?,
)

data class HostServersSection(
    val header: String,
    val looking: Boolean,
    val actionTitle: String,
    /** The header's action stops the look (Cancel) rather than starting one (Scan Again). */
    val actionCancels: Boolean,
    val failure: LookFailure?,
    val placeholder: String?,
    val rows: List<HostServerRow>,
    val missing: List<MissingServerRow>,
    val addByName: String,
    val footer: String,
)

data class SavedMachineRow(
    val id: String,
    val title: String,
    val subtitle: String,
    /** added, blocked, add, or resolving while Add reads it */
    val state: String,
    val trailing: String?,
    val hostId: String?,
)

data class SavedMachinesSection(val header: String, val rows: List<SavedMachineRow>, val footer: String)

/** One route of a Host as Swift sends it, for Routes and the Host form. */
data class HostRoute(
    val id: String,
    /** direct, overlay or jumpHost */
    val kind: String,
    val address: String,
    val port: Int,
    val endpoint: String,
    val overlayNetworkId: String?,
    val jumpAddress: String?,
    val jumpPort: Int?,
    val jumpUsername: String?,
)

/** A capsule beside a route; [tint] is green or red. */
data class RouteTag(val text: String, val tint: String)

data class HostRouteRow(val route: HostRoute, val subtitle: String, val problem: Boolean, val tag: RouteTag?)

data class HostRoutesSection(
    val header: String,
    val dialing: Boolean,
    val actionTitle: String?,
    /** The header's action is Stop rather than Reconnect. */
    val actionStops: Boolean,
    val rows: List<HostRouteRow>,
    val footer: String?,
    val footerProblem: Boolean,
)

data class Confirmation(val title: String, val message: String, val button: String, val cancel: String)

data class KeyReplacement(
    val newKey: String,
    val key: String,
    val checkPrompt: String,
    val command: String,
    val copy: String,
    val copied: String,
    val trust: String,
    val footer: String,
    val confirmation: Confirmation,
)

/** Plugin & Helper (HostUpdatesSection): what Heeler installed on the Host; [updateAll] when more than one is ready. */
data class UpdatesSection(val header: String, val updateAll: String?, val rows: List<UpdateRow>, val footer: String)

data class AccountSection(
    val header: String,
    val rows: List<Pair<String, String>>,
    val copyDeviceKey: String?,
    val copied: String?,
    val deviceKey: String?,
)

data class ServerKindChoice(val kind: String, val title: String, val placeholder: String?)

data class AddByNameSheet(val title: String, val cancel: String, val turnOn: String, val kind: String, val kinds: List<ServerKindChoice>)

data class HostDetailPage(
    val title: String,
    /** A record of the Host now: what Edit opens and Remove names. */
    val recordId: String,
    val edit: String,
    val servers: HostServersSection,
    val savedMachines: SavedMachinesSection?,
    val routes: HostRoutesSection,
    val keyReplacement: KeyReplacement?,
    val updates: UpdatesSection?,
    val account: AccountSection,
    val remove: String,
    val removeConfirmation: Confirmation,
    val addByName: AddByNameSheet,
)

data class HostDetailAlert(val title: String, val message: String, val button: String)

data class HostTrustPrompt(val title: String, val message: String, val trust: String, val decline: String)

/** The open Host detail; [page] null once the Host is gone. */
data class HostDetailState(
    val hostId: String?,
    val page: HostDetailPage?,
    val trust: HostTrustPrompt?,
    val alert: HostDetailAlert?,
)

object HostDetails {
    private val _state = MutableStateFlow(HostDetailState(null, null, null, null))
    val state: StateFlow<HostDetailState> = _state.asStateFlow()

    fun onSnapshot(event: JSONObject) {
        _state.value = HostDetailState(
            hostId = event.str("hostId"),
            page = event.obj("page")?.let(::page),
            trust = trust(event.obj("trust")),
            alert = alert(event.obj("alert")),
        )
    }

    private fun page(o: JSONObject): HostDetailPage {
        val remove = o.obj("remove") ?: JSONObject()
        return HostDetailPage(
            title = o.optString("title"),
            recordId = o.optString("recordId"),
            edit = o.optString("edit"),
            servers = servers(o.obj("servers") ?: JSONObject()),
            savedMachines = o.obj("savedMachines")?.let { s ->
                SavedMachinesSection(
                    s.optString("header"),
                    s.optJSONArray("rows").items { r ->
                        SavedMachineRow(r.optString("id"), r.optString("title"), r.optString("subtitle"), r.optString("state"), r.str("trailing"), r.str("hostId"))
                    },
                    s.optString("footer"),
                )
            },
            routes = routes(o.obj("routes") ?: JSONObject()),
            keyReplacement = o.obj("keyReplacement")?.let(::keyReplacement),
            updates = o.obj("updates")?.let { u ->
                UpdatesSection(u.optString("header"), u.str("updateAll"), u.optJSONArray("rows").items(HostUpdates::row), u.optString("footer"))
            },
            account = (o.obj("account") ?: JSONObject()).let { a ->
                val key = a.obj("copyDeviceKey")
                AccountSection(
                    a.optString("header"),
                    a.optJSONArray("rows").items { it.optString("title") to it.optString("value") },
                    key?.str("title"), key?.str("copied"), key?.str("key"),
                )
            },
            remove = remove.optString("title"),
            removeConfirmation = confirmation(remove.obj("confirmation")),
            addByName = (o.obj("addByName") ?: JSONObject()).let { a ->
                AddByNameSheet(
                    a.optString("title"), a.optString("cancel"), a.optString("turnOn"), a.optString("kind"),
                    a.optJSONArray("kinds").items { ServerKindChoice(it.optString("kind"), it.optString("title"), it.str("placeholder")) },
                )
            },
        )
    }

    private fun servers(s: JSONObject): HostServersSection {
        val action = s.obj("action") ?: JSONObject()
        return HostServersSection(
            header = s.optString("header"),
            looking = s.optBoolean("looking"),
            actionTitle = action.optString("title"),
            actionCancels = action.optBoolean("cancels"),
            failure = s.obj("failure")?.let { f ->
                val signIn = f.obj("signIn")
                LookFailure(
                    f.optString("summary"), f.optString("brief"), f.str("detail"), f.optString("details"), f.optString("hideDetails"),
                    signIn?.str("title"), signIn?.str("url"),
                )
            },
            placeholder = s.str("placeholder"),
            rows = s.optJSONArray("rows").items { r ->
                HostServerRow(
                    r.optString("id"), r.optString("kind"), r.optString("name"), r.optString("title"), r.str("line"),
                    r.optBoolean("problem"), r.str("newTag"), r.str("hostId"), r.optBoolean("on"), r.optBoolean("busy"),
                )
            },
            missing = s.optJSONArray("missing").items { m ->
                MissingServerRow(
                    m.optString("title"), m.str("note"),
                    m.obj("guide")?.let { SetupGuideLink(it.optString("title"), it.optString("backend"), it.optString("platform")) },
                )
            },
            addByName = s.optString("addByName"),
            footer = s.optString("footer"),
        )
    }

    private fun routes(r: JSONObject): HostRoutesSection {
        val action = r.obj("action")
        val footer = r.obj("footer")
        return HostRoutesSection(
            header = r.optString("header"),
            dialing = r.optBoolean("dialing"),
            actionTitle = action?.str("title"),
            actionStops = action?.optBoolean("stops") == true,
            rows = r.optJSONArray("rows").items { row ->
                HostRouteRow(
                    route(row.obj("route") ?: JSONObject()), row.optString("subtitle"), row.optBoolean("problem"),
                    row.obj("tag")?.let { RouteTag(it.optString("text"), it.optString("tint")) },
                )
            },
            footer = footer?.str("text"),
            footerProblem = footer?.optBoolean("problem") == true,
        )
    }

    fun route(o: JSONObject): HostRoute {
        val jump = o.obj("jump")
        return HostRoute(
            o.optString("id"), o.optString("kind"), o.optString("address"), o.optInt("port", 22), o.optString("endpoint"),
            o.str("overlayNetworkId"), jump?.str("address"), jump?.optInt("port", 22), jump?.str("username"),
        )
    }

    fun keyReplacement(k: JSONObject) = KeyReplacement(
        k.optString("newKey"), k.optString("key"), k.optString("checkPrompt"), k.optString("command"),
        k.optString("copy"), k.optString("copied"), k.optString("trust"), k.optString("footer"),
        confirmation(k.obj("confirmation")),
    )

    fun trust(o: JSONObject?) = o?.let { HostTrustPrompt(it.optString("title"), it.optString("message"), it.optString("trust"), it.optString("decline")) }

    fun alert(o: JSONObject?) = o?.let { HostDetailAlert(it.optString("title"), it.optString("message"), it.optString("button")) }

    fun confirmation(o: JSONObject?) = Confirmation(
        o?.optString("title").orEmpty(), o?.optString("message").orEmpty(), o?.optString("button").orEmpty(), o?.optString("cancel").orEmpty(),
    )
}

// The Setup Guide (BRIDGE.md, `host.setupGuide`).

data class SetupGuideChoice(val id: String, val title: String)

/** A link or a command block under a step. */
data class SetupGuideItem(val linkTitle: String?, val url: String?, val command: String?)

data class SetupGuideStep(val number: Int, val title: String, val detail: String, val items: List<SetupGuideItem>)

data class SetupGuidePage(
    val backend: String,
    val platform: String,
    val title: String,
    val unsupportedTitle: String?,
    val unsupportedDetail: String?,
    val connected: String?,
    val steps: List<SetupGuideStep>,
    val addsManually: Boolean,
)

data class SetupGuide(
    val done: String,
    val backends: List<SetupGuideChoice>,
    val platforms: List<SetupGuideChoice>,
    val footer: String,
    val pages: List<SetupGuidePage>,
    val fullGuideTitle: String?,
    val fullGuideUrl: String?,
    val addManually: String?,
) {
    fun page(backend: String, platform: String) = pages.firstOrNull { it.backend == backend && it.platform == platform }

    companion object {
        fun parse(o: JSONObject): SetupGuide {
            val fullGuide = o.obj("fullGuide")
            return SetupGuide(
                done = o.optString("done"),
                backends = o.optJSONArray("backends").items { SetupGuideChoice(it.optString("id"), it.optString("title")) },
                platforms = o.optJSONArray("platforms").items { SetupGuideChoice(it.optString("id"), it.optString("title")) },
                footer = o.optString("footer"),
                pages = o.optJSONArray("pages").items { p ->
                    val unsupported = p.obj("unsupported")
                    SetupGuidePage(
                        p.optString("backend"), p.optString("platform"), p.optString("title"),
                        unsupported?.str("title"), unsupported?.str("detail"), p.str("connected"),
                        p.optJSONArray("steps").items { s ->
                            SetupGuideStep(
                                s.optInt("number"), s.optString("title"), s.optString("detail"),
                                s.optJSONArray("items").items { i ->
                                    val link = i.obj("link")
                                    SetupGuideItem(link?.str("title"), link?.str("url"), i.str("command"))
                                },
                            )
                        },
                        p.optBoolean("addsManually"),
                    )
                },
                fullGuideTitle = fullGuide?.str("title"),
                fullGuideUrl = fullGuide?.str("url"),
                addManually = o.str("addManually"),
            )
        }
    }
}
