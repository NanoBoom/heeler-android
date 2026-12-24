package dev.heeler.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.ui.res.stringResource
import dev.heeler.android.R
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.heeler.android.core.AppState
import dev.heeler.android.core.HostHelperFolder
import dev.heeler.android.core.HostHelperRow
import dev.heeler.android.core.HostHelperLocation
import dev.heeler.android.core.HostHelperRemoval
import dev.heeler.android.core.HostHelperSheetState
import org.json.JSONObject

// The Host Helper as iOS shows it: the row of a Server's page
// (HostOnboardingView.hostHelperRow) and its install sheet (HostHelperSheet,
// HostHelperFolderView). Every word comes from the core.

/** Opens a Server's page with its Host Helper sheet up, for Usage's rows that lead there. */
val LocalOpenHostHelper = staticCompositionLocalOf<(String) -> Unit> { {} }

/** The Server page's Host Helper row: the Helper's standing and its mark; a tap opens the sheet. */
fun IosSectionScope.hostHelperRow(row: HostHelperRow, onClick: () -> Unit) = row {
    val ios = LocalIos.current
    IosRowFrame(onClick = onClick, tag = "helper.row") {
        Text(row.title, style = IosType.body, color = ios.label, modifier = Modifier.weight(1f))
        Text(row.value, style = IosType.body, color = ios.secondaryLabel, maxLines = 1, modifier = Modifier.padding(start = 12.dp).testTag("helper.value"))
        when (row.mark) {
            "progress" -> CircularProgressIndicator(Modifier.padding(start = 6.dp).size(16.dp), strokeWidth = 2.dp, color = ios.secondaryLabel)
            "update" -> Icon(Glyphs.ArrowUpCircleFill, stringResource(R.string.common_update_available), Modifier.padding(start = 6.dp).size(20.dp), tint = ios.accent)
            "warning" -> Icon(Glyphs.ExclamationmarkTriangle, null, Modifier.padding(start = 6.dp).size(20.dp), tint = ios.orange)
        }
    }
}

/** The install sheet, and the folders of what it writes pushed inside it. */
@Composable
fun HostHelperSheet(hostId: String, sheet: HostHelperSheetState, onClose: () -> Unit) {
    val path = remember { mutableStateListOf<Pair<String, HostHelperFolder>>() }
    var confirmingRemoval by remember { mutableStateOf(false) }
    val folder = path.lastOrNull()
    val close = { path.clear(); onClose() }
    IosSheet(
        folder?.first ?: sheet.title, close,
        leading = { if (folder != null) GlassCircle(Glyphs.ChevronLeft, stringResource(R.string.common_back)) { path.removeAt(path.lastIndex) } },
        trailing = { GlassTextButton(sheet.done, tag = "helper.done", onClick = close) },
        overlay = {
            if (confirmingRemoval) sheet.remove?.let { removal ->
                RemovalSheet(removal, onDismiss = { confirmingRemoval = false }) {
                    confirmingRemoval = false
                    AppState.send("helper.remove", JSONObject().put("hostId", hostId))
                }
            }
        },
    ) {
        BackHandler(enabled = path.isNotEmpty()) { path.removeAt(path.lastIndex) }
        if (folder == null) {
            SheetContent(hostId, sheet, onFolder = { title, f -> path.add(title to f) }, onRemove = { confirmingRemoval = true })
        } else {
            FolderContent(folder.second) { child -> path.add(child.name to child) }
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
    IosSection {
        row {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 25.dp),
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
                    IosProminentButton(title, Modifier.padding(top = 12.dp), enabled = !sheet.busy, busy = sheet.installing, tag = "helper.install") {
                        AppState.send("helper.install", JSONObject().put("hostId", hostId))
                    }
                }
            }
        }
    }
    sheet.linger?.let { linger ->
        IosSection(linger.header, linger.footer) {
            buttonRow(linger.button, enabled = !sheet.busy, tag = "helper.linger") {
                AppState.send("helper.linger", JSONObject().put("hostId", hostId))
            }
        }
    }
    sheet.failure?.let { failure ->
        IosSection {
            row {
                SelectionContainer {
                    Text(failure, style = IosType.body, color = ios.errorInk, modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp).testTag("helper.failure"))
                }
            }
        }
    }
    if (sheet.filesHeader != null && sheet.locations.isNotEmpty()) {
        IosSection(sheet.filesHeader) {
            sheet.locations.forEachIndexed { index, location ->
                row(separatorStart = 60.dp) {
                    LocationRow(location, Modifier.testTag("helper.location.$index")) { onFolder(location.title, location.folder) }
                }
            }
        }
    }
    sheet.remove?.let { removal ->
        IosSection { buttonRow(removal.button, tint = ios.red, enabled = !sheet.busy, tag = "helper.remove", onClick = onRemove) }
    }
}

private fun locationIcon(kind: String): ImageVector = when (kind) {
    "service" -> Glyphs.Gearshape
    "extensions" -> Glyphs.PuzzlepieceExtension
    else -> Glyphs.Folder
}

@Composable
private fun LocationRow(location: HostHelperLocation, modifier: Modifier, onClick: () -> Unit) {
    val ios = LocalIos.current
    Row(
        modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 60.dp).padding(horizontal = 20.dp, vertical = 8.dp),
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
        Spacer(Modifier.width(6.dp))
        IosChevron()
    }
}

/** One folder: its folders first, then its files, the way Files lists a folder. */
@Composable
private fun FolderContent(folder: HostHelperFolder, onFolder: (HostHelperFolder) -> Unit) {
    val ios = LocalIos.current
    IosSection(footer = folder.displayPath, monospacedFooter = true) {
        folder.folders.forEach { child ->
            row(separatorStart = 60.dp) {
                Row(
                    Modifier.fillMaxWidth().clickable { onFolder(child) }.heightIn(min = 52.dp).padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Glyphs.Folder, null, Modifier.size(24.dp), tint = ios.accent)
                    Spacer(Modifier.width(16.dp))
                    Text(child.name, style = IosType.body, fontFamily = FontFamily.Monospace, color = ios.label, modifier = Modifier.weight(1f))
                    Text(child.count, style = IosType.body, color = ios.secondaryLabel)
                    Spacer(Modifier.width(6.dp))
                    IosChevron()
                }
            }
        }
        folder.files.forEach { name ->
            row(separatorStart = 60.dp) {
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Glyphs.DocText, null, Modifier.size(24.dp), tint = ios.secondaryLabel)
                    Spacer(Modifier.width(16.dp))
                    SelectionContainer { Text(name, style = IosType.body, fontFamily = FontFamily.Monospace, color = ios.label) }
                }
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
