package dev.heeler.android.ui

import androidx.compose.ui.res.stringResource
import dev.heeler.android.R
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider

// iOS 26's inset grouped List and Form, as the Host screens draw them: a
// pushed page with its navigation bar, sheets, sections with a header and a
// footer, and the rows SwiftUI puts in them. Measured from iOS screenshots:
// cards 16 pt from the edges with 26 pt corners, rows 52 pt high with text
// 20 pt in, headers in 17 pt semibold.

/** The card color of the page or sheet a section sits in. */
private val LocalFormCard = staticCompositionLocalOf<Color?> { null }

/** The color of the cards around the caller, for a row lifted off its card. */
@Composable
fun formCardColor(): Color = LocalFormCard.current ?: LocalIos.current.formCard

/**
 * A pushed page: the glass back button, the inline title, [trailing]
 * toolbar buttons, and the floating [tabBar] over the content when the page
 * is pushed inside a tab.
 */
@Composable
fun IosFormScreen(
    title: String,
    onBack: () -> Unit,
    trailing: @Composable RowScope.() -> Unit = {},
    tabBar: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val ios = LocalIos.current
    Box(Modifier.fillMaxSize().background(ios.groupedBackground)) {
        Column(Modifier.fillMaxSize()) {
            IosNavigationBar(
                title,
                Modifier.windowInsetsPadding(WindowInsets.statusBars).padding(top = 6.dp),
                leading = { GlassCircle(Glyphs.ChevronLeft, stringResource(R.string.common_back), onClick = onBack) },
                trailing = trailing,
            )
            val bottom = if (tabBar != null) TabBarClearance else WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            Column(
                Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(top = 10.dp, bottom = bottom + 24.dp),
                content = content,
            )
        }
        if (tabBar != null) Box(Modifier.align(Alignment.BottomCenter)) { tabBar() }
    }
}

/** A navigation bar's row: buttons at both ends, the title centred between them. */
@Composable
private fun IosNavigationBar(
    title: String,
    modifier: Modifier,
    leading: @Composable RowScope.() -> Unit,
    trailing: @Composable RowScope.() -> Unit,
) {
    Box(modifier.fillMaxWidth().padding(horizontal = 16.dp).height(44.dp)) {
        Text(
            title, style = IosType.headline, color = LocalIos.current.label, maxLines = 1, overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center, modifier = Modifier.align(Alignment.Center).padding(horizontal = 96.dp),
        )
        Row(Modifier.align(Alignment.CenterStart), verticalAlignment = Alignment.CenterVertically, content = leading)
        Row(
            Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp), content = trailing,
        )
    }
}

/** A toolbar button with a title in a glass capsule; [bold] for a sheet's confirming action. */
@Composable
fun GlassTextButton(title: String, enabled: Boolean = true, bold: Boolean = false, tag: String? = null, onClick: () -> Unit) {
    val ios = LocalIos.current
    GlassCapsule(Modifier.height(44.dp).let { if (tag != null) it.testTag(tag) else it }) {
        Box(Modifier.fillMaxHeight().clickable(enabled = enabled, onClick = onClick).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
            Text(
                title, style = IosType.body, fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
                color = if (enabled) ios.label else ios.tertiaryLabel,
            )
        }
    }
}

/**
 * A sheet: its toolbar buttons and title, then grouped content whose cards
 * take the sheet's colors. [half] opens it at the medium detent, which iOS 26
 * floats inset from the edges in glass, with a grabber. [bottomBar] stays
 * under the content, as a `safeAreaInset` bar; [overlay] draws over the
 * sheet in its own window. [page] names what the sheet shows when it pushes
 * pages of its own, each keeping its scroll position.
 */
@Composable
fun IosSheet(
    title: String,
    onDismiss: () -> Unit,
    half: Boolean = false,
    leading: @Composable RowScope.() -> Unit = {},
    trailing: @Composable RowScope.() -> Unit = {},
    bottomBar: (@Composable () -> Unit)? = null,
    overlay: @Composable BoxScope.() -> Unit = {},
    page: Any? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val ios = LocalIos.current
    // A page pushed inside the sheet scrolls on its own; going back finds the last one where it was.
    val scrolls = remember { mutableMapOf<Any?, ScrollState>() }
    val scroll = scrolls.getOrPut(page) { ScrollState(0) }
    val navigationBar = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val panel = if (half) {
        Modifier.padding(top = (LocalConfiguration.current.screenHeightDp * 0.47f).dp, start = 8.dp, end = 8.dp, bottom = navigationBar + 8.dp)
            .fillMaxSize().clip(RoundedCornerShape(40.dp)).background(ios.halfSheetBackground)
    } else {
        Modifier.padding(top = statusBar + 10.dp)
            .fillMaxSize().clip(RoundedCornerShape(topStart = 38.dp, topEnd = 38.dp)).background(ios.sheetBackground)
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        DimBehind()
        Box(Modifier.fillMaxSize().testTagsAsIds()) {
            Box(Modifier.fillMaxSize().clickable(onClick = onDismiss, indication = null, interactionSource = null))
            Column(panel) {
                if (half) {
                    Box(Modifier.padding(top = 7.dp).align(Alignment.CenterHorizontally).size(width = 44.dp, height = 5.dp).clip(CircleShape).background(ios.tertiaryLabel))
                }
                IosNavigationBar(title, Modifier.padding(top = if (half) 6.dp else 18.dp), leading, trailing)
                CompositionLocalProvider(LocalFormCard provides if (half) ios.halfSheetCard else ios.sheetCard) {
                    Column(
                        Modifier.weight(1f).fillMaxWidth().imePadding().verticalScroll(scroll)
                            .padding(top = if (half) 24.dp else 10.dp, bottom = if (half || bottomBar != null) 24.dp else navigationBar + 24.dp),
                        content = content,
                    )
                }
                if (bottomBar != null) {
                    // The dialog's window sits a status bar lower than the screen, so its
                    // bottom is that far past the screen's, under the navigation bar.
                    Column(Modifier.fillMaxWidth().background(ios.glass).padding(bottom = if (half) 0.dp else navigationBar + statusBar)) {
                        Box(Modifier.fillMaxWidth().height(0.5.dp).background(ios.separator))
                        bottomBar()
                    }
                }
            }
            overlay()
        }
    }
}

/** iOS dims what is under a sheet or an alert lightly, not as far as Android's default. */
@Composable
private fun DimBehind() {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window
    SideEffect { window?.setDimAmount(0.2f) }
}

/** The rows of a section, each with where its separator starts. */
class IosSectionScope internal constructor() {
    internal val rows = mutableListOf<Pair<Dp, @Composable () -> Unit>>()

    /** A row; the hairline under it, above the next one, starts [separatorStart] into the card, as a cell's own separator does. */
    fun row(separatorStart: Dp = 20.dp, content: @Composable () -> Unit) {
        rows += separatorStart to content
    }
}

/**
 * An inset grouped section. [accessory] trails the header, as a header's
 * button and progress do on iOS; a section with no rows draws no card.
 */
@Composable
fun IosSection(
    header: String? = null,
    footer: String? = null,
    footerColor: Color? = null,
    monospacedFooter: Boolean = false,
    modifier: Modifier = Modifier,
    accessory: (@Composable RowScope.() -> Unit)? = null,
    footerContent: (@Composable ColumnScope.() -> Unit)? = null,
    content: IosSectionScope.() -> Unit,
) {
    val ios = LocalIos.current
    val rows = IosSectionScope().apply(content).rows
    val hasFooter = footer != null || footerContent != null
    // A section without a header keeps further from the one above, as iOS's do.
    Column(modifier.fillMaxWidth().padding(top = if (header == null) 17.dp else 0.dp, bottom = if (hasFooter) 4.dp else 18.dp)) {
        if (header != null) {
            // The header keeps its height with a button in it, as iOS's does.
            Row(
                Modifier.fillMaxWidth().padding(start = 36.dp, end = if (accessory == null) 36.dp else 20.dp).height(40.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(header, style = IosType.headline, color = ios.secondaryLabel)
                accessory?.invoke(this)
            }
        }
        if (rows.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(RoundedCornerShape(26.dp)).background(LocalFormCard.current ?: ios.formCard)) {
                rows.forEachIndexed { index, (_, row) ->
                    if (index > 0) {
                        Box(Modifier.fillMaxWidth().padding(start = rows[index - 1].first, end = 20.dp).height(0.5.dp).background(ios.separator))
                    }
                    row()
                }
            }
        }
        if (footer != null) {
            Text(
                footer, style = IosType.footnote, color = footerColor ?: ios.secondaryLabel,
                fontFamily = if (monospacedFooter) FontFamily.Monospace else null,
                modifier = Modifier.padding(start = 36.dp, end = 36.dp, top = 7.dp, bottom = 6.dp),
            )
        }
        if (footerContent != null) {
            Column(Modifier.padding(start = 36.dp, end = 36.dp, top = if (footer == null) 7.dp else 0.dp, bottom = 6.dp), content = footerContent)
        }
    }
}

/** A header's trailing button, in the tint at subheadline size; [description] is what TalkBack reads instead of its title. */
@Composable
fun RowScope.IosHeaderButton(title: String, enabled: Boolean = true, tag: String? = null, description: String? = null, onClick: () -> Unit) {
    val ios = LocalIos.current
    Spacer(Modifier.weight(1f))
    Box(
        Modifier.fillMaxHeight().clip(RoundedCornerShape(8.dp)).clickable(enabled = enabled, onClick = onClick)
            .let { if (tag != null) it.testTag(tag) else it }
            .let { if (description != null) it.semantics { contentDescription = description } else it }.padding(horizontal = 4.dp),
        contentAlignment = Alignment.CenterEnd,
    ) { Text(title, style = IosType.subheadline, color = if (enabled) ios.accent else ios.tertiaryLabel) }
}

/**
 * A prominent capsule button at large control size: white words on the
 * tint, a spinner beside them while [busy], before them when [spinnerFirst].
 * [weight] is the title's: a glass prominent button's is regular.
 */
@Composable
fun IosProminentButton(
    title: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    busy: Boolean = false,
    spinnerFirst: Boolean = false,
    weight: FontWeight = FontWeight.SemiBold,
    tag: String? = null,
    onClick: () -> Unit,
) {
    val ios = LocalIos.current
    val spinner: @Composable () -> Unit = {
        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = if (enabled) Color.White else ios.secondaryLabel)
    }
    Row(
        modifier.fillMaxWidth().height(50.dp).clip(CircleShape).background(if (enabled) ios.accent else ios.tertiaryFill)
            .clickable(enabled = enabled, onClick = onClick).let { if (tag != null) it.testTag(tag) else it },
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (busy && spinnerFirst) spinner()
        Text(title, style = IosType.headline, fontWeight = weight, color = if (enabled) Color.White else ios.tertiaryLabel)
        if (busy && !spinnerFirst) spinner()
    }
}

/** The small spinner iOS puts beside a header's title while it works. */
@Composable
fun IosHeaderProgress() {
    CircularProgressIndicator(Modifier.padding(start = 8.dp).size(13.dp), color = LocalIos.current.secondaryLabel, strokeWidth = 1.5.dp)
}

/** A row's frame: 52 pt high at least, its content 20 pt in. */
@Composable
fun IosRowFrame(
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    tag: String? = null,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp)
            .let { if (onClick != null) it.clickable(enabled = enabled, role = Role.Button, onClick = onClick) else it }
            .let { if (tag != null) it.testTag(tag) else it }
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** LabeledContent: the title, and its value trailing in secondary. */
fun IosSectionScope.valueRow(title: String, value: String, tag: String? = null) = row {
    val ios = LocalIos.current
    IosRowFrame(tag = tag) {
        Text(title, style = IosType.body, color = ios.label)
        Spacer(Modifier.width(16.dp).weight(1f))
        Text(value, style = IosType.body, color = ios.secondaryLabel, textAlign = TextAlign.End, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** A NavigationLink row: the title, an optional value, the chevron. */
fun IosSectionScope.navigationRow(title: String, value: String? = null, tag: String? = null, onClick: () -> Unit) = row {
    val ios = LocalIos.current
    IosRowFrame(onClick = onClick, tag = tag) {
        Text(title, style = IosType.body, color = ios.label, modifier = Modifier.weight(1f))
        value?.let { Text(it, style = IosType.body, color = ios.secondaryLabel, maxLines = 1, modifier = Modifier.padding(start = 12.dp, end = 6.dp)) }
        IosChevron()
    }
}

/** A Button row: its title in the tint, [icon] before it as a Label's. */
fun IosSectionScope.buttonRow(
    title: String,
    icon: ImageVector? = null,
    tint: Color? = null,
    enabled: Boolean = true,
    tag: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) = row(separatorStart = if (icon != null) 58.dp else 20.dp) {
    val ios = LocalIos.current
    val ink = if (enabled) tint ?: ios.accent else ios.tertiaryLabel
    IosRowFrame(onClick = onClick, enabled = enabled, tag = tag) {
        if (icon != null) {
            Box(Modifier.width(26.dp), contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(22.dp), tint = ink) }
            Spacer(Modifier.width(12.dp))
        }
        Text(title, style = IosType.body, color = ink, modifier = Modifier.weight(1f))
        trailing?.invoke()
    }
}

/** A destructive Button row: its title in red. */
fun IosSectionScope.destructiveRow(title: String, tag: String? = null, onClick: () -> Unit) =
    row { IosRowFrame(onClick = onClick, tag = tag) { Text(title, style = IosType.body, color = LocalIos.current.red) } }

/** A Toggle row: the title, and iOS's switch. */
fun IosSectionScope.toggleRow(title: String, checked: Boolean, enabled: Boolean = true, tag: String? = null, onChange: (Boolean) -> Unit) = row {
    IosRowFrame {
        Text(title, style = IosType.body, color = LocalIos.current.label, modifier = Modifier.weight(1f))
        IosSwitch(checked, enabled = enabled, description = title, tag = tag, onChange = onChange)
    }
}

/**
 * A Form's TextField: the placeholder in place of a title; a
 * [KeyboardType.Password] one is a SecureField. [imeAction] names the
 * keyboard's action key, which runs [onSubmit]; [trailing] sits at the
 * row's end, as a button beside the field.
 */
fun IosSectionScope.textFieldRow(
    value: String,
    onValue: (String) -> Unit,
    placeholder: String,
    enabled: Boolean = true,
    tag: String? = null,
    keyboardType: KeyboardType = KeyboardType.Text,
    focus: FocusRequester? = null,
    imeAction: ImeAction = ImeAction.Default,
    onSubmit: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) = row {
    val ios = LocalIos.current
    IosRowFrame {
        BasicTextField(
            value, onValue, singleLine = true, enabled = enabled,
            textStyle = IosType.body.copy(color = if (enabled) ios.label else ios.secondaryLabel), cursorBrush = SolidColor(ios.accent),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = keyboardType, imeAction = imeAction,
            ),
            keyboardActions = KeyboardActions(onAny = { onSubmit?.invoke() }),
            // SecureField: its round dots in place of the password.
            visualTransformation = if (keyboardType == KeyboardType.Password) PasswordVisualTransformation('\u25CF') else VisualTransformation.None,
            modifier = Modifier.weight(1f).let { if (focus != null) it.focusRequester(focus) else it }.let { if (tag != null) it.testTag(tag) else it },
            decorationBox = { field ->
                Box {
                    if (value.isEmpty()) Text(placeholder, style = IosType.body, color = ios.tertiaryLabel, maxLines = 1)
                    field()
                }
            },
        )
        trailing?.invoke()
    }
}

/**
 * A menu Picker row: the title, the choice with iOS's up-down chevrons, a
 * menu of the choices, each after its [icons] glyph when it has one. A
 * Form's picker shows its choice in [secondary]; a medium sheet's in the label color.
 */
fun IosSectionScope.pickerRow(
    title: String,
    choices: List<Pair<String, String>>,
    selected: String,
    tag: String? = null,
    icons: Map<String, ImageVector> = emptyMap(),
    secondary: Boolean = false,
    onSelect: (String) -> Unit,
) = row {
    val ios = LocalIos.current
    val ink = if (secondary) ios.secondaryLabel else ios.label
    var open by remember { mutableStateOf(false) }
    IosRowFrame(onClick = { open = true }, tag = tag) {
        Text(title, style = IosType.body, color = ios.label, modifier = Modifier.weight(1f))
        Box {
            Row(verticalAlignment = Alignment.CenterVertically) {
                icons[selected]?.let { Icon(it, null, Modifier.padding(end = 4.dp).size(24.dp), tint = ink) }
                Text(choices.firstOrNull { it.first == selected }?.second.orEmpty(), style = IosType.body, color = ink)
                Icon(Glyphs.ChevronUpChevronDown, null, Modifier.padding(start = 4.dp).size(18.dp), tint = ink)
            }
            IosMenu(
                expanded = open, onDismiss = { open = false },
                sections = listOf(
                    MenuSection(choices.map { (id, label) -> MenuItem(label, checked = id == selected, leadingIcon = icons[id]) { onSelect(id) } }),
                ),
            )
        }
    }
}

/** A disclosure chevron at the trailing edge of a row. */
@Composable
fun IosChevron() {
    Icon(Glyphs.ChevronRight, null, Modifier.size(17.dp), tint = LocalIos.current.tertiaryLabel)
}

/** iOS 26's switch: a green pill when on, its knob a white capsule. */
@Composable
fun IosSwitch(checked: Boolean, enabled: Boolean = true, description: String? = null, tag: String? = null, onChange: (Boolean) -> Unit) {
    val ios = LocalIos.current
    val track by animateColorAsState(if (checked) ios.green else ios.switchOff, label = "track")
    val knob by animateDpAsState(if (checked) 25.dp else 2.dp, label = "knob")
    Box(
        Modifier.size(width = 64.dp, height = 28.dp).clip(CircleShape).background(track)
            .clickable(enabled = enabled, role = Role.Switch) { onChange(!checked) }
            .semantics { if (description != null) contentDescription = description }
            .let { if (tag != null) it.testTag(tag) else it },
    ) {
        Box(
            Modifier.offset(x = knob, y = 2.dp).size(width = 37.dp, height = 24.dp).shadow(2.dp, CircleShape).clip(CircleShape)
                .background(if (enabled) Color.White else Color.White.copy(alpha = 0.6f)),
        )
    }
}

/** A segmented Picker: a capsule track, the choice on a raised capsule. */
@Composable
fun IosSegmented(
    choices: List<Pair<String, String>>,
    selected: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tag: String? = null,
    onSelect: (String) -> Unit,
) {
    val ios = LocalIos.current
    Row(
        modifier.fillMaxWidth().height(32.dp).clip(CircleShape).background(ios.tertiaryFill).padding(2.dp)
            .let { if (tag != null) it.testTag(tag) else it },
    ) {
        choices.forEach { (id, title) ->
            val chosen = id == selected
            Box(
                Modifier.weight(1f).fillMaxSize()
                    .let { if (chosen) it.shadow(1.dp, CircleShape).clip(CircleShape).background(if (ios.dark) Color(0xFF636366) else Color.White) else it.clip(CircleShape) }
                    .clickable(enabled = enabled) { onSelect(id) }.testTag("segment-$id"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    title, style = IosType.subheadline, fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (enabled) ios.label else ios.tertiaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** One button of an [IosAlert]. */
data class AlertButton(val title: String, val cancel: Boolean = false, val destructive: Boolean = false, val onClick: () -> Unit = {})

/** An alert as iOS 26 draws one: title and message over capsule buttons side by side. */
@Composable
fun IosAlert(title: String, message: String?, buttons: List<AlertButton>, onDismiss: () -> Unit) {
    val ios = LocalIos.current
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        DimBehind()
        Column(
            Modifier.testTagsAsIds().width(320.dp).clip(RoundedCornerShape(36.dp)).background(ios.alertBackground)
                .padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 16.dp),
        ) {
            Text(title, style = IosType.headline, color = ios.label, modifier = Modifier.padding(horizontal = 14.dp))
            message?.takeIf { it.isNotEmpty() }?.let {
                Text(it, style = IosType.body, color = ios.secondaryLabel, modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 4.dp))
            }
            Spacer(Modifier.height(20.dp))
            if (buttons.size == 2) {
                Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    buttons.forEach { AlertCapsule(it, Modifier.weight(1f), onDismiss) }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    buttons.forEach { AlertCapsule(it, Modifier.fillMaxWidth(), onDismiss) }
                }
            }
        }
    }
}

@Composable
private fun AlertCapsule(button: AlertButton, modifier: Modifier, onDismiss: () -> Unit) {
    val ios = LocalIos.current
    Box(
        modifier.height(47.dp).clip(CircleShape).background(ios.alertButton).clickable {
            onDismiss()
            button.onClick()
        }.testTag(if (button.cancel) "alert-cancel" else "alert-confirm"),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            button.title, style = IosType.body, color = if (button.destructive) ios.red else ios.label,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 12.dp),
        )
    }
}
