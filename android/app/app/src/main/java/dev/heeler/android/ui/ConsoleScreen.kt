package dev.heeler.android.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import dev.heeler.android.R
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
@StringRes
internal fun Machine.readinessRes(): Int = when (tone) {
    Tone.CONNECTED -> R.string.host_status_connected
    Tone.WARNING -> R.string.host_status_sync_issue
    Tone.PENDING -> R.string.host_status_connecting
    Tone.RECONNECTING -> R.string.host_status_reconnecting
    Tone.UNAVAILABLE -> if (keyIssue != null) R.string.host_status_host_key_changed else R.string.host_status_cannot_connect
    Tone.PAUSED -> R.string.host_status_paused
}

/** A tab's frame: the toolbar row, the large title, pull to refresh, and the list under the tab bar. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConsoleTab(
    title: String,
    nav: NavHostController,
    modifier: Modifier,
    toolbar: @Composable RowScope.() -> Unit = {},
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
            ToolbarRow { if (machines.isNotEmpty()) toolbar() }
            if (machines.isEmpty()) {
                LargeTitle(title)
                EmptyState(stringResource(R.string.hosts_empty_title), stringResource(R.string.console_no_hosts_message)) {
                    Button(onClick = ::openAddHost) { Text(stringResource(R.string.hosts_add_host)) }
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

/** A line's right side: text entries joined by " · ", then the Checkout's totals. */
@Composable
internal fun Trailing(entries: List<CardTrailing>) {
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
internal fun AgentRow(agent: Agent) {
    val ios = LocalIos.current
    val card = agent.card
    Row(
        Modifier.fillMaxWidth().testTag("agent-row")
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

/** The pane ID a shell route carries to open a new terminal instead of an existing pane. */
const val NEW_TERMINAL = "new"

/** Servers whose Hosts `terminal.new` can open a shell on (BRIDGE.md). */
val NEW_TERMINAL_KINDS = setOf("tmux", "herdrTUI", "herdrCore")
