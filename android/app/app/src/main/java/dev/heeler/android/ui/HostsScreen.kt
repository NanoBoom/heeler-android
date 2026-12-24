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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import dev.heeler.android.R
import dev.heeler.android.core.AppState
import dev.heeler.android.core.BridgeException
import dev.heeler.android.core.HostGroup
import dev.heeler.android.core.HostMetric
import dev.heeler.android.core.Machine
import dev.heeler.android.core.MetricLevel
import dev.heeler.android.core.ServerChip
import dev.heeler.android.core.Tone
import kotlinx.coroutines.launch
import org.json.JSONObject

// Hosts (HostListView, HostMachineRow): grouped by what each Host needs from
// the user, as the bridge files them; each row a Host with its servers' chips.

fun endpoint(username: String, address: String, port: Int) =
    "$username@$address" + if (port == 22) "" else ":$port"

val Machine.title: String get() = name

/** HostIcon's SF Symbol (HostIcon.symbolName). */
fun hostIcon(icon: String): ImageVector = when (icon) {
    "desktop" -> Glyphs.Desktopcomputer
    "laptop" -> Glyphs.Laptopcomputer
    "macMini" -> Glyphs.Macmini
    "macStudio" -> Glyphs.Macstudio
    "macPro" -> Glyphs.MacproGen3
    "pc" -> Glyphs.Pc
    "cloud" -> Glyphs.Cloud
    "board" -> Glyphs.Cpu
    "nas" -> Glyphs.Externaldrive
    "container" -> Glyphs.Shippingbox
    "home" -> Glyphs.House
    else -> Glyphs.ServerRack
}

@Composable
fun HostsTab(nav: NavHostController, modifier: Modifier) {
    val machines by AppState.machines.collectAsState()
    var collapsed by rememberSaveable { mutableStateOf(setOf<String>()) }
    // While the list shows, Swift reads each Host's load and looks for new servers.
    DisposableEffect(Unit) {
        AppState.send("host.listVisible", JSONObject().put("visible", true))
        onDispose { AppState.send("host.listVisible", JSONObject().put("visible", false)) }
    }
    Column(modifier) {
        // As iOS's: Sort Hosts leading, the Host actions in one capsule, Settings in a circle of its own.
        val sort by AppState.hostSort.collectAsState()
        var sorting by remember { mutableStateOf(false) }
        ToolbarRow(leading = {
            sort?.let { sort ->
                Box {
                    GlassCircle(Glyphs.ArrowUpArrowDown, stringResource(R.string.hosts_sort)) { sorting = true }
                    IosMenu(
                        sorting, { sorting = false },
                        listOf(
                            MenuSection(
                                sort.orders.map { (order, title) ->
                                    MenuItem(title, checked = order == sort.order) { AppState.send("host.sort", JSONObject().put("order", order)) }
                                },
                                title = stringResource(R.string.hosts_sort_by),
                            ),
                        ),
                    )
                }
            }
        }) {
            GlassCapsule {
                GlassButton(Glyphs.Key, stringResource(R.string.hosts_device_key)) { nav.navigate(Routes.DEVICE_KEY) }
                GlassButton(Glyphs.Plus, stringResource(R.string.hosts_add_host)) { openAddHost() }
            }
            GlassCircle(Glyphs.Gearshape, stringResource(R.string.settings_title)) { nav.navigate(SettingsRoutes.ROOT) }
        }
        if (machines.isEmpty()) {
            LargeTitle(stringResource(R.string.tab_hosts))
            EmptyState(stringResource(R.string.hosts_empty_title), stringResource(R.string.hosts_empty_message)) {
                Button(onClick = ::openAddHost) { Text(stringResource(R.string.hosts_add_host)) }
            }
            return@Column
        }
        val grouped = machines.groupBy { it.group }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = ListUnderTabBar) {
            item(key = "title") { LargeTitle(stringResource(R.string.tab_hosts)) }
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
                            HostListRow(machine, nav)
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
        Text(stringResource(group.titleRes), style = IosType.subheadline, fontWeight = FontWeight.SemiBold, color = ios.secondaryLabel)
        Spacer(Modifier.width(6.dp))
        Text("$count", style = IosType.footnote, fontWeight = FontWeight.Medium, color = ios.tertiaryLabel)
        Spacer(Modifier.weight(1f))
        Icon(
            Glyphs.ChevronRight, null,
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

/** A Host's row with iOS's context menu (Edit, Remove Host) and its swipe to remove, which asks first. */
@Composable
private fun HostListRow(machine: Machine, nav: NavHostController) {
    val ios = LocalIos.current
    val scope = rememberCoroutineScope()
    var removal by remember { mutableStateOf<JSONObject?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf(false) }
    fun askToRemove() = scope.launch {
        try {
            removal = AppState.request("host.removal", JSONObject().put("hostId", machine.hostId)).optJSONObject("confirmation")
        } catch (error: BridgeException) {
            failure = error.message
        }
    }
    ActionRow(
        background = ios.card,
        onClick = {
            AppState.send("host.seen", JSONObject().put("hostId", machine.hostId))
            nav.navigate(Routes.host(machine.hostId))
        },
        trailing = listOf(SwipeAction(stringResource(R.string.common_remove), Glyphs.Trash, ios.red) { askToRemove() }),
        menu = listOf(
            MenuSection(
                listOf(
                    MenuItem(stringResource(R.string.common_edit), Glyphs.Pencil) { editing = true },
                    MenuItem(stringResource(R.string.hosts_remove_host), Glyphs.Trash, destructive = true) { askToRemove() },
                ),
            ),
        ),
    ) { HostRow(machine) }
    if (editing) EditHostSheet(machine.hostId) { editing = false }
    removal?.let { ask ->
        IosConfirmation(
            ask.optString("title"), ask.optString("message"), ask.optString("button"),
            onConfirm = {
                scope.launch {
                    try {
                        AppState.request("host.remove", JSONObject().put("hostId", machine.hostId))
                    } catch (error: BridgeException) {
                        failure = error.message
                    }
                }
            },
            onDismiss = { removal = null },
        )
    }
    failure?.let {
        AlertDialog(
            onDismissRequest = { failure = null },
            title = { Text(stringResource(R.string.hosts_could_not_remove)) },
            text = { Text(it) },
            confirmButton = { TextButton(onClick = { failure = null }) { Text(stringResource(R.string.common_ok)) } },
        )
    }
}

@Composable
private fun HostRow(machine: Machine) {
    val ios = LocalIos.current
    val scope = rememberCoroutineScope()
    val retry = machine.servers.filter { it.offersRetry }
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 14.dp, top = 10.dp, bottom = 10.dp),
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
            ServerChips(machine.chips)
            if (machine.metrics.isNotEmpty()) MetricsLine(machine.metrics, Modifier.padding(top = 1.dp))
        }
        machine.trailing?.let {
            Spacer(Modifier.width(8.dp))
            Text(it, style = IosType.caption2, color = ios.tertiaryLabel, maxLines = 1)
        }
        if (retry.isNotEmpty()) {
            val retryLabel = stringResource(R.string.common_retry)
            Box(
                Modifier.size(44.dp).clickable {
                    retry.forEach { server -> scope.launch { runCatching { AppState.request("host.retry", JSONObject().put("hostId", server.hostId)) } } }
                }.semantics { contentDescription = retryLabel },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.size(28.dp).clip(CircleShape).background(if (ios.dark) ios.tertiaryFill else ios.quaternaryFill),
                    contentAlignment = Alignment.Center,
                ) { Icon(Glyphs.ArrowClockwise, null, Modifier.size(16.dp), tint = ios.secondaryLabel) }
            }
        } else {
            Spacer(Modifier.width(4.dp))
            Chevron()
        }
    }
}

/** The server chips (HostServerChips), as the bridge lays them out. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ServerChips(chips: List<ServerChip>) {
    val ios = LocalIos.current
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        chips.forEach { chip ->
            if (chip.found) {
                FoundChip(chip.text)
                return@forEach
            }
            val (ink, fill) = when (chip.tone) {
                Tone.CONNECTED -> (if (ios.dark) ios.green.copy(alpha = 0.9f) else Color(0xFF178036)) to ios.green.copy(alpha = if (ios.dark) 0.14f else 0.12f)
                Tone.WARNING, Tone.RECONNECTING -> warningInk() to ios.orange.copy(alpha = if (ios.dark) 0.16f else 0.13f)
                Tone.UNAVAILABLE -> unavailableInk() to ios.red.copy(alpha = if (ios.dark) 0.16f else 0.11f)
                Tone.PENDING -> ios.secondaryLabel to ios.tertiaryFill
                Tone.PAUSED, null -> ios.tertiaryLabel to ios.quaternaryFill
            }
            val attention = chip.tone == Tone.WARNING || chip.tone == Tone.RECONNECTING || chip.tone == Tone.UNAVAILABLE
            Text(
                chip.text, style = IosType.caption2, fontWeight = if (attention) FontWeight.SemiBold else FontWeight.Medium, color = ink, maxLines = 1,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(fill).padding(horizontal = 7.dp, vertical = 2.5.dp),
            )
        }
    }
}

/** HostStatusInk: the warning and failure inks of chips and figures. */
@Composable
private fun warningInk(): Color = LocalIos.current.let { if (it.dark) it.orange.copy(alpha = 0.95f) else Color(0xFFC26100) }

@Composable
private fun unavailableInk(): Color = LocalIos.current.let { if (it.dark) it.red.copy(alpha = 0.95f) else Color(0xFFD11F24) }

/** A server found running and off (HostFoundServerChip): dashed, with a plus, in the tint. */
@Composable
private fun FoundChip(text: String) {
    val ios = LocalIos.current
    val rim = ios.accent.copy(alpha = 0.6f)
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(ios.accent.copy(alpha = 0.08f))
            .drawBehind {
                val stroke = 1.dp.toPx()
                drawRoundRect(
                    rim, topLeft = Offset(stroke / 2, stroke / 2), size = Size(size.width - stroke, size.height - stroke),
                    cornerRadius = CornerRadius(size.height / 2),
                    style = Stroke(stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.dp.toPx()))),
                )
            }
            .padding(horizontal = 7.dp, vertical = 2.5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Icon(Glyphs.Plus, null, Modifier.size(9.dp), tint = ios.accent)
        Text(text, style = IosType.caption2, fontWeight = FontWeight.SemiBold, color = ios.accent, maxLines = 1)
    }
}

/** The Host's CPU, memory and disk under its chips (HostSystemMetricsLine). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MetricsLine(metrics: List<HostMetric>, modifier: Modifier = Modifier) {
    val ios = LocalIos.current
    FlowRow(
        modifier.clearAndSetSemantics { contentDescription = metrics.joinToString(", ") { it.spoken } },
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        metrics.forEach { metric ->
            val ink = when (metric.level) {
                MetricLevel.NORMAL -> ios.secondaryLabel
                MetricLevel.HIGH -> warningInk()
                MetricLevel.CRITICAL -> unavailableInk()
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                glyph(metric.symbol)?.let { Icon(it, null, Modifier.size(11.dp), tint = ink) }
                Text(
                    metric.text, style = IosType.caption2.copy(fontFeatureSettings = "tnum"), color = ink,
                    fontWeight = if (metric.level == MetricLevel.NORMAL) FontWeight.Normal else FontWeight.SemiBold,
                )
            }
        }
    }
}
