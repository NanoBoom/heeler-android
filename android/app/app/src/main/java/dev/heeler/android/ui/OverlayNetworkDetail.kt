package dev.heeler.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import dev.heeler.android.R
import dev.heeler.android.core.AppState
import dev.heeler.android.core.BridgeException
import dev.heeler.android.core.OverlayMachine
import dev.heeler.android.core.OverlayNetwork
import dev.heeler.android.core.Overlays
import dev.heeler.android.core.str
import kotlinx.coroutines.launch
import org.json.JSONObject

// MARK: Detail

@Composable
fun OverlayNetworkDetail(networkId: String, startSignIn: Boolean, nav: NavHostController, onBack: () -> Unit) {
    val ios = LocalIos.current
    val context = LocalContext.current
    val networks by Overlays.networks.collectAsState()
    val network = networks.firstOrNull { it.networkId == networkId }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmSignOut by remember { mutableStateOf(false) }
    var askAuthKey by remember { mutableStateOf(false) }
    var preparing by remember { mutableStateOf(false) }
    var started by remember { mutableStateOf(false) }
    PollOverlays(networkId)

    fun signIn() {
        preparing = true
        scope.launch {
            try {
                val url = AppState.request("overlay.signIn", JSONObject().put("networkId", networkId)).let { it.str("url") }
                if (url != null && !openInBrowser(context, url)) {
                    snackbar.showSnackbar(context.getString(R.string.overlay_no_browser_sign_in, url))
                }
            } catch (error: BridgeException) {
                snackbar.showSnackbar(error.message)
            }
            preparing = false
        }
    }

    if (network == null) {
        GroupedScreen("", snackbar, navigation = { BackButton(onBack) }) {
            EmptyState(stringResource(R.string.overlay_network_removed), null)
        }
        return
    }
    // After Add, or Sign In on the list: start signing in (or connect) at once.
    LaunchedEffect(Unit) {
        if (startSignIn && !started) {
            started = true
            if (network.control == "signIn") signIn() else AppState.send("overlay.connect", JSONObject().put("networkId", networkId))
        }
    }
    val signInOffered = preparing || network.control == "signIn"

    GroupedScreen(
        network.displayName, snackbar,
        navigation = { BackButton(onBack) },
        actions = {
            Box {
                IconButton(onClick = { menu = true }, enabled = network.control != "signingOut", modifier = Modifier.testTag("overlay-more")) {
                    Icon(Glyphs.Ellipsis, stringResource(R.string.common_more))
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.common_edit)) }, leadingIcon = { Icon(Glyphs.Pencil, null) },
                        onClick = { menu = false; nav.navigate(OverlayRoutes.edit(networkId)) },
                    )
                    network.nodeId?.let { nodeId ->
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.overlay_copy_node_id)) }, leadingIcon = { Icon(Glyphs.DocOnDoc, null) },
                            onClick = { menu = false; copyText(context, context.getString(R.string.overlay_node_id), nodeId) },
                        )
                    }
                    HorizontalDivider()
                    if (network.control != "signIn") {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.overlay_sign_out), color = ios.red) },
                            leadingIcon = { Icon(Glyphs.RectanglePortraitAndArrowRight, null, tint = ios.red) },
                            enabled = network.control != "connecting" && !preparing,
                            onClick = { menu = false; confirmSignOut = true },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.overlay_delete_network), color = ios.red) },
                        leadingIcon = { Icon(Glyphs.Trash, null, tint = ios.red) },
                        onClick = { menu = false; confirmDelete = true },
                    )
                }
            }
        },
    ) {
        Section(footer = network.footer) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                StatusHeader(network, preparing)
                if (signInOffered) {
                    Button(
                        onClick = ::signIn, enabled = !preparing, shape = CircleShape,
                        modifier = Modifier.fillMaxWidth().height(50.dp).testTag("overlay-signin-browser"),
                    ) {
                        if (preparing) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(stringResource(if (preparing) R.string.overlay_opening_browser else R.string.overlay_sign_in_with_browser), style = IosType.headline)
                    }
                    TextButton(
                        onClick = {
                            if (preparing) {
                                preparing = false
                                AppState.send("overlay.cancelConnect", JSONObject().put("networkId", networkId))
                            } else {
                                askAuthKey = true
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(if (preparing) R.string.common_cancel else R.string.overlay_use_auth_key_instead)) }
                    network.signInURL?.let { SignInLink(it) }
                } else if (network.awaitingApproval && network.controlURL == null) {
                    OutlinedButton(
                        onClick = { openInBrowser(context, "https://login.tailscale.com/admin/machines") },
                        shape = CircleShape, modifier = Modifier.fillMaxWidth().height(50.dp),
                    ) {
                        Icon(Glyphs.ArrowUpForwardApp, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.overlay_open_admin_console), fontWeight = FontWeight.SemiBold)
                    }
                }
                if (network.isOnline && network.addresses.isNotEmpty()) DeviceAddress(network)
            }
        }
        if (network.isOnline) Machines(network, nav)
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.overlay_delete_confirm_title, network.displayName)) },
            text = { Text(stringResource(R.string.overlay_delete_confirm_message)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    scope.launch {
                        try {
                            AppState.request("overlay.remove", JSONObject().put("networkId", networkId))
                            onBack()
                        } catch (error: BridgeException) {
                            snackbar.showSnackbar(context.getString(R.string.overlay_delete_failed, error.message))
                        }
                    }
                }) { Text(stringResource(R.string.overlay_delete_network), color = ios.red) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            title = { Text(stringResource(R.string.overlay_sign_out_confirm_title, network.displayName)) },
            text = { Text(stringResource(R.string.overlay_sign_out_confirm_message)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmSignOut = false
                    AppState.send("overlay.signOut", JSONObject().put("networkId", networkId))
                }) { Text(stringResource(R.string.overlay_sign_out), color = ios.red) }
            },
            dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
    if (askAuthKey) {
        AuthKeyDialog(
            onDismiss = { askAuthKey = false },
            onSignIn = { key ->
                askAuthKey = false
                scope.launch {
                    try {
                        AppState.request("overlay.update", JSONObject().put("networkId", networkId).put("authKey", key))
                        signIn()
                    } catch (error: BridgeException) {
                        snackbar.showSnackbar(context.getString(R.string.overlay_save_auth_key_failed, error.message))
                    }
                }
            },
        )
    }
}

/** The status card's header: the badge, the title and subtitle, the control. */
@Composable
private fun StatusHeader(network: OverlayNetwork, preparing: Boolean) {
    val ios = LocalIos.current
    val tone = toneColor(network.tone)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).clip(CircleShape).background(tone.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
            Icon(glyph(network.symbol) ?: Glyphs.PauseFill, null, Modifier.size(16.dp), tint = tone)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                if (preparing) stringResource(R.string.overlay_preparing_sign_in) else network.title,
                style = IosType.body, fontWeight = FontWeight.SemiBold, color = ios.label, modifier = Modifier.testTag("overlay-title"),
            )
            val subtitle = if (preparing) stringResource(R.string.overlay_preparing_sign_in_subtitle) else network.subtitle
            if (subtitle != null) Text(subtitle, style = IosType.subheadline, color = ios.secondaryLabel)
        }
        if (!preparing) {
            Spacer(Modifier.width(8.dp))
            NetworkControl(network, onSignIn = null)
        }
    }
}

/**
 * The sign-in link itself, for a phone without a browser or a sign-in on
 * another device. iOS opens it only; Android also shows and copies it.
 */
@Composable
private fun SignInLink(url: String) {
    val ios = LocalIos.current
    val (copied, copy) = rememberCopyAction(url)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(ios.tertiaryFill).clickable(onClick = copy)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            url, style = IosType.footnote, fontFamily = FontFamily.Monospace, color = ios.secondaryLabel, maxLines = 2,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).testTag("overlay-signin-url"),
        )
        Spacer(Modifier.width(8.dp))
        Icon(
            if (copied) Glyphs.Checkmark else Glyphs.DocOnDoc, stringResource(R.string.overlay_copy_sign_in_link),
            Modifier.size(18.dp), tint = if (copied) ios.green else ios.accent,
        )
    }
}

/** "This device": the primary address large, with a copy button, and the others below. */
@Composable
private fun DeviceAddress(network: OverlayNetwork) {
    val ios = LocalIos.current
    val primary = network.addresses.firstOrNull { !it.contains(':') } ?: network.addresses.first()
    val (copied, copy) = rememberCopyAction(primary)
    Column {
        Text(
            network.deviceName?.let { stringResource(R.string.overlay_this_device_named, it) } ?: stringResource(R.string.overlay_this_device),
            style = IosType.footnote, color = ios.secondaryLabel,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                primary, style = if (primary.contains(':')) IosType.callout else IosType.title2,
                fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, color = ios.label, maxLines = 1,
                modifier = Modifier.weight(1f).testTag("overlay-address"),
            )
            Box(
                Modifier.size(36.dp).clip(CircleShape).background(ios.accent.copy(alpha = 0.12f)).clickable(onClick = copy),
                contentAlignment = Alignment.Center,
            ) {
                Icon(if (copied) Glyphs.Checkmark else Glyphs.DocOnDoc, stringResource(R.string.common_copy_item, primary), Modifier.size(18.dp), tint = ios.accent)
            }
        }
        network.addresses.filter { it != primary }.forEach {
            Text(it, style = IosType.footnote, fontFamily = FontFamily.Monospace, color = ios.secondaryLabel)
        }
    }
}

/** The tailnet's machines: tap to add one as a Host, touch and hold to copy its address. */
@Composable
private fun Machines(network: OverlayNetwork, nav: NavHostController) {
    val ios = LocalIos.current
    val context = LocalContext.current
    if (network.machines.isEmpty()) {
        Section(header = stringResource(R.string.overlay_machines)) {
            Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Glyphs.Point3FilledConnectedTrianglepathDotted, null, Modifier.size(32.dp), tint = ios.secondaryLabel)
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.overlay_only_this_device), style = IosType.headline, color = ios.label)
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(R.string.overlay_only_this_device_message),
                    style = IosType.subheadline, color = ios.secondaryLabel, textAlign = TextAlign.Center,
                )
            }
        }
        return
    }
    Section(header = stringResource(R.string.overlay_machines), footer = stringResource(R.string.overlay_machines_footer)) {
        network.machines.forEachIndexed { index, machine ->
            if (index > 0) RowSeparator(start = 32.dp)
            val address = machine.addresses.firstOrNull { !it.contains(':') } ?: machine.addresses.firstOrNull()
            fun open() {
                if (machine.hostId != null) {
                    nav.navigate(Routes.host(machine.hostId))
                } else if (address != null) {
                    // Add Host on the machine's tailnet address and name, routed through the network.
                    AppState.send("onboarding.open", JSONObject().put("network", network.networkId).put("peer", machine.id))
                }
            }
            CardRow(
                onClick = ::open,
                onLongClick = { address?.let { copyText(context, context.getString(R.string.overlay_clipboard_address), it) } },
                modifier = Modifier.testTag("overlay-machine"),
                leading = {
                    val dot = when (machine.online) {
                        true -> ios.green
                        false -> ios.secondaryLabel
                        null -> Color.Transparent
                    }
                    Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
                },
                trailing = { MachineTrailing(machine, ::open) },
            ) {
                Text(
                    machine.name, style = IosType.body, color = if (machine.online == false) ios.secondaryLabel else ios.label,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                val line = listOfNotNull(address, machine.reachability).joinToString(" · ")
                if (line.isNotEmpty()) Text(line, style = IosType.footnote, fontFamily = FontFamily.Monospace, color = ios.secondaryLabel)
            }
        }
    }
}

@Composable
private fun MachineTrailing(machine: OverlayMachine, onAdd: () -> Unit) {
    val ios = LocalIos.current
    if (machine.hostId != null) {
        Text(
            stringResource(R.string.agents_host), style = IosType.caption, fontWeight = FontWeight.SemiBold, color = ios.secondaryLabel,
            modifier = Modifier.clip(CircleShape).background(ios.tertiaryFill).padding(horizontal = 8.dp, vertical = 3.dp),
        )
    } else {
        OutlinedButton(
            onClick = onAdd, shape = CircleShape, modifier = Modifier.height(30.dp).testTag("overlay-machine-add"),
            contentPadding = PaddingValues(horizontal = 12.dp),
        ) { Text(stringResource(R.string.common_add), style = IosType.subheadline, fontWeight = FontWeight.SemiBold, color = ios.accent) }
    }
}

@Composable
private fun AuthKeyDialog(onDismiss: () -> Unit, onSignIn: (String) -> Unit) {
    var key by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.overlay_auth_key_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    key, { key = it }, singleLine = true, placeholder = { Text("tskey-auth-…") },
                    textStyle = IosType.body.copy(fontFamily = FontFamily.Monospace),
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth().testTag("field-auth-key-sheet"),
                )
                Text(
                    stringResource(R.string.overlay_auth_key_dialog_hint),
                    style = IosType.footnote, color = LocalIos.current.secondaryLabel,
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSignIn(key.trim()) }, enabled = key.isNotBlank()) { Text(stringResource(R.string.overlay_sign_in)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}
