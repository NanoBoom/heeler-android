package dev.heeler.android.ui

import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem as AndroidMenuItem
import android.view.View
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.heeler.android.R

// Chat's message menus and jump control, as iOS has them
// (ChatTimelineController's menus, ChatTextSelection, ChatMessageJumpControl).
// A message, an answer or a plan selects its text in place, and the
// selection's menu adds Copy Message; any other row with text opens Copy
// and Select Text on a long press.

/** What a long press on a timeline row's header opens: the row's menu. */
val LocalRowMenu = staticCompositionLocalOf<(() -> Unit)?> { null }

/** A timeline row's tap, with the long press that opens its menu. */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.rowTap(enabled: Boolean = true, onClick: () -> Unit): Modifier = composed {
    val menu = LocalRowMenu.current
    if (menu == null) clickable(enabled = enabled, onClick = onClick)
    else combinedClickable(onLongClick = menu, onClick = { if (enabled) onClick() })
}

/** A row's text menus: in place with Copy Message, or Copy and Select Text on a long press. */
@Composable
fun RowTextMenus(copyText: String?, selectsInPlace: Boolean, content: @Composable () -> Unit) {
    when {
        copyText == null -> content()
        selectsInPlace -> {
            val view = LocalView.current
            val context = LocalContext.current
            val toolbar = remember(view, copyText) { MessageTextToolbar(view) { copyText(context, "Heeler", copyText) } }
            CompositionLocalProvider(LocalTextToolbar provides toolbar) { content() }
        }
        else -> {
            val context = LocalContext.current
            var menu by remember { mutableStateOf(false) }
            var selecting by remember { mutableStateOf(false) }
            Box {
                CompositionLocalProvider(LocalRowMenu provides { menu = true }) { content() }
                IosMenu(
                    menu, { menu = false },
                    listOf(
                        MenuSection(
                            listOf(
                                MenuItem(stringResource(R.string.common_copy), Glyphs.DocOnDoc) { copyText(context, "Heeler", copyText) },
                                MenuItem(stringResource(R.string.chat_select_text), Glyphs.SelectionPinInOut) { selecting = true },
                            ),
                        ),
                    ),
                )
            }
            if (selecting) SelectTextSheet(copyText) { selecting = false }
        }
    }
}

/**
 * The selection's floating menu with iOS's Copy Message beside Copy, as
 * ChatTextSelection adds it to the edit menu.
 */
private class MessageTextToolbar(private val view: View, private val copyMessage: () -> Unit) : TextToolbar {
    private var mode: ActionMode? = null
    override var status = TextToolbarStatus.Hidden
        private set

    override fun showMenu(
        rect: Rect, onCopyRequested: (() -> Unit)?, onPasteRequested: (() -> Unit)?,
        onCutRequested: (() -> Unit)?, onSelectAllRequested: (() -> Unit)?,
    ) {
        val ctx = view.context
        val actions = listOfNotNull(
            onCopyRequested?.let { ctx.getString(R.string.common_copy) to it },
            (ctx.getString(R.string.chat_copy_message) to copyMessage),
            onSelectAllRequested?.let { ctx.getString(R.string.common_select_all) to it },
        )
        val callback = object : ActionMode.Callback2() {
            override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                actions.forEachIndexed { index, (title, _) -> menu.add(0, index, index, title) }
                return true
            }
            override fun onPrepareActionMode(mode: ActionMode, menu: Menu) = false
            override fun onActionItemClicked(mode: ActionMode, item: AndroidMenuItem): Boolean {
                actions.getOrNull(item.itemId)?.second?.invoke()
                mode.finish()
                return true
            }
            override fun onDestroyActionMode(mode: ActionMode) {
                this@MessageTextToolbar.mode = null
                status = TextToolbarStatus.Hidden
            }
            override fun onGetContentRect(mode: ActionMode, view: View, outRect: android.graphics.Rect) {
                outRect.set(rect.left.toInt(), rect.top.toInt(), rect.right.toInt(), rect.bottom.toInt())
            }
        }
        val current = mode
        if (current != null) {
            current.invalidateContentRect()
            current.finish()
        }
        mode = view.startActionMode(callback, ActionMode.TYPE_FLOATING)
        status = TextToolbarStatus.Shown
    }

    override fun hide() {
        mode?.finish()
        mode = null
        status = TextToolbarStatus.Hidden
    }
}

/** Select Text (TerminalTextSelectionPresenter): the row's text in a sheet, all of it selected, and Done. */
@Composable
fun SelectTextSheet(text: String, onDone: () -> Unit) {
    val ios = LocalIos.current
    var value by remember { mutableStateOf(TextFieldValue(text, TextRange(0, text.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Dialog(onDismissRequest = onDone, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(
            Modifier.fillMaxSize().testTagsAsIds().padding(top = 48.dp).clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(ios.background),
        ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp).height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.widthIn(min = 64.dp))
                Text(stringResource(R.string.chat_select_text), style = IosType.headline, color = ios.label, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
                Text(
                    stringResource(R.string.common_done), style = IosType.body, fontWeight = FontWeight.SemiBold, color = ios.accent,
                    modifier = Modifier.widthIn(min = 64.dp).clip(CircleShape).clickable(onClick = onDone).testTag("select-text-done")
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
            BasicTextField(
                value, { value = it.copy(text = text) }, readOnly = true,
                textStyle = IosType.body.copy(color = ios.label), cursorBrush = SolidColor(ios.accent),
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).focusRequester(focus)
                    .testTag("select-text").padding(start = 12.dp, end = 12.dp, top = 16.dp, bottom = 16.dp),
            )
        }
    }
}

/**
 * ChatMessageJumpControl: a glass capsule at the conversation's trailing
 * edge, ↑ toward earlier messages and ↓ toward newer ones, each shown only
 * when there is somewhere to go; a long press goes all the way. Beside it,
 * Collapse Current Trajectory while a turn is open.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun JumpControl(
    showsUp: Boolean, showsDown: Boolean, showsCollapse: Boolean,
    onUp: () -> Unit, onTop: () -> Unit, onDown: () -> Unit, onLatest: () -> Unit, onCollapse: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ios = LocalIos.current
    Row(modifier, verticalAlignment = Alignment.Bottom) {
        if (showsCollapse) {
            val collapseLabel = stringResource(R.string.chat_collapse_trajectory)
            Box(
                Modifier.padding(end = 8.dp).size(36.dp)
                    .liquidGlass(CircleShape, ios.glass, ios.glassRim, LocalHazeState.current, blurRadius = 18.dp)
                    .clickable(onClick = onCollapse).semantics { contentDescription = collapseLabel },
                contentAlignment = Alignment.Center,
            ) { Icon(Glyphs.ArrowDownAndLineHorizontalAndArrowUp, null, Modifier.size(18.dp), tint = ios.label) }
        }
        if (showsUp || showsDown) {
            Column(
                Modifier.width(36.dp)
                    .liquidGlass(RoundedCornerShape(18.dp), ios.glass, ios.glassRim, LocalHazeState.current, blurRadius = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (showsUp) JumpButton(Glyphs.ChevronUp, stringResource(R.string.chat_earlier_message), onUp, onTop)
                if (showsUp && showsDown) Box(Modifier.width(16.dp).height(1.dp).background(ios.label.copy(alpha = 0.14f)))
                if (showsDown) JumpButton(Glyphs.ChevronDown, stringResource(R.string.chat_newer_message), onDown, onLatest)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun JumpButton(icon: ImageVector, description: String, onTap: () -> Unit, onLongPress: () -> Unit) {
    Box(
        Modifier.size(36.dp).clip(CircleShape).combinedClickable(onLongClick = onLongPress, onClick = onTap)
            .semantics { contentDescription = description }.testTag("jump-control"),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, Modifier.size(22.dp), tint = LocalIos.current.label) }
}
