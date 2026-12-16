package dev.heeler.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import dev.heeler.android.core.Agent
import dev.heeler.android.core.AppState
import dev.heeler.android.core.BridgeException
import dev.heeler.android.core.CardTrailing
import dev.heeler.android.core.HostState
import dev.heeler.android.core.Machine
import dev.heeler.android.core.TerminalRow
import dev.heeler.android.core.TerminalWorkspace
import dev.heeler.android.core.Tone
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

// The Console's Agents and Terminals tabs as iOS draws them: the Agents list
// flat across Hosts (ConsoleAgentsTabView, AgentCardView), the Terminals list
// by workspace (TerminalListView). Every name comes from the bridge.

/** What a Host says when it has nothing to list. */
private fun Machine.readiness(): String = when (tone) {
    Tone.CONNECTED -> "Connected"
    Tone.WARNING -> "Sync issue"
    Tone.PENDING -> "Connecting…"
    Tone.RECONNECTING -> "Reconnecting…"
    Tone.UNAVAILABLE -> if (keyIssue != null) "Host key changed" else "Can't Connect"
    Tone.PAUSED -> "Paused"
}

/** A tab's frame: the toolbar row, the large title, pull to refresh, and the list under the tab bar. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConsoleTab(
    title: String,
    nav: NavHostController,
    modifier: Modifier,
    header: LazyListScope.() -> Unit = {},
    empty: (@Composable () -> Unit)?,
    content: LazyListScope.() -> Unit,
) {
    val hosts by AppState.hosts.collectAsState()
    val machines by AppState.machines.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    Box(modifier) {
        Column(Modifier.fillMaxSize()) {
            ToolbarRow {}
            if (machines.isEmpty()) {
                LargeTitle(title)
                EmptyState("No Hosts", "Add a machine that runs Herdr, Tmux or Rex to see its Agents and Terminals here.") {
                    Button(onClick = { nav.navigate(Routes.ADD_HOST) }) { Text("Add Host") }
                }
                return@Column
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
                modifier = Modifier.fillMaxSize(),
            ) {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = ListUnderTabBar) {
                    item(key = "title") { LargeTitle(title) }
                    header()
                    if (empty != null) item(key = "empty") { empty() } else content()
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = TabBarClearance))
    }
}

@Composable
fun AgentsTab(nav: NavHostController, modifier: Modifier) {
    val console by AppState.console.collectAsState()
    val machines by AppState.machines.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    val all = console.flatMap { it.agents }.sortedBy { it.order }
    val agents = if (query.isBlank()) all else all.filter { agent ->
        val words = listOf(agent.card.title, agent.hostName) + agent.card.lines.map { it.text }
        words.any { it.contains(query.trim(), ignoreCase = true) }
    }
    ConsoleTab(
        "Agents", nav, modifier,
        header = { item(key = "search") { SearchField(query, { query = it }, "Search Agents") } },
        empty = when {
            agents.isNotEmpty() -> null
            all.isNotEmpty() -> { { EmptyState("No Results", "No Agent matches “${query.trim()}”.", Modifier.heightIn(min = 240.dp)) } }
            else -> { { NoAgents(machines) } }
        },
    ) {
        items(agents, key = { "a:${it.hostId}:${it.paneId}" }) { agent ->
            AgentRow(agent) { nav.navigate(Routes.agent(agent.hostId, agent.paneId)) }
        }
    }
}

/** No agents yet: each Host's state, so a Host still connecting says so. */
@Composable
private fun NoAgents(machines: List<Machine>) {
    val ios = LocalIos.current
    Column {
        EmptyState("No Agents", "Agents detected on your Hosts appear here.", Modifier.heightIn(min = 240.dp))
        machines.forEach { machine ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                ToneBadge(machine.tone)
                Spacer(Modifier.width(8.dp))
                Text(machine.name, style = IosType.subheadline, color = ios.label, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(machine.readiness(), style = IosType.footnote, color = ios.secondaryLabel)
            }
        }
    }
}

/** A line's right side: text entries joined by " · ", then the Checkout's totals. */
@Composable
private fun Trailing(entries: List<CardTrailing>) {
    val ios = LocalIos.current
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        val text = entries.filter { it.kind == "text" || it.kind == "host" }.joinToString(" · ") { it.text.orEmpty() }
        if (text.isNotEmpty()) Text(text, style = IosType.caption, color = ios.secondaryLabel, maxLines = 1)
        entries.filter { it.kind == "changes" }.flatMap { it.parts }.forEach { part ->
            Text(
                part.text, style = IosType.caption,
                color = when (part.tone) {
                    "added" -> ios.added
                    "removed" -> ios.removed
                    else -> ios.secondaryLabel
                },
            )
        }
        entries.firstOrNull { it.kind == "status" }?.text?.let { status ->
            Text(
                status, style = IosType.caption2, fontWeight = FontWeight.Medium, color = ios.secondaryLabel,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(ios.tertiaryFill).padding(horizontal = 6.dp, vertical = 1.dp),
            )
        }
    }
}

@Composable
private fun AgentRow(agent: Agent, onClick: () -> Unit) {
    val ios = LocalIos.current
    val card = agent.card
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).testTag("agent-row")
            .padding(start = 20.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AgentAvatar(agent.mark, agent.status)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    listOfNotNull(card.title, card.qualifier).joinToString(" · "), style = IosType.headline, color = ios.label,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Trailing(card.trailing)
            }
            card.lines.forEach { line ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        line.text, style = IosType.caption, color = ios.secondaryLabel,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Trailing(line.trailing)
                }
            }
        }
        Spacer(Modifier.width(6.dp))
        Chevron()
    }
}

@Composable
fun TerminalsTab(nav: NavHostController, modifier: Modifier) {
    val console by AppState.console.collectAsState()
    val workspaces by AppState.terminalWorkspaces.collectAsState()
    val machines by AppState.machines.collectAsState()
    val connected = console.map { it.hostId }.toSet()
    var collapsed by rememberSaveable { mutableStateOf(setOf<String>()) }
    // A Host that can open a shell but lists none still offers New Terminal.
    val bare = machines.mapNotNull { machine ->
        val record = machine.records.firstOrNull { it.kind in NEW_TERMINAL_KINDS && it.hostId in connected } ?: return@mapNotNull null
        if (workspaces.any { w -> machine.records.any { it.hostId == w.hostId } }) null else machine to record.hostId
    }
    ConsoleTab(
        "Terminals", nav, modifier,
        empty = if (workspaces.isEmpty() && bare.isEmpty()) {
            { EmptyState("No Terminals", "Shell panes on your Hosts appear here.", Modifier.heightIn(min = 320.dp)) }
        } else null,
    ) {
        for (workspace in workspaces) {
            val key = "${workspace.hostId}/${workspace.workspaceId}"
            val isCollapsed = key in collapsed
            item(key = "h:$key") {
                SectionHeader(workspace.title, workspace.hostName, isCollapsed, onToggle = {
                    collapsed = if (isCollapsed) collapsed - key else collapsed + key
                })
            }
            if (!isCollapsed) item(key = "c:$key") { WorkspaceCard(workspace, newTerminal = workspace.hostId in connected, nav) }
        }
        for ((machine, hostId) in bare) {
            item(key = "b:$hostId") {
                SectionHeader(machine.name, null, collapsed = false, onToggle = {})
                InsetCard { NewTerminalRow { nav.navigate(Routes.shell(hostId, NEW_TERMINAL)) } }
            }
        }
    }
}

@Composable
private fun WorkspaceCard(workspace: TerminalWorkspace, newTerminal: Boolean, nav: NavHostController) {
    InsetCard(Modifier.padding(bottom = 8.dp)) {
        workspace.terminals.forEachIndexed { index, row ->
            if (index > 0) RowSeparator(start = 62.dp)
            PaneRow(row) { nav.navigate(Routes.shell(row.hostId, row.paneId)) }
        }
        if (newTerminal) {
            if (workspace.terminals.isNotEmpty()) RowSeparator(start = 62.dp)
            NewTerminalRow { nav.navigate(Routes.shell(workspace.hostId, NEW_TERMINAL, workspace.workspaceId)) }
        }
    }
}

/** The pane ID a shell route carries to open a new terminal instead of an existing pane. */
const val NEW_TERMINAL = "new"

/** Servers whose Hosts `terminal.new` can open a shell on (BRIDGE.md). */
private val NEW_TERMINAL_KINDS = setOf("tmux", "herdrTUI", "herdrCore")

@Composable
private fun PaneRow(row: TerminalRow, onClick: () -> Unit) {
    val ios = LocalIos.current
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).testTag("terminal-row").padding(start = 20.dp, end = 14.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(ios.tertiaryFill), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.Terminal, null, Modifier.size(17.dp), tint = ios.secondaryLabel)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                row.title, style = IosType.subheadline, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium,
                color = ios.label, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(row.subtitle, style = IosType.footnote, color = ios.secondaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        row.command?.let {
            Text(
                it, style = IosType.caption2, fontFamily = FontFamily.Monospace, color = ios.workingInk,
                modifier = Modifier.padding(start = 8.dp).clip(RoundedCornerShape(50)).background(ios.orange.copy(alpha = 0.15f))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
        Spacer(Modifier.width(6.dp))
        Chevron()
    }
}

@Composable
private fun NewTerminalRow(onClick: () -> Unit) {
    val ios = LocalIos.current
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).testTag("new-terminal").padding(start = 20.dp, end = 14.dp).heightIn(min = 52.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(30.dp), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.Add, null, Modifier.size(20.dp), tint = ios.secondaryLabel)
        }
        Spacer(Modifier.width(12.dp))
        Text("New Terminal", style = IosType.subheadline, color = ios.secondaryLabel)
    }
}
