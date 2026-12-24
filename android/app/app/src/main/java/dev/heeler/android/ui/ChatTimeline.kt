package dev.heeler.android.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import dev.heeler.android.R
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.collectIsDraggedAsState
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.heeler.android.core.AppState
import dev.heeler.android.chat.ShimmerText
import dev.heeler.android.chat.StreamPhase
import dev.heeler.android.chat.StreamingMarkdownParser
import dev.heeler.android.chat.TypewriterEngine
import dev.heeler.android.chat.rememberTypewriterBudget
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
import kotlinx.coroutines.launch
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

/** Chat's text, as iOS's "Small" Dynamic Type size sets it: body 15 sp for the system's 17. */
private const val CHAT_TEXT_SCALE = 15f / 17f

@Composable
fun Timeline(chat: ChatState, topOverlayPadding: Dp = 0.dp, bottomOverlayPadding: Dp = 0.dp) {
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
    val initialRowIds = remember(chat.chat) { chat.rows.mapTo(mutableSetOf()) { it.id } }
    val streams by AppState.chatStreams.collectAsState()
    val chatStream = streams[chat.chat]
    val activeDraft = chatStream?.activeDraft
    val committedHandoff = chatStream?.committedHandoff
    // Track handoff start offsets so newly landed assistant rows inherit draft progress with zero replay.
    val handoffOffsets = remember(chat.chat) { mutableMapOf<String, Int>() }
    // A row shows while every header above it is open; each is spaced from
    // the row shown above it (ChatRowBuilder.spacing).
    val shown = remember(chat.rows, openIds) {
        val visible = chat.rows.filter { row -> generateSequence(row.parent) { byId[it]?.parent }.all { it in openIds } }
        visible.mapIndexed { index, row -> row to spacing(row.spacing, visible.getOrNull(index - 1)?.spacing) }
    }

    // Visual top-to-bottom order: [historical rows...] -> [StreamingDraftItem] -> [PendingBubble rows...]
    // In `reverseLayout = true` (index 0 = bottom), emit pending rows FIRST, then StreamingDraftItem, then history.
    val pendingReversed = remember(shown) { shown.filter { it.first.kind == "pending" }.asReversed() }
    val historyReversed = remember(shown) { shown.filter { it.first.kind != "pending" }.asReversed() }

    // Newest at the bottom: the list is reversed so it stays anchored there.
    val listState = rememberLazyListState()
    val isDragged by listState.interactionSource.collectIsDraggedAsState()
    var userScrolledAway by remember(chat.chat) { mutableStateOf(false) }
    val atLatest by remember { derivedStateOf { listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset <= 24 } }
    LaunchedEffect(isDragged, atLatest) {
        if (atLatest) {
            userScrolledAway = false
        } else if (isDragged) {
            userScrolledAway = true
        }
    }
    // SmartFollowLatch: follow new rows & growing streaming draft while latched; never fight upward drag.
    val newest = shown.lastOrNull()?.first
    LaunchedEffect(newest?.id, activeDraft?.rowId, activeDraft?.text?.length) {
        if ((!userScrolledAway || newest?.kind == "pending") &&
            (listState.firstVisibleItemIndex != 0 || listState.firstVisibleItemScrollOffset != 0)
        ) {
            listState.scrollToItem(0)
        }
    }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val reversed = remember(pendingReversed, historyReversed) { pendingReversed + historyReversed }
    // The user's prompts, by their place in the reversed list: the jump control's stops.
    val prompts = remember(reversed) { reversed.withIndex().filter { it.value.first.spacing == "user" }.map { it.index } }
    val canGoEarlier by remember { derivedStateOf { listState.canScrollForward } }
    val turnOpen = openIds.any { id -> byId[id]?.kind == "turn" }
    val hasLiveDraftText = !activeDraft?.text.isNullOrBlank()
    Box(Modifier.fillMaxSize()) {
        // iOS sets the conversation two Dynamic Type steps below the system
        // (ChatTextSettings.defaultSizeOffset): body 15 pt at the default
        // size. Each text style shrinks by the same share here.
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale * CHAT_TEXT_SCALE)) {
            LazyColumn(
                Modifier.fillMaxSize().testTag("chat-timeline"),
                state = listState,
                reverseLayout = true,
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp + topOverlayPadding, bottom = 12.dp + bottomOverlayPadding),
            ) {
                items(pendingReversed, key = { it.first.id }) { (row, gap) ->
                    RowFrame(row, gap) {
                        RowTextMenus(row.copyText, row.selectsInPlace) {
                            TimelineRowView(chat, row, row.message?.let(messages::get), openings, animateAssistant = false, initialGraphemes = Int.MAX_VALUE, showThinkingShimmer = false)
                        }
                    }
                }
                if (activeDraft != null && (activeDraft.text.isNotEmpty() || activeDraft.phase == StreamPhase.THINKING)) {
                    item(key = "streaming-draft-slot") {
                        StreamingDraftItem(chat.chat)
                    }
                }
                items(historyReversed, key = { it.first.id }) { (row, gap) ->
                    val message = row.message?.let(messages::get)
                    val shouldAnimate = message?.role == Role.ASSISTANT &&
                        TypewriterEngine.shouldAnimate(
                            isFromCache = chat.isFromCache,
                            wasPresentAtMount = row.id in initialRowIds,
                            isLiveArrival = row.id == newest?.id,
                        )
                    val startOffset = if (shouldAnimate && message != null) {
                        handoffOffsets[row.id] ?: if (committedHandoff?.targetRowId == row.id) {
                            val normLen = StreamingMarkdownParser.normalizeForHandoff(committedHandoff.draftText).length
                            val mapped = StreamingMarkdownParser.mapNormalizedOffsetToVisibleGraphemes(message.blocks, normLen)
                            handoffOffsets[row.id] = mapped
                            AppState.consumeCommittedHandoff(chat.chat, row.id)
                            mapped
                        } else 0
                    } else 0
                    RowFrame(row, gap) {
                        RowTextMenus(row.copyText, row.selectsInPlace) {
                            TimelineRowView(
                                chat = chat,
                                row = row,
                                message = message,
                                openings = openings,
                                animateAssistant = shouldAnimate,
                                initialGraphemes = startOffset,
                                showThinkingShimmer = !hasLiveDraftText,
                            )
                        }
                    }
                }
            }
        }
        JumpControl(
            showsUp = canGoEarlier || chat.hasOlder, showsDown = !atLatest, showsCollapse = turnOpen,
            onUp = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                val top = listState.layoutInfo.visibleItemsInfo.maxOfOrNull { it.index } ?: 0
                val target = prompts.firstOrNull { it > top } ?: reversed.lastIndex
                scope.launch { listState.showAtTop(target) }
            },
            onTop = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                scope.launch { listState.animateScrollToItem(reversed.lastIndex.coerceAtLeast(0)) }
                if (chat.hasOlder) AppState.send("chat.loadOlder", JSONObject().put("chat", chat.chat))
            },
            onDown = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                val target = prompts.lastOrNull { it < listState.firstVisibleItemIndex }
                scope.launch { if (target == null) listState.animateScrollToItem(0) else listState.showAtTop(target) }
            },
            onLatest = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                scope.launch { listState.animateScrollToItem(0) }
            },
            onCollapse = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                openIds = openIds.filter { id -> byId[id]?.kind != "turn" }.toSet()
            },
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 8.dp + bottomOverlayPadding),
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

/**
 * Isolated live streaming draft item subscribing directly to `AppState.chatStreams`
 * so 200+ historical timeline rows do 0 recompositions during active streaming.
 * SelectionContainer is intentionally omitted while animating and restored once settled.
 */
private class DraftProgressMemo(
    var rowId: String = "",
    var plainText: String = "",
    var revealed: Int = 0,
)

@Composable
private fun StreamingDraftItem(chatId: Int) {
    val ios = LocalIos.current
    val streams by AppState.chatStreams.collectAsState()
    val draft = streams[chatId]?.activeDraft ?: return
    if (draft.text.isEmpty() && draft.phase == StreamPhase.THINKING) {
        Box(Modifier.fillMaxWidth().padding(top = 10.dp).testTag("streaming-thinking")) {
            ShimmerText(
                text = stringResource(R.string.chat_thinking),
                style = IosType.subheadline,
                baseColor = ios.secondaryLabel,
                highlightColor = ios.label.copy(alpha = 0.85f),
            )
        }
        return
    }
    val blocks = remember(draft.text) {
        StreamingMarkdownParser.parse(draft.text, streaming = true)
    }
    val plainText = remember(blocks) {
        StreamingMarkdownParser.extractPlainText(blocks)
    }
    val targetGraphemes = remember(blocks) {
        blocks.sumOf { block ->
            when (block.kind) {
                "table" -> block.table?.rows?.sumOf { r -> r.sumOf { c -> TypewriterEngine.graphemeCount(c.joinToString("") { it.text }) } } ?: 0
                "thematicBreak" -> 1
                else -> TypewriterEngine.graphemeCount(block.runs?.joinToString("") { it.text } ?: block.text)
            }
        }
    }
    // Preserve visible progress across transient rowId transitions that share a leading prefix.
    val memo = remember(chatId) { DraftProgressMemo() }
    val seedGraphemes = remember(draft.rowId) {
        if (memo.rowId.isNotEmpty() && memo.rowId != draft.rowId && memo.revealed > 0) {
            minOf(memo.revealed, TypewriterEngine.commonPrefixGraphemes(memo.plainText, plainText))
        } else 0
    }
    val budget = rememberTypewriterBudget(
        key = draft.rowId,
        targetGraphemes = targetGraphemes,
        animate = true,
        initialGraphemes = seedGraphemes,
    )
    memo.rowId = draft.rowId
    memo.plainText = plainText
    memo.revealed = budget
    Box(Modifier.fillMaxWidth().padding(top = 12.dp).testTag("streaming-draft")) {
        MarkdownView(
            blocks = blocks,
            revealBudget = budget,
            isStreaming = true,
        )
    }
}

@Composable
private fun TimelineRowView(
    chat: ChatState,
    row: TimelineRow,
    message: Message?,
    openings: Openings,
    animateAssistant: Boolean,
    initialGraphemes: Int,
    showThinkingShimmer: Boolean,
) {
    when (row.kind) {
        "pending" -> row.pending?.let { PendingBubble(it) }
        "older" -> OlderRow(chat, row)
        "turn" -> row.turn?.let { TurnHeaderRow(it, row.id in openings, showThinkingShimmer) { openings.toggle(row.id) } }
        "group" -> row.group?.let { GroupRow(it, row.id in openings) { openings.toggle(row.id) } }
        else -> message?.let { MessageView(chat, row, it, openings, animateAssistant, initialGraphemes) }
    }
}

@Composable
private fun MessageView(
    chat: ChatState,
    row: TimelineRow,
    message: Message,
    openings: Openings,
    animateAssistant: Boolean,
    initialGraphemes: Int,
) {
    val ios = LocalIos.current
    val open = row.id in openings
    when (message.role) {
        Role.USER -> UserMessage(message)
        Role.ASSISTANT -> {
            val blocks = remember(message.id, message.blocks, message.markdown) {
                if (message.blocks.isNotEmpty() || message.markdown.isNullOrEmpty()) message.blocks
                else StreamingMarkdownParser.parse(message.markdown, streaming = false)
            }
            val totalGraphemes = remember(blocks) {
                blocks.sumOf { block ->
                    when (block.kind) {
                        "table" -> block.table?.rows?.sumOf { r -> r.sumOf { c -> TypewriterEngine.graphemeCount(c.joinToString("") { it.text }) } } ?: 0
                        "thematicBreak" -> 1
                        else -> TypewriterEngine.graphemeCount(block.runs?.joinToString("") { it.text } ?: block.text)
                    }
                }
            }
            val budget = rememberTypewriterBudget(
                key = message.id,
                targetGraphemes = totalGraphemes,
                animate = animateAssistant && blocks.isNotEmpty(),
                initialGraphemes = initialGraphemes,
            )
            val isTyping = animateAssistant && budget < totalGraphemes
            val content: @Composable () -> Unit = {
                if (blocks.isEmpty()) Text(message.text, style = IosType.body, color = if (row.muted) ios.secondaryLabel else ios.label)
                else MarkdownView(blocks, muted = row.muted, revealBudget = budget, isStreaming = isTyping)
            }
            if (isTyping) content() else SelectionContainer { content() }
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
            StatusLabel(Glyphs.Clock, stringResource(R.string.chat_queued), ios.secondaryLabel)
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
                    user.imageCount.takeIf { it > 0 }?.let {
                        if (it == 1) stringResource(R.string.chat_one_image) else stringResource(R.string.chat_images_count, it)
                    },
                ) + user.attachments + listOfNotNull(stringResource(R.string.chat_queued).takeIf { user.queued })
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
            "sending" -> Triple(Glyphs.ArrowUpCircle, stringResource(R.string.chat_pending_sending), ios.secondaryLabel)
            "queued" -> Triple(Glyphs.Clock, stringResource(R.string.chat_queued), ios.secondaryLabel)
            "unconfirmed" -> Triple(Glyphs.Clock, stringResource(R.string.chat_pending_unconfirmed), ios.secondaryLabel)
            "outcomeUnknown" -> Triple(Glyphs.ExclamationmarkTriangle, stringResource(R.string.chat_pending_outcome_unknown), ios.orange)
            "failed" -> Triple(
                Glyphs.ExclamationmarkTriangle,
                echo.detail?.takeIf { it.isNotBlank() }?.let { stringResource(R.string.chat_pending_not_sent_detail, it) }
                    ?: stringResource(R.string.chat_pending_not_sent),
                ios.errorInk,
            )
            "notDelivered" -> Triple(Glyphs.ExclamationmarkTriangle, stringResource(R.string.chat_pending_not_delivered), ios.orange)
            "discarded" -> Triple(Glyphs.ExclamationmarkTriangle, stringResource(R.string.chat_pending_discarded), ios.orange)
            "refused" -> Triple(Glyphs.InfoCircle, echo.detail.orEmpty(), ios.secondaryLabel)
            "misdirected" -> Triple(Glyphs.ExclamationmarkTriangle, stringResource(R.string.chat_pending_misdirected), ios.orange)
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
private fun TurnHeaderRow(turn: TurnHeader, open: Boolean, showThinkingShimmer: Boolean = false, toggle: () -> Unit) {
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
            val label = stringResource(R.string.chat_working_for, clock((now - (turn.since ?: now)) / 1_000))
            Box(Modifier.fillMaxWidth().heightIn(min = 36.dp), contentAlignment = Alignment.CenterStart) {
                if (showThinkingShimmer) {
                    ShimmerText(
                        text = label,
                        style = IosType.subheadline.copy(fontFeatureSettings = "tnum"),
                        baseColor = ios.secondaryLabel,
                        highlightColor = ios.label.copy(alpha = 0.85f),
                    )
                } else {
                    Text(
                        label,
                        style = IosType.subheadline.copy(fontFeatureSettings = "tnum"), color = ios.secondaryLabel,
                    )
                }
            }
        } else {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 36.dp).clickable(onClick = toggle).testTag("turn-header"),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(turn.duration?.let { stringResource(R.string.chat_worked_for, duration(it)) } ?: stringResource(R.string.common_details), style = IosType.subheadline, color = ios.secondaryLabel)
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
    val angle by animateFloatAsState(
        targetValue = if (open) 90f else 0f,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 420f),
        label = "chevron-rotate",
    )
    Icon(
        Glyphs.ChevronRight, null,
        Modifier.size(14.dp).rotate(angle), tint = tint,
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
        else if (group.failed > 0) StatusLabel(Glyphs.XmarkCircle, stringResource(R.string.chat_tool_group_failed, group.failed), ios.errorInk)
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

/** ChatToolRow.icon: the call's kind as its SF Symbol. */
private fun toolIcon(kind: String): ImageVector = when (kind) {
    "command" -> Glyphs.Terminal
    "fileEdit" -> Glyphs.Pencil
    "fileWrite" -> Glyphs.DocBadgePlus
    "fileRead" -> Glyphs.DocText
    "search", "listing" -> Glyphs.Magnifyingglass
    "web" -> Glyphs.Globe
    "agent" -> Glyphs.Bot
    "question" -> Glyphs.QuestionmarkBubble
    "todo" -> Glyphs.Checklist
    "mcp" -> Glyphs.PuzzlepieceExtension
    "image" -> Glyphs.Photo
    else -> Glyphs.WrenchAndScrewdriver
}

// MARK: The Agent's steps

/** "Reasoning", or "Thought for 5s", opening to its text (ChatReasoningRow). */
@Composable
private fun ReasoningRow(message: Message, open: Boolean, toggle: () -> Unit) {
    val ios = LocalIos.current
    val title = message.durationMs?.takeIf { it >= 1_000 }?.let { stringResource(R.string.chat_thought_for, duration(it / 1_000.0).replace(Regex("^0s$"), "1s")) } ?: stringResource(R.string.chat_reasoning)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 36.dp).rowTap(enabled = message.text.isNotEmpty(), onClick = toggle),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(iconSpacing),
        ) {
            RowIcon(Glyphs.Brain)
            Text(title, style = IosType.subheadline, color = ios.secondaryLabel)
            if (message.text.isNotEmpty()) Chevron(open, ios.secondaryLabel)
        }
        AnimatedVisibility(
            visible = open,
            enter = expandVertically(animationSpec = spring(dampingRatio = 0.85f, stiffness = 420f)) + fadeIn(),
            exit = shrinkVertically(animationSpec = spring(dampingRatio = 0.85f, stiffness = 420f)) + fadeOut(),
        ) {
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
        AnimatedVisibility(
            visible = open && tool.expandable,
            enter = expandVertically(animationSpec = spring(dampingRatio = 0.85f, stiffness = 420f)) + fadeIn(),
            exit = shrinkVertically(animationSpec = spring(dampingRatio = 0.85f, stiffness = 420f)) + fadeOut(),
        ) {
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
        tool.note?.takeIf { it.isNotEmpty() }?.let { StatusLabel(Glyphs.TextBubble, it, ios.secondaryLabel, style = IosType.footnote) }
        if (tool.questions.isNotEmpty()) QuestionsView(tool.questions)
        val output = tool.output
        when {
            tool.showsDiffAsOutput -> tool.files.forEach { file ->
                if (tool.files.size > 1) FileLabel(file)
                if (file.lines.isNotEmpty()) InlineDiff(file) else Text(stringResource(R.string.chat_no_lines_changed), style = IosType.caption, color = ios.secondaryLabel)
            }
            output != null -> {
                if (output.isNotEmpty()) OutputText(output)
                if (tool.imageCount > 0) StatusLabel(
                    Glyphs.Photo,
                    if (tool.imageCount == 1) stringResource(R.string.chat_one_image) else stringResource(R.string.chat_images_count, tool.imageCount),
                    ios.secondaryLabel,
                )
                val continuation = when (tool.outputRead) {
                    "loading" -> stringResource(R.string.chat_loading_full_output)
                    "failed", "unavailable" -> tool.outputReadMessage
                    else -> if (tool.outputTruncated) stringResource(R.string.chat_output_continues_in_terminal) else null
                }
                continuation?.let { Text(it, style = IosType.caption, color = ios.secondaryLabel) }
            }
            tool.outputRead != null -> when (tool.outputRead) {
                "loading" -> stringResource(R.string.chat_loading_output)
                "read" -> if (tool.ran) stringResource(R.string.chat_no_output) else null
                else -> tool.outputReadMessage
            }?.let { Text(it, style = IosType.caption, color = ios.secondaryLabel) }
            !tool.ran -> Unit
            tool.readsOutput -> Text(chat.missingOutputText, style = IosType.caption, color = ios.secondaryLabel)
            tool.questions.isEmpty() && tool.note == null -> Text(
                when {
                    tool.status != "running" -> stringResource(R.string.chat_no_output)
                    tool.notUpdating -> stringResource(R.string.chat_no_output_when_last_seen)
                    else -> stringResource(R.string.chat_running)
                },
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
        status == "running" && notUpdating -> StatusLabel(Glyphs.Clock, stringResource(R.string.chat_running_when_last_seen), ios.secondaryLabel)
        status == "running" -> Spinner()
        status == "succeeded" && cardAnswer != "allowed" -> Icon(Glyphs.Checkmark, stringResource(R.string.common_done), Modifier.size(13.dp), tint = ios.secondaryLabel)
        cardAnswer == "stopped" -> StatusLabel(Glyphs.StopCircle, stringResource(R.string.chat_tool_stopped), ios.secondaryLabel)
        else -> {
            val (icon, label, color) = when (status) {
                "awaitingApproval" -> Triple(Glyphs.HandRaised, stringResource(R.string.chat_tool_waiting), ios.orange)
                "succeeded" -> Triple(Glyphs.Checkmark, stringResource(R.string.chat_tool_allowed), ios.secondaryLabel)
                "failed" -> Triple(Glyphs.XmarkCircle, exitCode?.let { stringResource(R.string.chat_tool_exit_code, it) } ?: stringResource(R.string.chat_tool_failed), ios.errorInk)
                "declined" -> Triple(Glyphs.Nosign, stringResource(R.string.chat_tool_declined), ios.orange)
                "interrupted" -> Triple(Glyphs.StopCircle, stringResource(R.string.chat_tool_interrupted), ios.secondaryLabel)
                "notCompleted" -> Triple(Glyphs.MinusCircle, stringResource(R.string.chat_tool_not_completed), ios.secondaryLabel)
                "noResult" -> Triple(Glyphs.MinusCircle, stringResource(R.string.chat_tool_no_result), ios.secondaryLabel)
                "started" -> Triple(Glyphs.ArrowUpForwardCircle, stringResource(R.string.chat_tool_started), ios.secondaryLabel)
                "chatInstead" -> Triple(Glyphs.BubbleLeftAndBubbleRight, stringResource(R.string.chat_tool_chat_instead), ios.secondaryLabel)
                else -> Triple(Glyphs.InfoCircle, status, ios.secondaryLabel)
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
                Text(stringResource(R.string.chat_diff_unchanged_lines, line.count), style = IosType.caption2, color = ios.secondaryLabel, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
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
            Text(stringResource(R.string.chat_diff_more_lines, file.hiddenLines), style = IosType.caption2, color = ios.secondaryLabel, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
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
            RowIcon(Glyphs.Bot)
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
            Icon(Glyphs.ListBulletClipboard, null, Modifier.size(16.dp), tint = ios.secondaryLabel)
            Text(stringResource(R.string.chat_plan), style = IosType.subheadline, fontWeight = FontWeight.SemiBold, color = ios.secondaryLabel, modifier = Modifier.weight(1f))
            plan?.let { StatusBadge(it.status, null, it.cardAnswer, false) }
        }
        SelectionContainer {
            val planBlocks = remember(message.id, message.blocks, message.markdown) {
                if (message.blocks.isNotEmpty() || message.markdown.isNullOrEmpty()) message.blocks
                else StreamingMarkdownParser.parse(message.markdown, streaming = false)
            }
            MarkdownView(planBlocks)
        }
        plan?.note?.takeIf { it.isNotEmpty() }?.let { StatusLabel(Glyphs.TextBubble, it, ios.secondaryLabel, style = IosType.footnote) }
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
                    question.answer != null -> StatusLabel(Glyphs.ArrowTurnDownRight, question.answer, ios.label, style = IosType.subheadline.copy(fontWeight = FontWeight.Medium))
                    question.queuedAnswer != null -> {
                        StatusLabel(Glyphs.Clock, question.queuedAnswer, ios.label, style = IosType.subheadline.copy(fontWeight = FontWeight.Medium))
                        Text(stringResource(R.string.chat_question_queued_codex), style = IosType.caption, color = ios.secondaryLabel)
                    }
                    question.skipped -> StatusLabel(Glyphs.ArrowTurnDownRight, stringResource(R.string.chat_question_skipped), ios.secondaryLabel, style = IosType.subheadline)
                }
            }
        }
    }
}

/** ChatNoticeRow's symbols. */
private fun noticeIcon(kind: String): ImageVector = when (kind) {
    "shellCommand" -> Glyphs.Terminal
    "pythonCommand" -> Glyphs.ChevronLeftForwardslashChevronRight
    "taskNotification" -> Glyphs.Bell
    "interrupted" -> Glyphs.StopCircle
    "stopped" -> Glyphs.PauseCircle
    "error", "warning" -> Glyphs.ExclamationmarkTriangle
    "modelChange" -> Glyphs.Cpu
    "planMode" -> Glyphs.ListBulletClipboard
    "hook" -> Glyphs.Link
    "review" -> Glyphs.Eye
    "answered" -> Glyphs.CheckmarkBubble
    "scheduledTask" -> Glyphs.ClockArrowCirclepath
    "command" -> Glyphs.SlashCircle
    else -> Glyphs.InfoCircle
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
                RowIcon(Glyphs.InfoCircle, 13.dp)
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
                        Text(stringResource(if (open) R.string.common_collapse else R.string.common_expand), style = IosType.caption2, fontWeight = FontWeight.Medium, color = ios.secondaryLabel)
                        Icon(Glyphs.ChevronDown, null, Modifier.size(12.dp).rotate(if (open) 180f else 0f), tint = ios.secondaryLabel)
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
    val title = stringResource(if (divider?.kind == "historyUnavailable") R.string.chat_history_unavailable else R.string.chat_context_compacted)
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
                    stringResource(R.string.common_retry), style = IosType.footnote, color = ios.accent,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(ios.tertiaryFill).clickable { loadOlder() }.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
            else -> Text(
                stringResource(R.string.chat_load_earlier), style = IosType.footnote, color = ios.accent,
                modifier = Modifier.clickable { loadOlder() }.padding(horizontal = 8.dp, vertical = 12.dp).testTag("load-earlier"),
            )
        }
    }
}
