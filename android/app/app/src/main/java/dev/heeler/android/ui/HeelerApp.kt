package dev.heeler.android.ui

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import dev.heeler.android.core.AppState
import dev.heeler.android.core.CoreState

enum class Tab(val title: String, val icon: ImageVector) {
    AGENTS("Agents", Icons.Default.SmartToy),
    TERMINALS("Terminals", Icons.Default.Terminal),
    HOSTS("Hosts", Icons.Default.Dns),
}

/** Where each screen lives. Pane IDs (`%3`) are encoded, as `%` is special in routes; Navigation decodes them. */
object Routes {
    const val HOME = "home"
    const val ADD_HOST = "addHost"
    const val DEVICE_KEY = "deviceKey"
    fun host(hostId: String) = "host/$hostId"
    fun editHost(hostId: String) = "editHost/$hostId"
    fun agent(hostId: String, paneId: String) = "agent/$hostId/${Uri.encode(paneId)}"
    fun shell(hostId: String, paneId: String) = "shell/$hostId/${Uri.encode(paneId)}"
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun HeelerApp() {
    // Test tags show as resource IDs to uiautomator, for scripts/smoke-app.sh.
    HeelerTheme {
        Box(Modifier.semantics { testTagsAsResourceId = true }) { Root() }
    }
}

@Composable
private fun Root() {
    when (val core = AppState.core.collectAsState().value) {
        CoreState.Starting -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        is CoreState.Fatal -> EmptyState("Heeler Could Not Start", core.message)
        is CoreState.Ready -> Navigation(rememberNavController())
    }
}

/** Leaves [entry]'s screen once; a second call, or one from a screen already left, does nothing. */
private fun NavHostController.leave(entry: NavBackStackEntry) {
    if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) popBackStack()
}

@Composable
private fun Navigation(nav: NavHostController) {
    NavHost(nav, startDestination = Routes.HOME) {
        composable(Routes.HOME) { Home(nav) }
        composable(Routes.ADD_HOST) { entry -> AddHostScreen(onClose = { nav.leave(entry) }) }
        composable(Routes.DEVICE_KEY) { entry -> DeviceKeyScreen(onBack = { nav.leave(entry) }) }
        composable("host/{hostId}") { entry ->
            HostDetailScreen(entry.arguments?.getString("hostId").orEmpty(), nav, onBack = { nav.leave(entry) })
        }
        composable("editHost/{hostId}") { entry ->
            EditHostScreen(entry.arguments?.getString("hostId").orEmpty(), onClose = { nav.leave(entry) })
        }
        composable("agent/{hostId}/{paneId}") { entry ->
            AgentScreen(
                hostId = entry.arguments?.getString("hostId").orEmpty(),
                paneId = entry.arguments?.getString("paneId").orEmpty(),
                onBack = { nav.leave(entry) },
            )
        }
        composable("shell/{hostId}/{paneId}") { entry ->
            ShellScreen(
                hostId = entry.arguments?.getString("hostId").orEmpty(),
                paneId = entry.arguments?.getString("paneId").orEmpty(),
                onBack = { nav.leave(entry) },
            )
        }
    }
}

@Composable
private fun Home(nav: NavHostController) {
    var tab by rememberSaveable { mutableStateOf(Tab.AGENTS) }
    Scaffold(
        bottomBar = {
            Column {
                Warnings()
                NavigationBar {
                Tab.entries.forEach {
                    NavigationBarItem(
                        selected = tab == it,
                        onClick = { tab = it },
                        icon = { Icon(it.icon, contentDescription = null) },
                        label = { Text(it.title) },
                    )
                }
            }
            }
        },
    ) { padding ->
        val modifier = Modifier.padding(bottom = padding.calculateBottomPadding())
        when (tab) {
            Tab.AGENTS -> AgentsTab(nav, modifier)
            Tab.TERMINALS -> TerminalsTab(nav, modifier)
            Tab.HOSTS -> HostsTab(nav, modifier)
        }
    }
}

/** The core's `warning` events, as banners that do not block anything. */
@Composable
private fun Warnings() {
    val warnings by AppState.warnings.collectAsState()
    warnings.forEach { (code, message) ->
        Surface(color = MaterialTheme.colorScheme.errorContainer) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(message, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                TextButton(onClick = { AppState.dismissWarning(code) }) { Text("OK") }
            }
        }
    }
}
