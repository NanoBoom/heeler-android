package dev.heeler.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.heeler.android.core.AppState
import dev.heeler.android.core.LocalNetworkSearch
import dev.heeler.android.core.OverlayPeers
import dev.heeler.android.core.PeerRow
import dev.heeler.android.core.RouteFields
import org.json.JSONObject

// HostRouteFields: one route's Address, Jump Host and Network, as Edit
// Host's route pages and Add Host's More Options draw them, and the sheets
// they open (Find on Local Network, Choose from Tailnet…, Add Overlay
// Network…). Every word comes from Swift.

/** A route's 30 pt tile: its kind's glyph on a wash of its tint (HostRouteKind). */
@Composable
fun RouteKindTile(kind: String) {
    val ios = LocalIos.current
    val (glyph, tint) = when (kind) {
        "overlay" -> Glyphs.Point3ConnectedTrianglepathDotted to ios.indigo
        "jumpHost" -> Glyphs.ArrowTriangleBranch to ios.orange
        else -> Glyphs.Wifi to ios.accent
    }
    Box(Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(tint.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
        Icon(glyph, null, Modifier.size(17.dp), tint = tint)
    }
}

/**
 * The route's sections. Text fields keep what is typed and send each change
 * through [onSet] (`address`, `port`, `jumpAddress`, `jumpPort`, `jumpUser`,
 * `network`); they read Swift's values again when [fills] changes.
 */
@Composable
fun RouteFieldsSections(
    route: String,
    fields: RouteFields,
    fills: Int,
    onSet: (field: String, value: String) -> Unit,
    onFindLocal: () -> Unit,
    onChoosePeer: () -> Unit,
    onAddNetwork: () -> Unit,
) {
    var address by remember(route, fills) { mutableStateOf(fields.address.value) }
    var port by remember(route, fills) { mutableStateOf(fields.port.value) }
    var jumpAddress by remember(route, fills) { mutableStateOf(fields.jumpAddress.value) }
    // The Jump Host's port and user show up with its address, with Swift's values.
    val usesJump = fields.jumpPort != null
    var jumpPort by remember(route, fills, usesJump) { mutableStateOf(fields.jumpPort?.value.orEmpty()) }
    var jumpUser by remember(route, fills, usesJump) { mutableStateOf(fields.jumpUser?.value.orEmpty()) }
    val network: @Composable () -> Unit = {
        IosSection(fields.networkHeader, fields.networkFooter) {
            pickerRow(fields.networkTitle, fields.networks.map { it.id to it.title }, fields.network, tag = "route.network", secondary = true) {
                onSet("network", it)
            }
            fields.peerTitle?.let { buttonRow(it, tag = "route.peer", onClick = onChoosePeer) }
            fields.peerLabel?.let { label ->
                row {
                    val ios = LocalIos.current
                    IosRowFrame(onClick = onChoosePeer, tag = "route.peer") {
                        Text(label, style = IosType.body, color = ios.label, modifier = Modifier.weight(1f))
                        Text(fields.peerValue.orEmpty(), style = IosType.body, color = ios.secondaryLabel, modifier = Modifier.padding(end = 6.dp))
                        IosChevron()
                    }
                }
            }
            buttonRow(fields.addNetwork, icon = Glyphs.Plus, tag = "route.addNetwork", onClick = onAddNetwork)
        }
    }
    if (fields.networkLeads) network()
    IosSection(fields.addressHeader) {
        textFieldRow(address, { address = it; onSet("address", it) }, fields.address.placeholder, tag = "route.address", keyboardType = KeyboardType.Uri)
        textFieldRow(port, { port = it; onSet("port", it) }, fields.port.placeholder, tag = "route.port", keyboardType = KeyboardType.Number)
        buttonRow(fields.findLocal, icon = Glyphs.Wifi, tag = "route.findLocal", onClick = onFindLocal)
    }
    IosSection(fields.jumpHeader, fields.jumpFooter) {
        textFieldRow(
            jumpAddress, { jumpAddress = it; onSet("jumpAddress", it) }, fields.jumpAddress.placeholder,
            tag = "route.jumpAddress", keyboardType = KeyboardType.Uri,
        )
        fields.jumpPort?.let {
            textFieldRow(jumpPort, { jumpPort = it; onSet("jumpPort", it) }, it.placeholder, tag = "route.jumpPort", keyboardType = KeyboardType.Number)
        }
        fields.jumpUser?.let { textFieldRow(jumpUser, { jumpUser = it; onSet("jumpUser", it) }, it.placeholder, tag = "route.jumpUser") }
    }
    if (!fields.networkLeads) network()
}

/** Find on Local Network (LocalMachinePickerView), while Swift has it open: `_ssh._tcp` machines; a pick fills the route and closes it. */
@Composable
fun LocalNetworkSheetView() {
    val ios = LocalIos.current
    val sheet = LocalNetworkSearch.sheet.collectAsState().value ?: return
    fun close() = AppState.send("localNetwork.close")
    IosSheet(sheet.title, ::close, leading = { GlassTextButton(sheet.cancel, tag = "localNetwork.cancel", onClick = ::close) }) {
        val error = sheet.searchError
        if (error != null) {
            IosSection {
                row { IosRowFrame { Text(error.first, style = IosType.body, color = ios.secondaryLabel) } }
                buttonRow(error.second, icon = Glyphs.ArrowClockwise, tag = "localNetwork.retry") { AppState.send("localNetwork.retry") }
            }
        } else {
            // A List's first section starts further down than a Form's.
            IosSection(
                modifier = Modifier.padding(top = 18.dp),
                footerContent = { sheet.footer.forEach { Text(it, style = IosType.footnote, color = ios.secondaryLabel) } },
            ) {
                sheet.placeholder?.let { placeholder ->
                    row {
                        IosRowFrame {
                            if (sheet.searching) {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = ios.secondaryLabel)
                                Spacer(Modifier.width(10.dp))
                            }
                            Text(placeholder, style = IosType.body, color = ios.secondaryLabel)
                        }
                    }
                }
                sheet.machines.forEach { machine ->
                    row {
                        IosRowFrame(
                            onClick = { AppState.send("localNetwork.pick", JSONObject().put("machine", machine.id)) },
                            enabled = sheet.resolving == null, tag = "localNetwork.machine",
                        ) {
                            Text(machine.title, style = IosType.body, color = ios.label, modifier = Modifier.weight(1f))
                            if (sheet.resolving == machine.id) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = ios.secondaryLabel)
                        }
                    }
                }
            }
        }
        sheet.resolveError?.let { message ->
            IosSection { row { IosRowFrame { Text(message, style = IosType.body, color = ios.errorInk) } } }
        }
    }
}

/** Choose from Tailnet… (OverlayPeerPickerView), while Swift has it open: the network's peers once it is online; a pick fills the first hop. */
@Composable
fun OverlayPeerPickerSheetView() {
    val ios = LocalIos.current
    val uri = LocalUriHandler.current
    val sheet = OverlayPeers.sheet.collectAsState().value ?: return
    var query by remember { mutableStateOf("") }
    fun close() = AppState.send("overlayPeers.close")
    IosSheet(sheet.title, ::close, leading = { GlassTextButton(sheet.cancel, tag = "overlayPeers.cancel", onClick = ::close) }) {
        when (sheet.phase) {
            "loading" -> sheet.loading?.let { (text, stop) ->
                Column(
                    Modifier.fillMaxWidth().padding(top = 180.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = ios.secondaryLabel)
                    Text(text, style = IosType.body, color = ios.secondaryLabel)
                    Text(
                        stop, style = IosType.body, color = ios.accent,
                        modifier = Modifier.clip(CircleShape).background(ios.tertiaryFill).clickable { AppState.send("overlayPeers.stop") }
                            .padding(horizontal = 14.dp, vertical = 7.dp).testTag("overlayPeers.stop"),
                    )
                }
            }
            "loaded" -> {
                sheet.search?.let { SearchField(query, { query = it; AppState.send("overlayPeers.query", JSONObject().put("query", it)) }, it) }
                IosSection(footer = sheet.stylesFooter) {
                    row {
                        Box(Modifier.padding(horizontal = 20.dp, vertical = 10.dp)) {
                            IosSegmented(sheet.styles.map { it.id to it.title }, sheet.style, tag = "overlayPeers.style") {
                                AppState.send("overlayPeers.style", JSONObject().put("style", it))
                            }
                        }
                    }
                }
                IosSection(sheet.header) {
                    sheet.empty?.let { empty -> row { IosRowFrame { Text(empty, style = IosType.body, color = ios.secondaryLabel) } } }
                    sheet.peers.forEach { peer -> row { PeerChoiceRow(peer) } }
                }
            }
            else -> sheet.status?.let { status ->
                IosSection(footer = status.footer) {
                    valueRow(status.title, status.value)
                    status.explanation?.let { row { IosRowFrame { Text(it, style = IosType.footnote, color = ios.secondaryLabel) } } }
                    if (status.signInTitle != null && status.signInUrl != null) {
                        buttonRow(status.signInTitle, icon = Glyphs.PersonBadgeKey, tag = "overlayPeers.signIn") { uri.openUri(status.signInUrl) }
                    }
                    buttonRow(status.retry, icon = Glyphs.ArrowClockwise, tag = "overlayPeers.retry") { AppState.send("overlayPeers.retry") }
                }
            }
        }
    }
}

/** A peer as the network's Machines list shows it: online dot, name, the address it fills in, a Host tag, the check. */
@Composable
private fun PeerChoiceRow(peer: PeerRow) {
    val ios = LocalIos.current
    IosRowFrame(onClick = { AppState.send("overlayPeers.pick", JSONObject().put("peer", peer.peer)) }, tag = "overlayPeers.peer") {
        Row(Modifier.weight(1f).alpha(if (peer.online == false) 0.6f else 1f), verticalAlignment = Alignment.CenterVertically) {
            peer.online?.let { online ->
                Box(Modifier.size(8.dp).clip(CircleShape).background(if (online) ios.green else ios.secondaryLabel))
                Spacer(Modifier.width(10.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(peer.name, style = IosType.body, color = if (peer.online == false) ios.secondaryLabel else ios.label)
                Text(
                    listOfNotNull(peer.address, peer.reachability).joinToString(" · "), style = IosType.footnote,
                    color = ios.secondaryLabel, fontFamily = FontFamily.Monospace,
                )
            }
            peer.host?.let {
                Text(
                    it, style = IosType.caption, fontWeight = FontWeight.SemiBold, color = ios.secondaryLabel,
                    modifier = Modifier.padding(start = 8.dp).clip(CircleShape).background(ios.tertiaryFill).padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
            if (peer.chosen) Icon(Glyphs.Checkmark, null, Modifier.padding(start = 8.dp).size(18.dp), tint = ios.accent)
        }
    }
}

/** Add Overlay Network…: Settings' Add Network form over the route page; the new network becomes the route's. */
@Composable
fun AddOverlayNetworkSheet(onDismiss: () -> Unit, onAdded: (String) -> Unit) {
    val ios = LocalIos.current
    val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navigationBar = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        // The dialog's window sits a status bar lower than the screen, its bottom under the navigation bar.
        Box(
            Modifier.fillMaxSize().padding(top = statusBar + 10.dp, bottom = navigationBar + statusBar).clip(RoundedCornerShape(topStart = 38.dp, topEnd = 38.dp))
                .border(0.5.dp, ios.separator, RoundedCornerShape(topStart = 38.dp, topEnd = 38.dp)).testTagsAsIds(),
        ) {
            OverlayNetworkForm(null, onClose = onDismiss, onAdded = { onAdded(it); onDismiss() })
        }
    }
}
