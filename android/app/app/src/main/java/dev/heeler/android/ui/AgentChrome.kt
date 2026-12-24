package dev.heeler.android.ui

import androidx.compose.ui.res.stringResource
import dev.heeler.android.R
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.heeler.android.core.Agent
import dev.heeler.android.core.AgentStatus
import dev.heeler.android.core.AppState
import dev.heeler.android.core.BridgeException
import dev.heeler.android.core.ChangesPart
import dev.heeler.android.core.RenameOffer
import dev.heeler.android.core.SwitcherChip
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

// The agent screen's chrome under and around the surface, as iOS draws it:
// the status line (AgentDetailStatusChrome), the agent switcher
// (TerminalAgentSwitcher) and the header's "…" menu (AgentDetailHeader's
// menu items and the Agent submenu of AgentActionMenuContent).

private val Digits = TextStyle(fontFeatureSettings = "tnum")

/** The status line's caption2 ink for a permission mode (AgentDetailStatusChrome.permissionInk). */
@Composable
private fun permissionInk(mode: String): Color {
    val dark = LocalIos.current.dark
    return when (mode) {
        "default" -> Color(if (dark) 0xFF999999 else 0xFF666666)
        "acceptEdits" -> Color(if (dark) 0xFFAF87FF else 0xFF8700FF)
        "plan" -> Color(if (dark) 0xFF48968C else 0xFF006666)
        "auto" -> Color(if (dark) 0xFFFFC107 else 0xFF966C1E)
        "bypassPermissions", "dontAsk" -> Color(if (dark) 0xFFFF6B80 else 0xFFAB2B3F)
        else -> LocalIos.current.secondaryLabel
    }
}

/** Tide's git color (TideGitPalette.branch): Catppuccin Mauve. */
@Composable
private fun branchInk() = Color(if (LocalIos.current.dark) 0xFFCBA6F7 else 0xFF8839EF)

@Composable
private fun StatusDivider() {
    Box(Modifier.padding(horizontal = 5.dp).width(1.dp).height(10.dp).background(LocalIos.current.separator))
}

/** A status's dot; Working's pulses, as the switcher's chip does. */
@Composable
fun StatusDot(status: AgentStatus, size: androidx.compose.ui.unit.Dp) {
    val alpha = if (status == AgentStatus.WORKING) {
        rememberInfiniteTransition(label = "working").animateFloat(
            1f, 0.25f, infiniteRepeatable(tween(750), RepeatMode.Reverse), label = "pulse",
        ).value
    } else 1f
    Box(Modifier.size(size).alpha(alpha).clip(CircleShape).background(status.ink()))
}

/**
 * The status line: the status, the permission mode (Chat), the Git item,
 * then on the right the Checkout's totals and the Host's latency.
 */
@Composable
fun AgentStatusLine(agent: Agent, latency: String?, permission: Pair<String, String>? = null, modifier: Modifier = Modifier) {
    val ios = LocalIos.current
    val status = agent.status
    val git = agent.git
    val totals = agent.changes
    Row(modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("agent-status-line"), verticalAlignment = Alignment.CenterVertically) {
        status.labelRes()?.let { titleRes ->
            StatusDot(status, 7.dp)
            Spacer(Modifier.width(4.dp))
            Text(stringResource(titleRes), style = IosType.caption2, fontWeight = FontWeight.Medium, color = status.ink(), maxLines = 1)
            if (git != null || permission != null) StatusDivider()
        }
        permission?.let { (mode, title) ->
            // iOS writes "⏸" or "⏵⏵" before the title; Android's fonts draw those as emoji.
            Icon(if (mode == "plan") Glyphs.PauseFill else Glyphs.ForwardFill, null, Modifier.size(11.dp), tint = permissionInk(mode))
            Spacer(Modifier.width(2.dp))
            Text(title, style = IosType.caption2, fontWeight = FontWeight.Medium, color = permissionInk(mode), maxLines = 1)
            if (git != null) StatusDivider()
        }
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            if (git != null) {
                Row(Modifier.testTag("agent-status-git"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Glyphs.ArrowTriangleBranch, null, Modifier.size(10.dp).padding(end = 0.dp), tint = branchInk())
                        Spacer(Modifier.width(3.dp))
                        if (git.detached) Text("@", style = IosType.caption2, fontWeight = FontWeight.Medium, color = ios.label)
                        Text(
                            git.branch, style = IosType.caption2.merge(Digits), fontWeight = FontWeight.Medium, color = branchInk(),
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    git.counts.forEach {
                        Text(it, style = IosType.caption2.merge(Digits), fontWeight = FontWeight.Medium, color = ios.secondaryLabel, maxLines = 1)
                    }
                }
            }
            Spacer(Modifier.weight(1f).widthIn(min = 8.dp))
            if (totals.isNotEmpty()) Totals(totals, IosType.caption2)
        }
        latency?.let {
            if (totals.isNotEmpty()) StatusDivider()
            Text(
                it, style = IosType.caption2.merge(Digits), maxLines = 1, modifier = Modifier.testTag("agent-status-latency"),
                color = if (ios.dark) ios.secondaryLabel else ios.tertiaryLabel,
            )
        }
    }
}

/** A Checkout's totals (ChangesRowTotals): "+3 −1", or Tide's file counts in gray. */
@Composable
fun Totals(parts: List<ChangesPart>, style: TextStyle) {
    val ios = LocalIos.current
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.testTag("agent-status-changes")) {
        parts.forEach { part ->
            Text(
                part.text, style = style.merge(Digits), maxLines = 1,
                color = when (part.tone) {
                    "added" -> ios.added
                    "removed" -> ios.removed
                    else -> ios.secondaryLabel
                },
            )
        }
    }
}

/**
 * The agent switcher: a chip per agent in the Console's order, the one on
 * screen selected, then [trailing] controls past a hairline. A tap opens
 * that agent in this screen's place; a long press pins or unpins it.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AgentSwitcherRow(hostId: String, paneId: String, onSwitch: (SwitcherChip) -> Unit, trailing: @Composable RowScope.() -> Unit) {
    val ios = LocalIos.current
    val all by AppState.switcher.collectAsState()
    val chips = all.filter { !it.hidden || (it.hostId == hostId && it.paneId == paneId) }
    val selected = chips.indexOfFirst { it.hostId == hostId && it.paneId == paneId }
    val list = rememberLazyListState()
    LaunchedEffect(selected) { if (selected > 0) list.scrollToItem((selected - 1).coerceAtLeast(0)) }
    var pinning by remember { mutableStateOf<SwitcherChip?>(null) }
    Box(Modifier.fillMaxWidth().height(0.5.dp).background(ios.separator))
    Row(
        Modifier.fillMaxWidth().height(40.dp).background(ios.background).background(ios.label.copy(alpha = 0.06f)).testTag("agent-switcher"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LazyRow(
            Modifier.weight(1f).fillMaxHeight(), state = list, contentPadding = PaddingValues(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            itemsIndexed(chips, key = { _, chip -> "${chip.hostId}/${chip.paneId}" }) { index, chip ->
                val isSelected = index == selected
                Box {
                    Row(
                        Modifier.height(28.dp).clip(RoundedCornerShape(14.dp))
                            .background(if (isSelected) (if (ios.dark) Color.White else Color.Black).copy(alpha = 0.08f) else Color.Transparent)
                            .combinedClickable(onLongClick = { pinning = chip }) { if (!isSelected) onSwitch(chip) }
                            .testTag("switcher-chip").semantics { contentDescription = chip.title }
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        StatusDot(chip.status, 8.dp)
                        Text(
                            chip.title + (chip.qualifier?.let { " · $it" } ?: ""), fontSize = 13.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 164.dp),
                            color = if (isSelected) ios.label else ios.secondaryLabel,
                        )
                        if (chip.pinned) Icon(Glyphs.PinFill, stringResource(R.string.agent_pinned), Modifier.size(11.dp), tint = ios.secondaryLabel)
                    }
                    IosMenu(
                        expanded = pinning == chip, onDismiss = { pinning = null },
                        sections = listOf(
                            MenuSection(
                                listOf(
                                    MenuItem(stringResource(if (chip.pinned) R.string.agent_unpin else R.string.agent_pin), if (chip.pinned) Glyphs.PinSlash else Glyphs.Pin) {
                                        AppState.send("agent.pin", JSONObject().put("hostId", chip.hostId).put("paneId", chip.paneId))
                                    },
                                ),
                            ),
                        ),
                    )
                }
            }
        }
        Box(Modifier.width(0.5.dp).height(20.dp).background(ios.separator))
        trailing()
        Spacer(Modifier.width(8.dp))
    }
}

/** A trailing control of the switcher row: a 44-wide button with a small glyph. */
@Composable
fun SwitcherButton(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, onClick: () -> Unit) {
    Box(
        Modifier.width(44.dp).fillMaxHeight().clickable(onClick = onClick).semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, Modifier.size(18.dp), tint = LocalIos.current.label) }
}

/** The switcher's keyboard toggle: show the keyboard, or dismiss it while it is up. */
@Composable
fun KeyboardToggle(up: Boolean, onToggle: () -> Unit) {
    SwitcherButton(
        if (up) Glyphs.KeyboardChevronCompactDown else Glyphs.Keyboard,
        stringResource(if (up) R.string.agent_dismiss_keyboard else R.string.agent_show_keyboard),
        onToggle,
    )
}

/** What the "…" menu asks of the screen around it. */
class AgentMenuHost(
    val onBack: () -> Unit,
    val headerExpanded: Boolean,
    val onToggleHeader: () -> Unit,
    val onNewAgent: (() -> Unit)?,
)

/**
 * What the agent's menus do, with the rename sheets and the close
 * confirmation their items open: the header's "…" menu and the list row's
 * context menu and swipes share it. [onClosed] runs once the agent is closed.
 */
@Stable
class AgentActions(agent: Agent, private val scope: CoroutineScope, var onClosed: () -> Unit) {
    var agent by mutableStateOf(agent)
    var renaming by mutableStateOf<Triple<String, String, RenameOffer>?>(null)
    var confirmation by mutableStateOf<JSONObject?>(null)
    var failure by mutableStateOf<String?>(null)

    private fun reference() = JSONObject().put("hostId", agent.hostId).put("paneId", agent.paneId)

    fun rename(subject: String, title: String, offer: RenameOffer) {
        renaming = Triple(subject, title, offer)
    }

    /** Pins or unpins; after a swipe, once the row has slid back, as iOS waits before it moves. */
    fun togglePin(afterSwipe: Boolean = false) {
        val reference = reference()
        scope.launch {
            if (afterSwipe) delay(1000)
            AppState.send("agent.pin", reference)
        }
    }

    fun close(confirmed: Boolean) {
        val reference = reference().put("confirmed", confirmed)
        scope.launch {
            try {
                val ask = AppState.request("agent.close", reference).optJSONObject("confirmation")
                if (ask != null) confirmation = ask else onClosed()
            } catch (error: BridgeException) {
                failure = error.message
            }
        }
    }

    suspend fun saveRename(subject: String, name: String): String? = try {
        AppState.request("agent.rename", reference().put("subject", subject).put("name", name))
        null
    } catch (error: BridgeException) {
        error.message
    }
}

@Composable
fun rememberAgentActions(agent: Agent, onClosed: () -> Unit): AgentActions {
    val scope = rememberCoroutineScope()
    val actions = remember(agent.hostId, agent.paneId) { AgentActions(agent, scope, onClosed) }
    actions.agent = agent
    actions.onClosed = onClosed
    return actions
}

/** The sheets an agent's menu items open: a rename, the close confirmation, a failure to close. */
@Composable
fun AgentActionSheets(actions: AgentActions) {
    actions.renaming?.let { (subject, title, offer) ->
        IosTextPrompt(
            title = title, initial = offer.value,
            placeholder = stringResource(
                when (subject) {
                    "agent" -> R.string.agent_rename_placeholder_agent
                    "workspace" -> R.string.agent_rename_placeholder_workspace
                    else -> R.string.agent_rename_placeholder_tab
                },
            ),
            hint = offer.hint, allowsEmpty = subject == "agent",
            onSave = { name -> actions.saveRename(subject, name) },
            onDismiss = { actions.renaming = null },
        )
    }
    actions.confirmation?.let { ask ->
        IosConfirmation(
            ask.optString("title"), ask.optString("message"), ask.optString("button"),
            onConfirm = { actions.close(confirmed = true) }, onDismiss = { actions.confirmation = null },
        )
    }
    actions.failure?.let {
        AlertDialog(
            onDismissRequest = { actions.failure = null },
            title = { Text(stringResource(R.string.agent_could_not_close)) },
            text = { Text(it) },
            confirmButton = { TextButton(onClick = { actions.failure = null }) { Text(stringResource(R.string.common_ok)) } },
        )
    }
}

/** The header's "…" button and its menu. */
@Composable
fun AgentMoreMenu(agent: Agent, host: AgentMenuHost, anchor: @Composable (open: () -> Unit) -> Unit) {
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    val actions = rememberAgentActions(agent, onClosed = host.onBack)
    val menu = agent.menu

    val renameTabTitle = stringResource(R.string.agent_rename_tab)
    val renameAgentTitle = stringResource(R.string.agent_rename_agent)
    val renameWorkspaceTitle = stringResource(R.string.agent_rename_workspace)

    Box {
        anchor { expanded = true }
        IosMenu(
            expanded, { expanded = false },
            listOf(
                MenuSection(listOf(MenuItem(stringResource(R.string.agent_back_to_console), Glyphs.ChevronLeft, onClick = host.onBack))),
                MenuSection(
                    listOfNotNull(
                        menu.renameTab?.let { MenuItem(renameTabTitle, Glyphs.RectangleAndPencilAndEllipsis) { actions.rename("tab", renameTabTitle, it) } },
                        menu.copyPaneId?.let { id -> MenuItem(stringResource(R.string.agent_copy_pane_id), Glyphs.Number, subtitle = id) { copyText(context, context.getString(R.string.agent_clipboard_pane_id), id) } },
                        Submenu(
                            stringResource(R.string.agent_label), Glyphs.EllipsisCircle,
                            listOf(
                                MenuSection(listOfNotNull(host.onNewAgent?.takeIf { menu.newAgent }?.let { MenuItem(stringResource(R.string.agent_new), Glyphs.Plus, onClick = it) })),
                                MenuSection(
                                    listOfNotNull(
                                        menu.renameAgent?.let { MenuItem(renameAgentTitle, Glyphs.Pencil) { actions.rename("agent", renameAgentTitle, it) } },
                                        menu.renameWorkspace?.let { MenuItem(renameWorkspaceTitle, Glyphs.PencilLine) { actions.rename("workspace", renameWorkspaceTitle, it) } },
                                        menu.close?.let { MenuItem(it, Glyphs.Trash, destructive = true) { actions.close(confirmed = false) } },
                                    ),
                                ),
                            ),
                        ).takeIf { menu.newAgent || menu.renameAgent != null || menu.renameWorkspace != null || menu.close != null },
                    ),
                ),
                MenuSection(
                    listOf(
                        if (host.headerExpanded) MenuItem(stringResource(R.string.common_collapse), Glyphs.MenubarArrowUpRectangle, onClick = host.onToggleHeader)
                        else MenuItem(stringResource(R.string.common_expand), Glyphs.InsetFilledTopthirdRectangle, onClick = host.onToggleHeader),
                    ),
                ),
            ),
        )
    }
    AgentActionSheets(actions)
}

/**
 * An agent's row on the Agents list with iOS's swipes (Pin on the leading
 * edge, Close on the trailing) and context menu (Pin, Rename, New Agent,
 * Rename Tab, Copy Pane ID, Close).
 */
@Composable
fun AgentListRow(agent: Agent, background: Color, onOpen: () -> Unit, onNewAgent: () -> Unit, content: @Composable () -> Unit) {
    val ios = LocalIos.current
    val context = LocalContext.current
    val switcher by AppState.switcher.collectAsState()
    val pinned = switcher.any { it.hostId == agent.hostId && it.paneId == agent.paneId && it.pinned }
    val actions = rememberAgentActions(agent, onClosed = {})
    val menu = agent.menu
    val renameAgentTitle = stringResource(R.string.agent_rename_agent)
    val renameTabTitle = stringResource(R.string.agent_rename_tab)
    val pinLabel = stringResource(if (pinned) R.string.agent_unpin else R.string.agent_pin)
    ActionRow(
        background = background,
        onClick = onOpen,
        leading = listOf(
            SwipeAction(pinLabel, if (pinned) Glyphs.PinSlashFill else Glyphs.PinFill, ios.orange) {
                actions.togglePin(afterSwipe = true)
            },
        ),
        trailing = listOfNotNull(menu.swipeClose?.let { SwipeAction(it, Glyphs.Trash, ios.red) { actions.close(confirmed = false) } }),
        menu = listOf(
            MenuSection(
                listOfNotNull(
                    MenuItem(pinLabel, if (pinned) Glyphs.PinSlash else Glyphs.Pin) { actions.togglePin() },
                    menu.renameAgent?.let { MenuItem(stringResource(R.string.agent_rename), Glyphs.Pencil) { actions.rename("agent", renameAgentTitle, it) } },
                    MenuItem(stringResource(R.string.agent_new), Glyphs.Plus, onClick = onNewAgent).takeIf { menu.newAgent },
                    menu.renameTab?.let { MenuItem(renameTabTitle, Glyphs.RectangleAndPencilAndEllipsis) { actions.rename("tab", renameTabTitle, it) } },
                    menu.copyPaneId?.let { id -> MenuItem(stringResource(R.string.agent_copy_pane_id), Glyphs.Number, subtitle = id) { copyText(context, context.getString(R.string.agent_clipboard_pane_id), id) } },
                ),
            ),
            MenuSection(listOfNotNull(menu.close?.let { MenuItem(it, Glyphs.Trash, destructive = true) { actions.close(confirmed = false) } })),
        ),
        content = content,
    )
    AgentActionSheets(actions)
}

/** The "…" glyph the header's menu button shows. */
val MoreGlyph = Glyphs.Ellipsis
