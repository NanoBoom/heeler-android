package dev.heeler.android.ui

import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.res.stringResource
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
import dev.heeler.android.R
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
    topOverlayPadding: androidx.compose.ui.unit.Dp = 0.dp,
) {
    val scope = rememberCoroutineScope()
    var number by remember { mutableStateOf<Int?>(null) }
    var openError by remember { mutableStateOf<String?>(null) }
    val chats by AppState.chats.collectAsState()
    val chatStreams by AppState.chatStreams.collectAsState()
    val chat = number?.let { chats[it] }
    val activeStream = number?.let { chatStreams[it] }
    val hasActiveDraft = activeStream?.activeDraft != null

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
    val hazeState = rememberHazeState()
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
    androidx.compose.runtime.CompositionLocalProvider(LocalHazeState provides hazeState) {
        Box(Modifier.fillMaxSize().background(ios.background)) {
            Box(Modifier.fillMaxSize().hazeSource(state = hazeState)) {
                when {
                    openError != null -> EmptyState(stringResource(R.string.chat_unavailable), openError) {
                        OutlinedButton(onClick = onShowTerminal) { Text(stringResource(R.string.agent_show_terminal)) }
                    }
                    chat == null || (chat.phase == ChatPhase.LOCATING && chat.rows.isEmpty() && !hasActiveDraft) -> Column(
                        Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        CircularProgressIndicator(Modifier.size(24.dp), color = ios.secondaryLabel, strokeWidth = 2.dp)
                        Spacer(Modifier.height(12.dp))
                        Text(stringResource(R.string.chat_locating), style = IosType.subheadline, color = ios.secondaryLabel)
                    }
                    chat.phase == ChatPhase.UNAVAILABLE && chat.rows.isEmpty() && !hasActiveDraft -> EmptyState(chat.reason ?: stringResource(R.string.chat_unavailable), null) {
                        OutlinedButton(onClick = onShowTerminal) { Text(stringResource(R.string.agent_show_terminal)) }
                    }
                    chat.rows.isEmpty() && chat.sending.isEmpty() && !hasActiveDraft ->
                        EmptyState(stringResource(R.string.chat_no_messages_title), stringResource(R.string.chat_no_messages_message))
                    else -> Timeline(chat, topOverlayPadding = topOverlayPadding, bottomOverlayPadding = 128.dp)
                }
            }
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                if (chat != null) {
                    val blocked = chat.blocked
                    // The bridge refuses chat.send until the conversation is found.
                    if (blocked != null) BlockedCard(chat.chat, blocked, chrome) else Composer(chat.chat, ready = chat.phase == ChatPhase.FOLLOWING, chrome, composerFocus)
                } else {
                    ComposerCard(chrome = chrome) {}
                }
            }
        }
    }
}

/** What heads and ends the composer card: the status line and the agent switcher. */
class CardChrome(val top: @Composable () -> Unit, val bottom: @Composable () -> Unit)

/** The composer card (AgentComposerView): the status line, the field and send button, the agent switcher. */
@Composable
fun ComposerCard(modifier: Modifier = Modifier, chrome: CardChrome? = null, content: @Composable ColumnScope.() -> Unit) {
    val ios = LocalIos.current
    val shape = RoundedCornerShape(24.dp)
    val glassFallback = ios.background.copy(alpha = 0.92f)
    Column(
        modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp)
            .liquidGlass(shape, glassFallback, ios.secondaryLabel.copy(alpha = 0.18f), LocalHazeState.current, blurRadius = 24.dp),
    ) {
        chrome?.let { Box(Modifier.padding(top = 10.dp)) { it.top() } }
        content()
        chrome?.bottom?.invoke()
    }
}

@Composable
private fun Composer(chat: Int, ready: Boolean, chrome: CardChrome, focus: FocusRequester) {
    val ios = LocalIos.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val textState = rememberTextFieldState()
    var sending by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    val draft = textState.text.toString()
    val canSend = ready && draft.isNotBlank() && !sending
    ComposerCard(chrome = chrome) {
        failure?.let {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp)) {
                Icon(Glyphs.ExclamationmarkTriangle, null, Modifier.size(14.dp), tint = ios.errorInk)
                Spacer(Modifier.width(6.dp))
                val text = it.takeIf { msg -> msg.isNotBlank() }
                    ?.let { msg -> stringResource(R.string.chat_pending_not_sent_detail, msg) }
                    ?: stringResource(R.string.chat_pending_not_sent)
                Text(text, style = IosType.footnote, color = ios.errorInk)
            }
        }
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 6.dp), verticalAlignment = Alignment.Bottom) {
            Box(Modifier.weight(1f).heightIn(min = 44.dp).padding(vertical = 11.dp), contentAlignment = Alignment.CenterStart) {
                BasicTextField(
                    state = textState,
                    textStyle = IosType.body.copy(color = ios.label),
                    cursorBrush = SolidColor(ios.accent),
                    lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 1, maxHeightInLines = 6),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag("composer"),
                    decorator = { innerTextField ->
                        Box {
                            if (textState.text.isEmpty()) Text(stringResource(R.string.chat_composer_placeholder), style = IosType.body, color = ios.tertiaryLabel)
                            innerTextField()
                        }
                    },
                )
            }
            Spacer(Modifier.width(6.dp))
            Box(
                Modifier.size(44.dp).clickable(enabled = canSend) {
                    val text = textState.text.toString()
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    sending = true
                    failure = null
                    textState.clearText()
                    scope.launch {
                        try {
                            AppState.request("chat.send", JSONObject().put("chat", chat).put("text", text))
                        } catch (error: BridgeException) {
                            failure = error.message
                            if (textState.text.isEmpty()) textState.setTextAndPlaceCursorAtEnd(text)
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
                    else Icon(Glyphs.ArrowUp, contentDescription = stringResource(R.string.common_send), Modifier.size(18.dp), tint = if (canSend) ios.background else ios.secondaryLabel)
                }
            }
        }
    }
}
