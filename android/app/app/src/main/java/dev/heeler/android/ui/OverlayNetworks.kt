package dev.heeler.android.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PriorityHigh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import dev.heeler.android.core.AppState
import dev.heeler.android.core.BridgeException
import dev.heeler.android.core.OverlayMachine
import dev.heeler.android.core.OverlayNetwork
import dev.heeler.android.core.Overlays
import dev.heeler.android.core.str
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

// Settings › Overlay Networks: the iOS app's OverlayNetworksSettingsView,
// OverlayNetworkFormView and OverlayNetworkDetailView for Tailscale, the only
// overlay the Android app embeds. The core words every status (BRIDGE.md,
// "Overlay networks"); these screens draw it.

object OverlayRoutes {
    const val SETTINGS = "settings"
    const val LIST = "overlays"
    const val ADD = "addOverlay"
    fun detail(networkId: String, startSignIn: Boolean = false) = "overlay/$networkId?start=$startSignIn"
    fun edit(networkId: String) = "editOverlay/$networkId"
    /** Add Host with the address and route of a tailnet machine filled in. */
    fun addHost(networkId: String, address: String, name: String) =
        "addHostOn/$networkId?address=${Uri.encode(address)}&name=${Uri.encode(name)}"
}

/** The screens' routes, registered in HeelerApp's NavHost. */
fun NavGraphBuilder.overlayScreens(nav: NavHostController, leave: (androidx.navigation.NavBackStackEntry) -> Unit) {
    composable(OverlayRoutes.SETTINGS) { entry -> SettingsScreen(nav, onBack = { leave(entry) }) }
    composable(OverlayRoutes.LIST) { entry -> OverlayNetworksScreen(nav, onBack = { leave(entry) }) }
    composable(OverlayRoutes.ADD) { entry ->
        OverlayNetworkForm(null, onClose = { leave(entry) }, onAdded = { id ->
            nav.navigate(OverlayRoutes.detail(id, startSignIn = true)) { popUpTo(OverlayRoutes.LIST) }
        })
    }
    composable("editOverlay/{networkId}") { entry ->
        OverlayNetworkForm(entry.arguments?.getString("networkId"), onClose = { leave(entry) }, onAdded = {})
    }
    composable(
        "overlay/{networkId}?start={start}",
        arguments = listOf(navArgument("start") { type = NavType.BoolType; defaultValue = false }),
    ) { entry ->
        OverlayNetworkDetail(
            entry.arguments?.getString("networkId").orEmpty(), entry.arguments?.getBoolean("start") == true,
            nav, onBack = { leave(entry) },
        )
    }
    composable(
        "addHostOn/{networkId}?address={address}&name={name}",
        arguments = listOf(
            navArgument("address") { type = NavType.StringType; defaultValue = "" },
            navArgument("name") { type = NavType.StringType; defaultValue = "" },
        ),
    ) { entry ->
        AddHostScreen(
            onClose = { leave(entry) },
            prefill = HostPrefill(
                address = entry.arguments?.getString("address").orEmpty(),
                name = entry.arguments?.getString("name").orEmpty(),
                networkId = entry.arguments?.getString("networkId"),
            ),
        )
    }
}

/** What Add Host starts with when a tailnet machine is added. */
data class HostPrefill(val address: String, val name: String, val networkId: String?)

// MARK: Shared pieces

/** A pushed iOS screen: inline title, back or cancel at the leading edge, grouped background. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GroupedScreen(
    title: String,
    snackbar: SnackbarHostState,
    navigation: @Composable () -> Unit,
    actions: @Composable () -> Unit = {},
    bottomBar: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val ios = LocalIos.current
    Scaffold(
        containerColor = ios.groupedBackground,
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(title, style = IosType.headline, color = ios.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = navigation, actions = { actions() },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                    containerColor = ios.groupedBackground, navigationIconContentColor = ios.accent, actionIconContentColor = ios.accent,
                ),
            )
        },
        bottomBar = { bottomBar?.invoke() },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        // A bottom bar rides above the keyboard and its height is in `padding` already.
        val keyboard = if (bottomBar == null) Modifier.imePadding() else Modifier
        Column(
            Modifier.fillMaxSize().padding(padding).then(keyboard).verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
            content = content,
        )
    }
}

@Composable
private fun BackButton(onBack: () -> Unit) {
    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
}

/** An inset grouped section: an uppercase-free header, a card, a footer. */
@Composable
private fun Section(
    header: String? = null,
    footer: String? = null,
    footerColor: Color? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val ios = LocalIos.current
    Column(Modifier.padding(bottom = 18.dp)) {
        if (header != null) {
            Text(
                header, style = IosType.footnote, fontWeight = FontWeight.SemiBold, color = ios.secondaryLabel,
                modifier = Modifier.padding(start = 40.dp, end = 40.dp, bottom = 6.dp),
            )
        }
        InsetCard(content = content)
        if (footer != null) {
            Text(
                footer, style = IosType.footnote, color = footerColor ?: ios.secondaryLabel,
                modifier = Modifier.padding(start = 40.dp, end = 40.dp, top = 6.dp),
            )
        }
    }
}

/** A row of a card: an optional leading glyph, its text, a trailing part. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CardRow(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    val clickable = if (onClick != null) Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick) else Modifier
    Row(
        modifier.fillMaxWidth().heightIn(min = 52.dp).then(clickable).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f), content = content)
        trailing()
    }
}

/** The blue tile with the network glyph that leads a network's row. */
@Composable
private fun NetworkTile(size: androidx.compose.ui.unit.Dp = 30.dp) {
    Box(
        Modifier.size(size).clip(RoundedCornerShape(size * 0.28f))
            .background(Brush.verticalGradient(listOf(Color(0xFF3D9BFF), Color(0xFF0A6CFF)))),
        contentAlignment = Alignment.Center,
    ) { Icon(Icons.Default.Hub, null, Modifier.size(size * 0.55f), tint = Color.White) }
}

@Composable
private fun toneColor(tone: String): Color {
    val ios = LocalIos.current
    return when (tone) {
        "ok" -> ios.green
        "attention" -> ios.orange
        "failed" -> ios.red
        else -> ios.secondaryLabel
    }
}

/** The status text's ink: iOS's OverlayStatusTone.textColor. */
@Composable
private fun toneText(tone: String): Color {
    val ios = LocalIos.current
    return when (tone) {
        "attention" -> if (ios.dark) ios.orange else Color(0xFFC76E00)
        "failed" -> ios.errorInk
        else -> ios.secondaryLabel
    }
}

private fun symbolIcon(symbol: String): ImageVector = when (symbol) {
    "checkmark" -> Icons.Default.Check
    "person.fill" -> Icons.Default.Person
    "hourglass" -> Icons.Default.HourglassEmpty
    "exclamationmark" -> Icons.Default.PriorityHigh
    else -> Icons.Default.Pause
}

/** A capsule button with a spinner, as OverlayActivityButton draws one. */
@Composable
private fun ActivityCapsule(title: String, enabled: Boolean, onClick: () -> Unit = {}) {
    val ios = LocalIos.current
    Row(
        Modifier.height(32.dp).clip(CircleShape).background(ios.tertiaryFill)
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = ios.secondaryLabel)
        Spacer(Modifier.width(6.dp))
        Text(title, style = IosType.subheadline, fontWeight = FontWeight.SemiBold, color = if (enabled) ios.accent else ios.secondaryLabel)
    }
}

/** The trailing control of a network: iOS's `OverlayNetworkStore.control(for:)`. */
@Composable
private fun NetworkControl(network: OverlayNetwork, onSignIn: (() -> Unit)?) {
    val ios = LocalIos.current
    when (network.control) {
        "signingOut" -> ActivityCapsule("Signing Out", enabled = false)
        "connecting" -> ActivityCapsule("Cancel", enabled = true) {
            AppState.send("overlay.cancelConnect", JSONObject().put("networkId", network.networkId))
        }
        "signIn" -> if (onSignIn != null) {
            OutlinedButton(
                onClick = onSignIn, shape = CircleShape, modifier = Modifier.height(32.dp).testTag("overlay-signin"),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp),
            ) { Text("Sign In", style = IosType.subheadline, fontWeight = FontWeight.SemiBold, color = ios.accent) }
        }
        else -> Switch(
            checked = network.isOn,
            onCheckedChange = { on ->
                AppState.send(if (on) "overlay.connect" else "overlay.disconnect", JSONObject().put("networkId", network.networkId))
            },
            colors = SwitchDefaults.colors(checkedTrackColor = ios.green, checkedThumbColor = Color.White, checkedBorderColor = ios.green),
            modifier = Modifier.testTag("overlay-switch"),
        )
    }
}

/** Reads the nodes every 2 s while a screen shows them, as iOS polls. */
@Composable
private fun PollOverlays(networkId: String? = null) {
    LaunchedEffect(networkId) {
        while (true) {
            AppState.send("overlay.refresh", JSONObject().apply { if (networkId != null) put("networkId", networkId) })
            delay(2000)
        }
    }
}

private fun openInBrowser(context: android.content.Context, url: String): Boolean = try {
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (_: ActivityNotFoundException) {
    false
}

// MARK: Settings

@Composable
fun SettingsScreen(nav: NavHostController, onBack: () -> Unit) {
    val ios = LocalIos.current
    val snackbar = remember { SnackbarHostState() }
    GroupedScreen("Settings", snackbar, navigation = { BackButton(onBack) }) {
        Section(header = "Connections") {
            CardRow(
                onClick = { nav.navigate(OverlayRoutes.LIST) }, modifier = Modifier.testTag("settings-overlays"),
                leading = { Icon(Icons.Default.Hub, null, Modifier.size(24.dp), tint = ios.accent) },
                trailing = { Chevron() },
            ) { Text("Overlay Networks", style = IosType.body, color = ios.label) }
            RowSeparator(start = 52.dp)
            CardRow(
                onClick = { nav.navigate(Routes.DEVICE_KEY) },
                leading = { Icon(Icons.Default.Key, null, Modifier.size(24.dp), tint = ios.accent) },
                trailing = { Chevron() },
            ) { Text("SSH Identity", style = IosType.body, color = ios.label) }
        }
    }
}

// MARK: List

@Composable
fun OverlayNetworksScreen(nav: NavHostController, onBack: () -> Unit) {
    val ios = LocalIos.current
    val networks by Overlays.networks.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    PollOverlays()
    GroupedScreen(
        "Overlay Networks", snackbar,
        navigation = { BackButton(onBack) },
        actions = { IconButton(onClick = { nav.navigate(OverlayRoutes.ADD) }) { Icon(Icons.Default.Add, "Add Network") } },
    ) {
        if (networks.isEmpty()) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 64.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(Icons.Default.Hub, null, Modifier.size(44.dp), tint = ios.secondaryLabel)
                Spacer(Modifier.height(12.dp))
                Text("No Networks", style = IosType.title2, color = ios.label)
                Spacer(Modifier.height(8.dp))
                Text(
                    "Reach a machine outside your local network through Tailscale. Heeler joins on its own, without a VPN.",
                    style = IosType.subheadline, color = ios.secondaryLabel, textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(16.dp))
                OutlinedButton(onClick = { nav.navigate(OverlayRoutes.ADD) }, shape = CircleShape) { Text("Add Network") }
            }
            return@GroupedScreen
        }
        Section(
            footer = "Hosts connect their network on their own; the switch keeps one connected. Heeler joins without " +
                "turning on a VPN, and a network stays connected only while Heeler is open.",
        ) {
            networks.forEachIndexed { index, network ->
                if (index > 0) RowSeparator(start = 58.dp)
                CardRow(
                    onClick = { nav.navigate(OverlayRoutes.detail(network.networkId)) },
                    modifier = Modifier.testTag("overlay-row"),
                    leading = { NetworkTile() },
                    trailing = {
                        NetworkControl(network, onSignIn = { nav.navigate(OverlayRoutes.detail(network.networkId, startSignIn = true)) })
                    },
                ) {
                    Text(network.displayName, style = IosType.body, color = ios.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        network.rowSummary, style = IosType.footnote, color = toneText(network.tone), maxLines = 2,
                        modifier = Modifier.testTag("overlay-summary"),
                    )
                }
            }
        }
    }
}

// MARK: Add and Edit

@Composable
fun OverlayNetworkForm(networkId: String?, onClose: () -> Unit, onAdded: (String) -> Unit) {
    val ios = LocalIos.current
    val existing = remember { Overlays.networks.value.firstOrNull { it.networkId == networkId } }
    if (networkId != null && existing == null) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    var name by remember { mutableStateOf(existing?.name.orEmpty()) }
    var hostname by remember { mutableStateOf(existing?.hostname ?: "heeler") }
    var controlURL by remember { mutableStateOf(existing?.controlURL.orEmpty()) }
    var authKey by remember { mutableStateOf("") }
    var advanced by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val serverValid = isControlURL(controlURL)
    val canSave = hostname.isNotBlank() && serverValid && !saving

    fun save() {
        saving = true
        val args = JSONObject().put("name", name).put("hostname", hostname).put("controlURL", controlURL.trim())
        if (authKey.isNotBlank()) args.put("authKey", authKey.trim())
        scope.launch {
            try {
                if (existing == null) {
                    onAdded(AppState.request("overlay.add", args).getString("networkId"))
                } else {
                    AppState.request("overlay.update", args.put("networkId", existing.networkId))
                    onClose()
                }
            } catch (error: BridgeException) {
                saving = false
                failure = error.message
            }
        }
    }

    if (advanced) {
        GroupedScreen("Advanced", snackbar, navigation = { BackButton { advanced = false } }) {
            Section(
                header = "Coordination Server",
                footer = if (serverValid) "Leave blank for a Tailscale account. Enter an https URL to use your own Headscale server."
                else "Enter an https URL, such as https://headscale.example.com.",
                footerColor = if (serverValid) null else ios.errorInk,
            ) {
                FormField("Coordination server", controlURL, { controlURL = it }, placeholder = "Tailscale", keyboard = KeyboardType.Uri, tag = "field-control-url")
            }
            Section(header = "Auth Key", footer = "Signs this device in without the browser. Heeler keeps it in its encrypted store.") {
                FormField(
                    "Auth key", authKey, { authKey = it },
                    placeholder = if (existing?.hasAuthKey == true) "Blank keeps current" else "None",
                    secret = true, tag = "field-auth-key",
                )
            }
        }
        return
    }

    val title = if (existing == null) "Add Network" else "Edit Network"
    GroupedScreen(
        title, snackbar,
        navigation = { TextButton(onClick = onClose) { Text("Cancel") } },
        actions = { if (existing != null) TextButton(onClick = ::save, enabled = canSave) { Text("Save", fontWeight = FontWeight.SemiBold) } },
        bottomBar = if (existing != null) null else {
            {
                Button(
                    onClick = ::save, enabled = canSave, shape = CircleShape,
                    modifier = Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 20.dp, vertical = 12.dp)
                        .height(50.dp).testTag("overlay-add"),
                ) {
                    Text(if (authKey.isBlank()) "Continue to Sign In" else "Add and Connect", style = IosType.headline)
                }
            }
        },
    ) {
        Section(footer = "How this device appears in your tailnet.") {
            if (existing != null) {
                CardRow(trailing = { Text("Tailscale", style = IosType.body, color = ios.secondaryLabel) }) {
                    Text("Type", style = IosType.body, color = ios.label)
                }
                RowSeparator(start = 16.dp)
            }
            FormField("Name", name, { name = it }, placeholder = "Optional", tag = "field-network-name")
            RowSeparator(start = 16.dp)
            FormField("Device name", hostname, { hostname = it }, placeholder = "heeler", tag = "field-device-name")
        }
        Section(
            footer = if (serverValid) null else "The coordination server must be an https URL. Fix it in Advanced.",
            footerColor = ios.errorInk,
        ) {
            val summary = listOfNotNull(
                controlURL.trim().takeIf { it.isNotEmpty() }?.let { if (serverValid) Uri.parse(it).host else "Invalid server" },
                when {
                    authKey.isNotBlank() -> "Auth key"
                    existing?.hasAuthKey == true -> "Auth key saved"
                    else -> null
                },
            ).joinToString(", ").ifEmpty { "Optional" }
            CardRow(
                onClick = { advanced = true }, modifier = Modifier.testTag("overlay-advanced"),
                trailing = {
                    Text(summary, style = IosType.body, color = ios.secondaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Chevron()
                },
            ) { Text("Advanced", style = IosType.body, color = ios.label) }
        }
        existing?.nodeId?.let { nodeId ->
            Section(header = "This Device", footer = "Support and admin tools may ask for it.") { CopyRow("Node ID", nodeId) }
        }
    }
    failure?.let { message ->
        AlertDialog(
            onDismissRequest = { failure = null },
            title = { Text("Could not save the network") },
            text = { Text(message.ifEmpty { "The network or its secret could not be saved." }) },
            confirmButton = { TextButton(onClick = { failure = null }) { Text("OK") } },
        )
    }
}

/** A blank server is Tailscale's own; otherwise an http(s) URL with a host. */
private fun isControlURL(text: String): Boolean {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return true
    val url = Uri.parse(trimmed)
    return url.scheme?.lowercase() in setOf("https", "http") && !url.host.isNullOrEmpty()
}

/** A form row: its title on the left, the field trailing, as FORM's fields. */
@Composable
private fun FormField(
    title: String, value: String, onValue: (String) -> Unit, placeholder: String,
    keyboard: KeyboardType = KeyboardType.Text, secret: Boolean = false, tag: String,
) {
    val ios = LocalIos.current
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = IosType.body, color = ios.label)
        Spacer(Modifier.width(16.dp))
        BasicTextField(
            value, onValue, singleLine = true,
            textStyle = IosType.body.copy(
                color = ios.label, textAlign = TextAlign.End,
                fontFamily = if (secret) FontFamily.Monospace else FontFamily.Default,
            ),
            cursorBrush = SolidColor(ios.accent),
            keyboardOptions = KeyboardOptions(
                keyboardType = if (secret) KeyboardType.Password else keyboard, autoCorrectEnabled = false,
                capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.None,
            ),
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            modifier = Modifier.weight(1f).testTag(tag),
            decorationBox = { field ->
                Box(contentAlignment = Alignment.CenterEnd) {
                    if (value.isEmpty()) Text(placeholder, style = IosType.body, color = ios.tertiaryLabel, maxLines = 1)
                    field()
                }
            },
        )
    }
}

/** OverlayCopyableRow: a title, a monospaced value, and a copy glyph that turns into a check. */
@Composable
private fun CopyRow(title: String, value: String) {
    val ios = LocalIos.current
    val (copied, copy) = rememberCopyAction(value)
    CardRow(
        onClick = copy,
        trailing = {
            Icon(
                if (copied) Icons.Default.Check else Icons.Default.ContentCopy, "Copy $title",
                Modifier.size(18.dp), tint = if (copied) ios.green else ios.accent,
            )
        },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = IosType.body, color = ios.label)
            Spacer(Modifier.width(12.dp))
            Text(
                value, style = IosType.body, fontFamily = FontFamily.Monospace, color = ios.secondaryLabel,
                maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End, modifier = Modifier.weight(1f).padding(end = 8.dp),
            )
        }
    }
}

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
                    snackbar.showSnackbar("No browser could open the sign-in link. Open $url on this device.")
                }
            } catch (error: BridgeException) {
                snackbar.showSnackbar(error.message)
            }
            preparing = false
        }
    }

    if (network == null) {
        GroupedScreen("", snackbar, navigation = { BackButton(onBack) }) {
            EmptyState("Network Removed", null)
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
                    Icon(Icons.Default.MoreHoriz, "More")
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text("Edit") }, leadingIcon = { Icon(Icons.Default.Edit, null) },
                        onClick = { menu = false; nav.navigate(OverlayRoutes.edit(networkId)) },
                    )
                    network.nodeId?.let { nodeId ->
                        DropdownMenuItem(
                            text = { Text("Copy Node ID") }, leadingIcon = { Icon(Icons.Default.ContentCopy, null) },
                            onClick = { menu = false; copyText(context, "Node ID", nodeId) },
                        )
                    }
                    HorizontalDivider()
                    if (network.control != "signIn") {
                        DropdownMenuItem(
                            text = { Text("Sign Out", color = ios.red) },
                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.Logout, null, tint = ios.red) },
                            enabled = network.control != "connecting" && !preparing,
                            onClick = { menu = false; confirmSignOut = true },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Delete Network", color = ios.red) },
                        leadingIcon = { Icon(Icons.Default.Delete, null, tint = ios.red) },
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
                        Text(if (preparing) "Opening Browser…" else "Sign In with Browser", style = IosType.headline)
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
                    ) { Text(if (preparing) "Cancel" else "Use an Auth Key Instead") }
                    network.signInURL?.let { SignInLink(it) }
                } else if (network.awaitingApproval && network.controlURL == null) {
                    OutlinedButton(
                        onClick = { openInBrowser(context, "https://login.tailscale.com/admin/machines") },
                        shape = CircleShape, modifier = Modifier.fillMaxWidth().height(50.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Open Admin Console", fontWeight = FontWeight.SemiBold)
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
            title = { Text("Delete ${network.displayName}?") },
            text = { Text("Hosts that use this network stop connecting until you choose another network for them.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    scope.launch {
                        try {
                            AppState.request("overlay.remove", JSONObject().put("networkId", networkId))
                            onBack()
                        } catch (error: BridgeException) {
                            snackbar.showSnackbar("Could not delete the network: ${error.message}")
                        }
                    }
                }) { Text("Delete Network", color = ios.red) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            title = { Text("Sign out of ${network.displayName}?") },
            text = {
                Text(
                    "This device is logged out of the tailnet and its login is deleted. Hosts using this network disconnect " +
                        "and stay disconnected until you tap Sign In here, which signs in automatically if an auth key is saved."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmSignOut = false
                    AppState.send("overlay.signOut", JSONObject().put("networkId", networkId))
                }) { Text("Sign Out", color = ios.red) }
            },
            dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text("Cancel") } },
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
                        snackbar.showSnackbar("Could not save the auth key: ${error.message}")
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
            Icon(symbolIcon(network.symbol), null, Modifier.size(16.dp), tint = tone)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                if (preparing) "Preparing sign-in…" else network.title,
                style = IosType.body, fontWeight = FontWeight.SemiBold, color = ios.label, modifier = Modifier.testTag("overlay-title"),
            )
            val subtitle = if (preparing) "Your browser opens when it is ready." else network.subtitle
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
            if (copied) Icons.Default.Check else Icons.Default.ContentCopy, "Copy Sign-In Link",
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
            network.deviceName?.let { "This device · $it" } ?: "This device",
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
                Icon(if (copied) Icons.Default.Check else Icons.Default.ContentCopy, "Copy $primary", Modifier.size(18.dp), tint = ios.accent)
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
        Section(header = "Machines") {
            Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Default.Hub, null, Modifier.size(32.dp), tint = ios.secondaryLabel)
                Spacer(Modifier.height(8.dp))
                Text("Only This Device So Far", style = IosType.headline, color = ios.label)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Install Tailscale on your Mac and sign in with the same account. It appears here, ready to add as a Host.",
                    style = IosType.subheadline, color = ios.secondaryLabel, textAlign = TextAlign.Center,
                )
            }
        }
        return
    }
    Section(header = "Machines", footer = "Tap a machine to add it as a Host. Touch and hold to copy its address.") {
        network.machines.forEachIndexed { index, machine ->
            if (index > 0) RowSeparator(start = 32.dp)
            val address = machine.addresses.firstOrNull { !it.contains(':') } ?: machine.addresses.firstOrNull()
            fun open() {
                if (machine.hostId != null) {
                    nav.navigate(Routes.host(machine.hostId))
                } else if (address != null) {
                    nav.navigate(OverlayRoutes.addHost(network.networkId, address, machine.name))
                }
            }
            CardRow(
                onClick = ::open,
                onLongClick = { address?.let { copyText(context, "Address", it) } },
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
            "Host", style = IosType.caption, fontWeight = FontWeight.SemiBold, color = ios.secondaryLabel,
            modifier = Modifier.clip(CircleShape).background(ios.tertiaryFill).padding(horizontal = 8.dp, vertical = 3.dp),
        )
    } else {
        OutlinedButton(
            onClick = onAdd, shape = CircleShape, modifier = Modifier.height(30.dp).testTag("overlay-machine-add"),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp),
        ) { Text("Add", style = IosType.subheadline, fontWeight = FontWeight.SemiBold, color = ios.accent) }
    }
}

@Composable
private fun AuthKeyDialog(onDismiss: () -> Unit, onSignIn: (String) -> Unit) {
    var key by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Auth Key") },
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
                    "Create one in the tailnet's admin console under Settings › Keys. Heeler keeps it in its encrypted " +
                        "store and signs in with it again after a sign-out.",
                    style = IosType.footnote, color = LocalIos.current.secondaryLabel,
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSignIn(key.trim()) }, enabled = key.isNotBlank()) { Text("Sign In") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

// MARK: Host route

/**
 * The Host form's Network row (HostRouteFields' Network section): Direct, or
 * one of the Tailscale networks, with iOS's footer.
 */
@Composable
fun NetworkPicker(selected: String?, enabled: Boolean, onSelect: (String?) -> Unit) {
    val ios = LocalIos.current
    val networks by Overlays.networks.collectAsState()
    if (networks.isEmpty() && selected == null) return
    var open by remember { mutableStateOf(false) }
    val current = networks.firstOrNull { it.networkId == selected }
    val label = when {
        selected == null -> "Direct"
        current == null -> "Unavailable network"
        else -> "${current.displayName} (Tailscale)"
    }
    Column(Modifier.fillMaxWidth()) {
        Text("Network", style = IosType.footnote, fontWeight = FontWeight.SemiBold, color = ios.secondaryLabel)
        Spacer(Modifier.height(4.dp))
        Box {
            Row(
                Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(12.dp)).border(1.dp, ios.separator, RoundedCornerShape(12.dp))
                    .clickable(enabled = enabled) { open = true }.padding(horizontal = 16.dp).testTag("field-network"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(label, style = IosType.body, color = if (current == null && selected != null) ios.errorInk else ios.label, modifier = Modifier.weight(1f))
                Chevron()
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                DropdownMenuItem(text = { Text("Direct") }, onClick = { open = false; onSelect(null) })
                networks.forEach { network ->
                    DropdownMenuItem(
                        text = { Text("${network.displayName} (Tailscale)") },
                        onClick = { open = false; onSelect(network.networkId) },
                        modifier = Modifier.testTag("network-option"),
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            when {
                selected != null && current == null -> "This route's overlay network was removed. Choose another network or Direct."
                selected != null -> "Heeler reaches this Host through this network without turning on a VPN."
                else -> "Direct uses this device's own network connection."
            },
            style = IosType.footnote, color = if (selected != null && current == null) ios.errorInk else ios.secondaryLabel,
        )
    }
}

/** Opens an Add Host failure's sign-in link ("Open Sign-In Link" on iOS). */
@Composable
fun SignInLinkButton(url: String) {
    val context = LocalContext.current
    TextButton(onClick = { openInBrowser(context, url) }) {
        Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text("Open Sign-In Link")
    }
}
