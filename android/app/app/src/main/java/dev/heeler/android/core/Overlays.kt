package dev.heeler.android.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/** One machine of a tailnet, as the network's detail lists it (BRIDGE.md, `overlays`). */
data class OverlayMachine(
    val id: String,
    val name: String,
    val addresses: List<String>,
    val online: Boolean?,
    /** "Offline", "Direct" or "Relayed"; null while the path is idle. */
    val reachability: String?,
    /** The Host that already reaches this machine through the network. */
    val hostId: String?,
)

/** A Tailscale network the app joins itself, with the wording iOS shows for it. */
data class OverlayNetwork(
    val networkId: String,
    val name: String,
    val displayName: String,
    val hostname: String,
    val controlURL: String?,
    val hasAuthKey: Boolean,
    /** stopped, starting, needsLogin, waiting, online or failed. */
    val state: String,
    val signInURL: String?,
    val addresses: List<String>,
    val deviceName: String?,
    val nodeId: String?,
    /** signIn, connecting, signingOut or toggle. */
    val control: String,
    val isOn: Boolean,
    val title: String,
    val subtitle: String?,
    val rowSummary: String,
    /** An SF Symbol name for the status badge. */
    val symbol: String,
    /** ok, attention, failed, idle or busy. */
    val tone: String,
    val footer: String?,
    val awaitingApproval: Boolean,
    val signedOut: Boolean,
    val machines: List<OverlayMachine>,
) {
    val isOnline get() = state == "online"
}

/** The `overlays` snapshot as a [StateFlow]; AppState hands it the events. */
object Overlays {
    private val _networks = MutableStateFlow<List<OverlayNetwork>>(emptyList())
    val networks: StateFlow<List<OverlayNetwork>> = _networks.asStateFlow()

    fun onSnapshot(event: JSONObject) {
        _networks.value = event.optJSONArray("networks").items(::network)
    }

    private fun network(o: JSONObject) = OverlayNetwork(
        networkId = o.getString("networkId"),
        name = o.optString("name"),
        displayName = o.optString("displayName"),
        hostname = o.optString("hostname"),
        controlURL = o.str("controlURL"),
        hasAuthKey = o.optBoolean("hasAuthKey"),
        state = o.optString("state"),
        signInURL = o.str("signInURL"),
        addresses = o.optJSONArray("addresses").strings(),
        deviceName = o.str("deviceName"),
        nodeId = o.str("nodeId"),
        control = o.optString("control"),
        isOn = o.optBoolean("isOn"),
        title = o.optString("title"),
        subtitle = o.str("subtitle"),
        rowSummary = o.optString("rowSummary"),
        symbol = o.optString("symbol"),
        tone = o.optString("tone"),
        footer = o.str("footer"),
        awaitingApproval = o.optBoolean("awaitingApproval"),
        signedOut = o.optBoolean("signedOut"),
        machines = o.optJSONArray("machines").items {
            OverlayMachine(
                it.optString("id"), it.optString("name"), it.optJSONArray("addresses").strings(),
                if (it.isNull("online")) null else it.optBoolean("online"), it.str("reachability"), it.str("hostId"),
            )
        },
    )
}
