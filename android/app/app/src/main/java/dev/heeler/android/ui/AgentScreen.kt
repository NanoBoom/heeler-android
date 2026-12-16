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
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.Terminal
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
// Chat, under iOS's floating header: a glass back circle, the title capsule
// and the surface switch. The choice is remembered, default Terminal.

private const val PREFS = "heeler"
private const val SURFACE = "agentSurface"

/** The floating header (AgentDetailHeader): back, a title capsule, and trailing controls. */
@Composable
private fun DetailHeader(
    title: String,
    subtitle: @Composable (() -> Unit)?,
    onBack: () -> Unit,
    trailing: @Composable () -> Unit = {},
) {
    val ios = LocalIos.current
    Row(
        Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        GlassCircle(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Back", onClick = onBack)
        GlassCapsule(Modifier.weight(1f)) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(title, style = IosType.subheadline, fontWeight = FontWeight.SemiBold, color = ios.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                subtitle?.invoke()
            }
        }
        trailing()
    }
}

@Composable
fun AgentScreen(hostId: String, paneId: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val ios = LocalIos.current
    val console by AppState.console.collectAsState()
    val live = console.firstOrNull { it.hostId == hostId }?.agents?.firstOrNull { it.paneId == paneId }
    var last by remember { mutableStateOf<Agent?>(null) }
    if (live != null) last = live
    val agent = live ?: last
    val prefs = remember { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    var chat by remember { mutableStateOf(prefs.getString(SURFACE, "terminal") == "chat") }
    val showChat = chat && agent?.chat == true
    val chats by AppState.chats.collectAsState()
    val modelLine = chats.values.firstOrNull { it.hostId == hostId && it.paneId == paneId }?.modelLine
    fun choose(toChat: Boolean) {
        chat = toChat
        prefs.edit().putString(SURFACE, if (toChat) "chat" else "terminal").apply()
    }

    // The terminal keeps its own black; Chat sits on the app's background.
    Column(Modifier.fillMaxSize().background(if (showChat) ios.background else Color.Black)) {
        DetailHeader(
            title = agent?.detailTitle ?: "Agent",
            subtitle = agent?.let { { AgentSubtitle(it, if (showChat) modelLine else null) } },
            onBack = onBack,
        ) {
            if (agent?.chat == true) {
                if (showChat) {
                    GlassCircle(Icons.Default.Terminal, "Show Agent Terminal") { choose(false) }
                } else {
                    GlassCircle(Icons.AutoMirrored.Filled.Chat, "Show Chat") { choose(true) }
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth().navigationBarsPadding().imePadding()) {
            if (showChat) {
                ChatSurface(hostId, paneId, onShowTerminal = { choose(false) })
            } else {
                TerminalSurface(hostId, paneId, agent = true, modifier = Modifier.fillMaxSize())
            }
        }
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
