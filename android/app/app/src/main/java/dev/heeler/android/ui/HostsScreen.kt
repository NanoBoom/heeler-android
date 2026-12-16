package dev.heeler.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.LaptopMac
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import dev.heeler.android.core.AppState
import dev.heeler.android.core.HostGroup
import dev.heeler.android.core.Machine
import dev.heeler.android.core.MachineServer
import dev.heeler.android.core.Tone
import kotlinx.coroutines.launch
import org.json.JSONObject

// Hosts (HostListView, HostMachineRow): grouped by what each Host needs from
// the user, as the bridge files them; each row a Host with its servers' chips.

fun endpoint(username: String, address: String, port: Int) =
    "$username@$address" + if (port == 22) "" else ":$port"

val Machine.title: String get() = name

/** HostIcon's SF Symbol, as the nearest Material icon. */
fun hostIcon(icon: String): ImageVector = when (icon) {
    "desktop" -> Icons.Default.DesktopWindows
    "laptop" -> Icons.Default.LaptopMac
    "macMini", "macStudio", "macPro", "pc" -> Icons.Default.Computer
    "cloud" -> Icons.Default.Cloud
    "board" -> Icons.Default.Memory
    "nas" -> Icons.Default.Storage
    "container" -> Icons.Default.Inventory2
    "home" -> Icons.Default.Home
    else -> Icons.Default.Dns
}

@Composable
fun HostsTab(nav: NavHostController, modifier: Modifier) {
    val machines by AppState.machines.collectAsState()
    var collapsed by rememberSaveable { mutableStateOf(setOf<String>()) }
    Column(modifier) {
        ToolbarRow {
            GlassCapsule {
                GlassButton(Icons.Default.Settings, "Settings") { nav.navigate(OverlayRoutes.SETTINGS) }
                GlassButton(Icons.Default.Key, "Device Key") { nav.navigate(Routes.DEVICE_KEY) }
                GlassButton(Icons.Default.Add, "Add Host") { nav.navigate(Routes.ADD_HOST) }
            }
        }
        if (machines.isEmpty()) {
            LargeTitle("Hosts")
            EmptyState("No Hosts", "Add a machine that runs Herdr, Tmux or Rex to get started.") {
                Button(onClick = { nav.navigate(Routes.ADD_HOST) }) { Text("Add Host") }
            }
            return@Column
        }
        val grouped = machines.groupBy { it.group }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = ListUnderTabBar) {
            item(key = "title") { LargeTitle("Hosts") }
            for (group in HostGroup.entries) {
                val rows = grouped[group] ?: continue
                val isCollapsed = group.name in collapsed
                item(key = "g:" + group.name) {
                    GroupHeader(group, rows.size, isCollapsed) {
                        collapsed = if (isCollapsed) collapsed - group.name else collapsed + group.name
                    }
                }
                if (!isCollapsed) item(key = "c:" + group.name) {
                    InsetCard(Modifier.padding(bottom = 8.dp)) {
                        rows.forEachIndexed { index, machine ->
                            if (index > 0) RowSeparator(start = 48.dp)
                            HostRow(machine) { nav.navigate(Routes.host(machine.hostId)) }
                        }
                    }
                }
            }
        }
    }
}

/** A group's header: its name and count, collapsing the group on tap. */
@Composable
private fun GroupHeader(group: HostGroup, count: Int, collapsed: Boolean, onToggle: () -> Unit) {
    val ios = LocalIos.current
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(group.title, style = IosType.subheadline, fontWeight = FontWeight.SemiBold, color = ios.secondaryLabel)
        Spacer(Modifier.width(6.dp))
        Text("$count", style = IosType.footnote, fontWeight = FontWeight.Medium, color = ios.tertiaryLabel)
        Spacer(Modifier.weight(1f))
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight, null,
            Modifier.size(18.dp).rotate(if (collapsed) 0f else 90f), tint = ios.tertiaryLabel,
        )
    }
}

@Composable
private fun HostGlyph(machine: Machine) = HostStatusGlyph(machine.icon, machine.tone)

/** The server glyph with the Host's state on its corner (HostStatusGlyph). */
@Composable
fun HostStatusGlyph(icon: String, tone: Tone, cutout: Color = LocalIos.current.card) {
    val ios = LocalIos.current
    Box(Modifier.size(24.dp, 22.dp)) {
        Icon(
            hostIcon(icon), null, Modifier.size(20.dp).align(Alignment.TopStart),
            tint = if (tone == Tone.UNAVAILABLE) ios.tertiaryLabel else ios.secondaryLabel,
        )
        Box(
            Modifier.align(Alignment.BottomEnd).size(12.dp).clip(CircleShape).background(cutout),
            contentAlignment = Alignment.Center,
        ) { ToneBadge(tone) }
    }
}

@Composable
private fun HostRow(machine: Machine, onClick: () -> Unit) {
    val ios = LocalIos.current
    val scope = rememberCoroutineScope()
    val retry = machine.servers.filter { it.offersRetry }
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 16.dp, end = 14.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HostGlyph(machine)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(1.5.dp)) {
                Text(machine.name, style = IosType.subheadline, fontWeight = FontWeight.SemiBold, color = ios.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                machine.subtitle?.let {
                    Text(
                        it, style = IosType.footnote, color = if (machine.isProblem) ios.errorInk else ios.secondaryLabel,
                        maxLines = if (machine.isProblem) 2 else 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            ServerChips(machine.servers)
        }
        machine.trailing?.let {
            Spacer(Modifier.width(8.dp))
            Text(it, style = IosType.caption2, color = ios.tertiaryLabel, maxLines = 1)
        }
        if (retry.isNotEmpty()) {
            Box(
                Modifier.size(44.dp).clickable {
                    retry.forEach { server -> scope.launch { runCatching { AppState.request("host.retry", JSONObject().put("hostId", server.hostId)) } } }
                }.semantics { contentDescription = "Retry" },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.size(28.dp).clip(CircleShape).background(if (ios.dark) ios.tertiaryFill else ios.quaternaryFill),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Default.Refresh, null, Modifier.size(16.dp), tint = ios.secondaryLabel) }
            }
        } else {
            Spacer(Modifier.width(4.dp))
            Chevron()
        }
    }
}

/** Each server that is on, as a chip in its state's colors (HostServerChips). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ServerChips(servers: List<MachineServer>) {
    val ios = LocalIos.current
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (servers.isEmpty()) Chip("No servers on", ios.tertiaryLabel, ios.quaternaryFill, attention = false)
        servers.take(4).forEach { server ->
            val (ink, fill) = when (server.tone) {
                Tone.CONNECTED -> (if (ios.dark) ios.green.copy(alpha = 0.9f) else Color(0xFF178036)) to ios.green.copy(alpha = if (ios.dark) 0.14f else 0.12f)
                Tone.WARNING, Tone.RECONNECTING -> (if (ios.dark) ios.orange.copy(alpha = 0.95f) else Color(0xFFC26100)) to ios.orange.copy(alpha = if (ios.dark) 0.16f else 0.13f)
                Tone.UNAVAILABLE -> (if (ios.dark) ios.red.copy(alpha = 0.95f) else Color(0xFFD11F24)) to ios.red.copy(alpha = if (ios.dark) 0.16f else 0.11f)
                Tone.PENDING -> ios.secondaryLabel to ios.tertiaryFill
                Tone.PAUSED -> ios.tertiaryLabel to ios.quaternaryFill
            }
            Chip(server.label, ink, fill, attention = server.tone != Tone.CONNECTED && server.tone != Tone.PAUSED)
        }
        if (servers.size > 4) Chip("+${servers.size - 4} more", ios.secondaryLabel, ios.tertiaryFill, attention = false)
    }
}

@Composable
private fun Chip(text: String, ink: Color, fill: Color, attention: Boolean) {
    Text(
        text, style = IosType.caption2, fontWeight = if (attention) FontWeight.SemiBold else FontWeight.Medium, color = ink, maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(fill).padding(horizontal = 7.dp, vertical = 2.5.dp),
    )
}
