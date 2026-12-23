package dev.heeler.android.ui

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable

/** App Settings routes. */
object SettingsRoutes {
    const val ROOT = "settings"
}

/** Registers Settings routes in HeelerApp's NavHost. */
fun NavGraphBuilder.settingsScreens(nav: NavHostController, leave: (NavBackStackEntry) -> Unit) {
    composable(SettingsRoutes.ROOT) { entry -> SettingsScreen(nav, onBack = { leave(entry) }) }
}

@Composable
fun SettingsScreen(nav: NavHostController, onBack: () -> Unit) {
    val ios = LocalIos.current
    val snackbar = remember { SnackbarHostState() }
    GroupedScreen("Settings", snackbar, navigation = { BackButton(onBack) }) {
        Section(header = "Connections") {
            CardRow(
                onClick = { nav.navigate(OverlayRoutes.LIST) }, modifier = Modifier.testTag("settings-overlays"),
                leading = { Icon(Glyphs.Point3ConnectedTrianglepathDotted, null, Modifier.size(24.dp), tint = ios.accent) },
                trailing = { Chevron() },
            ) { Text("Overlay Networks", style = IosType.body, color = ios.label) }
            RowSeparator(start = 52.dp)
            CardRow(
                onClick = { nav.navigate(Routes.DEVICE_KEY) },
                leading = { Icon(Glyphs.Key, null, Modifier.size(24.dp), tint = ios.accent) },
                trailing = { Chevron() },
            ) { Text("SSH Identity", style = IosType.body, color = ios.label) }
        }
    }
}
