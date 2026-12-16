package dev.heeler.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Assignment
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowCircleUp
import androidx.compose.material.icons.filled.ArrowOutward
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.HighlightOff
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MarkChatRead
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.NoteAdd
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.QuestionAnswer
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.SubdirectoryArrowRight
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.heeler.android.core.AppState
import dev.heeler.android.core.ChangedFile
import dev.heeler.android.core.ChatState
import dev.heeler.android.core.Message
import dev.heeler.android.core.NoticeInfo
import dev.heeler.android.core.PendingEcho
import dev.heeler.android.core.Question
import dev.heeler.android.core.Role
import dev.heeler.android.core.TimelineRow
import dev.heeler.android.core.Tool
import dev.heeler.android.core.ToolGroup
import dev.heeler.android.core.TurnHeader
import kotlinx.coroutines.delay
import org.json.JSONObject

// Chat's timeline as iOS's ChatTimelineView and ChatRowView draw it: the
// user's messages in bubbles, everything the Agent did full width; a
// finished turn folded behind "Worked for", runs of tool calls behind one
// summary row, each header opening on its own.

private val iconColumn = 18.dp
private val iconSpacing = 6.dp
private val detailIndent = iconColumn + iconSpacing

/** What a tap opens: a header's rows, or a row's own detail. */
private class Openings(val ids: Set<String>, val toggle: (String) -> Unit) {
    operator fun contains(id: String) = id in ids
}

@Composable
fun Timeline(chat: ChatState) {
    var openIds by rememberSaveable(chat.chat) { mutableStateOf(setOf<String>()) }
    val openings = Openings(openIds) { id ->
        val opening = id !in openIds
        openIds = if (opening) openIds + id else openIds - id
        // An open call whose output was cut short reads all of it, as iOS does.
        val message = chat.rows.firstOrNull { it.id == id }?.message?.let { m -> chat.messages.firstOrNull { it.id == m } }
        val tool = message?.tool
        if (opening && tool != null && tool.readsOutput && tool.ran && !tool.showsDiffAsOutput && (tool.output == null || tool.outputTruncated)) {
            AppState.send("chat.loadOutput", JSONObject().put("chat", chat.chat).put("id", message.id))
        }
    }
    val messages = remember(chat.messages) { chat.messages.associateBy { it.id } }
    val byId = remember(chat.rows) { chat.rows.associateBy { it.id } }
    // A row shows while every header above it is open; each is spaced from
    // the row shown above it (ChatRowBuilder.spacing).
    val shown = remember(chat.rows, openIds) {
        val visible = chat.rows.filter { row -> generateSequence(row.parent) { byId[it]?.parent }.all { it in openIds } }
        visible.mapIndexed { index, row -> row to spacing(row.spacing, visible.getOrNull(index - 1)?.spacing) }
    }

    // Newest at the bottom: the list is reversed so it stays anchored there.
    val listState = rememberLazyListState()
    // Follow new rows while the reader is at the newest end, as iOS's
    // ChatFollowLatch does, and go there for a message just sent.
    val newest = shown.lastOrNull()?.first
    var shownNewest by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(newest?.id) {
        val previous = shownNewest
        shownNewest = newest?.id
        val arrived = previous?.let { id -> shown.asReversed().indexOfFirst { it.first.id == id } }?.takeIf { it >= 0 }
        if (arrived == null || listState.firstVisibleItemIndex <= arrived || newest?.kind == "pending") listState.scrollToItem(0)
    }
    val scope = rememberCoroutineScope()
    val reversed = shown.asReversed()
    // The user's prompts, by their place in the reversed list: the jump control's stops.
    val prompts = remember(reversed) { reversed.withIndex().filter { it.value.first.spacing == "user" }.map { it.index } }
    val atLatest by remember { derivedStateOf { listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0 } }
    val canGoEarlier by remember { derivedStateOf { listState.canScrollForward } }
    val turnOpen = openIds.any { id -> byId[id]?.kind == "turn" }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize().testTag("chat-timeline"),
            state = listState,
            reverseLayout = true,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp),
        ) {
            items(reversed, key = { it.first.id }) { (row, gap) ->
                RowFrame(row, gap) {
                    RowTextMenus(row.copyText, row.selectsInPlace) { TimelineRowView(chat, row, row.message?.let(messages::get), openings) }
                }
            }
        }
        JumpControl(
            showsUp = canGoEarlier || chat.hasOlder, showsDown = !atLatest, showsCollapse = turnOpen,
            onUp = {
                val top = listState.layoutInfo.visibleItemsInfo.maxOfOrNull { it.index } ?: 0
                val target = prompts.firstOrNull { it > top } ?: reversed.lastIndex
                scope.launch { listState.showAtTop(target) }
            },
            onTop = {
                scope.launch { listState.animateScrollToItem(reversed.lastIndex.coerceAtLeast(0)) }
                if (chat.hasOlder) AppState.send("chat.loadOlder", JSONObject().put("chat", chat.chat))
            },
            onDown = {
                val target = prompts.lastOrNull { it < listState.firstVisibleItemIndex }
                scope.launch { if (target == null) listState.animateScrollToItem(0) else listState.showAtTop(target) }
            },
            onLatest = { scope.launch { listState.animateScrollToItem(0) } },
            onCollapse = { openIds = openIds.filter { id -> byId[id]?.kind != "turn" }.toSet() },
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 8.dp),
        )
    }
}

/** Shows the row at [index] at the top of a reversed list, as a jump to a prompt reads from it on. */
private suspend fun LazyListState.showAtTop(index: Int) {
    scrollToItem(index)
    val item = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index } ?: return
    val room = layoutInfo.viewportEndOffset - layoutInfo.viewportStartOffset - item.size - layoutInfo.afterContentPadding
    if (room > 0) scrollBy(-room.toFloat())
}

/** ChatRowBuilder.spacing: a prompt gets the most room, a turn's steps sit close together. */
private fun spacing(kind: String, previous: String?): Dp = when {
    previous == null -> 8.dp
    kind == "user" -> 24.dp
    kind == "information" -> if (previous == "information") 4.dp else 12.dp
    kind == "step" -> if (previous == "step") 4.dp else 10.dp
    kind == "turn" -> 10.dp
    kind == "divider" -> 20.dp
    kind == "older" -> 0.dp
    else -> 12.dp
}

/** A row's space above it, and under an open group, its indent and the group's line. */
@Composable
private fun RowFrame(row: TimelineRow, gap: Dp, content: @Composable () -> Unit) {
    val line = LocalIos.current.separator
    val nested = if (row.nested) Modifier.drawBehind {
        drawRect(line, topLeft = Offset(8.25.dp.toPx(), 0f), size = Size(1.5.dp.toPx(), size.height))
    }.padding(start = 20.dp) else Modifier
    Box(Modifier.fillMaxWidth().then(nested).padding(top = gap)) { content() }
}

@Composable
private fun TimelineRowView(chat: ChatState, row: TimelineRow, message: Message?, openings: Openings) {
    when (row.kind) {
        "pending" -> row.pending?.let { PendingBubble(it) }
        "older" -> OlderRow(chat, row)
        "turn" -> row.turn?.let { TurnHeaderRow(it, row.id in openings) { openings.toggle(row.id) } }
        "group" -> row.group?.let { GroupRow(it, row.id in openings) { openings.toggle(row.id) } }
        else -> message?.let { MessageView(chat, row, it, openings) }
    }
}

@Composable
private fun MessageView(chat: ChatState, row: TimelineRow, message: Message, openings: Openings) {
    val ios = LocalIos.current
    val open = row.id in openings
    when (message.role) {
        Role.USER -> UserMessage(message)
        Role.ASSISTANT -> SelectionContainer {
            if (message.blocks.isEmpty()) Text(message.text, style = IosType.body, color = if (row.muted) ios.secondaryLabel else ios.label)
            else MarkdownView(message.blocks, muted = row.muted)
        }
        Role.REASONING -> ReasoningRow(message, open) { openings.toggle(row.id) }
        Role.TOOL -> message.tool?.let { tool ->
            if (tool.subagent != null) SubagentRow(tool, open) { openings.toggle(row.id) }
            else ToolRow(chat, row.id, tool, open, openings)
        }
        Role.PLAN -> PlanRow(message)
        Role.QUESTIONS -> Box(Modifier.rowTap {}) { QuestionsView(message.questions) }
        Role.NOTICE -> message.notice?.let { NoticeRow(it, open) { openings.toggle(row.id) } }
        Role.DIVIDER -> DividerRow(message)
    }
}

// MARK: The user's messages

/** A bubble at the trailing edge with 48 to spare (ChatBubble). */
@Composable
private fun Bubble(alpha: Float = 1f, content: @Composable () -> Unit) {
    val ios = LocalIos.current
    Row(Modifier.fillMaxWidth()) {
        Spacer(Modifier.weight(1f).widthIn(min = 48.dp))
        Box(
            Modifier.alpha(alpha).clip(RoundedCornerShape(18.dp)).background(ios.secondaryFill)
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) { content() }
    }
}

/** A shell command the user ran: its `!` badge and the command in a tinted bubble (ChatCommandBubble). */
@Composable
private fun CommandBubble(prefix: String, command: String, alpha: Float = 1f) {
    val ios = LocalIos.current
    Row(Modifier.fillMaxWidth()) {
        Spacer(Modifier.weight(1f).widthIn(min = 48.dp))
        Row(
            Modifier.alpha(alpha).clip(RoundedCornerShape(18.dp)).background(ios.secondaryFill)
                .border(0.75.dp, ios.accent.copy(alpha = 0.28f), RoundedCornerShape(18.dp))
                .padding(horizontal = 12.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                prefix, style = IosType.caption, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = ios.accent,
                modifier = Modifier.clip(RoundedCornerShape(5.dp)).background(ios.accent.copy(alpha = 0.16f)).padding(horizontal = 5.dp, vertical = 2.dp),
            )
            Text(command, style = IosType.subheadline, fontFamily = FontFamily.Monospace, color = ios.label)
        }
    }
}

@Composable
private fun UserMessage(message: Message) {
    val ios = LocalIos.current
    val user = message.user
    if (user?.shellCommand != null) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            CommandBubble("!", user.shellCommand)
            StatusLabel(Icons.Default.Schedule, "Queued", ios.secondaryLabel)
        }
        return
    }
    Bubble {
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SelectionContainer {
                val command = user?.command
                if (command != null) {
                    Text(
                        buildAnnotatedString {
                            withStyle(SpanStyle(fontFamily = FontFamily.Monospace, color = ios.accent)) { append("/$command") }
                            user.arguments?.takeIf { it.isNotEmpty() }?.let { append(" $it") }
                        },
                        style = IosType.body, color = ios.label,
                    )
                } else {
                    Text(message.text, style = IosType.body, color = ios.label)
                }
            }
            if (user != null) {
                val chips = listOfNotNull(
                    user.sender,
                    user.imageCount.takeIf { it > 0 }?.let { if (it == 1) "1 image" else "$it images" },
                ) + user.attachments + listOfNotNull("Queued".takeIf { user.queued })
                if (chips.isNotEmpty()) {
                    Text(chips.joinToString(" · "), style = IosType.caption, color = ios.secondaryLabel)
                }
            }
        }
    }
}

/** A message sent from this phone that the transcript does not show yet, with what became of it (ChatPendingBubble). */
@Composable
private fun PendingBubble(echo: PendingEcho) {
    val ios = LocalIos.current
    val alpha = if (echo.state == "sending") 0.6f else 1f
    Column(Modifier.fillMaxWidth().testTag("pending-bubble"), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (echo.text.startsWith("!") && echo.text.length > 1) {
            CommandBubble("!", echo.text.drop(1).trim(), alpha)
        } else {
            Bubble(alpha) { Text(echo.text, style = IosType.body, color = ios.label) }
        }
        val status: Triple<ImageVector, String, Color>? = when (echo.state) {
            "sending" -> Triple(Icons.Default.ArrowCircleUp, "Sending…", ios.secondaryLabel)
            "queued" -> Triple(Icons.Default.Schedule, "Queued", ios.secondaryLabel)
            "unconfirmed" -> Triple(Icons.Default.Schedule, "Sent. It hasn't appeared in the conversation yet.", ios.secondaryLabel)
            "outcomeUnknown" -> Triple(Icons.Default.Warning, "May or may not have reached the Agent. Check the terminal.", ios.orange)
            "failed" -> Triple(Icons.Default.Warning, "Not sent. ${echo.detail.orEmpty()}".trim(), ios.errorInk)
            "notDelivered" -> Triple(Icons.Default.Warning, "Not delivered. The text is still in the Agent's input box.", ios.orange)
            "discarded" -> Triple(Icons.Default.Warning, "Not delivered. It's no longer in the Agent's input box.", ios.orange)
            "refused" -> Triple(Icons.Default.Info, echo.detail.orEmpty(), ios.secondaryLabel)
            "misdirected" -> Triple(Icons.Default.Warning, "Sent, but the Agent recorded it in another session.", ios.orange)
            else -> null
        }
        status?.let { (icon, text, color) -> StatusLabel(icon, text, color, TextAlign.End) }
    }
}

/** A caption Label: its symbol, then its text. */
@Composable
private fun StatusLabel(icon: ImageVector, text: String, color: Color, align: TextAlign = TextAlign.Start, style: androidx.compose.ui.text.TextStyle = IosType.caption) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Top) {
        Icon(icon, null, Modifier.padding(top = 1.dp).size(14.dp), tint = color)
        Text(text, style = style, color = color, textAlign = align)
    }
}

// MARK: Headers

/** "Working for 1:05" while the turn runs; "Worked for 35s" over a finished turn's steps; a hairline under it (ChatTurnHeaderRow). */
@Composable
private fun TurnHeaderRow(turn: TurnHeader, open: Boolean, toggle: () -> Unit) {
    val ios = LocalIos.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (turn.state == "working") {
            var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
            LaunchedEffect(turn.since) {
                while (true) {
                    now = System.currentTimeMillis()
                    delay(1_000)
                }
            }
            Box(Modifier.fillMaxWidth().heightIn(min = 36.dp), contentAlignment = Alignment.CenterStart) {
                Text(
                    "Working for ${clock((now - (turn.since ?: now)) / 1_000)}",
                    style = IosType.subheadline.copy(fontFeatureSettings = "tnum"), color = ios.secondaryLabel,
                )
            }
        } else {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 36.dp).clickable(onClick = toggle).testTag("turn-header"),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(turn.duration?.let { "Worked for ${duration(it)}" } ?: "Details", style = IosType.subheadline, color = ios.secondaryLabel)
                Chevron(open, ios.tertiaryLabel)
            }
        }
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(ios.separator))
    }
}

/** "0:42", "1:05", "1:02:03". */
private fun clock(seconds: Long): String {
    val s = seconds.coerceAtLeast(0)
    return if (s >= 3_600) "%d:%02d:%02d".format(s / 3_600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/** "35s", "1m 5s", "1h 2m 3s": Duration's narrow units, at least a second. */
private fun duration(seconds: Double): String {
    val s = Math.round(seconds).coerceAtLeast(1)
    return listOfNotNull(
        (s / 3_600).takeIf { it > 0 }?.let { "${it}h" },
        (s / 60 % 60).takeIf { it > 0 }?.let { "${it}m" },
        (s % 60).takeIf { it > 0 }?.let { "${it}s" },
    ).joinToString(" ")
}

@Composable
private fun Chevron(open: Boolean, tint: Color) {
    Icon(
        Icons.AutoMirrored.Filled.KeyboardArrowRight, null,
        Modifier.size(14.dp).rotate(if (open) 90f else 0f), tint = tint,
    )
}

/** Two or more consecutive calls as one row: what they did, the lines they changed, and whether any runs or failed (ChatToolGroupRow). */
@Composable
private fun GroupRow(group: ToolGroup, open: Boolean, toggle: () -> Unit) {
    val ios = LocalIos.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = 36.dp).rowTap(onClick = toggle).testTag("tool-group"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(iconSpacing),
    ) {
        RowIcon(toolIcon(group.kind))
        Text(group.summary, style = IosType.subheadline, color = ios.secondaryLabel, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        if (group.added != null && group.removed != null) DiffBadge(group.added, group.removed)
        if (group.running) Spinner()
        else if (group.failed > 0) StatusLabel(Icons.Default.HighlightOff, "${group.failed} failed", ios.errorInk)
        Chevron(open, ios.secondaryLabel)
        Spacer(Modifier.weight(0.001f))
    }
}

@Composable
private fun RowIcon(icon: ImageVector, size: Dp = 15.dp) {
    Box(Modifier.width(iconColumn), contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(size), tint = LocalIos.current.secondaryLabel)
    }
}

@Composable
private fun Spinner() {
    CircularProgressIndicator(Modifier.size(12.dp), color = LocalIos.current.secondaryLabel, strokeWidth = 1.5.dp)
}

/** "+3 −1" in green and red (ChatDiffBadge). */
@Composable
private fun DiffBadge(added: Int, removed: Int) {
    val ios = LocalIos.current
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(color = ios.green)) { append("+$added") }
            append(" ")
            withStyle(SpanStyle(color = ios.red)) { append("−$removed") }
        },
        style = IosType.caption.copy(fontFeatureSettings = "tnum"),
    )
}

/** ChatToolRow.icon: the call's kind as an SF Symbol's nearest Material icon. */
private fun toolIcon(kind: String): ImageVector = when (kind) {
    "command" -> Icons.Default.Terminal
    "fileEdit" -> Icons.Default.Edit
    "fileWrite" -> Icons.Default.NoteAdd
    "fileRead" -> Icons.Default.Description
    "search", "listing" -> Icons.Default.Search
    "web" -> Icons.Default.Language
    "agent" -> Icons.Default.SmartToy
    "question" -> Icons.Default.QuestionAnswer
    "todo" -> Icons.Default.Checklist
    "mcp" -> Icons.Default.Extension
    "image" -> Icons.Default.Image
    else -> Icons.Default.Build
}

// MARK: The Agent's steps

/** "Reasoning", or "Thought for 5s", opening to its text (ChatReasoningRow). */
@Composable
private fun ReasoningRow(message: Message, open: Boolean, toggle: () -> Unit) {
    val ios = LocalIos.current
    val title = message.durationMs?.takeIf { it >= 1_000 }?.let { "Thought for ${duration(it / 1_000.0).replace(Regex("^0s$"), "1s")}" } ?: "Reasoning"
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 36.dp).rowTap(enabled = message.text.isNotEmpty(), onClick = toggle),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(iconSpacing),
        ) {
            RowIcon(Icons.Default.Psychology)
            Text(title, style = IosType.subheadline, color = ios.secondaryLabel)
            if (message.text.isNotEmpty()) Chevron(open, ios.secondaryLabel)
        }
        if (open) {
            SelectionContainer {
                Text(message.text, style = IosType.subheadline, color = ios.secondaryLabel, modifier = Modifier.padding(start = detailIndent))
            }
        }
    }
}

/** A call: its kind, title, lines changed and status, opening to its detail and output (ChatToolRow). */
@Composable
private fun ToolRow(chat: ChatState, rowId: String, tool: Tool, open: Boolean, openings: Openings) {
    val ios = LocalIos.current
    var truncated by remember(tool.title) { mutableStateOf(false) }
    val canExpand = tool.expandable || '\n' in tool.title || truncated
    val titleIsCode = when (tool.kind) {
        "command" -> tool.subtitleIsProse || tool.subtitle.isNullOrEmpty()
        "fileEdit", "fileWrite", "fileRead", "search", "listing" -> true
        else -> false
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 36.dp).rowTap(enabled = canExpand) { openings.toggle(rowId) }.testTag("tool-row"),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(iconSpacing),
        ) {
            // A read that showed an image reads as one.
            RowIcon(toolIcon(if (tool.imagePath == null) tool.kind else "image"))
            Text(
                tool.title, style = IosType.subheadline, color = ios.secondaryLabel,
                fontFamily = if (titleIsCode) FontFamily.Monospace else null,
                maxLines = if (canExpand && open) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis,
                onTextLayout = { if (!open && it.hasVisualOverflow) truncated = true },
                modifier = Modifier.weight(1f, fill = false),
            )
            if (tool.added != null && tool.removed != null) DiffBadge(tool.added, tool.removed)
            if (tool.status != "succeeded" || tool.cardAnswer == "allowed") StatusBadge(tool.status, tool.exitCode, tool.cardAnswer, tool.notUpdating)
            if (canExpand) Chevron(open, ios.secondaryLabel)
            Spacer(Modifier.weight(0.001f))
        }
        if (open && tool.expandable) {
            Box(Modifier.padding(start = detailIndent)) { ToolDetails(chat, tool) }
        }
        if (!tool.showsDiffAsOutput && (tool.files.isNotEmpty() || tool.fileNotes.isNotEmpty())) {
            Box(Modifier.padding(start = detailIndent)) { FileChanges(rowId, tool.files, tool.fileNotes, openings) }
        }
    }
}

@Composable
private fun ToolDetails(chat: ChatState, tool: Tool) {
    val ios = LocalIos.current
    val subtitleIsCode = !tool.subtitleIsProse && tool.kind in setOf("command", "fileEdit", "fileWrite", "fileRead", "search", "listing")
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        tool.subtitle?.takeIf { it.isNotEmpty() }?.let {
            Text(it, style = IosType.caption, fontFamily = if (subtitleIsCode) FontFamily.Monospace else null, color = ios.secondaryLabel)
        }
        tool.note?.takeIf { it.isNotEmpty() }?.let { StatusLabel(Icons.Outlined.ChatBubbleOutline, it, ios.secondaryLabel, style = IosType.footnote) }
        if (tool.questions.isNotEmpty()) QuestionsView(tool.questions)
        val output = tool.output
        when {
            tool.showsDiffAsOutput -> tool.files.forEach { file ->
                if (tool.files.size > 1) FileLabel(file)
                if (file.lines.isNotEmpty()) InlineDiff(file) else Text("No lines changed.", style = IosType.caption, color = ios.secondaryLabel)
            }
            output != null -> {
                if (output.isNotEmpty()) OutputText(output)
                if (tool.imageCount > 0) StatusLabel(Icons.Default.Image, if (tool.imageCount == 1) "1 image" else "${tool.imageCount} images", ios.secondaryLabel)
                val continuation = when (tool.outputRead) {
                    "loading" -> "Loading the full output…"
                    "failed", "unavailable" -> tool.outputReadMessage
                    else -> if (tool.outputTruncated) "Output continues in the terminal." else null
                }
                continuation?.let { Text(it, style = IosType.caption, color = ios.secondaryLabel) }
            }
            tool.outputRead != null -> when (tool.outputRead) {
                "loading" -> "Loading output…"
                "read" -> if (tool.ran) "No output." else null
                else -> tool.outputReadMessage
            }?.let { Text(it, style = IosType.caption, color = ios.secondaryLabel) }
            !tool.ran -> Unit
            tool.readsOutput -> Text(chat.missingOutputText, style = IosType.caption, color = ios.secondaryLabel)
            tool.questions.isEmpty() && tool.note == null -> Text(
                if (tool.status != "running") "No output." else if (tool.notUpdating) "No output when last seen." else "Running…",
                style = IosType.caption, color = ios.secondaryLabel,
            )
        }
    }
}

/** Output as tall as its text up to 240, then scrolling inside (ChatToolOutputText). */
@Composable
private fun OutputText(text: String) {
    val ios = LocalIos.current
    SelectionContainer {
        Text(
            text, style = IosType.caption, fontFamily = FontFamily.Monospace, color = ios.label,
            modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp).clip(RoundedCornerShape(8.dp)).background(ios.raised)
                .verticalScroll(rememberScrollState()).padding(8.dp),
        )
    }
}

@Composable
private fun StatusBadge(status: String, exitCode: Int?, cardAnswer: String?, notUpdating: Boolean) {
    val ios = LocalIos.current
    when {
        status == "running" && notUpdating -> StatusLabel(Icons.Default.Schedule, "Running when last seen", ios.secondaryLabel)
        status == "running" -> Spinner()
        status == "succeeded" && cardAnswer != "allowed" -> Icon(Icons.Default.Check, "Done", Modifier.size(13.dp), tint = ios.secondaryLabel)
        cardAnswer == "stopped" -> StatusLabel(Icons.Default.StopCircle, "Stopped", ios.secondaryLabel)
        else -> {
            val (icon, label, color) = when (status) {
                "awaitingApproval" -> Triple(Icons.Default.PanTool, "Waiting", ios.orange)
                "succeeded" -> Triple(Icons.Default.Check, "Allowed", ios.secondaryLabel)
                "failed" -> Triple(Icons.Default.HighlightOff, exitCode?.let { "Exit $it" } ?: "Failed", ios.errorInk)
                "declined" -> Triple(Icons.Default.Block, "Declined", ios.orange)
                "interrupted" -> Triple(Icons.Default.StopCircle, "Interrupted", ios.secondaryLabel)
                "notCompleted" -> Triple(Icons.Default.RemoveCircleOutline, "Not completed", ios.secondaryLabel)
                "noResult" -> Triple(Icons.Default.RemoveCircleOutline, "No result", ios.secondaryLabel)
                "started" -> Triple(Icons.Default.ArrowOutward, "Started", ios.secondaryLabel)
                "chatInstead" -> Triple(Icons.Default.Forum, "Chat Instead", ios.secondaryLabel)
                else -> Triple(Icons.Default.Info, status, ios.secondaryLabel)
            }
            StatusLabel(icon, label, color)
        }
    }
}

/** The files a call changed, each opening to its diff (ChatFileChangesList). */
@Composable
private fun FileChanges(rowId: String, files: List<ChangedFile>, notes: List<String>, openings: Openings) {
    val ios = LocalIos.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        files.forEach { file ->
            val id = "$rowId#${file.path}"
            Box(Modifier.fillMaxWidth().clickable(enabled = file.lines.isNotEmpty()) { openings.toggle(id) }) { FileLabel(file) }
            if (id in openings) InlineDiff(file)
        }
        notes.forEach { Text(it, style = IosType.caption, color = ios.secondaryLabel) }
    }
}

/** "Updated src/app.py  +3 −1" (ChatFileChangeLabel). */
@Composable
private fun FileLabel(file: ChangedFile) {
    val ios = LocalIos.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(color = ios.secondaryLabel)) { append(file.label) }
                append(" ")
                withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(file.path) }
            },
            style = IosType.footnote, color = ios.label, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        DiffBadge(file.added, file.removed)
    }
}

/** A file's diff: added lines on green, removed on red, unchanged runs as a count (ChatInlineFileDiff). */
@Composable
private fun InlineDiff(file: ChangedFile) {
    val ios = LocalIos.current
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(ios.raised).horizontalScroll(rememberScrollState()).padding(vertical = 4.dp),
    ) {
        file.lines.forEach { line ->
            if (line.kind == "gap") {
                Text("⋯ ${line.count} unchanged lines", style = IosType.caption2, color = ios.secondaryLabel, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
            } else {
                val (mark, fill) = when (line.kind) {
                    "added" -> "+" to ios.green.copy(alpha = 0.16f)
                    "removed" -> "−" to ios.red.copy(alpha = 0.16f)
                    else -> " " to Color.Transparent
                }
                Text(
                    "${(line.new ?: line.old)?.toString()?.padStart(4) ?: "    "} $mark ${line.text}",
                    style = IosType.caption2, fontFamily = FontFamily.Monospace, color = ios.label, softWrap = false,
                    modifier = Modifier.background(fill).padding(horizontal = 8.dp),
                )
            }
        }
        if (file.hiddenLines > 0) {
            Text("${file.hiddenLines} more lines", style = IosType.caption2, color = ios.secondaryLabel, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
        }
    }
}

/** A Subagent's name, status and events, opening to its path and history (ChatSubagentActivityRow). */
@Composable
private fun SubagentRow(tool: Tool, open: Boolean, toggle: () -> Unit) {
    val ios = LocalIos.current
    val subagent = tool.subagent ?: return
    val expandable = !subagent.path.isNullOrEmpty() || subagent.history.isNotEmpty()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 36.dp).rowTap(enabled = expandable, onClick = toggle),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(iconSpacing),
        ) {
            RowIcon(Icons.Default.SmartToy)
            Text(subagent.title, style = IosType.subheadline, color = ios.secondaryLabel, maxLines = if (open) Int.MAX_VALUE else 2)
            if (expandable) Chevron(open, ios.secondaryLabel)
        }
        if (open && expandable) {
            Column(Modifier.padding(start = detailIndent), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                subagent.path?.takeIf { it.isNotEmpty() }?.let { Text(it, style = IosType.caption, fontFamily = FontFamily.Monospace, color = ios.secondaryLabel) }
                subagent.history.forEach { Text(it, style = IosType.caption, color = ios.secondaryLabel) }
            }
        }
    }
}

// MARK: Cards and notices

/** A proposed plan in a raised card with its status (ChatPlanRow). */
@Composable
private fun PlanRow(message: Message) {
    val ios = LocalIos.current
    val plan = message.plan
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(ios.raised).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Icons.AutoMirrored.Filled.Assignment, null, Modifier.size(16.dp), tint = ios.secondaryLabel)
            Text("Plan", style = IosType.subheadline, fontWeight = FontWeight.SemiBold, color = ios.secondaryLabel, modifier = Modifier.weight(1f))
            plan?.let { StatusBadge(it.status, null, it.cardAnswer, false) }
        }
        SelectionContainer { MarkdownView(message.blocks) }
        plan?.note?.takeIf { it.isNotEmpty() }?.let { StatusLabel(Icons.Outlined.ChatBubbleOutline, it, ios.secondaryLabel, style = IosType.footnote) }
    }
}

/** Questions the Agent asked, each with its answer (ChatQuestionsView). */
@Composable
private fun QuestionsView(questions: List<Question>) {
    val ios = LocalIos.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        questions.forEach { question ->
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                question.header?.takeIf { it.isNotEmpty() }?.let { Text(it, style = IosType.caption, fontWeight = FontWeight.SemiBold, color = ios.secondaryLabel) }
                Text(question.text, style = IosType.subheadline, color = ios.label)
                when {
                    question.answer != null -> StatusLabel(Icons.Default.SubdirectoryArrowRight, question.answer, ios.label, style = IosType.subheadline.copy(fontWeight = FontWeight.Medium))
                    question.queuedAnswer != null -> {
                        StatusLabel(Icons.Default.Schedule, question.queuedAnswer, ios.label, style = IosType.subheadline.copy(fontWeight = FontWeight.Medium))
                        Text("Queued. Codex sends it after its next tool call.", style = IosType.caption, color = ios.secondaryLabel)
                    }
                    question.skipped -> StatusLabel(Icons.Default.SubdirectoryArrowRight, "Skipped", ios.secondaryLabel, style = IosType.subheadline)
                }
            }
        }
    }
}

/** ChatNoticeRow's symbols, as their nearest Material icons. */
private fun noticeIcon(kind: String): ImageVector = when (kind) {
    "shellCommand" -> Icons.Default.Terminal
    "pythonCommand" -> Icons.Default.Code
    "taskNotification" -> Icons.Default.Notifications
    "interrupted" -> Icons.Default.StopCircle
    "stopped" -> Icons.Default.PauseCircle
    "error", "warning" -> Icons.Default.Warning
    "modelChange" -> Icons.Default.Memory
    "planMode" -> Icons.AutoMirrored.Filled.Assignment
    "hook" -> Icons.Default.Link
    "review" -> Icons.Default.Visibility
    "answered" -> Icons.Default.MarkChatRead
    "scheduledTask" -> Icons.Default.History
    "command" -> Icons.Default.Code
    else -> Icons.Default.Info
}

/** A notice: a command the user ran as their message, else a line with its symbol and a detail cut at 6 lines (ChatNoticeRow). */
@Composable
private fun NoticeRow(notice: NoticeInfo, open: Boolean, toggle: () -> Unit) {
    val ios = LocalIos.current
    val color = if (notice.kind == "error") ios.errorInk else ios.secondaryLabel
    val shellLike = notice.kind == "shellCommand" || notice.kind == "pythonCommand"
    var truncated by remember(notice.detail) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(if (shellLike) 8.dp else 4.dp)) {
        when {
            notice.command != null && shellLike -> CommandBubble(if (notice.kind == "pythonCommand") "$" else "!", notice.title)
            notice.command != null -> Bubble {
                Text(notice.command, style = IosType.body, fontFamily = FontFamily.Monospace, color = ios.accent)
            }
            notice.kind == "information" -> Row(horizontalArrangement = Arrangement.spacedBy(iconSpacing), verticalAlignment = Alignment.CenterVertically) {
                RowIcon(Icons.Default.Info, 13.dp)
                Text(notice.title, style = IosType.footnote, color = color)
            }
            else -> Row(Modifier.heightIn(min = 20.dp), horizontalArrangement = Arrangement.spacedBy(iconSpacing), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(iconColumn), contentAlignment = Alignment.Center) { Icon(noticeIcon(notice.kind), null, Modifier.size(15.dp), tint = color) }
                Text(notice.title, style = IosType.subheadline, color = color)
            }
        }
        notice.detail?.takeIf { it.isNotEmpty() }?.let { detail ->
            val collapsible = open || truncated
            val text: @Composable () -> Unit = {
                Text(
                    detail, style = IosType.caption, fontFamily = if (shellLike) FontFamily.Monospace else null,
                    color = if (shellLike) ios.label.copy(alpha = 0.88f) else color,
                    maxLines = if (open) Int.MAX_VALUE else 6, overflow = TextOverflow.Ellipsis,
                    onTextLayout = { if (!open && it.hasVisualOverflow) truncated = true },
                )
            }
            if (shellLike) {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(ios.raised)
                        .border(0.5.dp, ios.separator.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                        .rowTap(enabled = collapsible, onClick = toggle).padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    text()
                    if (collapsible) Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (open) "Collapse" else "Expand", style = IosType.caption2, fontWeight = FontWeight.Medium, color = ios.secondaryLabel)
                        Icon(Icons.Default.KeyboardArrowDown, null, Modifier.size(12.dp).rotate(if (open) 180f else 0f), tint = ios.secondaryLabel)
                    }
                }
            } else {
                Row(
                    Modifier.padding(start = if (notice.command != null) 0.dp else detailIndent).rowTap(enabled = collapsible, onClick = toggle),
                    verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(iconSpacing),
                ) {
                    Box(Modifier.weight(1f, fill = false)) { text() }
                    if (collapsible) Chevron(open, color)
                }
            }
        }
        if (notice.questions.isNotEmpty()) {
            Box(Modifier.padding(start = if (notice.command != null) 0.dp else detailIndent)) { QuestionsView(notice.questions) }
        }
    }
}

/** "Context compacted" between hairlines, with the summary's start under it (ChatDividerRow). */
@Composable
private fun DividerRow(message: Message) {
    val ios = LocalIos.current
    val divider = message.divider
    val title = if (divider?.kind == "historyUnavailable") "Earlier messages couldn't be read" else "Context compacted"
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.weight(1f).height(0.5.dp).background(ios.separator))
            Text(title, style = IosType.caption, fontWeight = FontWeight.Medium, color = ios.secondaryLabel, maxLines = 1)
            Box(Modifier.weight(1f).height(0.5.dp).background(ios.separator))
        }
        if (divider?.kind == "compaction") divider.detail?.takeIf { it.isNotEmpty() }?.let {
            Text(it, style = IosType.caption, color = ios.tertiaryLabel, maxLines = 3, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Load Earlier Messages, its spinner while loading, or why it failed with Retry (ChatOlderHistoryRow). */
@Composable
private fun OlderRow(chat: ChatState, row: TimelineRow) {
    val ios = LocalIos.current
    val loadOlder = { AppState.send("chat.loadOlder", JSONObject().put("chat", chat.chat)) }
    Box(Modifier.fillMaxWidth().heightIn(min = 44.dp), contentAlignment = Alignment.Center) {
        when (row.older?.state) {
            "loading" -> CircularProgressIndicator(Modifier.size(18.dp), color = ios.secondaryLabel, strokeWidth = 2.dp)
            "failed" -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(row.older.message.orEmpty(), style = IosType.footnote, color = ios.secondaryLabel, textAlign = TextAlign.Center)
                Text(
                    "Retry", style = IosType.footnote, color = ios.accent,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(ios.tertiaryFill).clickable { loadOlder() }.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
            else -> Text(
                "Load Earlier Messages", style = IosType.footnote, color = ios.accent,
                modifier = Modifier.clickable { loadOlder() }.padding(horizontal = 8.dp, vertical = 12.dp).testTag("load-earlier"),
            )
        }
    }
}
