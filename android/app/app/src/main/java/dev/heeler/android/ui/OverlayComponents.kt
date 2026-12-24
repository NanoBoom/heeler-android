package dev.heeler.android.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.heeler.android.R
import dev.heeler.android.core.AppState
import dev.heeler.android.core.OverlayNetwork
import dev.heeler.android.core.Overlays
import kotlinx.coroutines.delay
import org.json.JSONObject

// MARK: Shared pieces

/** A pushed iOS screen: inline title, back or cancel at the leading edge, grouped background. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GroupedScreen(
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
internal fun BackButton(onBack: () -> Unit) {
    IconButton(onClick = onBack) { Icon(Glyphs.ChevronLeft, stringResource(R.string.common_back)) }
}

/** An inset grouped section: an uppercase-free header, a card, a footer. */
@Composable
internal fun Section(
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
internal fun CardRow(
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
internal fun NetworkTile(size: Dp = 30.dp) {
    Box(
        Modifier.size(size).clip(RoundedCornerShape(size * 0.28f))
            .background(Brush.verticalGradient(listOf(Color(0xFF3D9BFF), Color(0xFF0A6CFF)))),
        contentAlignment = Alignment.Center,
    ) { Icon(Glyphs.Point3FilledConnectedTrianglepathDotted, null, Modifier.size(size * 0.55f), tint = Color.White) }
}

@Composable
internal fun toneColor(tone: String): Color {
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
internal fun toneText(tone: String): Color {
    val ios = LocalIos.current
    return when (tone) {
        "attention" -> if (ios.dark) ios.orange else Color(0xFFC76E00)
        "failed" -> ios.errorInk
        else -> ios.secondaryLabel
    }
}

/** A capsule button with a spinner, as OverlayActivityButton draws one. */
@Composable
internal fun ActivityCapsule(title: String, enabled: Boolean, onClick: () -> Unit = {}) {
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
internal fun NetworkControl(network: OverlayNetwork, onSignIn: (() -> Unit)?) {
    val ios = LocalIos.current
    when (network.control) {
        "signingOut" -> ActivityCapsule(stringResource(R.string.overlay_signing_out), enabled = false)
        "connecting" -> ActivityCapsule(stringResource(R.string.common_cancel), enabled = true) {
            AppState.send("overlay.cancelConnect", JSONObject().put("networkId", network.networkId))
        }
        "signIn" -> if (onSignIn != null) {
            OutlinedButton(
                onClick = onSignIn, shape = CircleShape, modifier = Modifier.height(32.dp).testTag("overlay-signin"),
                contentPadding = PaddingValues(horizontal = 14.dp),
            ) { Text(stringResource(R.string.overlay_sign_in), style = IosType.subheadline, fontWeight = FontWeight.SemiBold, color = ios.accent) }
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
internal fun PollOverlays(networkId: String? = null) {
    LaunchedEffect(networkId) {
        while (true) {
            AppState.send("overlay.refresh", JSONObject().apply { if (networkId != null) put("networkId", networkId) })
            delay(2000)
        }
    }
}

internal fun openInBrowser(context: Context, url: String): Boolean = try {
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (_: ActivityNotFoundException) {
    false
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
        selected == null -> stringResource(R.string.overlay_direct)
        current == null -> stringResource(R.string.overlay_unavailable_network)
        else -> stringResource(R.string.overlay_network_tailscale, current.displayName)
    }
    Column(Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.overlay_network), style = IosType.footnote, fontWeight = FontWeight.SemiBold, color = ios.secondaryLabel)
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
                DropdownMenuItem(text = { Text(stringResource(R.string.overlay_direct)) }, onClick = { open = false; onSelect(null) })
                networks.forEach { network ->
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.overlay_network_tailscale, network.displayName)) },
                        onClick = { open = false; onSelect(network.networkId) },
                        modifier = Modifier.testTag("network-option"),
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            stringResource(
                when {
                    selected != null && current == null -> R.string.overlay_picker_footer_removed
                    selected != null -> R.string.overlay_picker_footer_selected
                    else -> R.string.overlay_picker_footer_direct
                },
            ),
            style = IosType.footnote, color = if (selected != null && current == null) ios.errorInk else ios.secondaryLabel,
        )
    }
}

/** Opens an Add Host failure's sign-in link ("Open Sign-In Link" on iOS). */
@Composable
fun SignInLinkButton(url: String) {
    val context = LocalContext.current
    TextButton(onClick = { openInBrowser(context, url) }) {
        Icon(Glyphs.PersonBadgeKey, null, Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(stringResource(R.string.overlay_open_sign_in_link))
    }
}
