package dev.heeler.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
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
import dev.heeler.android.core.HostGroup
import dev.heeler.android.core.Tone
import dev.heeler.android.core.Machine

// Hosts: the list, Add Host, Host detail, Edit Host and the device key,
// following Sources/Heeler/Hosts.

fun endpoint(username: String, address: String, port: Int) =
    "$username@$address" + if (port == 22) "" else ":$port"

val Machine.title: String get() = name

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HostsTab(nav: NavHostController, modifier: Modifier) {
    val machines by AppState.machines.collectAsState()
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
        val grouped = machines.groupBy { it.group }
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            for (group in HostGroup.entries) {
                val rows = grouped[group] ?: continue
                item(key = group.name) {
                    Row(Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(group.title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        Text("${rows.size}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    }
                }
                items(rows, key = { it.hostId }) { machine ->
                    ListItem(
                        modifier = Modifier.clickable { nav.navigate(Routes.host(machine.hostId)) },
                        headlineContent = { Text(machine.title, fontWeight = FontWeight.SemiBold) },
                        supportingContent = {
                            Column {
                                machine.subtitle?.let {
                                    Text(it, color = if (machine.isProblem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Text(machine.servers.joinToString("  ") { it.label }.ifEmpty { "No servers on" }, style = MaterialTheme.typography.labelSmall)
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
    val color = when (machine.tone) {
        Tone.UNAVAILABLE -> MaterialTheme.colorScheme.error
        Tone.CONNECTED -> Color(0xFF40A02B)
        Tone.RECONNECTING, Tone.WARNING -> Color(0xFFDF8E1D)
        Tone.PENDING, Tone.PAUSED -> MaterialTheme.colorScheme.outline
    }
    if (machine.tone == Tone.RECONNECTING || machine.tone == Tone.PENDING) {
        CircularProgressIndicator(Modifier.size(14.dp), color = color, strokeWidth = 2.dp)
    } else {
        Box(Modifier.size(12.dp).background(color, CircleShape))
    }
}
