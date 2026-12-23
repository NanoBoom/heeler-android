package dev.heeler.android.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import dev.heeler.android.core.Overlays

// Settings › Overlay Networks: the iOS app's OverlayNetworksSettingsView,
// OverlayNetworkFormView and OverlayNetworkDetailView for Tailscale, the only
// overlay the Android app embeds. The core words every status (BRIDGE.md,
// "Overlay networks"); these screens draw it.

object OverlayRoutes {
    const val LIST = "overlays"
    const val ADD = "addOverlay"
    fun detail(networkId: String, startSignIn: Boolean = false) = "overlay/$networkId?start=$startSignIn"
    fun edit(networkId: String) = "editOverlay/$networkId"
}

/** The screens' routes, registered in HeelerApp's NavHost. */
fun NavGraphBuilder.overlayScreens(nav: NavHostController, leave: (NavBackStackEntry) -> Unit) {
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
        actions = { IconButton(onClick = { nav.navigate(OverlayRoutes.ADD) }) { Icon(Glyphs.Plus, "Add Network") } },
    ) {
        if (networks.isEmpty()) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 64.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(Glyphs.Point3FilledConnectedTrianglepathDotted, null, Modifier.size(44.dp), tint = ios.secondaryLabel)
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
