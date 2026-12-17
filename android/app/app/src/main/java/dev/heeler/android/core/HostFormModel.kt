package dev.heeler.android.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

// Edit Host (BRIDGE.md, `hostForm`), its route pages, and the sheets a route
// page opens (`localNetwork`, `overlayPeers`): every word as Swift wrote it.
// Add Host shares the Authentication section and the route fields.

/** A text field's value and placeholder. */
data class FormField(val value: String, val placeholder: String)

data class Choice(val id: String, val title: String)

data class IconChoice(val icon: String, val title: String, val symbol: String)

data class HostFormHost(
    val header: String,
    val name: FormField,
    val iconTitle: String,
    val icon: String,
    val icons: List<IconChoice>,
    val user: FormField,
)

data class FormRouteRow(val route: String, val kind: String, val title: String, val subtitle: String, val valid: Boolean)

data class FormRoutes(
    val header: String,
    /** The header's Edit or Done, and what it says to TalkBack; null with one route. */
    val toggle: Pair<String, String>?,
    val editing: Boolean,
    val rows: List<FormRouteRow>,
    /** The swipe action's title, while a route may go. */
    val delete: String?,
    val addRoute: String?,
    val footer: String,
)

data class KeyLine(val line: String, val copy: String, val copied: String)

/** A key that could not be read: its red label, and Try Again or Replace (asking [confirmation] first). */
data class KeyProblem(val label: String, val action: String, val confirmation: Confirmation?)

data class FormAuth(
    val header: String,
    val method: String,
    val methods: List<Choice>,
    /** The password field's placeholder, with the Password method. */
    val password: String?,
    val key: KeyLine?,
    val keyProblem: KeyProblem?,
    val footer: String?,
)

/** HostRouteFields: one route's Address, Jump Host and Network sections. */
data class RouteFields(
    val networkLeads: Boolean,
    val addressHeader: String,
    val address: FormField,
    val port: FormField,
    val findLocal: String,
    val jumpHeader: String,
    val jumpAddress: FormField,
    val jumpPort: FormField?,
    val jumpUser: FormField?,
    val jumpFooter: String,
    val networkHeader: String,
    val networkTitle: String,
    /** "" for Direct. */
    val network: String,
    val networks: List<Choice>,
    /** "Choose from Tailnet…", or the chosen peer as [peerLabel] and [peerValue]; all null without a network. */
    val peerTitle: String?,
    val peerLabel: String?,
    val peerValue: String?,
    val addNetwork: String,
    val networkFooter: String,
)

data class RoutePage(
    val route: String,
    val title: String,
    val fields: RouteFields,
    val delete: String?,
    /** New Route's Save, enabled when [canSave]. */
    val save: String?,
    val canSave: Boolean,
)

data class FormAlert(val title: String, val message: String, val button: String)

data class HostForm(
    val title: String,
    val cancel: String,
    val save: String,
    val canSave: Boolean,
    val unsaved: Boolean,
    /** Changes when Swift filled a text field itself: the fields read their values again. */
    val fills: Int,
    val host: HostFormHost,
    val routes: FormRoutes,
    val auth: FormAuth,
    val pages: List<RoutePage>,
    val newRoute: RoutePage?,
    val alert: FormAlert?,
)

data class HostFormState(val hostId: String?, val form: HostForm?)

object HostForms {
    private val _state = MutableStateFlow(HostFormState(null, null))
    val state: StateFlow<HostFormState> = _state.asStateFlow()

    fun onSnapshot(event: JSONObject) {
        _state.value = HostFormState(event.str("hostId"), event.obj("form")?.let(::form))
    }

    fun field(o: JSONObject?) = FormField(o?.optString("value").orEmpty(), o?.optString("placeholder").orEmpty())

    private fun form(o: JSONObject): HostForm {
        val host = o.obj("host") ?: JSONObject()
        val icon = host.obj("icon") ?: JSONObject()
        val routes = o.obj("routes") ?: JSONObject()
        val auth = o.obj("auth") ?: JSONObject()
        return HostForm(
            title = o.optString("title"), cancel = o.optString("cancel"), save = o.optString("save"),
            canSave = o.optBoolean("canSave"), unsaved = o.optBoolean("unsaved"), fills = o.optInt("fills"),
            host = HostFormHost(
                host.optString("header"), field(host.obj("name")), icon.optString("title"), icon.optString("selected"),
                icon.optJSONArray("choices").items { IconChoice(it.optString("icon"), it.optString("title"), it.optString("symbol")) },
                field(host.obj("user")),
            ),
            routes = FormRoutes(
                header = routes.optString("header"),
                toggle = routes.obj("toggle")?.let { it.optString("title") to it.optString("label") },
                editing = routes.optBoolean("editing"),
                rows = routes.optJSONArray("rows").items {
                    FormRouteRow(it.optString("route"), it.optString("kind"), it.optString("title"), it.optString("subtitle"), it.optBoolean("valid"))
                },
                delete = routes.str("delete"), addRoute = routes.str("addRoute"), footer = routes.optString("footer"),
            ),
            auth = auth(auth),
            pages = o.optJSONArray("pages").items(::page),
            newRoute = o.obj("newRoute")?.let(::page),
            alert = o.obj("alert")?.let { FormAlert(it.optString("title"), it.optString("message"), it.optString("button")) },
        )
    }

    /** HostAuthenticationSection, as Edit Host and Add Host share it. */
    fun auth(o: JSONObject) = FormAuth(
        header = o.optString("header"), method = o.optString("method"),
        methods = o.optJSONArray("methods").items { Choice(it.optString("method"), it.optString("title")) },
        password = o.str("password"),
        key = o.obj("key")?.let { KeyLine(it.optString("line"), it.optString("copy"), it.optString("copied")) },
        keyProblem = o.obj("keyProblem")?.let { p ->
            KeyProblem(p.optString("label"), p.optString("action"), p.obj("confirmation")?.let(HostDetails::confirmation))
        },
        footer = o.str("footer"),
    )

    private fun page(o: JSONObject) = RoutePage(
        o.optString("route"), o.optString("title"), fields(o.obj("fields") ?: JSONObject()), o.str("delete"), o.str("save"),
        o.optBoolean("canSave"),
    )

    fun fields(o: JSONObject): RouteFields {
        val address = o.obj("address") ?: JSONObject()
        val jump = o.obj("jump") ?: JSONObject()
        val network = o.obj("network") ?: JSONObject()
        val peer = network.obj("peer")
        return RouteFields(
            networkLeads = o.optBoolean("networkLeads"),
            addressHeader = address.optString("header"), address = field(address.obj("address")), port = field(address.obj("port")),
            findLocal = address.optString("findLocal"),
            jumpHeader = jump.optString("header"), jumpAddress = field(jump.obj("address")),
            jumpPort = jump.obj("port")?.let(::field), jumpUser = jump.obj("user")?.let(::field), jumpFooter = jump.optString("footer"),
            networkHeader = network.optString("header"), networkTitle = network.optString("title"),
            network = network.optString("selected"),
            networks = network.optJSONArray("choices").items { Choice(it.optString("network"), it.optString("title")) },
            peerTitle = peer?.str("title"), peerLabel = peer?.str("label"), peerValue = peer?.str("value"),
            addNetwork = network.optString("addNetwork"), networkFooter = network.optString("footer"),
        )
    }
}

/** LocalMachinePickerView: the machines NsdManager found, or why it cannot search. */
data class LocalNetworkSheet(
    val title: String,
    val cancel: String,
    /** A search that failed for good, and its Try Again. */
    val searchError: Pair<String, String>?,
    val machines: List<Choice>,
    val placeholder: String?,
    val searching: Boolean,
    /** The machine being resolved, its row's spinner. */
    val resolving: String?,
    val footer: List<String>,
    val resolveError: String?,
)

object LocalNetworkSearch {
    private val _sheet = MutableStateFlow<LocalNetworkSheet?>(null)
    val sheet: StateFlow<LocalNetworkSheet?> = _sheet.asStateFlow()

    fun onSnapshot(event: JSONObject) {
        _sheet.value = event.obj("sheet")?.let { o ->
            val placeholder = o.obj("placeholder")
            LocalNetworkSheet(
                title = o.optString("title"), cancel = o.optString("cancel"),
                searchError = o.obj("searchError")?.let { it.optString("message") to it.optString("retry") },
                machines = o.optJSONArray("machines").items { Choice(it.optString("machine"), it.optString("name")) },
                placeholder = placeholder?.str("text"), searching = placeholder?.optBoolean("searching") == true,
                resolving = o.str("resolving"), footer = o.optJSONArray("footer").strings(), resolveError = o.str("resolveError"),
            )
        }
    }
}

data class PeerRow(
    val peer: String,
    val name: String,
    val address: String,
    val reachability: String?,
    /** Null when the network does not say. */
    val online: Boolean?,
    /** The Host tag, when a Host already reaches the peer. */
    val host: String?,
    val chosen: Boolean,
)

data class PeerStatus(
    val title: String,
    val value: String,
    val explanation: String?,
    val signInTitle: String?,
    val signInUrl: String?,
    val retry: String,
    val footer: String,
)

/** OverlayPeerPickerView, in its [phase]: loading, loaded, failed or cancelled. */
data class OverlayPeersSheet(
    val title: String,
    val cancel: String,
    val phase: String,
    val loading: Pair<String, String>?,
    val status: PeerStatus?,
    val stylesTitle: String?,
    val style: String,
    val styles: List<Choice>,
    val stylesFooter: String?,
    val header: String?,
    val search: String?,
    val empty: String?,
    val peers: List<PeerRow>,
)

object OverlayPeers {
    private val _sheet = MutableStateFlow<OverlayPeersSheet?>(null)
    val sheet: StateFlow<OverlayPeersSheet?> = _sheet.asStateFlow()

    fun onSnapshot(event: JSONObject) {
        _sheet.value = event.obj("sheet")?.let { o ->
            val styles = o.obj("styles")
            OverlayPeersSheet(
                title = o.optString("title"), cancel = o.optString("cancel"), phase = o.optString("phase"),
                loading = o.obj("loading")?.let { it.optString("text") to it.optString("stop") },
                status = o.obj("status")?.let { s ->
                    PeerStatus(
                        s.optString("title"), s.optString("value"), s.str("explanation"), s.obj("signIn")?.str("title"),
                        s.obj("signIn")?.str("url"), s.optString("retry"), s.optString("footer"),
                    )
                },
                stylesTitle = styles?.str("title"), style = styles?.optString("selected").orEmpty(),
                styles = styles?.optJSONArray("choices").items { Choice(it.optString("style"), it.optString("title")) },
                stylesFooter = styles?.str("footer"),
                header = o.str("header"), search = o.str("search"), empty = o.str("empty"),
                peers = o.optJSONArray("peers").items { p ->
                    PeerRow(
                        p.optString("peer"), p.optString("name"), p.optString("address"), p.str("reachability"),
                        if (p.isNull("online")) null else p.optBoolean("online"), p.str("host"), p.optBoolean("chosen"),
                    )
                },
            )
        }
    }
}
