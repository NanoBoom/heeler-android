package dev.heeler.android.ui

import androidx.compose.ui.res.stringResource
import dev.heeler.android.R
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import dev.heeler.android.core.AppState
import dev.heeler.android.core.BridgeException
import dev.heeler.android.core.FormChoice
import dev.heeler.android.core.ShellRow
import dev.heeler.android.core.TerminalList
import dev.heeler.android.core.TerminalListItem
import kotlinx.coroutines.launch
import org.json.JSONObject

// The Terminals tab as iOS lays it out (TerminalListView): Filter by Host,
// the presentation (By Workspace, By Host) and New Terminal in the toolbar;
// a card per workspace, each ending in New Terminal; By Host under each
// Host's header. The rows come from the bridge (BRIDGE.md, `terminalList`).

private fun terminals(vararg pairs: Pair<String, Any?>) =
    JSONObject().put("list", "terminals").also { o -> pairs.forEach { (k, v) -> o.put(k, v) } }

@Composable
fun TerminalsTab(nav: NavHostController, modifier: Modifier) {
    val list by AppState.terminalList.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    val items = list?.items.orEmpty()
    ConsoleTab(
        stringResource(R.string.tab_terminals), nav, modifier,
        toolbar = { TerminalsToolbar(list, nav) },
        header = {
            item(key = "search") {
                SearchField(query, {
                    query = it
                    AppState.send("list.search", terminals("query" to it))
                }, stringResource(R.string.terminals_search_placeholder))
            }
        },
        empty = if (items.isNotEmpty()) null else {
            {
                EmptyState(
                    stringResource(R.string.terminals_empty_title),
                    stringResource(R.string.terminals_empty_message),
                    Modifier.heightIn(min = 320.dp),
                ) {
                    if (list?.offersNew == true) Button(onClick = { nav.navigate(Routes.newTerminal()) }) { Text(stringResource(R.string.terminals_new)) }
                }
            }
        },
    ) {
        for (entry in items) {
            val key = "${entry.hostId}/${entry.workspaceId}"
            when (entry.kind) {
                "host" -> item(key = "host:$key") { TerminalHostHeader(entry) }
                else -> {
                    item(key = "h:$key") { TerminalWorkspaceHeader(entry) }
                    if (!entry.collapsed) item(key = "c:$key") { TerminalWorkspaceCard(entry, nav) }
                }
            }
        }
    }
}

@Composable
private fun TerminalsToolbar(list: TerminalList?, nav: NavHostController) {
    var menu by remember { mutableStateOf<String?>(null) }
    GlassCapsule {
        if (list?.hostChoices?.isNotEmpty() == true) {
            Box {
                Box(Modifier.width(52.dp).height(44.dp).clickable { menu = "filter" }, contentAlignment = Alignment.Center) {
                    FilterGlyph(list.isFiltered)
                }
                IosMenu(
                    menu == "filter", { menu = null },
                    listOf(
                        MenuSection(
                            listOf(MenuItem(stringResource(R.string.agents_all_hosts), checked = list.hostChoices.none { it.selected }, keepsOpen = true) { AppState.send("list.clearHosts") }) +
                                list.hostChoices.map { host ->
                                    MenuItem(host.title, checked = host.selected, keepsOpen = true) {
                                        AppState.send("list.toggleHost", JSONObject().put("hostId", host.id))
                                    }
                                },
                            title = stringResource(R.string.agents_host),
                        ),
                    ),
                )
            }
        }
        Box {
            GlassButton(modeIcon(list?.mode ?: "byWorkspace"), stringResource(R.string.terminals_presentation)) { menu = "mode" }
            IosMenu(
                menu == "mode", { menu = null },
                listOf(
                    MenuSection(
                        list?.modes.orEmpty().map { (mode, title) ->
                            MenuItem(title, modeIcon(mode), checked = mode == list?.mode) { AppState.send("list.mode", terminals("mode" to mode)) }
                        },
                    ),
                ),
            )
        }
        if (list?.offersNew != false) GlassButton(Glyphs.Plus, stringResource(R.string.terminals_new)) { nav.navigate(Routes.newTerminal()) }
    }
}

/** A By Host section's header, as the Agents tab's, with the folded Host's counts. */
@Composable
private fun TerminalHostHeader(item: TerminalListItem) {
    val ios = LocalIos.current
    Row(
        Modifier.fillMaxWidth().clickable { AppState.send("list.toggleSection", terminals("hostId" to item.hostId)) }
            .testTag("terminal-host-section").padding(horizontal = 20.dp).heightIn(min = 44.dp).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        HostStatusGlyph(item.icon ?: "server", item.tone, cutout = ios.groupedBackground)
        Text(item.title, style = IosType.subheadline, fontWeight = FontWeight.SemiBold, color = ios.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
        item.readiness?.let { Text(it, style = IosType.footnote, color = toneInk(item.tone), maxLines = 1) }
        Spacer(Modifier.weight(1f))
        item.count?.let {
            Text(
                it, style = IosType.caption2, fontWeight = FontWeight.SemiBold, color = ios.secondaryLabel,
                modifier = Modifier.clip(CircleShape).background(ios.tertiaryFill).padding(horizontal = 7.dp, vertical = 2.dp),
            )
        }
        item.running?.let { RunningBadge(it, command = false) }
        Icon(Glyphs.ChevronRight, null, Modifier.size(18.dp).rotate(if (item.collapsed) 0f else 90f), tint = ios.secondaryLabel)
    }
}

/** A workspace's header (TerminalWorkspaceHeader): its title, the Host and, folded, its count; the chevron folds it. */
@Composable
private fun TerminalWorkspaceHeader(item: TerminalListItem) {
    val ios = LocalIos.current
    Row(
        Modifier.fillMaxWidth().clickable {
            AppState.send("list.toggleSection", terminals("hostId" to item.hostId, "workspaceId" to item.workspaceId))
        }.testTag("terminal-workspace").padding(start = if (item.nested) 32.dp else 20.dp, end = 20.dp).heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            item.title, style = IosType.subheadline, fontWeight = if (item.nested) FontWeight.Medium else FontWeight.SemiBold,
            color = if (item.nested) ios.secondaryLabel else ios.label, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        item.detail?.let { Text(it, style = IosType.subheadline, color = ios.tertiaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false)) }
        item.running?.let { RunningBadge(it, command = false) }
        Spacer(Modifier.weight(1f))
        Icon(Glyphs.ChevronRight, null, Modifier.size(18.dp).rotate(if (item.collapsed) 0f else 90f), tint = ios.secondaryLabel)
    }
}

/** TerminalRunningBadge: a working arc and the command (or the count) on the working tint. */
@Composable
private fun RunningBadge(text: String, command: Boolean) {
    val ios = LocalIos.current
    Row(
        Modifier.widthIn(max = 140.dp).clip(CircleShape).background(ios.orange.copy(alpha = 0.15f)).padding(start = 5.dp, end = 7.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        CircularProgressIndicator(Modifier.size(10.dp), color = ios.workingInk, strokeWidth = 1.5.dp)
        Text(
            text, style = IosType.caption2, fontFamily = if (command) FontFamily.Monospace else null, fontWeight = FontWeight.Medium,
            color = ios.workingInk, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A workspace's card: its shells, then New Terminal where the Host starts terminals. */
@Composable
private fun TerminalWorkspaceCard(item: TerminalListItem, nav: NavHostController) {
    InsetCard(Modifier.padding(bottom = 8.dp)) {
        item.terminals.forEachIndexed { index, row ->
            if (index > 0) RowSeparator(start = 62.dp)
            ShellListRow(row, item.workspaceId, nav)
        }
        if (item.newTerminal) {
            if (item.terminals.isNotEmpty()) RowSeparator(start = 62.dp)
            NewTerminalRow {
                // A workspace that names its folder opens the shell there; else the form asks.
                val directory = item.directory
                if (directory != null && item.workspaceId != null) {
                    nav.navigate(Routes.shell(item.hostId, NEW_TERMINAL, item.workspaceId, directory))
                } else {
                    nav.navigate(Routes.newTerminal(item.hostId, item.workspaceId))
                }
            }
        }
    }
}

/**
 * A shell's row with iOS's context menu (New Terminal Here, Copy Path, Rename
 * Tab, Copy Pane ID, and the close) and its swipe to close, each asking first.
 */
@Composable
private fun ShellListRow(row: ShellRow, workspaceId: String?, nav: NavHostController) {
    val ios = LocalIos.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var renaming by remember { mutableStateOf(false) }
    var closing by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    val close = row.close
    ActionRow(
        background = ios.card,
        onClick = { nav.navigate(Routes.shell(row.hostId, row.paneId)) },
        trailing = listOfNotNull(close?.let { SwipeAction(stringResource(R.string.common_close), Glyphs.Trash, ios.red) { closing = true } }),
        menu = listOf(
            MenuSection(
                listOfNotNull(
                    row.cwd?.takeIf { row.newHere && workspaceId != null }?.let { cwd ->
                        MenuItem(stringResource(R.string.terminals_new_here), Glyphs.PlusRectangle) { nav.navigate(Routes.shell(row.hostId, NEW_TERMINAL, workspaceId, cwd)) }
                    },
                    row.cwd?.let { cwd -> MenuItem(stringResource(R.string.terminals_copy_path), Glyphs.DocOnDoc) { copyText(context, context.getString(R.string.terminals_clipboard_path), cwd) } },
                    row.renameTab?.let { MenuItem(stringResource(R.string.agent_rename_tab), Glyphs.RectangleAndPencilAndEllipsis) { renaming = true } },
                    row.copyPaneId?.let { id -> MenuItem(stringResource(R.string.agent_copy_pane_id), Glyphs.Number, subtitle = id) { copyText(context, context.getString(R.string.agent_clipboard_pane_id), id) } },
                ),
                title = row.menuTitle,
            ),
            MenuSection(listOfNotNull(close?.let { MenuItem(it.title, Glyphs.Trash, destructive = true) { closing = true } })),
        ),
    ) { ShellRowView(row) }
    val rename = row.renameTab
    if (renaming && rename != null) {
        IosTextPrompt(
            title = stringResource(R.string.agent_rename_tab), initial = rename.value, placeholder = stringResource(R.string.agent_rename_placeholder_tab), hint = rename.hint, allowsEmpty = false,
            onSave = { name ->
                try {
                    AppState.request("terminal.renameTab", JSONObject().put("hostId", row.hostId).put("paneId", row.paneId).put("name", name))
                    null
                } catch (error: BridgeException) {
                    error.message
                }
            },
            onDismiss = { renaming = false },
        )
    }
    if (closing && close != null) {
        IosConfirmation(
            close.question, close.message, close.title,
            onConfirm = {
                closing = false
                scope.launch {
                    try {
                        AppState.request("terminal.closeRow", JSONObject().put("hostId", row.hostId).put("paneId", row.paneId))
                    } catch (error: BridgeException) {
                        failure = error.message
                    }
                }
            },
            onDismiss = { closing = false },
        )
    }
    failure?.let {
        AlertDialog(
            onDismissRequest = { failure = null },
            title = { Text(stringResource(R.string.terminals_could_not_close)) },
            text = { Text(it) },
            confirmButton = { TextButton(onClick = { failure = null }) { Text(stringResource(R.string.common_ok)) } },
        )
    }
}

@Composable
private fun ShellRowView(row: ShellRow) {
    val ios = LocalIos.current
    Row(
        Modifier.fillMaxWidth().testTag("terminal-row").padding(start = 20.dp, end = 14.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(ios.tertiaryFill), contentAlignment = Alignment.Center) {
            Icon(Glyphs.Terminal, null, Modifier.size(17.dp), tint = ios.secondaryLabel)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    row.title, style = IosType.subheadline, fontFamily = TerminalFont, fontWeight = FontWeight.Medium,
                    color = ios.label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                )
                row.command?.let { RunningBadge(it, command = true) }
            }
            Text(row.subtitle, style = IosType.footnote, color = ios.secondaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
            Icon(Glyphs.Plus, null, Modifier.size(20.dp), tint = ios.secondaryLabel)
        }
        Spacer(Modifier.width(12.dp))
        Text(stringResource(R.string.terminals_new), style = IosType.subheadline, color = ios.secondaryLabel)
    }
}

/** Sends one field of the open New Terminal form. */
private fun setTerminal(field: String, value: Any) = AppState.send("newTerminal.set", JSONObject().put(field, value))

/** New Terminal (NewTerminalView): Host, Workspace and Tab, over the bridge's NewTerminalStore. */
@Composable
fun NewTerminalScreen(hostId: String?, workspaceId: String?, onClose: () -> Unit, onCreated: (String, String) -> Unit) {
    val ios = LocalIos.current
    val scope = rememberCoroutineScope()
    val form by AppState.newTerminal.collectAsState()
    var opened by remember { mutableStateOf(false) }
    var created by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    var directory by remember { mutableStateOf("") }
    var label by remember { mutableStateOf("") }
    var tab by remember { mutableStateOf("") }
    DisposableEffect(Unit) {
        scope.launch {
            val args = JSONObject()
            hostId?.let { args.put("hostId", it) }
            workspaceId?.let { args.put("workspaceId", it) }
            try {
                AppState.request("newTerminal.open", args)
                opened = true
            } catch (error: BridgeException) {
                failure = error.message
            }
        }
        onDispose { if (!created) AppState.send("newTerminal.close") }
    }
    val current = form?.takeIf { opened && it.open }
    val creating = current?.state == "creating"
    Column(Modifier.fillMaxSize().background(ios.groupedBackground).windowInsetsPadding(WindowInsets.statusBars).navigationBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp).height(56.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.common_cancel), style = IosType.body, color = if (creating) ios.tertiaryLabel else ios.accent,
                modifier = Modifier.clip(CircleShape).clickable(enabled = !creating, onClick = onClose).padding(horizontal = 12.dp, vertical = 8.dp),
            )
            Text(stringResource(R.string.terminals_new), style = IosType.headline, color = ios.label, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
            Box(Modifier.widthIn(min = 64.dp), contentAlignment = Alignment.Center) {
                if (creating) {
                    CircularProgressIndicator(Modifier.size(18.dp), color = ios.secondaryLabel, strokeWidth = 2.dp)
                } else {
                    val enabled = current?.canCreate == true
                    Text(
                        stringResource(R.string.common_open), style = IosType.body, fontWeight = FontWeight.SemiBold, color = if (enabled) ios.accent else ios.tertiaryLabel,
                        modifier = Modifier.clip(CircleShape).testTag("new-terminal-open").clickable(enabled = enabled) {
                            failure = null
                            scope.launch {
                                try {
                                    val result = AppState.request("newTerminal.create")
                                    created = true
                                    onCreated(result.getString("hostId"), result.getString("paneId"))
                                } catch (error: BridgeException) {
                                    failure = error.message
                                }
                            }
                        }.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
        }
        if (current == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (failure != null) Text(failure.orEmpty(), color = ios.errorInk, style = IosType.body)
                else CircularProgressIndicator(Modifier.size(24.dp), color = ios.secondaryLabel, strokeWidth = 2.dp)
            }
            return@Column
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            FormSection(stringResource(R.string.agents_host), null) {
                PickerRow(stringResource(R.string.agents_host), current.hosts.firstOrNull { it.selected }?.title ?: stringResource(R.string.form_select_host), null, current.hosts) { setTerminal("host", it.id) }
                if (current.servers.isNotEmpty()) {
                    RowDivider()
                    PickerRow(stringResource(R.string.form_server), current.servers.firstOrNull { it.selected }?.title.orEmpty(), null, current.servers) { setTerminal("server", it.id) }
                }
            }
            val selected = current.workspaces.firstOrNull { it.selected }
            FormSection(
                stringResource(R.string.form_workspace),
                when {
                    current.newWorkspace && current.offersWorkspaceName -> stringResource(R.string.form_workspace_footer_named)
                    current.newWorkspace -> stringResource(R.string.form_workspace_footer_folder)
                    selected != null -> stringResource(R.string.form_workspace_footer_existing_terminal, selected.title)
                    else -> null
                },
            ) {
                val newWorkspaceLabel = stringResource(R.string.form_new_workspace)
                val options = current.workspaces + FormChoice(NEW_WORKSPACE_CHOICE, newWorkspaceLabel, null, current.newWorkspace)
                PickerRow(
                    stringResource(R.string.form_workspace),
                    when {
                        current.newWorkspace -> newWorkspaceLabel
                        selected != null -> selected.title
                        else -> stringResource(R.string.form_home)
                    },
                    if (current.newWorkspace) current.directory.ifEmpty { null } else selected?.detail, options,
                ) { if (it.id == NEW_WORKSPACE_CHOICE) setTerminal("newWorkspace", true) else setTerminal("workspaceId", it.id) }
                if (current.newWorkspace) {
                    RowDivider()
                    FormField(directory, { directory = it; setTerminal("directory", it) }, stringResource(R.string.form_directory_optional), monospace = true)
                    if (current.offersWorkspaceName) {
                        RowDivider()
                        FormField(label, { label = it; setTerminal("workspaceLabel", it) }, stringResource(R.string.form_workspace_name_optional))
                    }
                    if (directory.isEmpty()) {
                        RowDivider()
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Glyphs.House, null, Modifier.size(18.dp), tint = ios.secondaryLabel)
                            Spacer(Modifier.width(10.dp))
                            Text(stringResource(R.string.form_directory_home_hint), style = IosType.callout, color = ios.secondaryLabel)
                        }
                    }
                }
            }
            if (current.offersTabName) {
                FormSection(stringResource(R.string.form_tab), stringResource(R.string.form_tab_footer_terminal)) {
                    FormField(tab, { tab = it; setTerminal("tabLabel", it) }, stringResource(R.string.form_tab_name_optional))
                }
            }
            (failure ?: current.failure)?.let { FormError(it) }
        }
    }
}

private const val NEW_WORKSPACE_CHOICE = "\u0000new"
