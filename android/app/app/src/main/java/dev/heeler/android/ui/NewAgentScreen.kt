package dev.heeler.android.ui

import androidx.compose.ui.res.stringResource
import dev.heeler.android.R
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.heeler.android.core.AppState
import dev.heeler.android.core.BridgeException
import dev.heeler.android.core.FormChoice
import kotlinx.coroutines.launch
import org.json.JSONObject

// New Agent (StartAgentView): iOS's form over the bridge's StartAgentStore
// (BRIDGE.md, `newAgent`), in its sections: Host, Workspace, Worktree,
// Agent, Prompt, Agent Name, Tab Name and Arguments. Start opens the agent.

/** Sends one field of the open form. */
private fun set(field: String, value: Any) = AppState.send("newAgent.set", JSONObject().put(field, value))

@Composable
fun NewAgentScreen(hostId: String?, besideHostId: String?, besidePaneId: String?, onClose: () -> Unit, onStarted: (String, String) -> Unit) {
    val ios = LocalIos.current
    val scope = rememberCoroutineScope()
    val form by AppState.newAgent.collectAsState()
    var opened by remember { mutableStateOf(false) }
    var started by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    DisposableEffect(Unit) {
        scope.launch {
            val args = JSONObject()
            hostId?.let { args.put("hostId", it) }
            if (besideHostId != null && besidePaneId != null) args.put("besideHostId", besideHostId).put("besidePaneId", besidePaneId)
            try {
                AppState.request("newAgent.open", args)
                opened = true
            } catch (error: BridgeException) {
                failure = error.message
            }
        }
        onDispose { if (!started) AppState.send("newAgent.close") }
    }
    val current = form?.takeIf { opened && it.open }
    var name by remember { mutableStateOf("") }
    var tab by remember { mutableStateOf("") }
    var prompt by remember { mutableStateOf("") }
    var arguments by remember { mutableStateOf("") }
    var directory by remember { mutableStateOf("") }
    var label by remember { mutableStateOf("") }
    var branch by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(current?.branch) { if (branch == null || branch?.isEmpty() == true) current?.branch?.let { branch = it } }
    val starting = current?.state == "starting"

    Column(Modifier.fillMaxSize().background(ios.groupedBackground).windowInsetsPadding(WindowInsets.statusBars).navigationBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp).height(56.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.common_cancel), style = IosType.body, color = if (starting) ios.tertiaryLabel else ios.accent,
                modifier = Modifier.clip(CircleShape).clickable(enabled = !starting, onClick = onClose).padding(horizontal = 12.dp, vertical = 8.dp),
            )
            Text(stringResource(R.string.agent_new), style = IosType.headline, color = ios.label, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
            Box(Modifier.widthIn(min = 64.dp), contentAlignment = Alignment.Center) {
                if (starting) {
                    CircularProgressIndicator(Modifier.size(18.dp), color = ios.secondaryLabel, strokeWidth = 2.dp)
                } else {
                    val enabled = current?.canStart == true
                    Text(
                        stringResource(R.string.common_start), style = IosType.body, fontWeight = FontWeight.SemiBold, color = if (enabled) ios.accent else ios.tertiaryLabel,
                        modifier = Modifier.clip(CircleShape).testTag("new-agent-start").clickable(enabled = enabled) {
                            failure = null
                            scope.launch {
                                try {
                                    val result = AppState.request("newAgent.start")
                                    started = true
                                    val host = result.optString("hostId").takeIf { it.isNotEmpty() && !result.isNull("hostId") }
                                    val pane = result.optString("paneId").takeIf { it.isNotEmpty() && !result.isNull("paneId") }
                                    if (host != null && pane != null) onStarted(host, pane) else onClose()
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
            if (current.besideOrigin != null) {
                FormSection(stringResource(R.string.form_directory), stringResource(R.string.new_agent_beside_footer)) {
                    Text(current.besideOrigin, style = IosType.footnote, fontFamily = FontFamily.Monospace, color = ios.label, modifier = Modifier.padding(16.dp))
                }
            } else {
                FormSection(stringResource(R.string.agents_host), null) {
                    PickerRow(stringResource(R.string.agents_host), current.hosts.firstOrNull { it.selected }?.title ?: stringResource(R.string.form_select_host), null, current.hosts, tag = "new-agent-host") { set("host", it.id) }
                    if (current.servers.isNotEmpty()) {
                        RowDivider()
                        PickerRow(stringResource(R.string.form_server), current.servers.firstOrNull { it.selected }?.title.orEmpty(), null, current.servers) { set("server", it.id) }
                    }
                }
            }
            current.notice?.let { (title, message) ->
                FormSection(null, null) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(title, style = IosType.headline, color = ios.label)
                        message?.let { Text(it, style = IosType.subheadline, color = ios.secondaryLabel) }
                    }
                }
                return@Column
            }
            if (current.besideOrigin == null) {
                val selected = current.workspaces.firstOrNull { it.selected }
                val newWorkspaceLabel = stringResource(R.string.form_new_workspace)
                val value = when {
                    current.newWorkspace -> newWorkspaceLabel
                    selected != null -> selected.title
                    current.workspaces.isEmpty() -> stringResource(R.string.form_none_reported)
                    else -> stringResource(R.string.form_home)
                }
                FormSection(
                    stringResource(R.string.form_workspace),
                    when {
                        current.newWorkspace && current.worktree -> stringResource(R.string.form_workspace_footer_worktree)
                        current.newWorkspace && current.offersWorkspaceName -> stringResource(R.string.form_workspace_footer_named)
                        current.newWorkspace -> stringResource(R.string.form_workspace_footer_folder)
                        else -> null
                    },
                ) {
                    val options = current.workspaces + listOfNotNull(
                        FormChoice(NEW_WORKSPACE, newWorkspaceLabel, null, current.newWorkspace).takeIf { current.offersNewWorkspace },
                    )
                    PickerRow(stringResource(R.string.form_workspace), value, if (current.newWorkspace) current.directory.ifEmpty { null } else selected?.detail, options) {
                        if (it.id == NEW_WORKSPACE) set("newWorkspace", true) else set("workspaceId", it.id)
                    }
                    if (current.newWorkspace) {
                        RowDivider()
                        FormField(directory, { directory = it; set("directory", it) }, stringResource(R.string.form_directory_optional), monospace = true)
                        if (current.offersWorkspaceName) {
                            RowDivider()
                            FormField(label, { label = it; set("workspaceLabel", it) }, stringResource(R.string.form_workspace_name_optional))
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
                if (current.offersWorktree) {
                    FormSection(stringResource(R.string.new_agent_worktree), stringResource(R.string.new_agent_worktree_footer)) {
                        ToggleRow(stringResource(R.string.new_agent_worktree_toggle), current.worktree) { set("worktree", it) }
                        if (current.worktree) {
                            RowDivider()
                            FormField(branch.orEmpty(), { branch = it; set("branch", it) }, stringResource(R.string.new_agent_branch_optional))
                        }
                    }
                    current.branchError?.let { FormError(it) }
                }
            }
            FormSection(
                stringResource(R.string.agent_label), current.agentsFooter,
                headerTrailing = {
                    Text(
                        stringResource(R.string.new_agent_detect_again), style = IosType.footnote, color = if (current.agentsState == "loading") ios.tertiaryLabel else ios.accent,
                        modifier = Modifier.clickable(enabled = current.agentsState != "loading") { AppState.send("newAgent.detect") },
                    )
                },
            ) {
                when (current.agentsState) {
                    "loaded" -> PickerRow(stringResource(R.string.agent_label), current.kinds.firstOrNull { it.selected }?.title.orEmpty(), null, current.kinds, tag = "new-agent-kind") { set("kind", it.id) }
                    "loading" -> Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(16.dp), color = ios.secondaryLabel, strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(current.agentsMessage.orEmpty(), style = IosType.body, color = ios.label)
                    }
                    "none" -> Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(stringResource(R.string.new_agent_none_found), style = IosType.headline, color = ios.label)
                        Text(current.agentsMessage.orEmpty(), style = IosType.subheadline, color = ios.secondaryLabel, textAlign = TextAlign.Center)
                    }
                    "failed" -> Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Glyphs.ExclamationmarkTriangle, null, Modifier.size(16.dp), tint = ios.errorInk)
                        Spacer(Modifier.width(8.dp))
                        Text(current.agentsMessage.orEmpty(), style = IosType.body, color = ios.errorInk)
                    }
                    else -> Text(current.agentsMessage.orEmpty(), style = IosType.body, color = ios.secondaryLabel, modifier = Modifier.padding(16.dp))
                }
            }
            if (current.offersPrompt) {
                FormSection(stringResource(R.string.new_agent_prompt), stringResource(R.string.new_agent_prompt_footer)) {
                    FormField(prompt, { prompt = it; set("prompt", it) }, stringResource(R.string.new_agent_prompt_optional), singleLine = false)
                }
                current.promptError?.let { FormError(it) }
            }
            FormSection(
                stringResource(R.string.new_agent_name),
                current.nameError ?: current.defaultName?.let { stringResource(R.string.new_agent_name_default, it) } ?: stringResource(R.string.new_agent_name_fallback),
                footerIsError = current.nameError != null,
            ) {
                FormField(name, { name = it; set("name", it) }, stringResource(R.string.new_agent_name_optional), tag = "new-agent-name")
            }
            if (current.offersTabName) {
                FormSection(stringResource(R.string.form_tab_name), stringResource(R.string.form_tab_name_footer_agent)) {
                    FormField(tab, { tab = it; set("tabLabel", it) }, stringResource(R.string.form_tab_name_optional))
                }
            }
            if (current.offersArguments) {
                FormSection(stringResource(R.string.new_agent_arguments), current.argumentsError ?: stringResource(R.string.new_agent_arguments_footer), footerIsError = current.argumentsError != null) {
                    FormField(arguments, { arguments = it; set("arguments", it) }, stringResource(R.string.new_agent_arguments_optional), monospace = true)
                }
            }
            (failure ?: current.failure)?.let { FormError(it) }
        }
    }
}

private const val NEW_WORKSPACE = "\u0000new"

/** A Form section: its header, its card of rows, and its footer. */
@Composable
fun FormSection(
    header: String?, footer: String?, footerIsError: Boolean = false,
    headerTrailing: @Composable () -> Unit = {}, content: @Composable ColumnScope.() -> Unit,
) {
    val ios = LocalIos.current
    Column(Modifier.fillMaxWidth().padding(top = 18.dp)) {
        if (header != null) {
            Row(Modifier.padding(start = 36.dp, end = 36.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(header.uppercase(), style = IosType.footnote, color = ios.secondaryLabel, modifier = Modifier.weight(1f))
                headerTrailing()
            }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(RoundedCornerShape(26.dp)).background(ios.card), content = content)
        footer?.let {
            Text(it, style = IosType.footnote, color = if (footerIsError) ios.errorInk else ios.secondaryLabel, modifier = Modifier.padding(start = 36.dp, end = 36.dp, top = 6.dp))
        }
    }
}

@Composable
fun RowDivider() = Box(Modifier.fillMaxWidth().padding(start = 20.dp).height(0.5.dp).background(LocalIos.current.separator))

@Composable
fun FormError(message: String) {
    val ios = LocalIos.current
    FormSection(null, null) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Glyphs.ExclamationmarkTriangle, null, Modifier.size(18.dp), tint = ios.errorInk)
            Spacer(Modifier.width(10.dp))
            Text(message, style = IosType.body, color = ios.errorInk)
        }
    }
}

/** A picker row: the label, the value with `chevron.up.chevron.down`, the detail under them; a menu of [choices]. */
@Composable
fun PickerRow(label: String, value: String, detail: String?, choices: List<FormChoice>, tag: String? = null, onSelect: (FormChoice) -> Unit) {
    val ios = LocalIos.current
    var open by remember { mutableStateOf(false) }
    Box {
        Column(
            Modifier.fillMaxWidth().clickable(enabled = choices.isNotEmpty()) { open = true }.then(if (tag != null) Modifier.testTag(tag) else Modifier)
                .padding(horizontal = 20.dp, vertical = 12.dp).heightIn(min = 24.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label, style = IosType.body, color = ios.label)
                Spacer(Modifier.weight(1f).widthIn(min = 8.dp))
                Text(value, style = IosType.body, color = ios.secondaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(Glyphs.ChevronUpChevronDown, null, Modifier.padding(start = 4.dp).size(16.dp), tint = ios.secondaryLabel)
            }
            detail?.let { Text(it, style = IosType.subheadline, color = ios.secondaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        IosMenu(
            open, { open = false },
            listOf(MenuSection(choices.map { choice ->
                MenuItem(choice.title, if (choice.id == NEW_WORKSPACE) Glyphs.FolderBadgePlus else null, subtitle = choice.detail, checked = choice.selected) { onSelect(choice) }
            })),
        )
    }
}

@Composable
fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val ios = LocalIos.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = IosType.body, color = ios.label, modifier = Modifier.weight(1f))
        Switch(checked, onChange, colors = SwitchDefaults.colors(checkedTrackColor = ios.green, checkedThumbColor = Color.White, checkedBorderColor = Color.Transparent))
    }
}

@Composable
fun FormField(
    value: String, onChange: (String) -> Unit, placeholder: String,
    singleLine: Boolean = true, monospace: Boolean = false, tag: String? = null,
) {
    val ios = LocalIos.current
    val style = (if (monospace) IosType.callout.copy(fontFamily = FontFamily.Monospace) else IosType.body).copy(color = ios.label)
    BasicTextField(
        value, onChange, singleLine = singleLine, minLines = if (singleLine) 1 else 1, maxLines = if (singleLine) 1 else 8,
        textStyle = style, cursorBrush = SolidColor(ios.accent),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
        modifier = Modifier.fillMaxWidth().then(if (tag != null) Modifier.testTag(tag) else Modifier).padding(horizontal = 20.dp, vertical = 13.dp),
        decorationBox = { field ->
            Box {
                if (value.isEmpty()) Text(placeholder, style = style.copy(color = ios.tertiaryLabel))
                field()
            }
        },
    )
}
