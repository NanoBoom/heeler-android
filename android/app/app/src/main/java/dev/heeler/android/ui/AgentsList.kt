package dev.heeler.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallSplit
import androidx.compose.material.icons.automirrored.filled.FormatIndentIncrease
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.outlined.Book
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.SpaceDashboard
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import dev.heeler.android.core.Agent
import dev.heeler.android.core.AgentList
import dev.heeler.android.core.AgentStatus
import dev.heeler.android.core.AppState
import dev.heeler.android.core.ListEmpty
import dev.heeler.android.core.ListItem
import dev.heeler.android.core.Machine
import dev.heeler.android.core.StatusPill
import dev.heeler.android.core.Tone
import org.json.JSONObject

// The Agents tab as iOS lays it out (ConsoleAgentsTabView): the toolbar's
// Filter, Presentation and New, the search field, and the rows the bridge
// orders and groups (BRIDGE.md, `agentList`): flat, By Host under each
// Host's header, or By Workspace in a card per workspace.

@Composable
fun AgentsTab(nav: NavHostController, modifier: Modifier) {
    val console by AppState.console.collectAsState()
    val list by AppState.agentList.collectAsState()
    val machines by AppState.machines.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    val agents = console.flatMap { it.agents }.associateBy { it.hostId to it.paneId }
    val items = list?.items.orEmpty().filter { it.kind != "agent" || (it.hostId to it.paneId) in agents }
    ConsoleTab(
        "Agents", nav, modifier,
        toolbar = { AgentsToolbar(list, nav) },
        header = {
            item(key = "search") {
                SearchField(query, {
                    query = it
                    AppState.send("list.search", JSONObject().put("query", it))
                }, "Search Agents")
            }
        },
        empty = if (items.isNotEmpty()) null else {
            { AgentsEmpty(list?.empty, machines, nav) }
        },
    ) {
        items.forEachIndexed { index, item ->
            val key = when (item.kind) {
                "agent" -> "a:${item.hostId}:${item.paneId}"
                "checkout" -> "c:${item.card}:${item.workspaceId}"
                else -> "${item.kind}:${item.card ?: item.hostId}"
            }
            item(key = key) {
                when (item.kind) {
                    "host" -> HostSectionHeader(item)
                    "agent" -> {
                        val agent = agents.getValue(item.hostId to item.paneId!!)
                        val open = { nav.navigate(Routes.agent(agent.hostId, agent.paneId)) }
                        if (item.card == null) AgentRow(agent, onClick = open) else CardSlice(item, index == 0) { WorkspaceAgentRow(agent, item, open) }
                    }
                    else -> CardSlice(item, index == 0) { WorkspaceCardRow(item) }
                }
            }
        }
    }
}

/** A toolbar button whose glyph is drawn, as the filter's circled lines. */
@Composable
private fun ToolbarButton(description: String, onClick: () -> Unit, glyph: @Composable () -> Unit) {
    Box(
        Modifier.width(52.dp).height(44.dp).clickable(onClick = onClick).semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { glyph() }
}

/** `line.3.horizontal.decrease.circle`, filled while a filter is on. */
@Composable
fun FilterGlyph(filled: Boolean) {
    val ios = LocalIos.current
    Box(
        Modifier.size(23.dp).clip(CircleShape).then(
            if (filled) Modifier.background(ios.label) else Modifier.border(1.6.dp, ios.label, CircleShape),
        ),
        contentAlignment = Alignment.Center,
    ) { Icon(Icons.Default.FilterList, null, Modifier.size(15.dp), tint = if (filled) ios.background else ios.label) }
}

/** The symbol of a list presentation (ConsoleListPresentationMode.systemImage). */
fun modeIcon(mode: String) = when (mode) {
    "grouped", "byHost" -> Icons.AutoMirrored.Filled.FormatIndentIncrease
    "byWorkspace" -> Icons.Outlined.SpaceDashboard
    else -> Icons.AutoMirrored.Filled.FormatListBulleted
}

/** The Agents toolbar's capsule: Filter Agents, Presentation and New, as iOS's. */
@Composable
private fun AgentsToolbar(list: AgentList?, nav: NavHostController) {
    var menu by remember { mutableStateOf<String?>(null) }
    val terminals by AppState.terminalList.collectAsState()
    GlassCapsule {
        Box {
            ToolbarButton("Filter Agents", { menu = "filter" }) { FilterGlyph(list?.isFiltered == true) }
            IosMenu(
                menu == "filter", { menu = null },
                listOfNotNull(
                    list?.hostChoices?.takeIf { it.isNotEmpty() }?.let { hosts ->
                        MenuSection(
                            listOf(MenuItem("All Hosts", checked = hosts.none { it.selected }, keepsOpen = true) { AppState.send("list.clearHosts") }) +
                                hosts.map { host ->
                                    MenuItem(host.title, checked = host.selected, keepsOpen = true) {
                                        AppState.send("list.toggleHost", JSONObject().put("hostId", host.id))
                                    }
                                },
                            title = "Host",
                        )
                    },
                    MenuSection(
                        listOf(
                            MenuItem("All Status", checked = list?.statusChoices?.none { it.selected } != false, keepsOpen = true) {
                                AppState.send("list.clearStatuses")
                            },
                        ) + list?.statusChoices.orEmpty().map { status ->
                            MenuItem(status.title, checked = status.selected, keepsOpen = true) {
                                AppState.send("list.toggleStatus", JSONObject().put("status", status.id))
                            }
                        },
                        title = "Agent Status",
                    ),
                ),
            )
        }
        Box {
            GlassButton(modeIcon(list?.mode ?: "flat"), "Presentation") { menu = "mode" }
            IosMenu(
                menu == "mode", { menu = null },
                listOf(
                    MenuSection(
                        list?.modes.orEmpty().map { (mode, title) ->
                            MenuItem(title, modeIcon(mode), checked = mode == list?.mode) { AppState.send("list.mode", JSONObject().put("mode", mode)) }
                        },
                    ),
                ),
            )
        }
        if (list?.offersNew != false) {
            Box {
                GlassButton(Icons.Default.Add, "New") { menu = "new" }
                IosMenu(
                    menu == "new", { menu = null },
                    listOf(
                        MenuSection(
                            listOfNotNull(
                                MenuItem("New Agent", Icons.Default.Add) { nav.navigate(Routes.newAgent()) },
                                MenuItem("New Terminal", Icons.Default.Terminal) { nav.navigate(Routes.newTerminal()) }
                                    .takeIf { terminals?.offersNew == true },
                            ),
                        ),
                    ),
                )
            }
        }
    }
}

/** Why the list is empty, as the bridge says it, with each Host's state when there are no agents at all. */
@Composable
private fun AgentsEmpty(empty: ListEmpty?, machines: List<Machine>, nav: NavHostController) {
    val ios = LocalIos.current
    val action: (() -> Unit)? = when (empty?.action) {
        "showAllStatuses" -> { { AppState.send("list.clearStatuses") } }
        "showAllHosts" -> { { AppState.send("list.clearHosts") } }
        "newAgent" -> { { nav.navigate(Routes.newAgent()) } }
        else -> null
    }
    Column {
        EmptyState(empty?.title ?: "No Agents", empty?.message, Modifier.heightIn(min = 240.dp)) {
            if (action != null && empty?.actionTitle != null) Button(onClick = action) { Text(empty.actionTitle) }
        }
        if (empty?.action == "newAgent") {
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
}

/** A By Host section's header (ConsoleHostSectionHeaderView): the Host, its readiness, the folded section's counts. */
@Composable
private fun HostSectionHeader(item: ListItem) {
    val ios = LocalIos.current
    Row(
        Modifier.fillMaxWidth().clickable { AppState.send("list.toggleSection", JSONObject().put("hostId", item.hostId)) }
            .testTag("host-section").padding(horizontal = 20.dp).heightIn(min = 44.dp).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        HostStatusGlyph(item.icon ?: "server", item.tone, cutout = ios.background)
        Text(item.title.orEmpty(), style = IosType.subheadline, fontWeight = FontWeight.SemiBold, color = ios.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
        item.readiness?.let { Text(it, style = IosType.footnote, color = toneInk(item.tone), maxLines = 1) }
        Spacer(Modifier.weight(1f))
        StatusPills(item.pills)
        Icon(
            Icons.Default.KeyboardArrowDown, null, Modifier.size(18.dp).rotate(if (item.collapsed) -90f else 0f),
            tint = ios.secondaryLabel,
        )
    }
}

/** A connection tone's text ink (HostConnectionTone.tint). */
@Composable
fun toneInk(tone: Tone): Color {
    val ios = LocalIos.current
    return when (tone) {
        Tone.CONNECTED -> ios.green
        Tone.RECONNECTING, Tone.WARNING -> ios.orange
        Tone.UNAVAILABLE -> ios.red
        Tone.PENDING, Tone.PAUSED -> ios.secondaryLabel
    }
}

/** Status counts as capsules, "2 blocked" (ConsoleHostStatusCountPills). */
@Composable
private fun StatusPills(pills: List<StatusPill>) {
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        pills.forEach { pill ->
            Text(
                pill.text, style = IosType.caption2, fontWeight = FontWeight.SemiBold, color = pill.status.ink(), maxLines = 1,
                modifier = Modifier.clip(CircleShape).background(pill.status.ink().copy(alpha = 0.15f)).padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}

/** A row's share of its Workspace card: the card's fill, rounded at the card's ends, and the rule between checkouts. */
@Composable
private fun CardSlice(item: ListItem, leadsList: Boolean, content: @Composable () -> Unit) {
    val ios = LocalIos.current
    val corner = 20.dp
    val shape = RoundedCornerShape(
        topStart = if (item.first) corner else 0.dp, topEnd = if (item.first) corner else 0.dp,
        bottomStart = if (item.last) corner else 0.dp, bottomEnd = if (item.last) corner else 0.dp,
    )
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = if (item.first && !leadsList) 12.dp else 0.dp)
            .clip(shape).background(ios.secondaryBackground)
            .padding(start = 16.dp, end = 12.dp, top = if (item.first) 8.dp else 0.dp, bottom = if (item.last) 8.dp else 0.dp),
    ) {
        if (item.rule) Box(Modifier.fillMaxWidth().height(0.5.dp).background(ios.separator))
        content()
    }
}

private fun checkoutIcon(symbol: String) = when (symbol) {
    "arrow.triangle.branch" -> Icons.AutoMirrored.Filled.CallSplit
    "folder" -> Icons.Outlined.Folder
    else -> Icons.Outlined.Book
}

/** A Workspace card's icon column (CardIconWidth). */
private val CardIcon = 28.dp

@Composable
private fun StatusDots(statuses: List<AgentStatus>) {
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
        statuses.take(5).forEach { Box(Modifier.size(7.dp).clip(CircleShape).background(it.ink())) }
        if (statuses.size > 5) Text("+${statuses.size - 5}", style = IosType.caption2, fontWeight = FontWeight.Medium, color = LocalIos.current.secondaryLabel)
    }
}

/** A Workspace card's header, its folded summary, or a checkout's header. */
@Composable
private fun WorkspaceCardRow(item: ListItem) {
    val ios = LocalIos.current
    val toggle = {
        AppState.send("list.toggleSection", JSONObject().put("hostId", item.hostId).put("workspaceId", item.workspaceId))
    }
    when (item.kind) {
        "header" -> Row(
            Modifier.fillMaxWidth().clickable(onClick = toggle).testTag("workspace-header").heightIn(min = 44.dp).padding(bottom = 4.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Box(Modifier.width(CardIcon).padding(top = 1.dp), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.Folder, null, Modifier.size(18.dp), tint = ios.secondaryLabel)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(item.title.orEmpty(), style = IosType.subheadline, fontWeight = FontWeight.SemiBold, color = ios.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                item.subtitle?.let { Text(it, style = IosType.caption, color = ios.secondaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            Row(
                Modifier.clip(CircleShape).background(ios.tertiaryFill).padding(start = 10.dp, end = 9.dp).heightIn(min = 24.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text("${item.count}", style = IosType.subheadline, color = ios.secondaryLabel)
                Icon(Icons.Default.KeyboardArrowDown, null, Modifier.size(14.dp).rotate(if (item.collapsed) -90f else 0f), tint = ios.secondaryLabel)
            }
        }
        "summary" -> Column(
            Modifier.fillMaxWidth().clickable(onClick = toggle).padding(start = CardIcon + 12.dp, bottom = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (item.pills.isNotEmpty()) StatusPills(item.pills)
            item.checkouts.forEach { line ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Icon(checkoutIcon(line.symbol), null, Modifier.size(12.dp), tint = ios.tertiaryLabel)
                    Text(line.title, style = IosType.footnote, color = ios.label, maxLines = 1)
                    line.detail?.let { Text(it, style = IosType.caption, color = ios.secondaryLabel, maxLines = 1) }
                    Spacer(Modifier.weight(1f))
                    StatusDots(line.statuses)
                }
            }
        }
        "checkout" -> {
            val heading = item.heading
            Row(Modifier.fillMaxWidth().clickable(onClick = toggle).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(CardIcon), contentAlignment = Alignment.Center) {
                    Icon(checkoutIcon(heading?.symbol.orEmpty()), null, Modifier.size(16.dp), tint = ios.secondaryLabel)
                }
                Spacer(Modifier.width(12.dp))
                Text(
                    heading?.title.orEmpty(), style = IosType.subheadline, fontWeight = FontWeight.SemiBold, maxLines = 1,
                    color = if (heading?.pending == true) ios.tertiaryLabel else ios.secondaryLabel,
                )
                heading?.detail?.let { Text(" $it", style = IosType.footnote, color = ios.secondaryLabel, maxLines = 1) }
                Spacer(Modifier.weight(1f))
                if (item.collapsed) StatusDots(item.statuses)
                Text(" ${item.count}", style = IosType.subheadline, color = ios.secondaryLabel)
            }
        }
    }
}

/** An agent in a Workspace card: under its checkout's heading when it stands alone, its mark in the icon column. */
@Composable
private fun WorkspaceAgentRow(agent: Agent, item: ListItem, onClick: () -> Unit) {
    val ios = LocalIos.current
    val card = item.row ?: agent.card
    val heading = item.heading
    Column(
        Modifier.fillMaxWidth().clickable(onClick = onClick).testTag("agent-row").padding(vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (heading != null) {
            Row(Modifier.testTag("workspace-heading"), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(CardIcon), contentAlignment = Alignment.Center) {
                    Icon(checkoutIcon(heading.symbol), null, Modifier.size(18.dp), tint = ios.secondaryLabel)
                }
                Spacer(Modifier.width(12.dp))
                Text(
                    heading.title, style = if (heading.prominent) IosType.headline else IosType.subheadline.copy(fontWeight = FontWeight.SemiBold),
                    color = when {
                        heading.pending -> ios.tertiaryLabel
                        heading.prominent -> ios.label
                        else -> ios.secondaryLabel
                    },
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                )
                heading.detail?.let { Text("  $it", style = IosType.footnote, color = ios.secondaryLabel, maxLines = 1) }
                Spacer(Modifier.weight(1f).widthIn(min = 8.dp))
                Trailing(card.trailing)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            AgentAvatar(agent.mark, agent.status, diameter = CardIcon)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (heading == null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            listOfNotNull(card.title, card.qualifier).joinToString(" · "), style = IosType.headline, color = ios.label,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        Trailing(card.trailing)
                    }
                }
                card.lines.forEach { line ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(line.text, style = IosType.caption, color = ios.secondaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Spacer(Modifier.width(8.dp))
                        Trailing(line.trailing)
                    }
                }
            }
        }
    }
}
