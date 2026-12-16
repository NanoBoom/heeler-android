package dev.heeler.android.ui

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import dev.heeler.android.core.Agent
import dev.heeler.android.core.AppState

// Agent detail (AgentDetailView): one surface at a time, the live terminal or
// Chat, switched from the top bar. The choice is remembered, default Terminal.

private const val PREFS = "heeler"
private const val SURFACE = "agentSurface"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AgentScreen(hostId: String, paneId: String, onBack: () -> Unit) {
    val context = LocalContext.current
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

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(agent?.detailTitle ?: "Agent", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        agent?.let {
                            // iOS's header: the program, the folder, and in Chat the model and effort.
                            Text(
                                listOfNotNull(it.mark.label, it.folder, if (showChat) modelLine else null).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    if (agent?.chat == true) {
                        if (showChat) {
                            IconButton(onClick = { choose(false) }) { Icon(Icons.Default.Terminal, "Show Agent Terminal") }
                        } else {
                            IconButton(onClick = { choose(true) }) { Icon(Icons.AutoMirrored.Filled.Chat, "Show Chat") }
                        }
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
            if (showChat) {
                ChatSurface(hostId, paneId, onShowTerminal = { choose(false) })
            } else {
                TerminalSurface(hostId, paneId, agent = true, modifier = Modifier.fillMaxSize())
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShellScreen(hostId: String, paneId: String, onBack: () -> Unit) {
    val console by AppState.console.collectAsState()
    val workspaces by AppState.terminalWorkspaces.collectAsState()
    val pane = console.firstOrNull { it.hostId == hostId }?.terminals?.firstOrNull { it.paneId == paneId }
    val row = workspaces.firstNotNullOfOrNull { w -> w.terminals.firstOrNull { it.hostId == hostId && it.paneId == paneId } }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(row?.title ?: pane?.title ?: "Terminal", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        row?.subtitle?.takeIf { it.isNotEmpty() }?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        TerminalSurface(
            hostId, paneId, agent = false,
            modifier = Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding(),
        )
    }
}
