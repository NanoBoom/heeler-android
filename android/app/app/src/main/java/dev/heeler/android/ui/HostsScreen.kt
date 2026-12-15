package dev.heeler.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Key
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import dev.heeler.android.core.AppState
import dev.heeler.android.core.HostState
import dev.heeler.android.core.Machine
import dev.heeler.android.core.machines

// Hosts: the list, Add Host, Host detail, Edit Host and the device key,
// following Sources/Heeler/Hosts.

private enum class HostGroup(val title: String) {
    CANT_CONNECT("Can't Connect"), TRYING("Trying"), CONNECTED("Connected"), NOT_CONNECTED("Not Connected")
}

/** A row's subtitle, whether it reads as a problem, and its section (HostListView). */
private data class HostLine(val text: String, val problem: Boolean, val group: HostGroup)

private fun Machine.line(): HostLine {
    val status = status
    val host = primary
    status.hostKey?.let {
        val text = if (it.known == null) "The host key is not trusted" else "The host key changed"
        return HostLine(text, true, HostGroup.CANT_CONNECT)
    }
    return when (status.state) {
        HostState.CONNECTED -> HostLine(endpoint(host.username, host.address, host.port), false, HostGroup.CONNECTED)
        HostState.CONNECTING -> HostLine("Connecting…", false, HostGroup.TRYING)
        HostState.RECONNECTING -> HostLine(
            listOfNotNull(status.message, status.attempt?.let { "Attempt $it" }).joinToString(" · ").ifEmpty { "Reconnecting…" },
            false, HostGroup.TRYING,
        )
        HostState.FAILED -> HostLine(status.message ?: "Can't connect", true, HostGroup.CANT_CONNECT)
        HostState.SUSPENDED -> HostLine("Paused", false, HostGroup.NOT_CONNECTED)
        HostState.ENDED -> HostLine("Unavailable", false, HostGroup.NOT_CONNECTED)
        HostState.IDLE -> HostLine(
            if (records.all { it.kind == "unconfirmed" }) "No servers on" else endpoint(host.username, host.address, host.port),
            false, HostGroup.NOT_CONNECTED,
        )
    }
}

fun endpoint(username: String, address: String, port: Int) =
    "$username@$address" + if (port == 22) "" else ":$port"

private fun Machine.servers(): String =
    records.filter { it.kind != "unconfirmed" }
        .joinToString("  ") { serverLabel(it.kind) + if (it.sessionName.isNotEmpty()) " · ${it.sessionName}" else "" }
        .ifEmpty { "No servers on" }

val Machine.title: String get() = primary.name.ifEmpty { primary.displayName }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HostsTab(nav: NavHostController, modifier: Modifier) {
    val hosts by AppState.hosts.collectAsState()
    val machines = hosts.machines()
    Scaffold(
        modifier = modifier,
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                title = { Text("Hosts") },
                actions = {
                    IconButton(onClick = { nav.navigate(Routes.DEVICE_KEY) }) {
                        Icon(Icons.Default.Key, contentDescription = "Device Key")
                    }
                    IconButton(onClick = { nav.navigate(Routes.ADD_HOST) }) {
                        Icon(Icons.Default.Add, contentDescription = "Add Host")
                    }
                },
            )
        },
    ) { padding ->
        if (machines.isEmpty()) {
            EmptyState(
                "No Hosts",
                "Add a machine that runs Herdr, Tmux or Rex to get started.",
                Modifier.padding(padding),
            ) { Button(onClick = { nav.navigate(Routes.ADD_HOST) }) { Text("Add Host") } }
            return@Scaffold
        }
        val grouped = machines.groupBy { it.line().group }
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            for (group in HostGroup.entries) {
                val rows = grouped[group] ?: continue
                item(key = group.name) {
                    Text(
                        "${group.title}  ${rows.size}",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
                    )
                }
                items(rows, key = { it.hostId }) { machine ->
                    val line = machine.line()
                    ListItem(
                        modifier = Modifier.clickable { nav.navigate(Routes.host(machine.hostId)) },
                        headlineContent = { Text(machine.title, fontWeight = FontWeight.SemiBold) },
                        supportingContent = {
                            Column {
                                Text(
                                    line.text,
                                    color = if (line.problem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(machine.servers(), style = MaterialTheme.typography.labelSmall)
                            }
                        },
                        leadingContent = { HostDot(machine) },
                    )
                }
            }
        }
    }
}

@Composable
private fun HostDot(machine: Machine) {
    val status = machine.status
    val color = when {
        status.hostKey != null || status.state == HostState.FAILED -> MaterialTheme.colorScheme.error
        status.state == HostState.CONNECTED -> Color(0xFF40A02B)
        status.state == HostState.CONNECTING || status.state == HostState.RECONNECTING -> Color(0xFFDF8E1D)
        else -> MaterialTheme.colorScheme.outline
    }
    if (status.state == HostState.CONNECTING || status.state == HostState.RECONNECTING) {
        CircularProgressIndicator(Modifier.size(14.dp), color = color, strokeWidth = 2.dp)
    } else {
        Box(Modifier.size(12.dp).background(color, CircleShape))
    }
}
