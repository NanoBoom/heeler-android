package dev.heeler.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import dev.heeler.android.core.Agent
import dev.heeler.android.core.AgentStatus
import dev.heeler.android.core.AppState
import dev.heeler.android.core.BridgeException
import dev.heeler.android.core.HostState
import dev.heeler.android.core.Machine
import dev.heeler.android.core.CardTrailing
import dev.heeler.android.core.TerminalRow
import dev.heeler.android.core.Tone
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

// The Console's Agents and Terminals tabs, grouped by Host as iOS's "By Host"
// mode (ConsoleAgentsTabView, TerminalListView).

/** The title without a leading spinner or status glyph, else the name, else the program. */
val Agent.displayTitle: String
    get() = title.trimStart { !it.isLetterOrDigit() }.ifEmpty { name ?: programName(kind) }

fun programName(kind: String) = when (kind) {
    "claude" -> "Claude Code"
    "codex" -> "Codex"
    else -> kind.replaceFirstChar { it.uppercase() }
}

/** iOS's order (ConsoleAgent): agents that need the user first, then done, working, idle. */
private val AgentStatus.bucket: Int
    get() = when (this) {
        AgentStatus.BLOCKED, AgentStatus.ERROR -> 0
        AgentStatus.DONE -> 1
        AgentStatus.WORKING -> 2
        AgentStatus.IDLE -> 3
        AgentStatus.UNKNOWN -> 4
    }

/** What a Host's section header says beside its name when it has nothing to list. */
private fun Machine.readiness(empty: String): String? = when (tone) {
    Tone.CONNECTED -> empty
    Tone.WARNING -> "Sync issue"
    Tone.PENDING -> "Connecting…"
    Tone.RECONNECTING -> "Reconnecting…"
    Tone.UNAVAILABLE -> if (keyIssue != null) "Host key changed" else "Can't Connect"
    Tone.PAUSED -> "Paused"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConsoleTab(
    title: String,
    nav: NavHostController,
    modifier: Modifier,
    emptyTitle: String,
    emptyText: String,
    listed: Boolean,
    content: LazyListScope.() -> Unit,
) {
    val hosts by AppState.hosts.collectAsState()
    val machines by AppState.machines.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    Scaffold(
        modifier = modifier,
        contentWindowInsets = WindowInsets(0),
        topBar = { TopAppBar(title = { Text(title) }) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        if (machines.isEmpty()) {
            EmptyState(
                "No Hosts",
                "Add a machine that runs Herdr, Tmux or Rex to see its Agents and Terminals here.",
                Modifier.padding(padding),
            ) { Button(onClick = { nav.navigate(Routes.ADD_HOST) }) { Text("Add Host") } }
            return@Scaffold
        }
        // Pull to refresh: reconnect every Host that is not connected, and ask for fresh snapshots.
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = {
                refreshing = true
                scope.launch {
                    val retries = hosts.filter { it.status.state != HostState.CONNECTED || it.status.hostKey != null }
                        .map { host -> async { runCatching { AppState.request("host.retry", JSONObject().put("hostId", host.hostId)) } } }
                    try {
                        AppState.request("state.resync")
                    } catch (error: BridgeException) {
                        snackbar.showSnackbar(error.message)
                    }
                    delay(500)
                    refreshing = false
                    retries.awaitAll()
                }
            },
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            LazyColumn(Modifier.fillMaxSize(), content = content)
            if (!listed) EmptyState(emptyTitle, emptyText)
        }
    }
}

@Composable
private fun HostHeader(machine: Machine, note: String?) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(machine.title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        if (note != null) {
            Spacer(Modifier.width(8.dp))
            Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun AgentsTab(nav: NavHostController, modifier: Modifier) {
    val console by AppState.console.collectAsState()
    val machines by AppState.machines.collectAsState()
    val byHost = console.associateBy { it.hostId }
    val groups = machines.map { machine ->
        machine to machine.records.flatMap { byHost[it.hostId]?.agents.orEmpty() }.sortedBy { it.status.bucket }
    }
    ConsoleTab(
        "Agents", nav, modifier, "No Agents", "Agents detected on your Hosts appear here.",
        listed = groups.any { it.second.isNotEmpty() },
    ) {
        for ((machine, agents) in groups) {
            item(key = "h:" + machine.hostId) {
                HostHeader(machine, if (agents.isEmpty()) machine.readiness("No Agents") else null)
            }
            items(agents, key = { "a:${it.hostId}:${it.paneId}" }) { agent ->
                AgentRow(agent) { nav.navigate(Routes.agent(agent.hostId, agent.paneId)) }
            }
        }
    }
}

/** The text of a row's right side: text entries joined by " · ", then the totals. */
@Composable
private fun TrailingText(entries: List<CardTrailing>) {
    val text = entries.filter { it.kind != "changes" && it.text != null }.joinToString(" · ") { it.text.orEmpty() }
    val parts = entries.filter { it.kind == "changes" }.flatMap { it.parts }
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (text.isNotEmpty()) Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        parts.forEach { part ->
            Text(
                part.text, style = MaterialTheme.typography.bodySmall,
                color = when (part.tone) {
                    "added" -> Color(0xFF56D364)
                    "removed" -> Color(0xFFFFA198)
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}

@Composable
private fun AgentRow(agent: Agent, onClick: () -> Unit) {
    val card = agent.card
    ListItem(
        modifier = Modifier.clickable(onClick = onClick).testTag("agent-row"),
        leadingContent = { StatusRing(agent.status, size = 18.dp) },
        headlineContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    listOfNotNull(card.title, card.qualifier).joinToString(" · "),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f),
                )
                TrailingText(card.trailing)
            }
        },
        supportingContent = {
            Column {
                card.lines.forEach { line ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(line.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        TrailingText(line.trailing)
                    }
                }
            }
        },
    )
    HorizontalDivider(Modifier.padding(start = 56.dp))
}

@Composable
fun TerminalsTab(nav: NavHostController, modifier: Modifier) {
    val console by AppState.console.collectAsState()
    val workspaces by AppState.terminalWorkspaces.collectAsState()
    val machines by AppState.machines.collectAsState()
    val connected = console.map { it.hostId }.toSet()
    ConsoleTab(
        "Terminals", nav, modifier, "No Terminals", "Shell panes on your Hosts appear here.",
        listed = workspaces.isNotEmpty(),
    ) {
        for (workspace in workspaces) {
            item(key = "w:${workspace.hostId}:${workspace.workspaceId}") {
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(workspace.title, style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.width(6.dp))
                    Text(workspace.hostName, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            items(workspace.terminals, key = { "t:${it.hostId}:${it.paneId}" }) { row ->
                PaneRow(row) { nav.navigate(Routes.shell(row.hostId, row.paneId)) }
            }
        }
        for (machine in machines) {
            machine.records.firstOrNull { it.kind in NEW_TERMINAL_KINDS && it.hostId in connected }?.let { record ->
                item(key = "n:" + record.hostId) {
                    TextButton(
                        onClick = { nav.navigate(Routes.shell(record.hostId, NEW_TERMINAL)) },
                        modifier = Modifier.padding(start = 8.dp),
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(if (machines.size > 1) "New Terminal on ${machine.name}" else "New Terminal")
                    }
                }
            }
        }
    }
}

/** The pane ID a shell route carries to open a new terminal instead of an existing pane. */
const val NEW_TERMINAL = "new"

/** Servers whose Hosts `terminal.new` can open a shell on (BRIDGE.md). */
private val NEW_TERMINAL_KINDS = setOf("tmux", "herdrTUI", "herdrCore")

@Composable
private fun PaneRow(row: TerminalRow, onClick: () -> Unit) {
    ListItem(
        modifier = Modifier.clickable(onClick = onClick).testTag("terminal-row"),
        headlineContent = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    row.title, fontFamily = FontFamily.Monospace, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                )
                row.command?.let {
                    Box(
                        Modifier
                            .background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(50))
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    ) { Text(it, style = MaterialTheme.typography.labelSmall) }
                }
            }
        },
        supportingContent = { Text(row.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis) },
    )
    HorizontalDivider(Modifier.padding(start = 16.dp))
}
