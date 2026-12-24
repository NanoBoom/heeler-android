package dev.heeler.android.ui

import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.NavType
import androidx.navigation.navArgument
import dev.heeler.android.R
import dev.heeler.android.core.AppState
import dev.heeler.android.core.AppWarning
import dev.heeler.android.core.AppWarningCode
import dev.heeler.android.core.CoreFatalReason
import dev.heeler.android.core.CoreState

/** Where each screen lives. Pane IDs (`%3`) are encoded, as `%` is special in routes; Navigation decodes them. */
object Routes {
    const val HOME = "home"
    const val DEVICE_KEY = "deviceKey"
    fun host(hostId: String) = "host/$hostId"
    /** A Server's own page, under its Host's detail; with [helper], its Host Helper sheet up once the row is there. */
    fun server(hostId: String, helper: Boolean = false) = "server/$hostId" + if (helper) "?helper=true" else ""
    fun agent(hostId: String, paneId: String) = "agent/$hostId/${Uri.encode(paneId)}"
    /** New Agent; beside an agent ([besideHost], [besidePane]) it starts in that agent's workspace and folder. */
    fun newAgent(hostId: String? = null, besideHost: String? = null, besidePane: String? = null) =
        "newAgent?host=${hostId.orEmpty()}&besideHost=${besideHost.orEmpty()}&besidePane=${Uri.encode(besidePane.orEmpty())}"
    /** A shell; with [NEW_TERMINAL] as [paneId], a new one in [workspaceId], in [cwd] when given. */
    fun shell(hostId: String, paneId: String, workspaceId: String? = null, cwd: String? = null) =
        "shell/$hostId/${Uri.encode(paneId)}?workspace=${Uri.encode(workspaceId.orEmpty())}&cwd=${Uri.encode(cwd.orEmpty())}"
    fun newTerminal(hostId: String? = null, workspaceId: String? = null) =
        "newTerminal?host=${hostId.orEmpty()}&workspace=${Uri.encode(workspaceId.orEmpty())}"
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
        CoreState.Starting -> Box(Modifier.fillMaxSize().background(LocalIos.current.background), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        is CoreState.Fatal -> EmptyState(stringResource(R.string.fatal_could_not_start_title), fatalMessage(core.reason).asString())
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
        composable(Routes.HOME) { entry -> Home(nav, entry) }
        composable(Routes.DEVICE_KEY) { entry -> DeviceKeyScreen(onBack = { nav.leave(entry) }) }
        settingsScreens(nav) { entry -> nav.leave(entry) }
        overlayScreens(nav) { entry -> nav.leave(entry) }
        composable("host/{hostId}") { entry ->
            HostDetailScreen(entry.arguments?.getString("hostId").orEmpty(), nav, onBack = { nav.leave(entry) })
        }
        composable(
            "server/{hostId}?helper={helper}",
            arguments = listOf(navArgument("helper") { type = NavType.BoolType; defaultValue = false }),
        ) { entry ->
            ServerScreen(
                entry.arguments?.getString("hostId").orEmpty(), nav, onBack = { nav.leave(entry) },
                opensHelper = entry.arguments?.getBoolean("helper") == true,
            )
        }
        composable(
            "newAgent?host={host}&besideHost={besideHost}&besidePane={besidePane}",
            arguments = listOf("host", "besideHost", "besidePane").map { name ->
                navArgument(name) { type = NavType.StringType; nullable = true; defaultValue = null }
            },
        ) { entry ->
            fun argument(name: String) = entry.arguments?.getString(name)?.takeIf { it.isNotEmpty() }
            NewAgentScreen(
                hostId = argument("host"), besideHostId = argument("besideHost"), besidePaneId = argument("besidePane"),
                onClose = { nav.leave(entry) },
                onStarted = { hostId, paneId ->
                    if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                        nav.navigate(Routes.agent(hostId, paneId)) { popUpTo(Routes.HOME) }
                    }
                },
            )
        }
        composable("agent/{hostId}/{paneId}") { entry ->
            AgentScreen(
                hostId = entry.arguments?.getString("hostId").orEmpty(),
                paneId = entry.arguments?.getString("paneId").orEmpty(),
                onBack = { nav.leave(entry) },
                onNewAgent = { hostId, paneId -> nav.navigate(Routes.newAgent(besideHost = hostId, besidePane = paneId)) },
                // Another agent takes this one's place; Back still returns to the list.
                onSwitch = { hostId, paneId ->
                    if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                        nav.navigate(Routes.agent(hostId, paneId)) { popUpTo(Routes.HOME) }
                    }
                },
            )
        }
        composable(
            "shell/{hostId}/{paneId}?workspace={workspace}&cwd={cwd}",
            arguments = listOf("workspace", "cwd").map { name ->
                navArgument(name) { type = NavType.StringType; nullable = true; defaultValue = null }
            },
        ) { entry ->
            ShellScreen(
                hostId = entry.arguments?.getString("hostId").orEmpty(),
                paneId = entry.arguments?.getString("paneId").orEmpty(),
                workspaceId = entry.arguments?.getString("workspace")?.takeIf { it.isNotEmpty() },
                cwd = entry.arguments?.getString("cwd")?.takeIf { it.isNotEmpty() },
                onBack = { nav.leave(entry) },
            )
        }
        composable(
            "newTerminal?host={host}&workspace={workspace}",
            arguments = listOf("host", "workspace").map { name ->
                navArgument(name) { type = NavType.StringType; nullable = true; defaultValue = null }
            },
        ) { entry ->
            NewTerminalScreen(
                hostId = entry.arguments?.getString("host")?.takeIf { it.isNotEmpty() },
                workspaceId = entry.arguments?.getString("workspace")?.takeIf { it.isNotEmpty() },
                onClose = { nav.leave(entry) },
                onCreated = { hostId, paneId ->
                    if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                        nav.navigate(Routes.shell(hostId, paneId)) { popUpTo(Routes.HOME) }
                    }
                },
            )
        }
    }
    // A sheet over whichever screen opened it, as iOS presents Add Host.
    AddHostSheetView()
}

/** Back to the tabs from a page pushed in one, on [tab], as iOS's tab bar does from a pushed page. */
fun NavHostController.showTab(tab: HomeTab) {
    getBackStackEntry(Routes.HOME).savedStateHandle[REQUESTED_TAB] = tab.name
    popBackStack(Routes.HOME, inclusive = false)
}

private const val REQUESTED_TAB = "tab"

/** The floating tab bar, on [selected]. */
@Composable
fun HomeTabBar(selected: HomeTab, onSelect: (HomeTab) -> Unit) {
    FloatingTabBar(
        selected,
        icons = {
            when (it) {
                HomeTab.AGENTS -> Glyphs.Sparkles
                HomeTab.TERMINALS -> Glyphs.AppleTerminal
                HomeTab.USAGE -> Glyphs.ChartBarXaxis
                HomeTab.HOSTS -> Glyphs.ServerRack
            }
        },
        onSelect = onSelect,
    )
}

@Composable
private fun Home(nav: NavHostController, entry: NavBackStackEntry) {
    var tab by rememberSaveable { mutableStateOf(HomeTab.AGENTS) }
    val requested by entry.savedStateHandle.getStateFlow<String?>(REQUESTED_TAB, null).collectAsState()
    LaunchedEffect(requested) {
        requested?.let { name ->
            tab = HomeTab.valueOf(name)
            entry.savedStateHandle[REQUESTED_TAB] = null
        }
    }
    val ios = LocalIos.current
    Box(Modifier.fillMaxSize().background(if (tab == HomeTab.AGENTS) ios.background else ios.groupedBackground)) {
        when (tab) {
            HomeTab.AGENTS -> AgentsTab(nav, Modifier.fillMaxSize())
            HomeTab.TERMINALS -> TerminalsTab(nav, Modifier.fillMaxSize())
            HomeTab.USAGE -> UsageTab(nav, Modifier.fillMaxSize())
            HomeTab.HOSTS -> HostsTab(nav, Modifier.fillMaxSize())
        }
        Column(Modifier.align(Alignment.BottomCenter)) {
            Warnings()
            HomeTabBar(tab) { tab = it }
        }
    }
}

internal sealed interface UiText {
    data class Resource(@StringRes val resId: Int, val args: List<Any> = emptyList()) : UiText
    data class Literal(val text: String) : UiText
}

@Composable
internal fun UiText.asString(): String = when (this) {
    is UiText.Resource -> if (args.isEmpty()) stringResource(resId) else stringResource(resId, *args.toTypedArray())
    is UiText.Literal -> text
}

internal fun fatalMessage(reason: CoreFatalReason): UiText = when (reason) {
    is CoreFatalReason.SecretKeyRead -> reason.detail?.takeIf { it.isNotBlank() }
        ?.let { UiText.Resource(R.string.fatal_secret_key_read_detail, listOf(it)) }
        ?: UiText.Resource(R.string.fatal_secret_key_read)
    is CoreFatalReason.CoreLoad -> reason.detail?.takeIf { it.isNotBlank() }
        ?.let { UiText.Resource(R.string.fatal_core_load_detail, listOf(it)) }
        ?: UiText.Resource(R.string.fatal_core_load)
    is CoreFatalReason.CoreStart -> UiText.Resource(R.string.fatal_core_start, listOf(reason.code))
    is CoreFatalReason.BridgeMessage -> UiText.Literal(reason.message)
}

internal fun warningMessage(warning: AppWarning): UiText =
    warning.bridgeMessage?.takeIf { it.isNotBlank() }?.let(UiText::Literal) ?: when (val code = warning.code) {
        AppWarningCode.SettingsNotPersisted -> UiText.Resource(R.string.warning_settings_not_persisted)
        is AppWarningCode.Unknown -> UiText.Resource(R.string.warning_unknown_problem, listOf(code.rawCode))
    }

/** The core's `warning` events, as banners that do not block anything. */
@Composable
private fun Warnings() {
    val warnings by AppState.warnings.collectAsState()
    val ios = LocalIos.current
    warnings.forEach { (code, warning) ->
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 21.dp, vertical = 4.dp).clip(RoundedCornerShape(20.dp))
                .background(ios.card).border(1.dp, ios.glassRim, RoundedCornerShape(20.dp)).padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(warningMessage(warning).asString(), style = IosType.footnote, color = ios.errorInk, modifier = Modifier.weight(1f))
            TextButton(onClick = { AppState.dismissWarning(code) }) { Text(stringResource(R.string.common_ok)) }
        }
    }
}
