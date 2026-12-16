package dev.heeler.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.filled.ArrowCircleUp
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.heeler.android.core.AppState
import dev.heeler.android.core.HostHelperFolder
import dev.heeler.android.core.HostHelperLocation
import dev.heeler.android.core.HostHelperRemoval
import dev.heeler.android.core.HostHelperSheetState
import dev.heeler.android.core.HostHelpers
import org.json.JSONObject

// The Host Helper as iOS shows it: the row of a Server's page
// (HostOnboardingView.hostHelperRow) on Host detail, and its install sheet
// (HostHelperSheet, HostHelperFolderView). Every word comes from the core.

/** Opens a Host's detail with its Host Helper sheet up, for Usage's rows that lead there. */
val LocalOpenHostHelper = staticCompositionLocalOf<(String) -> Unit> { {} }

/**
 * Host detail's Host Helper row. The core reads the Helper while the row is
 * on screen; a tap, or [opensSheet] once the row is there, shows the sheet.
 */
@Composable
fun HostHelperSection(hostId: String, opensSheet: Boolean) {
    val state by HostHelpers.state.collectAsState()
    var sheetOpen by rememberSaveable(hostId) { mutableStateOf(opensSheet) }
    DisposableEffect(hostId) {
        AppState.send("helper.open", JSONObject().put("hostId", hostId))
        onDispose { AppState.send("helper.close", JSONObject().put("hostId", hostId)) }
    }
    if (state.hostId != hostId) return
    val row = state.row ?: return
    val ios = LocalIos.current
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(ios.card).clickable { sheetOpen = true }
            .heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 8.dp).testTag("helper.row"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(row.title, style = IosType.body, color = ios.label, modifier = Modifier.weight(1f))
        Text(row.value, style = IosType.body, color = ios.secondaryLabel, maxLines = 1, modifier = Modifier.testTag("helper.value"))
        when (row.mark) {
            "progress" -> CircularProgressIndicator(Modifier.padding(start = 6.dp).size(16.dp), strokeWidth = 2.dp, color = ios.secondaryLabel)
            "update" -> Icon(Icons.Default.ArrowCircleUp, "Update available", Modifier.padding(start = 6.dp).size(20.dp), tint = ios.accent)
            "warning" -> Icon(Icons.Outlined.WarningAmber, null, Modifier.padding(start = 6.dp).size(20.dp), tint = ios.orange)
        }
    }
    // So the sheet's last rows scroll clear of the navigation bar, measured in
    // the activity's window.
    val navigationBar = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val sheet = state.sheet
    if (sheetOpen && sheet != null) HostHelperSheet(hostId, sheet, navigationBar) { sheetOpen = false }
}

/** The install sheet, and the folders of what it writes pushed inside it. */
@Composable
private fun HostHelperSheet(hostId: String, sheet: HostHelperSheetState, navigationBar: Dp, onClose: () -> Unit) {
    val ios = LocalIos.current
    val path = remember { mutableStateListOf<Pair<String, HostHelperFolder>>() }
    var confirmingRemoval by remember { mutableStateOf(false) }
    val close = { path.clear(); onClose() }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        BackHandler(enabled = path.isNotEmpty()) { path.removeAt(path.lastIndex) }
        Box(Modifier.fillMaxSize().testTagsAsIds(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.fillMaxWidth().padding(top = 48.dp).clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                    .background(ios.groupedBackground).fillMaxSize(),
            ) {
                val folder = path.lastOrNull()
                Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp).height(56.dp)) {
                    if (folder != null) {
                        val back = path.getOrNull(path.lastIndex - 1)?.first ?: sheet.title
                        Row(
                            Modifier.align(Alignment.CenterStart).clip(CircleShape).clickable { path.removeAt(path.lastIndex) }
                                .padding(horizontal = 4.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, null, Modifier.size(28.dp), tint = ios.accent)
                            Text(back, style = IosType.body, color = ios.accent, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(96.dp))
                        }
                    }
                    Text(
                        folder?.first ?: sheet.title, style = IosType.headline, color = ios.label, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.align(Alignment.Center).padding(horizontal = 112.dp),
                    )
                    Text(
                        sheet.done, style = IosType.headline, color = ios.accent,
                        modifier = Modifier.align(Alignment.CenterEnd).clip(CircleShape).clickable(onClick = close)
                            .padding(horizontal = 12.dp, vertical = 8.dp).testTag("helper.done"),
                    )
                }
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = navigationBar + 24.dp),
                ) {
                    if (folder == null) {
                        SheetContent(hostId, sheet, onFolder = { title, f -> path.add(title to f) }, onRemove = { confirmingRemoval = true })
                    } else {
                        FolderContent(folder.second) { child -> path.add(child.name to child) }
                    }
                }
            }
            if (confirmingRemoval) sheet.remove?.let { removal ->
                RemovalSheet(removal, onDismiss = { confirmingRemoval = false }) {
                    confirmingRemoval = false
                    AppState.send("helper.remove", JSONObject().put("hostId", hostId))
                }
            }
        }
    }
}

@Composable
private fun SheetContent(
    hostId: String,
    sheet: HostHelperSheetState,
    onFolder: (String, HostHelperFolder) -> Unit,
    onRemove: () -> Unit,
) {
    val ios = LocalIos.current
    Card(Modifier.padding(top = 8.dp)) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (sheet.checking) {
                Box(Modifier.height(22.dp).testTag("helper.status"), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = ios.secondaryLabel)
                }
            } else {
                Text(
                    sheet.status, style = IosType.footnote, fontWeight = FontWeight.SemiBold,
                    color = if (sheet.needsAttention) ios.orange else ios.secondaryLabel,
                    modifier = Modifier.clip(CircleShape).background(ios.tertiaryFill).padding(horizontal = 10.dp, vertical = 3.dp)
                        .testTag("helper.status"),
                )
            }
            Text(sheet.title, style = IosType.title2, color = ios.label, modifier = Modifier.padding(top = 4.dp))
            sheet.detail?.let { Text(it, style = IosType.subheadline, color = ios.secondaryLabel, textAlign = TextAlign.Center) }
            sheet.installTitle?.let { title ->
                Row(
                    Modifier.padding(top = 12.dp).fillMaxWidth().height(50.dp).clip(CircleShape).background(ios.accent)
                        .alpha(if (sheet.busy) 0.5f else 1f).clickable(enabled = !sheet.busy) {
                            AppState.send("helper.install", JSONObject().put("hostId", hostId))
                        }.testTag("helper.install"),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(title, style = IosType.headline, color = Color.White)
                    if (sheet.installing) {
                        Spacer(Modifier.width(8.dp))
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                    }
                }
            }
        }
    }
    sheet.linger?.let { linger ->
        Section(header = linger.header, footer = linger.footer) {
            ActionRow(linger.button, ios.accent, enabled = !sheet.busy, tag = "helper.linger") {
                AppState.send("helper.linger", JSONObject().put("hostId", hostId))
            }
        }
    }
    sheet.failure?.let { failure ->
        Section {
            SelectionContainer {
                Text(failure, style = IosType.body, color = ios.errorInk, modifier = Modifier.padding(16.dp).testTag("helper.failure"))
            }
        }
    }
    if (sheet.filesHeader != null && sheet.locations.isNotEmpty()) {
        Section(header = sheet.filesHeader) {
            sheet.locations.forEachIndexed { index, location ->
                if (index > 0) RowSeparator(start = 56.dp)
                LocationRow(location, Modifier.testTag("helper.location.$index")) { onFolder(location.title, location.folder) }
            }
        }
    }
    sheet.remove?.let { removal ->
        Section {
            ActionRow(removal.button, ios.red, enabled = !sheet.busy, tag = "helper.remove", onClick = onRemove)
        }
    }
}

private fun locationIcon(kind: String): ImageVector = when (kind) {
    "service" -> Icons.Outlined.Settings
    "extensions" -> Icons.Default.Extension
    else -> Icons.Outlined.Folder
}

@Composable
private fun LocationRow(location: HostHelperLocation, modifier: Modifier, onClick: () -> Unit) {
    val ios = LocalIos.current
    Row(
        modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(locationIcon(location.kind), null, Modifier.size(24.dp), tint = ios.accent)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(location.title, style = IosType.body, color = ios.label)
            Text(
                location.summary, style = IosType.caption, fontFamily = FontFamily.Monospace, color = ios.secondaryLabel,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(location.count, style = IosType.body, color = ios.secondaryLabel, maxLines = 1)
        Chevron()
    }
}

/** One folder: its folders first, then its files, the way Files lists a folder. */
@Composable
private fun FolderContent(folder: HostHelperFolder, onFolder: (HostHelperFolder) -> Unit) {
    val ios = LocalIos.current
    Section(footer = folder.displayPath, monospacedFooter = true) {
        var first = true
        folder.folders.forEach { child ->
            if (!first) RowSeparator(start = 56.dp)
            first = false
            Row(
                Modifier.fillMaxWidth().clickable { onFolder(child) }.heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Default.Folder, null, Modifier.size(24.dp), tint = ios.accent)
                Spacer(Modifier.width(16.dp))
                Text(child.name, style = IosType.body, fontFamily = FontFamily.Monospace, color = ios.label, modifier = Modifier.weight(1f))
                Text(child.count, style = IosType.body, color = ios.secondaryLabel)
                Chevron()
            }
        }
        folder.files.forEach { name ->
            if (!first) RowSeparator(start = 56.dp)
            first = false
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Outlined.InsertDriveFile, null, Modifier.size(24.dp), tint = ios.secondaryLabel)
                Spacer(Modifier.width(16.dp))
                SelectionContainer { Text(name, style = IosType.body, fontFamily = FontFamily.Monospace, color = ios.label) }
            }
        }
    }
}

/**
 * Remove's confirmation: the question, then the destructive choice and
 * Cancel, centred over the sheet in the sheet's own window (as Host
 * detail's Remove Host asks), where no system bar can cover it.
 */
@Composable
private fun RemovalSheet(removal: HostHelperRemoval, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val ios = LocalIos.current
    BackHandler(onBack = onDismiss)
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f)).clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.padding(horizontal = 40.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(ios.card)
                .pointerInput(Unit) { detectTapGestures { } },
        ) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(removal.title, style = IosType.headline, color = ios.label, textAlign = TextAlign.Center)
                Spacer(Modifier.height(4.dp))
                Text(removal.message, style = IosType.footnote, color = ios.label, textAlign = TextAlign.Center)
            }
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(ios.separator))
            SheetChoice(removal.confirm, ios.red, FontWeight.Normal, "helper.remove.confirm", onConfirm)
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(ios.separator))
            SheetChoice(removal.cancel, ios.accent, FontWeight.SemiBold, "helper.remove.cancel", onDismiss)
        }
    }
}

@Composable
private fun SheetChoice(title: String, color: Color, weight: FontWeight, tag: String, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(50.dp).clickable(onClick = onClick).testTag(tag), contentAlignment = Alignment.Center) {
        Text(title, style = IosType.body, fontWeight = weight, color = color)
    }
}

// MARK: Grouped list pieces

@Composable
private fun Card(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val ios = LocalIos.current
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(RoundedCornerShape(24.dp)).background(ios.card), content = content)
}

/** A section of a grouped list: an optional header, a card, an optional footer. */
@Composable
private fun Section(
    header: String? = null,
    footer: String? = null,
    monospacedFooter: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val ios = LocalIos.current
    Column(Modifier.padding(top = 24.dp)) {
        header?.let {
            Text(
                it, style = IosType.footnote, fontWeight = FontWeight.SemiBold, color = ios.secondaryLabel,
                modifier = Modifier.padding(horizontal = 32.dp).padding(bottom = 6.dp),
            )
        }
        Card(content = content)
        footer?.let {
            SelectionContainer {
                Text(
                    it, style = IosType.footnote, fontFamily = if (monospacedFooter) FontFamily.Monospace else null,
                    color = ios.secondaryLabel, modifier = Modifier.padding(horizontal = 32.dp).padding(top = 6.dp),
                )
            }
        }
    }
}

/** A row that is a button, in its tint, as a List's Button. */
@Composable
private fun ActionRow(title: String, tint: Color, enabled: Boolean, tag: String, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).heightIn(min = 52.dp)
            .padding(horizontal = 16.dp).alpha(if (enabled) 1f else 0.4f).testTag(tag),
        contentAlignment = Alignment.CenterStart,
    ) { Text(title, style = IosType.body, color = tint) }
}
