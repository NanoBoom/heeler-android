package dev.heeler.android.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.NoteAdd
import androidx.compose.material.icons.filled.QuestionAnswer
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import dev.heeler.android.core.AgentStatus
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.heeler.android.core.AppState
import dev.heeler.android.core.Block
import dev.heeler.android.core.Blocked
import dev.heeler.android.core.BridgeException
import dev.heeler.android.core.ChatPhase
import dev.heeler.android.core.ChatState
import dev.heeler.android.core.Message
import dev.heeler.android.core.Role
import dev.heeler.android.core.Sending
import dev.heeler.android.core.Tool
import kotlinx.coroutines.launch
import org.json.JSONObject

// Chat (AgentChatSurfaceView): the agent's conversation, a composer, and the
// agent's open dialog in the composer's place while it is Blocked.

@Composable
fun ChatSurface(hostId: String, paneId: String, onShowTerminal: () -> Unit) {
    val scope = rememberCoroutineScope()
    var number by remember { mutableStateOf<Int?>(null) }
    var openError by remember { mutableStateOf<String?>(null) }
    val chats by AppState.chats.collectAsState()
    val chat = number?.let { chats[it] }

    DisposableEffect(hostId, paneId) {
        val job = scope.launch {
            try {
                number = AppState.request("chat.open", JSONObject().put("hostId", hostId).put("paneId", paneId)).getInt("chat")
            } catch (error: BridgeException) {
                openError = error.message
            }
        }
        onDispose {
            job.cancel()
            number?.let {
                AppState.send("chat.close", JSONObject().put("chat", it))
                AppState.forgetChat(it)
            }
        }
    }

    val ios = LocalIos.current
    val console by AppState.console.collectAsState()
    val status = console.firstOrNull { it.hostId == hostId }?.agents?.firstOrNull { it.paneId == paneId }?.status
    Column(Modifier.fillMaxSize().background(ios.background)) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                openError != null -> EmptyState("Chat Is Unavailable", openError) {
                    OutlinedButton(onClick = onShowTerminal) { Text("Show Agent Terminal") }
                }
                chat == null || (chat.phase == ChatPhase.LOCATING && chat.messages.isEmpty()) -> Column(
                    Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircularProgressIndicator(Modifier.size(24.dp), color = ios.secondaryLabel, strokeWidth = 2.dp)
                    Spacer(Modifier.height(12.dp))
                    Text("Looking for the conversation…", style = IosType.subheadline, color = ios.secondaryLabel)
                }
                chat.phase == ChatPhase.UNAVAILABLE && chat.messages.isEmpty() -> EmptyState(chat.reason ?: "Chat Is Unavailable", null) {
                    OutlinedButton(onClick = onShowTerminal) { Text("Show Agent Terminal") }
                }
                chat.messages.isEmpty() && chat.sending.isEmpty() ->
                    EmptyState("No Messages Yet", "Messages you and the Agent send show here.")
                else -> Timeline(chat)
            }
        }
        if (chat != null) {
            val blocked = chat.blocked
            // The bridge refuses chat.send until the conversation is found.
            if (blocked != null) BlockedCard(chat.chat, blocked) else Composer(chat.chat, ready = chat.phase == ChatPhase.FOLLOWING, status = status)
        }
    }
}

@Composable
private fun Timeline(chat: ChatState) {
    // Newest at the bottom: the list is reversed so it stays anchored there.
    val listState = rememberLazyListState()
    // Follow new messages while the reader is at the newest end, as iOS's
    // ChatFollowLatch does. A keyed list otherwise keeps the old newest message
    // in place, and what arrives after it lands below the screen.
    val newest = chat.messages.lastOrNull()?.id
    var shownNewest by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(newest, chat.sending.size) {
        val previous = shownNewest
        shownNewest = newest
        val arrived = previous?.let { id -> chat.messages.asReversed().indexOfFirst { it.id == id } }
            ?.takeIf { it >= 0 }?.plus(chat.sending.size)
        if (arrived == null || listState.firstVisibleItemIndex <= arrived) listState.scrollToItem(0)
    }
    LazyColumn(
        Modifier.fillMaxSize().testTag("chat-timeline"),
        state = listState,
        reverseLayout = true,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.Bottom),
    ) {
        items(chat.sending.reversed()) { PendingBubble(it) }
        items(chat.messages.asReversed(), key = { it.id }) { MessageRow(it) }
        if (chat.hasOlder) {
            item(key = "older") {
                TextButton(onClick = { AppState.send("chat.loadOlder", JSONObject().put("chat", chat.chat)) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Load Earlier Messages", style = IosType.subheadline, color = LocalIos.current.accent)
                }
            }
        }
    }
}

@Composable
private fun MessageRow(message: Message) {
    val ios = LocalIos.current
    when (message.role) {
        Role.USER -> UserBubble(message.text, 1f)
        Role.ASSISTANT -> Blocks(message.blocks, message.text)
        Role.REASONING -> Disclosure(Icons.Default.Psychology, "Reasoning") {
            Text(message.text, style = IosType.subheadline, color = ios.secondaryLabel)
        }
        Role.TOOL -> message.tool?.let { ToolRow(it) } ?: Text(message.text, fontFamily = FontFamily.Monospace, style = IosType.footnote, color = ios.label)
        Role.PLAN -> Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(ios.raised).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Filled.List, null, Modifier.size(16.dp), tint = ios.secondaryLabel)
                Spacer(Modifier.width(6.dp))
                Text("Plan", style = IosType.subheadline, fontWeight = FontWeight.SemiBold, color = ios.secondaryLabel)
            }
            Blocks(message.blocks, message.text)
        }
        Role.QUESTIONS -> Text(
            message.text, style = IosType.body, color = ios.label,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(ios.raised).padding(12.dp),
        )
        Role.NOTICE -> Row(verticalAlignment = Alignment.Top) {
            Icon(Icons.Default.Info, null, Modifier.size(16.dp), tint = ios.secondaryLabel)
            Spacer(Modifier.width(6.dp))
            Text(message.text, style = IosType.footnote, color = ios.secondaryLabel, maxLines = 6)
        }
        Role.DIVIDER -> Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).height(0.5.dp).background(ios.separator))
            Text(
                if (message.text == "compaction") "Context compacted" else message.text,
                style = IosType.caption2, maxLines = 1,
                modifier = Modifier.padding(horizontal = 8.dp), color = ios.secondaryLabel,
            )
            Box(Modifier.weight(1f).height(0.5.dp).background(ios.separator))
        }
    }
}

/** The user's message: right-aligned in a fill-colored bubble (ChatRowView). */
@Composable
private fun UserBubble(text: String, alpha: Float, caption: (@Composable () -> Unit)? = null) {
    val ios = LocalIos.current
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        Box(
            Modifier.padding(start = 48.dp).clip(RoundedCornerShape(18.dp)).background(ios.secondaryFill.copy(alpha = ios.secondaryFill.alpha * alpha)),
        ) {
            SelectionContainer {
                Text(text, style = IosType.body, color = ios.label.copy(alpha = alpha), modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
            }
        }
        caption?.invoke()
    }
}

@Composable
private fun PendingBubble(sending: Sending) {
    val caption = when (sending.state) {
        "sending" -> "Sending…"
        "failed" -> "Not sent."
        "undelivered" -> "Not delivered. The text is still in the Agent's input box."
        "unknown" -> "May or may not have reached the Agent. Check the terminal."
        else -> null
    }
    UserBubble(sending.text, if (sending.state == "sending") 0.6f else 1f) {
        caption?.let {
            Text(
                it, style = IosType.caption2, modifier = Modifier.padding(top = 4.dp, end = 4.dp),
                color = if (sending.state == "sending") LocalIos.current.secondaryLabel else LocalIos.current.errorInk,
            )
        }
    }
}

@Composable
private fun Blocks(blocks: List<Block>, fallback: String) {
    val ios = LocalIos.current
    if (blocks.isEmpty()) {
        SelectionContainer { Text(fallback, style = IosType.body, color = ios.label) }
        return
    }
    SelectionContainer {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            blocks.forEach { block ->
                val quote = block.quoteDepth ?: 0
                Row(Modifier.height(IntrinsicSize.Min)) {
                    repeat(quote) {
                        Box(Modifier.width(3.dp).fillMaxHeight().background(ios.separator))
                        Spacer(Modifier.width(8.dp))
                    }
                    BlockView(block)
                }
            }
        }
    }
}

/** One Markdown block in iOS's Chat type (ChatMarkdownView). */
@Composable
private fun BlockView(block: Block) {
    val ios = LocalIos.current
    when (block.kind) {
        "heading" -> Text(
            block.text, color = ios.label,
            style = when (block.level ?: 1) {
                1 -> IosType.title2
                2 -> IosType.title3.copy(fontWeight = FontWeight.Bold)
                else -> IosType.body.copy(fontWeight = FontWeight.Bold)
            },
        )
        "listItem" -> Row(Modifier.padding(start = (16 * ((block.depth ?: 1) - 1)).dp)) {
            Text(if ((block.depth ?: 1) > 1) "◦  " else "•  ", style = IosType.body, color = ios.secondaryLabel)
            Text(block.text, style = IosType.body, color = ios.label)
        }
        "code", "table" -> Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(ios.raised).padding(10.dp)
        ) {
            block.language?.takeIf { it.isNotEmpty() }?.let {
                Text(it, style = IosType.caption2, fontWeight = FontWeight.Medium, color = ios.secondaryLabel)
                Spacer(Modifier.height(4.dp))
            }
            Text(
                block.text, fontFamily = FontFamily.Monospace, style = IosType.footnote, color = ios.label,
                modifier = Modifier.horizontalScroll(rememberScrollState()),
            )
        }
        "thematicBreak" -> Box(Modifier.fillMaxWidth().height(0.5.dp).background(ios.separator))
        else -> Text(block.text, style = IosType.body, color = ios.label)
    }
}

/** A tool or reasoning row: its icon and summary, opening to its detail (ChatRowView). */
@Composable
private fun Disclosure(icon: ImageVector, title: String, trailing: @Composable () -> Unit = {}, body: @Composable () -> Unit) {
    val ios = LocalIos.current
    var open by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().animateContentSize()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 36.dp).clickable { open = !open },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, null, Modifier.size(18.dp), tint = ios.secondaryLabel)
            Spacer(Modifier.width(6.dp))
            Box(Modifier.weight(1f)) {
                Text(title, style = IosType.subheadline, maxLines = 1, overflow = TextOverflow.Ellipsis, color = ios.secondaryLabel)
            }
            trailing()
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight, null,
                Modifier.size(16.dp).rotate(if (open) 90f else 0f), tint = ios.tertiaryLabel,
            )
        }
        if (open) Box(Modifier.padding(start = 24.dp, top = 2.dp, bottom = 4.dp)) { body() }
    }
}

@Composable
private fun ToolRow(tool: Tool) {
    val ios = LocalIos.current
    val icon = when (tool.kind) {
        "command" -> Icons.Default.Terminal
        "edit" -> Icons.Default.Edit
        "write" -> Icons.Default.NoteAdd
        "read" -> Icons.Default.Description
        "search" -> Icons.Default.Search
        "web" -> Icons.Default.Language
        "question" -> Icons.Default.QuestionAnswer
        "todo" -> Icons.Default.Checklist
        "mcp" -> Icons.Default.Extension
        "image" -> Icons.Default.Image
        "subagent" -> Icons.Default.SmartToy
        else -> Icons.Default.Build
    }
    Disclosure(
        icon, tool.title.ifEmpty { tool.name },
        trailing = { ToolStatus(tool) },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            tool.subtitle?.let { Text(it, style = IosType.footnote, color = ios.secondaryLabel) }
            Text(
                tool.output?.ifEmpty { null } ?: if (tool.status == "running") "Running…" else "No output.",
                fontFamily = FontFamily.Monospace, style = IosType.caption, color = ios.label, maxLines = 30,
                modifier = Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp)).background(ios.raised)
                    .padding(8.dp)
                    .horizontalScroll(rememberScrollState()),
            )
        }
    }
}

@Composable
private fun ToolStatus(tool: Tool) {
    val ios = LocalIos.current
    when (tool.status) {
        "running" -> CircularProgressIndicator(Modifier.size(13.dp), color = ios.secondaryLabel, strokeWidth = 1.5.dp)
        "succeeded" -> Icon(Icons.Default.Check, "Succeeded", Modifier.size(15.dp), tint = ios.tertiaryLabel)
        "failed" -> Text(tool.exitCode?.let { "Exit $it" } ?: "Failed", color = ios.errorInk, style = IosType.caption)
        "awaitingApproval" -> Text("Waiting", color = ios.workingInk, style = IosType.caption)
        "declined" -> Text("Declined", color = ios.workingInk, style = IosType.caption)
        // Other states (interrupted, stopped, …) read as words: "notCompleted" → "Not completed".
        else -> Text(
            tool.status.replace(Regex("([a-z])([A-Z])"), "$1 $2").lowercase().replaceFirstChar { it.uppercase() },
            style = IosType.caption, color = ios.secondaryLabel,
        )
    }
    Spacer(Modifier.width(4.dp))
}

/** The composer card (AgentComposerView): the status strip, the field, the send button. */
@Composable
private fun ComposerCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val ios = LocalIos.current
    Column(
        modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(ios.background).background(ios.label.copy(alpha = 0.04f))
            .border(1.dp, ios.secondaryLabel.copy(alpha = 0.16f), RoundedCornerShape(24.dp)),
        content = content,
    )
}

@Composable
private fun Composer(chat: Int, ready: Boolean, status: AgentStatus?) {
    val ios = LocalIos.current
    val scope = rememberCoroutineScope()
    var draft by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    val canSend = ready && draft.isNotBlank() && !sending
    ComposerCard {
        status?.label()?.let { title ->
            Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(status.ink()))
                Spacer(Modifier.width(5.dp))
                Text(title, style = IosType.caption2, fontWeight = FontWeight.Medium, color = status.ink())
            }
        }
        failure?.let {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp)) {
                Icon(Icons.Default.Warning, null, Modifier.size(14.dp), tint = ios.errorInk)
                Spacer(Modifier.width(6.dp))
                Text(it, style = IosType.footnote, color = ios.errorInk)
            }
        }
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 6.dp), verticalAlignment = Alignment.Bottom) {
            Box(Modifier.weight(1f).heightIn(min = 44.dp).padding(vertical = 11.dp), contentAlignment = Alignment.CenterStart) {
                BasicTextField(
                    draft, { draft = it },
                    textStyle = IosType.body.copy(color = ios.label),
                    cursorBrush = SolidColor(ios.accent),
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth().testTag("composer"),
                    decorationBox = { field ->
                        Box {
                            if (draft.isEmpty()) Text("Message Agent", style = IosType.body, color = ios.tertiaryLabel)
                            field()
                        }
                    },
                )
            }
            Spacer(Modifier.width(6.dp))
            Box(
                Modifier.size(44.dp).clickable(enabled = canSend) {
                    val text = draft
                    sending = true
                    failure = null
                    draft = ""
                    scope.launch {
                        try {
                            AppState.request("chat.send", JSONObject().put("chat", chat).put("text", text))
                        } catch (error: BridgeException) {
                            failure = "Not sent. ${error.message}"
                            if (draft.isEmpty()) draft = text
                        } finally {
                            sending = false
                        }
                    }
                },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.size(32.dp).clip(CircleShape).background(if (canSend) ios.label else ios.label.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (sending) CircularProgressIndicator(Modifier.size(16.dp), color = ios.secondaryLabel, strokeWidth = 2.dp)
                    else Icon(Icons.Default.ArrowUpward, contentDescription = "Send", Modifier.size(18.dp), tint = if (canSend) ios.background else ios.secondaryLabel)
                }
            }
        }
    }
}

private val GOING = setOf("approve", "trust", "submit", "next")
private val STOPPING = setOf("decline", "cancel", "exitProgram")

/** The agent's open dialog in the composer's place (BlockedCardView). A tap answers it at once. */
@Composable
private fun BlockedCard(chat: Int, blocked: Blocked) {
    val scope = rememberCoroutineScope()
    var answering by remember(blocked) { mutableStateOf(false) }
    var failure by remember(blocked) { mutableStateOf<String?>(null) }
    fun act(cmd: String, args: JSONObject) {
        answering = true
        scope.launch {
            try {
                AppState.request(cmd, args.put("chat", chat))
            } catch (error: BridgeException) {
                failure = error.message
                answering = false
            }
        }
    }
    val ios = LocalIos.current
    ComposerCard(Modifier.testTag("blocked-card")) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(ios.blockedInk))
                Spacer(Modifier.width(8.dp))
                Text(
                    blocked.title.removeSuffix(":").ifEmpty { "Waiting for Input" },
                    style = IosType.headline, color = ios.label, modifier = Modifier.weight(1f),
                )
                if (answering) CircularProgressIndicator(Modifier.size(16.dp), color = ios.secondaryLabel, strokeWidth = 2.dp)
            }
            if (blocked.body.isNotEmpty()) {
                Text(
                    blocked.body.joinToString("\n"), fontFamily = FontFamily.Monospace, style = IosType.footnote, color = ios.label,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(ios.raised).padding(10.dp),
                )
            }
            val going = blocked.options.firstOrNull { it.role in GOING }
            blocked.options.forEach { option ->
                val label = (option.number?.let { "$it. " } ?: "") + option.label
                val (fill, ink) = when {
                    option == going -> ios.accent to Color.White
                    option.role in STOPPING -> ios.red.copy(alpha = 0.14f) to ios.errorInk
                    else -> ios.secondaryFill to ios.label
                }
                Text(
                    label, style = IosType.subheadline, fontWeight = FontWeight.SemiBold, color = ink, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(50)).background(fill)
                        .clickable(enabled = !answering) { act("chat.choose", JSONObject().put("ordinal", option.ordinal)) }
                        .padding(horizontal = 16.dp, vertical = 11.dp),
                )
                option.detail?.let { Text(it, style = IosType.footnote, color = ios.secondaryLabel) }
            }
            if (blocked.options.none { it.role in STOPPING }) {
                TextButton(onClick = { act("chat.dismiss", JSONObject()) }, enabled = !answering) {
                    Text("Stop", color = ios.errorInk)
                }
            }
            failure?.let { Text(it, color = ios.errorInk, style = IosType.footnote) }
        }
    }
}
