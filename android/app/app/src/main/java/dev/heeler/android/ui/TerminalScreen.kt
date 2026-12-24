package dev.heeler.android.ui

import android.content.ClipboardManager
import android.content.Context
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inputmethod.InputMethodManager
import androidx.annotation.StringRes
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.termux.terminal.KeyHandler
import com.termux.terminal.TerminalEmulator
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient
import dev.heeler.android.R
import dev.heeler.android.core.AppState
import dev.heeler.android.core.BridgeException
import dev.heeler.android.core.HeelerCore
import dev.heeler.android.core.TerminalState
import dev.heeler.android.core.TerminalStatus
import dev.heeler.android.core.Tone
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * One attached pane: a Termux [TerminalSession] whose output comes from the
 * bridge and whose input and size go back to it (BRIDGE.md, "Terminal bytes").
 * The first size the view reports opens the terminal, as Swift wants the
 * size with `terminal.open`.
 */
private class RemoteTerminal(
    private val hostId: String,
    private val paneId: String,
    private val workspaceId: String?,
    private val cwd: String?,
    private val scope: CoroutineScope,
) : TerminalSession.Transport {
    var number by mutableStateOf<Int?>(null)
        private set
    /** The pane attached to: [paneId], or the one `terminal.new` opened. */
    var openedPane by mutableStateOf<String?>(null)
        private set
    var openError by mutableStateOf<String?>(null)
        private set
    private var opening = false
    private var size: Pair<Int, Int>? = null
    lateinit var session: TerminalSession

    override fun write(data: ByteArray, offset: Int, count: Int) {
        number?.let { HeelerCore.terminalInput(it, data.copyOfRange(offset, offset + count)) }
    }

    override fun resize(columns: Int, rows: Int) {
        size = columns to rows
        val number = number
        when {
            number != null -> HeelerCore.terminalResize(number, columns, rows)
            !opening -> open()
        }
    }

    fun open() {
        val (columns, rows) = size ?: return
        opening = true
        openError = null
        scope.launch {
            try {
                val args = JSONObject().put("hostId", hostId).put("columns", columns).put("rows", rows)
                val result = if (paneId == NEW_TERMINAL) {
                    workspaceId?.let { args.put("workspaceId", it) }
                    cwd?.let { args.put("cwd", it) }
                    AppState.request("terminal.new", args)
                } else {
                    AppState.request("terminal.open", args.put("paneId", paneId))
                }
                val opened = result.getInt("terminal")
                openedPane = result.optString("paneId").ifEmpty { paneId }
                AppState.bindTerminal(opened) { bytes -> session.append(bytes, bytes.size) }
                number = opened
                // The view may have changed size while the reply was on its way.
                size?.let { (c, r) -> if (c != columns || r != rows) HeelerCore.terminalResize(opened, c, r) }
            } catch (error: BridgeException) {
                openError = error.message
            } finally {
                opening = false
            }
        }
    }

    fun close() {
        number?.let {
            AppState.unbindTerminal(it)
            AppState.send("terminal.close", JSONObject().put("terminal", it))
        }
        number = null
    }
}

/** Keys the soft keyboard lacks, in Termux's two rows; Ctrl and Alt apply to the next key. */
private class Modifiers {
    var ctrl by mutableStateOf(false)
    var alt by mutableStateOf(false)

    fun takeCtrl() = ctrl.also { ctrl = false }
    fun takeAlt() = alt.also { alt = false }
}

private var fontSizePx = 0

/**
 * The terminal's text size in dp: as many columns across a phone as the iOS
 * terminal shows (about 6.3 points a cell, JetBrains Mono's cell being 0.6 em).
 */
private const val TERMINAL_FONT_SIZE = 10.5f

/**
 * A pane's terminal with the key strip under it. [above] sits between the
 * output and the keys (the agent's status line); [below] under the keys
 * (the agent switcher), given whether the keyboard is up and a toggle for it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TerminalSurface(
    hostId: String, paneId: String, agent: Boolean, modifier: Modifier = Modifier, workspaceId: String? = null,
    cwd: String? = null, onPane: (String) -> Unit = {},
    above: @Composable () -> Unit = {},
    below: @Composable (keyboardUp: Boolean, toggleKeyboard: () -> Unit) -> Unit = { _, _ -> },
) {
    val context = LocalContext.current
    val window = LocalView.current
    val scope = rememberCoroutineScope()
    val modifiers = remember { Modifiers() }
    val remote = remember(hostId, paneId) { RemoteTerminal(hostId, paneId, workspaceId, cwd, scope) }
    remote.openedPane?.let { pane -> LaunchedEffect(pane) { onPane(pane) } }
    val terminals by AppState.terminals.collectAsState()
    val state = remote.number?.let { terminals[it] }
    var view by remember { mutableStateOf<TerminalView?>(null) }
    // Before the view below makes its emulator, which copies the scheme.
    val palette = terminalPalette()
    remember(palette) { palette.install() }

    DisposableEffect(remote) {
        onDispose {
            view?.setTerminalCursorBlinkerState(false, true)
            remote.close()
            // The keyboard belongs to the terminal view; leaving the screen must take it along.
            // The terminal view is detached by now, so use the window's token.
            context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(window.windowToken, 0)
        }
    }

    Column(modifier) {
        Box(Modifier.weight(1f).fillMaxWidth().background(palette.background)) {
            AndroidView(
                factory = { ctx -> makeTerminalView(ctx, remote, modifiers).also { view = it } },
                modifier = Modifier.fillMaxSize().testTag("terminal-view"),
                update = { terminal ->
                    // The appearance changed under a running emulator: repaint it in the new theme.
                    if (terminal.tag != palette) {
                        terminal.tag = palette
                        terminal.mEmulator?.mColors?.reset()
                        terminal.invalidate()
                    }
                },
            )
            StatusOverlay(state, remote, agent)
        }
        above()
        ExtraKeys(modifiers) { key -> view?.let { key.send(it, modifiers) } }
        val keyboardUp = WindowInsets.isImeVisible
        below(keyboardUp) {
            val input = context.getSystemService(InputMethodManager::class.java)
            if (keyboardUp) {
                input.hideSoftInputFromWindow(window.windowToken, 0)
            } else {
                view?.let {
                    it.requestFocus()
                    input.showSoftInput(it, InputMethodManager.SHOW_IMPLICIT)
                }
            }
        }
    }
}

private fun makeTerminalView(context: Context, remote: RemoteTerminal, modifiers: Modifiers): TerminalView {
    val view = TerminalView(context, null)
    view.id = R.id.terminal_view
    if (fontSizePx == 0) fontSizePx = (TERMINAL_FONT_SIZE * context.resources.displayMetrics.density).roundToInt()
    var describing = false
    val sessionClient = object : TerminalSessionClient {
        override fun onTextChanged(changedSession: TerminalSession) {
            view.onScreenUpdated()
            // The visible screen as the content description, a moment after output
            // settles, so tests and screen readers can read what the pane shows.
            if (describing) return
            describing = true
            view.postDelayed({
                describing = false
                changedSession.emulator?.let { emulator ->
                    view.contentDescription = emulator.screen.getSelectedText(0, 0, emulator.mColumns, emulator.mRows - 1)
                }
            }, 300)
        }
        override fun onTitleChanged(changedSession: TerminalSession) {}
        override fun onSessionFinished(finishedSession: TerminalSession) {}
        override fun onCopyTextToClipboard(session: TerminalSession, text: String) = copyText(context, context.getString(R.string.terminal_clipboard_label), text)
        override fun onPasteTextFromClipboard(session: TerminalSession?) {
            val clip = context.getSystemService(ClipboardManager::class.java).primaryClip ?: return
            val text = clip.getItemAt(0)?.coerceToText(context)?.toString() ?: return
            view.mEmulator?.paste(text)
        }
        override fun onBell(session: TerminalSession) {}
        override fun onColorsChanged(session: TerminalSession) = view.invalidate()
        override fun onTerminalCursorStateChange(state: Boolean) {
            view.setTerminalCursorBlinkerState(state, true)
        }
        override fun getTerminalCursorStyle(): Int = TerminalEmulator.DEFAULT_TERMINAL_CURSOR_STYLE
        override fun logError(tag: String?, message: String?) { Log.e(tag, message.orEmpty()) }
        override fun logWarn(tag: String?, message: String?) { Log.w(tag, message.orEmpty()) }
        override fun logInfo(tag: String?, message: String?) {}
        override fun logDebug(tag: String?, message: String?) {}
        override fun logVerbose(tag: String?, message: String?) {}
        override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) { Log.e(tag, message, e) }
        override fun logStackTrace(tag: String?, e: Exception?) { Log.e(tag, "", e) }
    }
    remote.session = TerminalSession(2000, sessionClient, remote)
    view.setTerminalViewClient(object : TerminalViewClient {
        override fun onScale(scale: Float): Float {
            if (scale < 0.9f || scale > 1.1f) {
                val density = context.resources.displayMetrics.density
                fontSizePx = (fontSizePx + if (scale > 1f) 2 else -2).coerceIn((6 * density).toInt(), (24 * density).toInt())
                view.setTextSize(fontSizePx)
                return 1f
            }
            return scale
        }
        override fun onSingleTapUp(e: MotionEvent) {
            view.requestFocus()
            context.getSystemService(InputMethodManager::class.java).showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
        }
        override fun shouldBackButtonBeMappedToEscape() = false
        override fun shouldEnforceCharBasedInput() = true
        override fun shouldUseCtrlSpaceWorkaround() = false
        override fun isTerminalViewSelected() = true
        override fun copyModeChanged(copyMode: Boolean) {}
        override fun onKeyDown(keyCode: Int, e: KeyEvent, session: TerminalSession) = false
        override fun onKeyUp(keyCode: Int, e: KeyEvent) = false
        override fun onLongPress(event: MotionEvent) = false
        override fun readControlKey() = modifiers.takeCtrl()
        override fun readAltKey() = modifiers.takeAlt()
        override fun readShiftKey() = false
        override fun readFnKey() = false
        override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession) = false
        override fun onEmulatorSet() {
            view.setTerminalCursorBlinkerState(true, true)
        }
        override fun logError(tag: String?, message: String?) { Log.e(tag, message.orEmpty()) }
        override fun logWarn(tag: String?, message: String?) { Log.w(tag, message.orEmpty()) }
        override fun logInfo(tag: String?, message: String?) {}
        override fun logDebug(tag: String?, message: String?) {}
        override fun logVerbose(tag: String?, message: String?) {}
        override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) { Log.e(tag, message, e) }
        override fun logStackTrace(tag: String?, e: Exception?) { Log.e(tag, "", e) }
    })
    // The size makes the renderer, which the face then replaces.
    view.setTextSize(fontSizePx)
    view.setTypeface(terminalTypeface(context))
    // A blinking block, as Ghostty's cursor is by default (600 ms).
    view.setTerminalCursorBlinkerRate(600)
    view.attachSession(remote.session)
    view.isFocusable = true
    view.isFocusableInTouchMode = true
    view.keepScreenOn = true
    return view
}

/**
 * The keys the soft keyboard lacks: iOS's shortcut strip first, in its order
 * and widths (InputShortcutStripPresentation), then the keys iOS keeps on its
 * full keyboard; Enter stays pinned at the end. Ctrl and Alt apply to the next key.
 */
private enum class ExtraKey(
    val title: String,
    val width: Int,
    val glyph: ImageVector? = null,
    @StringRes val contentDescriptionRes: Int? = null,
) {
    ESC("Esc", 38), TAB("Tab", 38), SHIFT_TAB("⇧Tab", 46),
    UP("Up", 30, Glyphs.ArrowUp, R.string.terminal_key_up),
    DOWN("Down", 30, Glyphs.ArrowDown, R.string.terminal_key_down),
    LEFT("Left", 30, Glyphs.ArrowLeft, R.string.terminal_key_left),
    RIGHT("Right", 30, Glyphs.ArrowRight, R.string.terminal_key_right),
    BACKSPACE("Backspace", 72), CTRL("Ctrl", 42), ALT("Alt", 38),
    HOME("Home", 48), END("End", 42), PAGE_UP("PgUp", 48), PAGE_DOWN("PgDn", 48), SLASH("/", 30),
    ENTER("Enter", 42);

    fun send(view: TerminalView, modifiers: Modifiers) {
        if (this == CTRL) { modifiers.ctrl = !modifiers.ctrl; return }
        if (this == ALT) { modifiers.alt = !modifiers.alt; return }
        val mods = (if (modifiers.takeCtrl()) KeyHandler.KEYMOD_CTRL else 0) or
            (if (modifiers.takeAlt()) KeyHandler.KEYMOD_ALT else 0)
        when (this) {
            ESC -> view.handleKeyCode(KeyEvent.KEYCODE_ESCAPE, mods)
            SLASH -> view.inputCodePoint('/'.code, mods and KeyHandler.KEYMOD_CTRL != 0, mods and KeyHandler.KEYMOD_ALT != 0)
            SHIFT_TAB -> view.handleKeyCode(KeyEvent.KEYCODE_TAB, mods or KeyHandler.KEYMOD_SHIFT)
            TAB -> view.handleKeyCode(KeyEvent.KEYCODE_TAB, mods)
            HOME -> view.handleKeyCode(KeyEvent.KEYCODE_MOVE_HOME, mods)
            END -> view.handleKeyCode(KeyEvent.KEYCODE_MOVE_END, mods)
            PAGE_UP -> view.handleKeyCode(KeyEvent.KEYCODE_PAGE_UP, mods)
            PAGE_DOWN -> view.handleKeyCode(KeyEvent.KEYCODE_PAGE_DOWN, mods)
            UP -> view.handleKeyCode(KeyEvent.KEYCODE_DPAD_UP, mods)
            DOWN -> view.handleKeyCode(KeyEvent.KEYCODE_DPAD_DOWN, mods)
            LEFT -> view.handleKeyCode(KeyEvent.KEYCODE_DPAD_LEFT, mods)
            RIGHT -> view.handleKeyCode(KeyEvent.KEYCODE_DPAD_RIGHT, mods)
            BACKSPACE -> view.handleKeyCode(KeyEvent.KEYCODE_DEL, mods)
            ENTER -> view.handleKeyCode(KeyEvent.KEYCODE_ENTER, mods)
            CTRL, ALT -> {}
        }
    }
}

/** iOS's input shortcut strip: one scrolling row of key caps, Enter pinned after it. */
@Composable
private fun ExtraKeys(modifiers: Modifiers, onKey: (ExtraKey) -> Unit) {
    val ios = LocalIos.current
    Column(Modifier.fillMaxWidth().background(ios.secondaryBackground)) {
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(ios.separator))
        Row(Modifier.fillMaxWidth().height(44.dp).padding(start = 8.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ExtraKey.entries.filter { it != ExtraKey.ENTER }.forEach { KeyCap(it, modifiers, onKey) }
            }
            Spacer(Modifier.width(4.dp))
            KeyCap(ExtraKey.ENTER, modifiers, onKey)
        }
    }
}

@Composable
private fun KeyCap(key: ExtraKey, modifiers: Modifiers, onKey: (ExtraKey) -> Unit) {
    val ios = LocalIos.current
    val armed = (key == ExtraKey.CTRL && modifiers.ctrl) || (key == ExtraKey.ALT && modifiers.alt)
    val ink = if (armed) Color.White else ios.label
    Box(
        Modifier
            .widthIn(min = key.width.dp)
            .height(30.dp)
            .clip(RoundedCornerShape(7.dp))
            .background(if (armed) ios.accent else ios.secondaryFill)
            .testTag("key-${key.name.lowercase()}")
            .clickable { onKey(key) }
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (key.glyph != null) {
            Icon(key.glyph, key.contentDescriptionRes?.let { stringResource(it) } ?: key.title, Modifier.size(15.dp), tint = ink)
        } else {
            Text(key.title, color = ink, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun StatusOverlay(state: TerminalState?, remote: RemoteTerminal, agent: Boolean) {
    val error = remote.openError
    when {
        error != null -> StatusCard(stringResource(R.string.terminal_could_not_open), error, stringResource(R.string.common_try_again)) { remote.open() }
        state == null || state.status == TerminalStatus.WAITING_FOR_SIZE || state.status == TerminalStatus.CONNECTING ->
            StatusCard(stringResource(R.string.host_status_connecting), null, null, busy = true) {}
        state.status == TerminalStatus.RECONNECTING -> Banner(stringResource(R.string.host_status_reconnecting))
        state.status == TerminalStatus.RESTARTING ->
            StatusCard(stringResource(R.string.terminal_restarting), stringResource(R.string.terminal_restarting_message), null, busy = true) {}
        state.status == TerminalStatus.ENDED || state.status == TerminalStatus.STOPPED ->
            StatusCard(stringResource(R.string.terminal_session_ended), state.message ?: stringResource(R.string.terminal_session_ended_fallback), stringResource(R.string.terminal_reattach)) {
                AppState.send("terminal.retry", JSONObject().put("terminal", state.terminal))
            }
        state.status == TerminalStatus.FINISHED ->
            StatusCard(stringResource(if (agent) R.string.terminal_agent_ended else R.string.terminal_ended), stringResource(R.string.terminal_ended_message), null) {}
        else -> {}
    }
}

@Composable
private fun Banner(text: String) {
    val ios = LocalIos.current
    Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) {
        Row(
            Modifier.clip(RoundedCornerShape(50)).background(ios.glass).border(1.dp, ios.glassRim, RoundedCornerShape(50))
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ToneBadge(Tone.RECONNECTING, 12.dp)
            Spacer(Modifier.width(8.dp))
            Text(text, style = IosType.footnote, color = ios.label)
        }
    }
}

/** TerminalStatusDialog: a card over the dimmed terminal. */
@Composable
private fun StatusCard(title: String, message: String?, action: String?, busy: Boolean = false, onAction: () -> Unit) {
    val ios = LocalIos.current
    Box(Modifier.fillMaxSize().background(Color(0x99000000)), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 340.dp).padding(24.dp).clip(RoundedCornerShape(24.dp)).background(ios.card).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (busy) CircularProgressIndicator(Modifier.size(22.dp), color = ios.secondaryLabel, strokeWidth = 2.dp)
            Text(title, style = IosType.headline, color = ios.label)
            message?.let { Text(it, textAlign = TextAlign.Center, style = IosType.footnote, color = ios.secondaryLabel) }
            action?.let {
                Text(
                    it, style = IosType.subheadline, fontWeight = FontWeight.SemiBold, color = Color.White,
                    modifier = Modifier.padding(top = 4.dp).clip(RoundedCornerShape(50)).background(ios.accent)
                        .clickable(onClick = onAction).padding(horizontal = 20.dp, vertical = 10.dp),
                )
            }
        }
    }
}
