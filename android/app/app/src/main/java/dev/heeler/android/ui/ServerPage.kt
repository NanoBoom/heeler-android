package dev.heeler.android.ui

import androidx.compose.ui.res.stringResource
import dev.heeler.android.R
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import dev.heeler.android.core.AppState
import dev.heeler.android.core.HooksRoot
import dev.heeler.android.core.HooksSection
import dev.heeler.android.core.HostHelpers
import dev.heeler.android.core.PluginNotice
import dev.heeler.android.core.PluginRow
import dev.heeler.android.core.PreflightRow
import dev.heeler.android.core.PreflightSection
import dev.heeler.android.core.ServerPageState
import dev.heeler.android.core.ServerPages
import dev.heeler.android.core.ServerUsageLimit
import dev.heeler.android.core.ServerUsageSection
import dev.heeler.android.core.ServerUsageSummary
import dev.heeler.android.core.StartSection
import org.json.JSONObject

// A Server's page (HostOnboardingView): what Heeler installed for it, its
// checks, what follows them, its Usage, every word from Swift.

/** One Server's page; with [opensHelper], its Host Helper sheet up once there is one. */
@Composable
fun ServerScreen(hostId: String, nav: NavHostController, onBack: () -> Unit, opensHelper: Boolean = false) {
    val latest by ServerPages.state.collectAsState()
    DisposableEffect(hostId) {
        AppState.send("server.open", JSONObject().put("hostId", hostId))
        onDispose { AppState.send("server.close") }
    }
    // While it leaves, the page keeps showing what it last read.
    val kept = remember { arrayOfNulls<ServerPageState>(1) }
    if (latest.hostId == hostId) kept[0] = latest
    val shown = kept[0]
    val page = shown?.page
    if (shown != null && page == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val machines by AppState.machines.collectAsState()
    val title = page?.title ?: machines.firstNotNullOfOrNull { machine -> machine.servers.firstOrNull { it.hostId == hostId } }?.label.orEmpty()
    val usesHelper = page?.integration?.hostHelper == true
    val helper by HostHelpers.state.collectAsState()
    if (usesHelper) {
        DisposableEffect(hostId) {
            AppState.send("helper.open", JSONObject().put("hostId", hostId))
            onDispose { AppState.send("helper.close", JSONObject().put("hostId", hostId)) }
        }
    }
    val helperRow = helper.row?.takeIf { usesHelper && helper.hostId == hostId }
    var helperOpen by rememberSaveable(hostId) { mutableStateOf(opensHelper) }
    var noticeOpen by remember { mutableStateOf(false) }
    var confirmingKey by remember { mutableStateOf(false) }
    var confirmingStart by remember { mutableStateOf<StartSection?>(null) }
    IosFormScreen(title, onBack, tabBar = { HomeTabBar(HomeTab.HOSTS) { nav.showTab(it) } }) {
        if (page == null) return@IosFormScreen
        // A first section without a header sits lower, as on iOS.
        if (page.syncIssue != null || page.keyReplacement != null || page.integration != null) Spacer(Modifier.height(18.dp))
        page.syncIssue?.let { issue ->
            IosSection {
                row {
                    IosRowFrame(tag = "server.syncIssue") {
                        Icon(Glyphs.ArrowTrianglehead2Clockwise, null, Modifier.size(20.dp), tint = LocalIos.current.orange)
                        Spacer(Modifier.width(12.dp))
                        Text(issue, style = IosType.subheadline, color = LocalIos.current.label)
                    }
                }
            }
        }
        page.keyReplacement?.let { KeyReplacementSection(it, "server") { confirmingKey = true } }
        page.integration?.let { integration ->
            IosSection {
                integration.rows.forEach { (title, value) -> valueRow(title, value) }
                integration.plugin?.let { pluginRow(it) { noticeOpen = true } }
                helperRow?.let { hostHelperRow(it) { helperOpen = true } }
            }
        }
        Preflight(page.preflight)
        page.rex?.let { rex ->
            IosSection(rex.header) {
                rex.rows.forEach { line ->
                    if (line.value != null) {
                        valueRow(line.text, line.value)
                    } else {
                        row { IosRowFrame { Text(line.text, style = IosType.body, color = if (line.secondary) LocalIos.current.secondaryLabel else LocalIos.current.label) } }
                    }
                }
            }
        }
        page.start.forEach { start -> Start(start) { confirmingStart = start } }
        page.environment?.let { environment ->
            IosSection(environment.header, environment.footer) {
                environment.rows.forEach { (name, breaks) ->
                    row {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(name, style = IosType.callout, fontFamily = FontFamily.Monospace, color = LocalIos.current.label)
                            Text(breaks, style = IosType.footnote, color = LocalIos.current.secondaryLabel)
                        }
                    }
                }
            }
        }
        page.hooks?.let { Hooks(it) }
        page.usage?.let { usage ->
            Usage(usage) {
                AppState.send("usage.scope", JSONObject().put("hostId", hostId))
                nav.showTab(HomeTab.USAGE)
            }
        }
        page.sessions?.let { sessions ->
            IosSection(sessions.header, sessions.footer) {
                sessions.rows.forEach { session ->
                    row {
                        val ios = LocalIos.current
                        IosRowFrame(
                            onClick = { AppState.send("server.selectSession", JSONObject().put("name", session.name)) },
                            enabled = session.enabled, tag = "server.session.${session.name}",
                        ) {
                            Column(Modifier.weight(1f).alpha(if (session.enabled) 1f else 0.4f)) {
                                Text(session.name, style = IosType.body, color = if (session.enabled) ios.accent else ios.secondaryLabel)
                                Text(session.line, style = IosType.caption, color = ios.secondaryLabel)
                            }
                            if (session.selected) Icon(Glyphs.Checkmark, null, Modifier.size(20.dp), tint = if (session.enabled) ios.accent else ios.tertiaryLabel)
                        }
                    }
                }
                sessions.error?.let { error ->
                    row {
                        IosRowFrame {
                            Icon(Glyphs.ExclamationmarkTriangle, null, Modifier.size(15.dp), tint = LocalIos.current.secondaryLabel)
                            Spacer(Modifier.width(8.dp))
                            Text(error, style = IosType.footnote, color = LocalIos.current.secondaryLabel)
                        }
                    }
                }
            }
        }
        page.signIn?.let { signIn ->
            val uri = LocalUriHandler.current
            IosSection(footer = signIn.footer) { buttonRow(signIn.title, icon = Glyphs.PersonBadgeKey, tag = "server.signIn") { uri.openUri(signIn.url) } }
        }
    }
    val sheet = helper.sheet
    if (helperOpen && helperRow != null && sheet != null) HostHelperSheet(hostId, sheet) { helperOpen = false }
    val notice = page?.integration?.plugin?.notice
    if (noticeOpen && notice != null) PluginNoticeSheet(notice) { noticeOpen = false }
    shown?.trust?.let { trust ->
        IosAlert(
            trust.title, trust.message,
            listOf(
                AlertButton(trust.decline, cancel = true) { AppState.send("server.trust", JSONObject().put("accept", false)) },
                AlertButton(trust.trust) { AppState.send("server.trust", JSONObject().put("accept", true)) },
            ),
            onDismiss = {},
        )
    }
    shown?.alert?.let { alert ->
        IosAlert(alert.title, alert.message, listOf(AlertButton(alert.button, cancel = true)), onDismiss = { AppState.send("server.dismissAlert") })
    }
    val replacement = page?.keyReplacement
    if (confirmingKey && replacement != null) {
        val confirmation = replacement.confirmation
        IosAlert(
            confirmation.title, confirmation.message,
            listOf(
                AlertButton(confirmation.cancel, cancel = true),
                AlertButton(confirmation.button, destructive = true) { AppState.send("server.trustNewKey") },
            ),
            onDismiss = { confirmingKey = false },
        )
    }
    confirmingStart?.button?.confirmation?.let { confirmation ->
        IosAlert(
            confirmation.title, confirmation.message,
            listOf(AlertButton(confirmation.cancel, cancel = true), AlertButton(confirmation.button) { AppState.send("server.start") }),
            onDismiss = { confirmingStart = null },
        )
    }
}

/** The Heeler Plugin row: its value, and when there is something to do on the Host, a mark and its notice. */
private fun IosSectionScope.pluginRow(plugin: PluginRow, onNotice: () -> Unit) = row {
    val ios = LocalIos.current
    IosRowFrame(onClick = plugin.notice?.let { { onNotice() } }, tag = "server.plugin") {
        Text(plugin.title, style = IosType.body, color = ios.label)
        Spacer(Modifier.width(16.dp).weight(1f))
        Text(plugin.value, style = IosType.body, color = ios.secondaryLabel, maxLines = 2)
        when (plugin.mark) {
            "progress" -> CircularProgressIndicator(Modifier.padding(start = 6.dp).size(16.dp), strokeWidth = 2.dp, color = ios.secondaryLabel)
            "update" -> Icon(Glyphs.ArrowUpCircleFill, stringResource(R.string.common_update_available), Modifier.padding(start = 6.dp).size(20.dp), tint = ios.accent)
            "warning" -> Icon(Glyphs.ExclamationmarkTriangle, null, Modifier.padding(start = 6.dp).size(20.dp), tint = ios.orange)
            "info" -> Icon(Glyphs.InfoCircle, null, Modifier.padding(start = 6.dp).size(20.dp), tint = ios.accent)
        }
    }
}

/** Preflight: each check's mark and title, a failed one's hint under it; Run Checks Again or Cancel Checks in the header. */
@Composable
private fun Preflight(preflight: PreflightSection) {
    IosSection(
        preflight.header, preflight.footer,
        accessory = {
            if (preflight.running) IosHeaderProgress()
            IosHeaderButton(
                preflight.actionTitle, enabled = preflight.actionEnabled,
                tag = if (preflight.actionCancels) "server.cancelChecks" else "server.runChecks",
            ) { AppState.send(if (preflight.actionCancels) "server.cancelChecks" else "server.runChecks") }
        },
    ) {
        preflight.rows.forEach { check -> row(separatorStart = 48.dp) { CheckRow(check) } }
    }
}

@Composable
private fun CheckRow(check: PreflightRow) {
    val ios = LocalIos.current
    val (glyph, tint) = when (check.status) {
        "passed" -> Glyphs.CheckmarkCircleFill to ios.green
        "failed" -> Glyphs.XmarkCircleFill to ios.red
        "blocked" -> Glyphs.MinusCircle to ios.secondaryLabel
        else -> Glyphs.CircleDotted to ios.secondaryLabel
    }
    Column(Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(horizontal = 20.dp, vertical = 14.dp).testTag("server.check.${check.status}"), verticalArrangement = Arrangement.Center) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(glyph, check.status, Modifier.size(20.dp), tint = tint)
            Spacer(Modifier.width(8.dp))
            Text(check.title, style = IosType.body, color = ios.label)
        }
        check.hint?.let { Text(it, style = IosType.footnote, color = ios.secondaryLabel, modifier = Modifier.padding(top = 4.dp)) }
    }
}

/** HerdrCoreStartSection: Start, or the command to run instead; the last Start's note under it. */
@Composable
private fun Start(start: StartSection, onStart: () -> Unit) {
    val ios = LocalIos.current
    IosSection(footer = start.note) {
        val button = start.button
        if (button != null) {
            buttonRow(
                button.title, enabled = !button.running, tag = "server.${start.id}Start",
                trailing = if (button.running) ({ CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = ios.secondaryLabel) }) else null,
                onClick = onStart,
            )
        } else if (start.command != null) {
            row {
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    start.explanation?.let { Text(it, style = IosType.footnote, color = ios.secondaryLabel) }
                    SelectionContainer {
                        Text(start.command, style = IosType.callout, fontFamily = FontFamily.Monospace, color = ios.label, modifier = Modifier.testTag("server.${start.id}Start.command"))
                    }
                }
            }
        }
    }
}

/** ClaudeCodeHooksSection: each configuration root, and the change that adds or removes the hooks before it is written. */
@Composable
private fun Hooks(hooks: HooksSection) {
    val ios = LocalIos.current
    IosSection(hooks.header, hooks.footer) {
        if (hooks.loading) {
            row { Box(Modifier.fillMaxWidth().padding(14.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = ios.secondaryLabel) } }
        }
        hooks.failure?.let { failure ->
            row { Text(failure, style = IosType.footnote, color = ios.label, modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp).testTag("server.hooks.failure")) }
            buttonRow(hooks.tryAgain, tag = "server.hooks.tryAgain") { AppState.send("server.hooks.load") }
        }
        hooks.roots.forEach { root -> row { HooksRootRow(root) } }
        hooks.accountsUnreadable?.let { row { Text(it, style = IosType.footnote, color = ios.secondaryLabel, modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) } }
    }
}

@Composable
private fun HooksRootRow(root: HooksRoot) {
    val ios = LocalIos.current
    fun send(command: String, adding: Boolean? = null) =
        AppState.send(command, JSONObject().put("root", root.id).also { if (adding != null) it.put("adding", adding) })
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp).testTag("server.hooks.root"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(root.title, style = IosType.body, color = ios.label)
                Text(root.path, style = IosType.footnote, fontFamily = FontFamily.Monospace, color = ios.secondaryLabel)
            }
            root.status?.let { Text(it, style = IosType.body, color = ios.secondaryLabel, modifier = Modifier.testTag("server.hooks.status")) }
        }
        when (root.state) {
            "busy" -> CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = ios.secondaryLabel)
            "read" -> Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                root.add?.let { HookButton(it, ios.accent, "server.hooks.add") { send("server.hooks.review", adding = true) } }
                root.remove?.let { HookButton(it, ios.red, "server.hooks.remove") { send("server.hooks.review", adding = false) } }
            }
            "review" -> {
                root.changePath?.let { path -> ChangeLines(path, root.lines.map { Triple(it.added, it.text, it.noNewline) }) }
                root.folderPath?.let { path -> ChangeLines(path, root.folderFiles.map { Triple(true, it, null) }) }
                Row {
                    root.apply?.let { HookButton(it, ios.accent, "server.hooks.apply") { send("server.hooks.accept") } }
                    Spacer(Modifier.weight(1f))
                    root.cancel?.let { HookButton(it, ios.accent, "server.hooks.cancel", bold = true) { send("server.hooks.dismiss") } }
                }
            }
            "message" -> {
                root.message?.let { Text(it, style = IosType.footnote, color = ios.label, modifier = Modifier.testTag("server.hooks.failure")) }
                root.ok?.let { HookButton(it, ios.accent, "server.hooks.ok") { send("server.hooks.dismiss") } }
            }
        }
    }
}

@Composable
private fun HookButton(title: String, tint: androidx.compose.ui.graphics.Color, tag: String, bold: Boolean = false, onClick: () -> Unit) {
    Text(
        title, style = IosType.body, fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal, color = tint,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onClick).testTag(tag),
    )
}

/** HarnessConfigChangeLines: the path, then each line as it goes away (red -) or comes (green +). */
@Composable
private fun ChangeLines(path: String, lines: List<Triple<Boolean, String, String?>>) {
    val ios = LocalIos.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(path, style = IosType.footnote, fontFamily = FontFamily.Monospace, color = ios.secondaryLabel)
        SelectionContainer {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                lines.forEach { (added, text, noNewline) ->
                    Text(
                        buildAnnotatedString {
                            withStyle(SpanStyle(color = if (added) ios.green else ios.red)) { append(if (added) "+ " else "- ") }
                            append(text)
                            noNewline?.let { withStyle(SpanStyle(color = ios.secondaryLabel)) { append(it) } }
                        },
                        style = IosType.footnote, fontFamily = FontFamily.Monospace, color = ios.label,
                    )
                }
            }
        }
    }
}

/** AgentUsageSection: the Host's 30 days at a glance, its tightest Usage Limits window, and the way into Usage. */
@Composable
private fun Usage(usage: ServerUsageSection, onOpen: () -> Unit) {
    val ios = LocalIos.current
    IosSection(usage.header) {
        usage.summary?.let { summary -> row { UsageSummary(summary) } }
        usage.message?.let { message ->
            row {
                IosRowFrame(tag = "server.usage.message") {
                    if (usage.messageLoading) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = ios.secondaryLabel)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(message, style = IosType.body, color = ios.secondaryLabel)
                }
            }
        }
        usage.limit?.let { limit -> row(separatorStart = 58.dp) { LimitRow(limit) } }
        buttonRow(usage.open, icon = Glyphs.ChartBarXaxis, tag = "usage.open", trailing = { Icon(Glyphs.ChevronRight, null, Modifier.size(17.dp), tint = ios.accent.copy(alpha = 0.35f)) }, onClick = onOpen)
    }
}

@Composable
private fun UsageSummary(summary: ServerUsageSummary) {
    val ios = LocalIos.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 22.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(summary.caption, style = IosType.footnote, color = ios.secondaryLabel)
        if (summary.cost != null) {
            Text(summary.cost, fontSize = 28.sp, fontWeight = FontWeight.SemiBold, color = ios.label, maxLines = 1, style = Figures, modifier = Modifier.testTag("server.usage.cost"))
            summary.tokens?.let { Text(it, style = IosType.footnote.merge(Figures), color = ios.secondaryLabel) }
        } else {
            Placeholder(Modifier.padding(vertical = 4.dp).width(150.dp).height(28.dp))
            Placeholder(Modifier.width(170.dp).height(14.dp))
        }
        DayStrip(summary, Modifier.padding(top = 10.dp))
        summary.refreshing?.let { Text(it, style = IosType.caption, color = ios.secondaryLabel, modifier = Modifier.padding(top = 4.dp)) }
        summary.failure?.let { failure ->
            Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Glyphs.ExclamationmarkTriangle, null, Modifier.size(15.dp), tint = ios.secondaryLabel)
                    Spacer(Modifier.width(6.dp))
                    Text(failure.title, style = IosType.subheadline, fontWeight = FontWeight.SemiBold, color = ios.secondaryLabel)
                }
                Text(failure.message, style = IosType.subheadline, color = ios.secondaryLabel)
                Text(failure.note, style = IosType.subheadline, color = ios.secondaryLabel)
            }
        }
    }
}

/** AgentUsageDayStrip: the last 30 days as cells on the calendar's ramp, today outlined; placeholders while loading. */
@Composable
private fun DayStrip(summary: ServerUsageSummary, modifier: Modifier) {
    val ios = LocalIos.current
    val days = summary.days.ifEmpty { null }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(Modifier.fillMaxWidth().height(26.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            val count = days?.size ?: 30
            repeat(count) { index ->
                val shape = RoundedCornerShape(2.5.dp)
                val last = index == count - 1
                Box(
                    Modifier.weight(1f).height(26.dp).clip(shape)
                        .background(if (days != null) ramp(days[index]) else ios.label.copy(alpha = 0.08f))
                        .let { if (last) it.border(1.5.dp, ios.accent.copy(alpha = if (days != null) 1f else 0.45f), shape) else it },
                )
            }
        }
        Row {
            if (summary.first != null) Text(summary.first, style = IosType.caption2, color = ios.secondaryLabel)
            else Placeholder(Modifier.width(40.dp).height(11.dp))
            Spacer(Modifier.weight(1f))
            Text(summary.today, style = IosType.caption2, color = ios.secondaryLabel)
        }
    }
}

/** AgentUsageLimitRow: the tightest window's ring, its name and reset, its percentage. */
@Composable
private fun LimitRow(limit: ServerUsageLimit) {
    val ios = LocalIos.current
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 20.dp, vertical = 15.dp).testTag("server.usage.limit"), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
            UsageRing(limit.percent, limit.color.color(), Modifier.size(28.dp))
            if (limit.percent == null && limit.loading) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = ios.secondaryLabel)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(limit.title, style = IosType.body, color = ios.label, maxLines = 1)
            Text(limit.subtitle, style = IosType.caption, color = ios.secondaryLabel, maxLines = 1)
        }
        limit.percentText?.let { Text(it, style = IosType.body.merge(Figures), fontWeight = FontWeight.SemiBold, color = ios.label, modifier = Modifier.padding(start = 8.dp)) }
    }
}

/** PluginNoticeSheet: what to run on the Host for the plugin, and the action Heeler can run itself. */
@Composable
private fun PluginNoticeSheet(notice: PluginNotice, onClose: () -> Unit) {
    val ios = LocalIos.current
    IosSheet(notice.title, onClose, half = true, trailing = { GlassTextButton(notice.done, bold = true, tag = "server.notice.done", onClick = onClose) }) {
        IosSection(footer = notice.notes.takeIf { it.isNotEmpty() }?.joinToString("\n")) {
            row {
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row {
                        Icon(
                            if (notice.tone == "warning") Glyphs.ExclamationmarkTriangle else Glyphs.InfoCircle, null, Modifier.size(20.dp),
                            tint = if (notice.tone == "warning") ios.orange else ios.accent,
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(notice.message, style = IosType.body, color = ios.label, modifier = Modifier.testTag("server.notice.message"))
                    }
                    notice.commands.forEach { CommandBlock(it) }
                }
            }
        }
        notice.action?.let { action ->
            val icon: ImageVector = when (action.icon) {
                "install" -> Glyphs.ArrowDownCircle
                "enable" -> Glyphs.Power
                else -> Glyphs.Trash
            }
            IosSection(
                footerContent = action.failureMessage?.let { message ->
                    {
                        Row {
                            Icon(Glyphs.ExclamationmarkTriangle, null, Modifier.size(15.dp), tint = ios.orange)
                            Spacer(Modifier.width(6.dp))
                            Text(message, style = IosType.footnote, color = ios.secondaryLabel)
                        }
                        action.failureDetail?.let {
                            SelectionContainer { Text(it, style = IosType.caption, fontFamily = FontFamily.Monospace, color = ios.secondaryLabel, modifier = Modifier.padding(top = 6.dp)) }
                        }
                    }
                },
            ) {
                buttonRow(
                    if (action.running) action.runningTitle else action.title, icon = icon, enabled = !action.running, tag = "server.pluginAction",
                    trailing = if (action.running) ({ CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = ios.secondaryLabel) }) else null,
                ) { AppState.send("server.pluginAction") }
            }
        }
        notice.runChecksTitle?.let { title ->
            IosSection(footer = notice.runChecksFooter) {
                buttonRow(title, icon = Glyphs.ArrowClockwise, enabled = notice.runChecksEnabled, tag = "server.notice.runChecks") {
                    onClose()
                    AppState.send("server.runChecks")
                }
            }
        }
    }
}
