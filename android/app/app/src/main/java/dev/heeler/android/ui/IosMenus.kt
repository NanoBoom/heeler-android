package dev.heeler.android.ui

import androidx.compose.ui.res.stringResource
import dev.heeler.android.R
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

// iOS's menus and dialogs, drawn as iOS 26 draws them: a menu of sections
// with leading symbols and submenus that open in place, a confirmation
// dialog's action sheet, and a one-field sheet (RenameSheetView).

/** Test tags as resource IDs for uiautomator (smoke-app.sh), in a window of its own. */
@OptIn(ExperimentalComposeUiApi::class)
fun Modifier.testTagsAsIds() = semantics { testTagsAsResourceId = true }

/** One row of a menu. [checked] marks a picker's choice. */
sealed interface MenuEntry

data class MenuItem(
    val title: String,
    val icon: ImageVector? = null,
    val subtitle: String? = null,
    val destructive: Boolean = false,
    val checked: Boolean = false,
    val enabled: Boolean = true,
    /** Keeps the menu open, as a filter's toggles do. */
    val keepsOpen: Boolean = false,
    /** A picker's choice glyph, between the checkmark's column and the title. */
    val leadingIcon: ImageVector? = null,
    val onClick: () -> Unit,
) : MenuEntry

/** A submenu: its own sections, shown in the menu's place with a way back. */
data class Submenu(val title: String, val icon: ImageVector?, val sections: List<MenuSection>) : MenuEntry

data class MenuSection(val entries: List<MenuEntry>, val title: String? = null)

/** A menu anchored where it is placed, as SwiftUI's `Menu` opens. */
@Composable
fun IosMenu(expanded: Boolean, onDismiss: () -> Unit, sections: List<MenuSection>, offset: DpOffset = DpOffset(0.dp, 6.dp)) {
    val ios = LocalIos.current
    var open by remember { mutableStateOf<Submenu?>(null) }
    LaunchedEffect(expanded) { if (!expanded) open = null }
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        offset = offset,
        shape = RoundedCornerShape(22.dp),
        containerColor = ios.card,
        border = BorderStroke(0.5.dp, ios.glassRim),
        shadowElevation = 12.dp,
        modifier = Modifier.widthIn(min = 250.dp, max = 300.dp).testTagsAsIds().testTag("menu"),
    ) {
        val submenu = open
        if (submenu != null) {
            Row(
                Modifier.fillMaxWidth().clickable { open = null }.padding(horizontal = 16.dp).heightIn(min = 44.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Glyphs.ChevronLeft, null, Modifier.size(20.dp), tint = ios.secondaryLabel)
                Spacer(Modifier.width(10.dp))
                Text(submenu.title, style = IosType.body, fontWeight = FontWeight.SemiBold, color = ios.label)
            }
            MenuDivider()
        }
        val shown = submenu?.sections ?: sections
        shown.filter { it.entries.isNotEmpty() }.forEachIndexed { index, section ->
            if (index > 0) MenuDivider()
            section.title?.let {
                Text(
                    it, style = IosType.footnote, color = ios.secondaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 2.dp),
                )
            }
            section.entries.forEach { entry ->
                when (entry) {
                    is MenuItem -> MenuRow(entry.title, entry.icon, entry.subtitle, entry.destructive, entry.checked, entry.enabled, chevron = false, entry.leadingIcon) {
                        if (!entry.keepsOpen) onDismiss()
                        entry.onClick()
                    }
                    is Submenu -> MenuRow(entry.title, entry.icon, null, destructive = false, checked = false, enabled = true, chevron = true) {
                        open = entry
                    }
                }
            }
        }
    }
}

@Composable
private fun MenuDivider() {
    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(0.5.dp).background(LocalIos.current.separator))
}

@Composable
private fun MenuRow(
    title: String, icon: ImageVector?, subtitle: String?, destructive: Boolean, checked: Boolean, enabled: Boolean,
    chevron: Boolean, leadingIcon: ImageVector? = null, onClick: () -> Unit,
) {
    val ios = LocalIos.current
    val ink = when {
        !enabled -> ios.tertiaryLabel
        destructive -> ios.red
        else -> ios.label
    }
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).testTag("menu-item")
            .padding(horizontal = 16.dp, vertical = 10.dp).heightIn(min = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(22.dp), contentAlignment = Alignment.Center) {
            when {
                checked -> Icon(Glyphs.Checkmark, null, Modifier.size(18.dp), tint = ink)
                icon != null -> Icon(icon, null, Modifier.size(20.dp), tint = ink)
            }
        }
        Spacer(Modifier.width(12.dp))
        leadingIcon?.let {
            Icon(it, null, Modifier.size(24.dp), tint = ink)
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = IosType.body, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            subtitle?.let { Text(it, style = IosType.footnote, color = ios.secondaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        if (checked && icon != null) Icon(icon, null, Modifier.padding(start = 8.dp).size(18.dp), tint = ios.secondaryLabel)
        if (chevron) Icon(Glyphs.ChevronRight, null, Modifier.padding(start = 8.dp).size(18.dp), tint = ios.secondaryLabel)
    }
}

/**
 * A confirmation dialog as iOS presents one on iPhone: an action sheet at
 * the bottom with the question and its message, the destructive button,
 * and Cancel apart below.
 */
@Composable
fun IosConfirmation(title: String, message: String?, button: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val ios = LocalIos.current
    // A dialog's window gets no insets of its own: keep clear of the activity's navigation bar.
    val navigationBar = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().testTagsAsIds().clickable(onClick = onDismiss), contentAlignment = Alignment.BottomCenter) {
            Column(
                Modifier.fillMaxWidth().padding(bottom = navigationBar).padding(horizontal = 8.dp, vertical = 8.dp)
                    .clickable(enabled = false) {},
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(ios.card)) {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(title, style = IosType.footnote, fontWeight = FontWeight.SemiBold, color = ios.secondaryLabel, textAlign = TextAlign.Center)
                        message?.takeIf { it.isNotEmpty() }?.let {
                            Text(it, style = IosType.footnote, color = ios.secondaryLabel, textAlign = TextAlign.Center)
                        }
                    }
                    Box(Modifier.fillMaxWidth().height(0.5.dp).background(ios.separator))
                    SheetButton(button, ios.red, FontWeight.Normal, "confirm-destructive") {
                        onDismiss()
                        onConfirm()
                    }
                }
                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(ios.card)) {
                    SheetButton(stringResource(R.string.common_cancel), ios.accent, FontWeight.SemiBold, "confirm-cancel", onDismiss)
                }
            }
        }
    }
}

@Composable
private fun SheetButton(title: String, color: Color, weight: FontWeight, tag: String, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(57.dp).clickable(onClick = onClick).testTag(tag),
        contentAlignment = Alignment.Center,
    ) { Text(title, style = IosType.body.copy(fontSize = IosType.body.fontSize * 1.05f), fontWeight = weight, color = color) }
}

/**
 * A one-field sheet (RenameSheetView): Cancel, the title and Save in its
 * bar, the field with a clear button, the hint or the failure under it.
 * [onSave] returns the failure to show, or null once saved.
 */
@Composable
fun IosTextPrompt(
    title: String,
    initial: String,
    placeholder: String,
    hint: String?,
    allowsEmpty: Boolean,
    onSave: suspend (String) -> String?,
    onDismiss: () -> Unit,
) {
    val ios = LocalIos.current
    var text by remember { mutableStateOf(initial) }
    var saving by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    var submitted by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(submitted) {
        val value = submitted ?: return@LaunchedEffect
        saving = true
        failure = onSave(value)
        saving = false
        submitted = null
        if (failure == null) onDismiss()
    }
    val canSave = !saving && (allowsEmpty || text.isNotBlank())
    Dialog(onDismissRequest = { if (!saving) onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().testTagsAsIds(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.fillMaxWidth().padding(top = 48.dp).clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                    .background(ios.groupedBackground).fillMaxSize(),
            ) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp).height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.common_cancel), style = IosType.body, color = if (saving) ios.tertiaryLabel else ios.accent,
                        modifier = Modifier.clip(CircleShape).clickable(enabled = !saving, onClick = onDismiss).padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                    Text(title, style = IosType.headline, color = ios.label, textAlign = TextAlign.Center, modifier = Modifier.weight(1f), maxLines = 1)
                    Box(Modifier.widthIn(min = 64.dp), contentAlignment = Alignment.Center) {
                        if (saving) {
                            CircularProgressIndicator(Modifier.size(18.dp), color = ios.secondaryLabel, strokeWidth = 2.dp)
                        } else {
                            Text(
                                stringResource(R.string.common_save), style = IosType.body, fontWeight = FontWeight.SemiBold,
                                color = if (canSave) ios.accent else ios.tertiaryLabel,
                                modifier = Modifier.clip(CircleShape).clickable(enabled = canSave) { submitted = text }
                                    .testTag("prompt-save").padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
                Row(
                    Modifier.padding(horizontal = 16.dp).padding(top = 16.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp))
                        .background(ios.card).padding(start = 20.dp, end = 12.dp).heightIn(min = 52.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BasicTextField(
                        text, { text = it; failure = null }, singleLine = true, enabled = !saving,
                        textStyle = IosType.body.copy(color = ios.label), cursorBrush = SolidColor(ios.accent),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
                        modifier = Modifier.weight(1f).focusRequester(focus).testTag("prompt-field"),
                        decorationBox = { field ->
                            Box {
                                if (text.isEmpty()) Text(placeholder, style = IosType.body, color = ios.tertiaryLabel)
                                field()
                            }
                        },
                    )
                    if (text.isNotEmpty() && !saving) {
                        Icon(
                            Glyphs.XmarkCircleFill, stringResource(R.string.common_clear_text), Modifier.size(28.dp).clip(CircleShape).clickable { text = "" }.padding(4.dp),
                            tint = ios.tertiaryLabel,
                        )
                    }
                }
                hint?.let {
                    Text(it, style = IosType.footnote, color = ios.secondaryLabel, modifier = Modifier.padding(horizontal = 36.dp, vertical = 8.dp))
                }
                failure?.let {
                    Row(
                        Modifier.padding(horizontal = 16.dp).padding(top = 16.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp))
                            .background(ios.card).padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Glyphs.ExclamationmarkTriangle, null, Modifier.size(18.dp), tint = ios.errorInk)
                        Spacer(Modifier.width(10.dp))
                        Text(it, style = IosType.body, color = ios.errorInk)
                    }
                }
            }
        }
    }
}
