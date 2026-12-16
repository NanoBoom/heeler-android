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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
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

/**
 * The agent's Chat. [statusLine] heads the composer card (and the Blocked
 * card in its place); [switcher] ends it, given whether the keyboard is up
 * and a toggle for it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChatSurface(
    hostId: String, paneId: String, onShowTerminal: () -> Unit,
    statusLine: @Composable (ChatState?) -> Unit = {},
    switcher: @Composable (keyboardUp: Boolean, toggleKeyboard: () -> Unit) -> Unit = { _, _ -> },
) {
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
    val composerFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val keyboardUp = WindowInsets.isImeVisible
    val chrome = CardChrome(
        top = { statusLine(chat) },
        bottom = {
            switcher(keyboardUp) {
                if (keyboardUp) {
                    focusManager.clearFocus()
                    keyboard?.hide()
                } else {
                    runCatching { composerFocus.requestFocus() }
                    keyboard?.show()
                }
            }
        },
    )
    Column(Modifier.fillMaxSize().background(ios.background)) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                openError != null -> EmptyState("Chat Is Unavailable", openError) {
                    OutlinedButton(onClick = onShowTerminal) { Text("Show Agent Terminal") }
                }
                chat == null || (chat.phase == ChatPhase.LOCATING && chat.rows.isEmpty()) -> Column(
                    Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircularProgressIndicator(Modifier.size(24.dp), color = ios.secondaryLabel, strokeWidth = 2.dp)
                    Spacer(Modifier.height(12.dp))
                    Text("Looking for the conversation…", style = IosType.subheadline, color = ios.secondaryLabel)
                }
                chat.phase == ChatPhase.UNAVAILABLE && chat.rows.isEmpty() -> EmptyState(chat.reason ?: "Chat Is Unavailable", null) {
                    OutlinedButton(onClick = onShowTerminal) { Text("Show Agent Terminal") }
                }
                chat.rows.isEmpty() && chat.sending.isEmpty() ->
                    EmptyState("No Messages Yet", "Messages you and the Agent send show here.")
                else -> Timeline(chat)
            }
        }
        if (chat != null) {
            val blocked = chat.blocked
            // The bridge refuses chat.send until the conversation is found.
            if (blocked != null) BlockedCard(chat.chat, blocked, chrome) else Composer(chat.chat, ready = chat.phase == ChatPhase.FOLLOWING, chrome, composerFocus)
        } else {
            ComposerCard(chrome = chrome) {}
        }
    }
}

/** What heads and ends the composer card: the status line and the agent switcher. */
class CardChrome(val top: @Composable () -> Unit, val bottom: @Composable () -> Unit)

/** The composer card (AgentComposerView): the status line, the field and send button, the agent switcher. */
@Composable
fun ComposerCard(modifier: Modifier = Modifier, chrome: CardChrome? = null, content: @Composable ColumnScope.() -> Unit) {
    val ios = LocalIos.current
    Column(
        modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(ios.background).background(ios.label.copy(alpha = 0.04f))
            .border(1.dp, ios.secondaryLabel.copy(alpha = 0.16f), RoundedCornerShape(24.dp)),
    ) {
        chrome?.let { Box(Modifier.padding(top = 10.dp)) { it.top() } }
        content()
        chrome?.bottom?.invoke()
    }
}

@Composable
private fun Composer(chat: Int, ready: Boolean, chrome: CardChrome, focus: FocusRequester) {
    val ios = LocalIos.current
    val scope = rememberCoroutineScope()
    var draft by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    val canSend = ready && draft.isNotBlank() && !sending
    ComposerCard(chrome = chrome) {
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
                    modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag("composer"),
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
