package dev.heeler.android.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.outlined.Folder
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.heeler.android.core.Agent
import dev.heeler.android.core.AppState
import dev.heeler.android.core.BridgeException
import dev.heeler.android.core.ShellRow
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material.icons.outlined.VerticalAlignTop
import androidx.compose.material.icons.outlined.WebAsset
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import org.json.JSONObject

// Agent detail (AgentDetailView): one surface at a time, the live terminal or
// Chat, under iOS's floating header: a glass back circle, the title capsule,
// and one capsule with the surface switch and the "…" menu. The status line
// and the agent switcher sit under the surface, in the terminal's chrome or
// in Chat's composer card. The surface choice is remembered, default
// Terminal; the header can fold to its trailing controls, as on iOS.

private const val PREFS = "heeler"
private const val SURFACE = "agentSurface"
private const val HEADER_EXPANDED = "agentHeaderExpanded"

/** The floating header (AgentDetailHeader): back, a title capsule, and trailing controls. */
@Composable
private fun DetailHeader(
    title: String?,
    subtitle: @Composable (() -> Unit)?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: @Composable () -> Unit = {},
) {
    val ios = LocalIos.current
    Row(
        modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (title != null) {
            GlassCircle(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Back", onClick = onBack)
            GlassCapsule(Modifier.weight(1f)) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(title, style = IosType.subheadline, fontWeight = FontWeight.SemiBold, color = ios.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    subtitle?.invoke()
                }
            }
        } else {
            Spacer(Modifier.weight(1f))
        }
        trailing()
    }
}

/** The surface switch's glyph: a text bubble toward Chat, a code bubble toward the terminal. */
@Composable
private fun SurfaceGlyph(toChat: Boolean) {
    val ios = LocalIos.current
    if (toChat) {
        Icon(Icons.AutoMirrored.Outlined.Chat, null, Modifier.size(22.dp), tint = ios.label)
    } else {
        Box(contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.ChatBubbleOutline, null, Modifier.size(22.dp), tint = ios.label)
            Icon(Icons.Default.Code, null, Modifier.padding(bottom = 2.dp).size(11.dp), tint = ios.label)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AgentScreen(
    hostId: String, paneId: String, onBack: () -> Unit, onNewAgent: (String, String) -> Unit, onSwitch: (String, String) -> Unit,
) {
    val context = LocalContext.current
    val ios = LocalIos.current
    val console by AppState.console.collectAsState()
    val consoleHost = console.firstOrNull { it.hostId == hostId }
    val live = consoleHost?.agents?.firstOrNull { it.paneId == paneId }
    var last by remember { mutableStateOf<Agent?>(null) }
    if (live != null) last = live
    val agent = live ?: last
    val latency = consoleHost?.latency
    val prefs = remember { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    var chat by remember { mutableStateOf(prefs.getString(SURFACE, "terminal") == "chat") }
    var expanded by remember { mutableStateOf(prefs.getBoolean(HEADER_EXPANDED, true)) }
    val showChat = chat && agent?.chat == true
    val chats by AppState.chats.collectAsState()
    val modelLine = chats.values.firstOrNull { it.hostId == hostId && it.paneId == paneId }?.modelLine
    fun choose(toChat: Boolean) {
        chat = toChat
        prefs.edit().putString(SURFACE, if (toChat) "chat" else "terminal").apply()
    }
    val menuHost = AgentMenuHost(
        onBack = onBack,
        headerExpanded = expanded,
        onToggleHeader = {
            expanded = !expanded
            prefs.edit().putBoolean(HEADER_EXPANDED, expanded).apply()
        },
        onNewAgent = { onNewAgent(hostId, paneId) },
    )
    val switcher: @Composable (Boolean, () -> Unit) -> Unit = { keyboardUp, toggleKeyboard ->
        AgentSwitcherRow(hostId, paneId, onSwitch = { onSwitch(it.hostId, it.paneId) }) {
            KeyboardToggle(keyboardUp, toggleKeyboard)
        }
    }
    val header: @Composable (Modifier) -> Unit = { modifier ->
        DetailHeader(
            title = if (expanded) agent?.detailTitle ?: "Agent" else null,
            subtitle = agent?.let { { AgentSubtitle(it, if (showChat) modelLine else null) } },
            onBack = onBack,
            modifier = modifier,
        ) {
            if (agent != null) {
                AgentMoreMenu(agent, menuHost) { open ->
                    GlassCapsule {
                        if (agent.chat) {
                            Spacer(Modifier.width(4.dp))
                            Box(
                                Modifier.width(36.dp).height(44.dp).clickable { choose(!showChat) }
                                    .semantics { contentDescription = if (showChat) "Show Agent Terminal" else "Show Chat" },
                                contentAlignment = Alignment.Center,
                            ) { SurfaceGlyph(toChat = !showChat) }
                        }
                        GlassButton(MoreGlyph, "More", width = if (agent.chat) 36.dp else 44.dp, onClick = open)
                        if (agent.chat) Spacer(Modifier.width(4.dp))
                    }
                }
            }
        }
    }

    // The terminal keeps its own black; Chat sits on the app's background.
    Box(Modifier.fillMaxSize().background(if (showChat) ios.background else Color.Black)) {
        Column(Modifier.fillMaxSize()) {
            if (expanded) header(Modifier) else Spacer(Modifier.windowInsetsPadding(WindowInsets.statusBars))
            Box(Modifier.weight(1f).fillMaxWidth().navigationBarsPadding().imePadding()) {
                if (showChat) {
                    ChatSurface(
                        hostId, paneId, onShowTerminal = { choose(false) },
                        statusLine = { state ->
                            agent?.let {
                                val permission = state?.permissionMode?.let { mode -> mode to (state.permissionTitle ?: mode) }
                                AgentStatusLine(it, latency, permission)
                            }
                        },
                        switcher = switcher,
                    )
                } else {
                    TerminalSurface(
                        hostId, paneId, agent = true, modifier = Modifier.fillMaxSize(),
                        above = {
                            // The status line takes the terminal's colors, as iOS's takes the terminal theme's.
                            CompositionLocalProvider(LocalIos provides DarkIos) {
                                agent?.let { AgentStatusLine(it, latency, modifier = Modifier.background(Color.Black).padding(vertical = 6.dp)) }
                            }
                        },
                        below = switcher,
                    )
                }
            }
        }
        if (!expanded) header(Modifier.align(Alignment.TopEnd))
    }
}

/** Under the title: the program's mark, the folder, and in Chat the model and effort. */
@Composable
private fun AgentSubtitle(agent: Agent, modelLine: String?) {
    val ios = LocalIos.current
    val quiet = ios.label.copy(alpha = 0.6f)
    Row(verticalAlignment = Alignment.CenterVertically) {
        MarkGlyph(agent.mark, 12.dp, tint = quiet)
        agent.folder?.let {
            Text(" · ", fontSize = 12.sp, color = quiet)
            Icon(Icons.Outlined.Folder, null, Modifier.size(12.dp), tint = quiet)
            Spacer(Modifier.width(3.dp))
            Text(it, fontSize = 12.sp, color = quiet, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        }
        modelLine?.let { Text(" · $it", fontSize = 12.sp, color = quiet, maxLines = 1) }
    }
}

/**
 * A shell (ShellTerminalView): the terminal under no title, as on iOS. The
 * header floats over it: Back while expanded, and the "…" menu.
 */
@Composable
fun ShellScreen(hostId: String, paneId: String, workspaceId: String?, cwd: String?, onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    var expanded by remember { mutableStateOf(prefs.getBoolean(HEADER_EXPANDED, true)) }
    var pane by remember { mutableStateOf(paneId.takeIf { it != NEW_TERMINAL }) }
    val list by AppState.terminalList.collectAsState()
    val row = list?.items.orEmpty().flatMap { it.terminals }.firstOrNull { it.hostId == hostId && it.paneId == pane }
    val header: @Composable (Modifier) -> Unit = { modifier ->
        Row(
            modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (expanded) GlassCircle(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Back", onClick = onBack)
            Spacer(Modifier.weight(1f))
            ShellMoreMenu(hostId, row, expanded, onBack) {
                expanded = !expanded
                prefs.edit().putBoolean(HEADER_EXPANDED, expanded).apply()
            }
        }
    }
    // Expanded, the header sits above the output; folded, its "…" floats over it.
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Column(Modifier.fillMaxSize()) {
            if (expanded) header(Modifier) else Spacer(Modifier.windowInsetsPadding(WindowInsets.statusBars))
            TerminalSurface(
                hostId, paneId, agent = false, workspaceId = workspaceId, cwd = cwd, onPane = { pane = it },
                modifier = Modifier.weight(1f).fillMaxWidth().navigationBarsPadding().imePadding(),
            )
        }
        if (!expanded) header(Modifier.align(Alignment.TopEnd))
    }
}

/** The shell's "…" menu: Back to Console, Copy Pane ID, Close Terminal, and the header's fold. */
@Composable
private fun ShellMoreMenu(hostId: String, row: ShellRow?, expanded: Boolean, onBack: () -> Unit, onToggleHeader: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    Box {
        GlassCircle(MoreGlyph, "More") { open = true }
        IosMenu(
            open, { open = false },
            listOf(
                MenuSection(listOf(MenuItem("Back to Console", Icons.AutoMirrored.Filled.ArrowBack, onClick = onBack))),
                MenuSection(
                    listOfNotNull(
                        row?.copyPaneId?.let { id -> MenuItem("Copy Pane ID", Icons.Outlined.Tag, subtitle = id) { copyText(context, "Pane ID", id) } },
                        MenuItem("Close Terminal", Icons.Outlined.Delete, destructive = true) { confirming = true }.takeIf { row?.closes == true },
                    ),
                    title = row?.title,
                ),
                MenuSection(
                    listOf(
                        if (expanded) MenuItem("Collapse", Icons.Outlined.VerticalAlignTop, onClick = onToggleHeader)
                        else MenuItem("Expand", Icons.Outlined.WebAsset, onClick = onToggleHeader),
                    ),
                ),
            ),
        )
    }
    if (confirming && row != null) {
        IosConfirmation(
            "Close Terminal?", "This closes the pane on the Host, ending anything running in it. Going Back instead leaves it for desktop handoff.",
            "Close Terminal",
            onConfirm = {
                scope.launch {
                    try {
                        AppState.request("terminal.closePane", JSONObject().put("hostId", hostId).put("paneId", row.paneId))
                        onBack()
                    } catch (error: BridgeException) {
                        failure = error.message
                    }
                }
            },
            onDismiss = { confirming = false },
        )
    }
    failure?.let {
        AlertDialog(
            onDismissRequest = { failure = null },
            title = { Text("Couldn't Close Terminal") },
            text = { Text(it) },
            confirmButton = { TextButton(onClick = { failure = null }) { Text("OK") } },
        )
    }
}
