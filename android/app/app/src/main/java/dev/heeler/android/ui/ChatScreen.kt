package dev.heeler.android.ui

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
import androidx.compose.ui.text.font.FontWeight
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

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                openError != null -> EmptyState("Chat Is Unavailable", openError) {
                    OutlinedButton(onClick = onShowTerminal) { Text("Show Agent Terminal") }
                }
                chat == null || (chat.phase == ChatPhase.LOCATING && chat.messages.isEmpty()) -> Column(
                    Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(12.dp))
                    Text("Looking for the conversation…")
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
            if (blocked != null) BlockedCard(chat.chat, blocked) else Composer(chat.chat, ready = chat.phase == ChatPhase.FOLLOWING)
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
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.Bottom),
    ) {
        items(chat.sending.reversed()) { PendingBubble(it) }
        items(chat.messages.asReversed(), key = { it.id }) { MessageRow(it) }
        if (chat.hasOlder) {
            item(key = "older") {
                TextButton(onClick = { AppState.send("chat.loadOlder", JSONObject().put("chat", chat.chat)) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Load Earlier Messages")
                }
            }
        }
    }
}

@Composable
private fun MessageRow(message: Message) {
    when (message.role) {
        Role.USER -> UserBubble(message.text, 1f)
        Role.ASSISTANT -> Blocks(message.blocks, message.text)
        Role.REASONING -> Disclosure(Icons.Default.Psychology, "Reasoning") { Text(message.text, style = MaterialTheme.typography.bodySmall) }
        Role.TOOL -> message.tool?.let { ToolRow(it) } ?: Text(message.text, fontFamily = FontFamily.Monospace)
        Role.PLAN -> Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Column(Modifier.padding(12.dp)) {
                Text("Plan", fontWeight = FontWeight.SemiBold)
                Blocks(message.blocks, message.text)
            }
        }
        Role.QUESTIONS -> Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Text(message.text, Modifier.padding(12.dp))
        }
        Role.NOTICE -> Row(verticalAlignment = Alignment.Top) {
            Icon(Icons.Default.Info, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(6.dp))
            Text(message.text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 6)
        }
        Role.DIVIDER -> Row(verticalAlignment = Alignment.CenterVertically) {
            HorizontalDivider(Modifier.weight(1f))
            Text(
                if (message.text == "compaction") "Context compacted" else message.text,
                style = MaterialTheme.typography.labelSmall, maxLines = 1,
                modifier = Modifier.padding(horizontal = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HorizontalDivider(Modifier.weight(1f))
        }
    }
}

@Composable
private fun UserBubble(text: String, alpha: Float, caption: (@Composable () -> Unit)? = null) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = alpha),
            modifier = Modifier.padding(start = 48.dp),
        ) {
            SelectionContainer { Text(text, Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) }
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
                it, style = MaterialTheme.typography.labelSmall,
                color = if (sending.state == "sending") MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun Blocks(blocks: List<Block>, fallback: String) {
    if (blocks.isEmpty()) {
        SelectionContainer { Text(fallback) }
        return
    }
    SelectionContainer {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            blocks.forEach { block ->
                val quote = block.quoteDepth ?: 0
                Row {
                    repeat(quote) {
                        Box(Modifier.width(3.dp).height(20.dp).background(MaterialTheme.colorScheme.outline))
                        Spacer(Modifier.width(6.dp))
                    }
                    BlockView(block)
                }
            }
        }
    }
}

@Composable
private fun BlockView(block: Block) {
    when (block.kind) {
        "heading" -> Text(
            block.text, fontWeight = FontWeight.Bold,
            style = if ((block.level ?: 1) <= 2) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleSmall,
        )
        "listItem" -> Row(Modifier.padding(start = (12 * ((block.depth ?: 1) - 1)).dp)) {
            Text("•  ")
            Text(block.text)
        }
        "code", "table" -> Column(
            Modifier.fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
                .padding(10.dp)
        ) {
            block.language?.takeIf { it.isNotEmpty() }?.let {
                Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(
                block.text, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.horizontalScroll(rememberScrollState()),
            )
        }
        "thematicBreak" -> HorizontalDivider()
        else -> Text(block.text)
    }
}

@Composable
private fun Disclosure(icon: ImageVector, title: String, trailing: @Composable () -> Unit = {}, body: @Composable () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().animateContentSize()) {
        Row(
            Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(8.dp))
            Box(Modifier.weight(1f)) { Text(title, maxLines = 1, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            trailing()
            Icon(if (open) Icons.Default.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (open) Box(Modifier.padding(start = 26.dp, top = 4.dp)) { body() }
    }
}

@Composable
private fun ToolRow(tool: Tool) {
    val icon = when (tool.kind) {
        "command" -> Icons.Default.Terminal
        "edit", "write" -> Icons.Default.Edit
        "read" -> Icons.Default.Description
        "search" -> Icons.Default.Search
        else -> Icons.Default.Build
    }
    Disclosure(
        icon, tool.title.ifEmpty { tool.name },
        trailing = { ToolStatus(tool) },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            tool.subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            Text(
                tool.output?.ifEmpty { null } ?: if (tool.status == "running") "Running…" else "No output.",
                fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, maxLines = 30,
                modifier = Modifier.fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
                    .padding(8.dp)
                    .horizontalScroll(rememberScrollState()),
            )
        }
    }
}

@Composable
private fun ToolStatus(tool: Tool) {
    when (tool.status) {
        "running" -> CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
        "succeeded" -> Icon(Icons.Default.Check, "Succeeded", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        "failed" -> Text(tool.exitCode?.let { "Exit $it" } ?: "Failed", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
        "awaitingApproval" -> Text("Waiting", color = Color(0xFFDF8E1D), style = MaterialTheme.typography.labelSmall)
        "declined" -> Text("Declined", color = Color(0xFFDF8E1D), style = MaterialTheme.typography.labelSmall)
        // Other states (interrupted, stopped, …) read as words: "notCompleted" → "Not completed".
        else -> Text(
            tool.status.replace(Regex("([a-z])([A-Z])"), "$1 $2").lowercase().replaceFirstChar { it.uppercase() },
            style = MaterialTheme.typography.labelSmall,
        )
    }
    Spacer(Modifier.width(4.dp))
}

@Composable
private fun Composer(chat: Int, ready: Boolean) {
    val scope = rememberCoroutineScope()
    var draft by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    Surface(tonalElevation = 2.dp) {
        Column(Modifier.fillMaxWidth().padding(8.dp)) {
            failure?.let {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 4.dp)) {
                    Icon(Icons.Default.Warning, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.width(6.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
            Row(verticalAlignment = Alignment.Bottom) {
                OutlinedTextField(
                    draft, { draft = it },
                    placeholder = { Text("Message Agent") },
                    modifier = Modifier.weight(1f).testTag("composer"),
                    maxLines = 6,
                    shape = RoundedCornerShape(20.dp),
                )
                Spacer(Modifier.width(4.dp))
                IconButton(
                    enabled = ready && draft.isNotBlank() && !sending,
                    onClick = {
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
                ) {
                    if (sending) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    else Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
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
    Surface(tonalElevation = 4.dp, modifier = Modifier.testTag("blocked-card")) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Warning, null, tint = Color(0xFFDF8E1D))
                Spacer(Modifier.width(8.dp))
                Text(
                    blocked.title.removeSuffix(":").ifEmpty { "Waiting for Input" },
                    style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f),
                )
                if (answering) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            }
            if (blocked.body.isNotEmpty()) {
                Text(
                    blocked.body.joinToString("\n"), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
                        .padding(8.dp),
                )
            }
            val going = blocked.options.firstOrNull { it.role in GOING }
            blocked.options.forEach { option ->
                val label = (option.number?.let { "$it. " } ?: "") + option.label
                val onClick = { act("chat.choose", JSONObject().put("ordinal", option.ordinal)) }
                when {
                    option == going -> Button(onClick = onClick, enabled = !answering, modifier = Modifier.fillMaxWidth()) { Text(label) }
                    option.role in STOPPING -> OutlinedButton(
                        onClick = onClick, enabled = !answering, modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) { Text(label) }
                    else -> OutlinedButton(onClick = onClick, enabled = !answering, modifier = Modifier.fillMaxWidth()) {
                        Text(label, textAlign = TextAlign.Center)
                    }
                }
                option.detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            if (blocked.options.none { it.role in STOPPING }) {
                TextButton(onClick = { act("chat.dismiss", JSONObject()) }, enabled = !answering) {
                    Text("Stop", color = MaterialTheme.colorScheme.error)
                }
            }
            failure?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
    }
}
