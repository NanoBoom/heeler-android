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

@Composable
fun ShellScreen(hostId: String, paneId: String, workspaceId: String?, onBack: () -> Unit) {
    val console by AppState.console.collectAsState()
    val workspaces by AppState.terminalWorkspaces.collectAsState()
    val pane = console.firstOrNull { it.hostId == hostId }?.terminals?.firstOrNull { it.paneId == paneId }
    val row = workspaces.firstNotNullOfOrNull { w -> w.terminals.firstOrNull { it.hostId == hostId && it.paneId == paneId } }
    Column(Modifier.fillMaxSize().background(Color.Black)) {
        DetailHeader(
            title = row?.title ?: pane?.title ?: "Terminal",
            subtitle = row?.subtitle?.takeIf { it.isNotEmpty() }?.let {
                { Text(it, fontSize = 12.sp, color = LocalIos.current.label.copy(alpha = 0.6f), maxLines = 1, overflow = TextOverflow.Ellipsis) }
            },
            onBack = onBack,
        )
        TerminalSurface(
            hostId, paneId, agent = false, workspaceId = workspaceId,
            modifier = Modifier.weight(1f).fillMaxWidth().navigationBarsPadding().imePadding(),
        )
    }
}
