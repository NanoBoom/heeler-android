package dev.heeler.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.ui.res.stringResource
import dev.heeler.android.R
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.heeler.android.core.AppState
import dev.heeler.android.core.GuideLink
import dev.heeler.android.core.HostUpdates
import dev.heeler.android.core.UpdateDetail
import dev.heeler.android.core.UpdateRow
import dev.heeler.android.core.UpdatesSection
import org.json.JSONObject

// What Heeler installed on the Hosts, as iOS shows it: Host detail's Plugin &
// Helper section (HostUpdatesSection), its rows (HostUpdateRow), and the
// Updates sheet with one item's page (HostUpdatesView, HostUpdateDetailView).

/** The orange of an update that failed (`Color.hostUpdateWarning`): darker on a light card. */
private val updateWarningLight = Color(0xFFC26100)

@Composable
private fun updateWarning(): Color = LocalIos.current.let { if (it.dark) it.orange else updateWarningLight }

/**
 * Host detail's Plugin & Helper. A row with nothing to do opens its Server's
 * page ([onServer], the Helper's with its sheet up); a failed one opens its
 * page in Updates ([onOpen]); a pill starts its update.
 */
@Composable
fun PluginHelperSection(section: UpdatesSection, hostId: String, onServer: (String, Boolean) -> Unit, onOpen: (String) -> Unit) {
    IosSection(
        section.header, section.footer,
        accessory = section.updateAll?.let { title ->
            { IosHeaderButton(title, tag = "host.updates.updateAll") { AppState.send("updates.updateAll", JSONObject().put("hostId", hostId)) } }
        },
    ) {
        section.rows.forEach { update ->
            row {
                val server = update.serverHostId
                UpdateRowView(
                    update, onOpen = { onOpen(update.id) },
                    link = server?.let { id -> { onServer(id, update.serverOpensHelper) } },
                )
            }
        }
    }
}

/** HostUpdateRow: what it is, where it stands, and the one thing to do about it; with [link], a chevron and the whole row opens it. */
@Composable
private fun UpdateRowView(update: UpdateRow, onOpen: () -> Unit, link: (() -> Unit)? = null) {
    val ios = LocalIos.current
    // What the Host holds shares the row with the label and wraps, as iOS's
    // flexible trailing text does; a pill or a spinner keeps its size.
    val shares = update.trailing.kind == "value"
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).let { if (link != null) it.clickable(onClick = link) else it }
            .testTag("host.updates.row.${update.component}").padding(horizontal = 20.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            Modifier.weight(1f, fill = !shares).let { if (update.opens) it.clickable(onClick = onOpen) else it },
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(update.title, style = IosType.body, color = ios.label)
            Text(
                update.subtitle, style = IosType.subheadline, color = if (update.warning) updateWarning() else ios.secondaryLabel,
                maxLines = if (update.wraps) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            Modifier.padding(start = 12.dp).let { if (shares) it.weight(1f, fill = false) else it },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The chevron is measured first, so a long value wraps before it.
            Box(Modifier.weight(1f, fill = false)) { UpdateTrailingView(update) }
            if (link != null) {
                Spacer(Modifier.width(8.dp))
                IosChevron()
            }
        }
    }
}

@Composable
private fun UpdateTrailingView(update: UpdateRow) {
    val ios = LocalIos.current
    val trailing = update.trailing
    when (trailing.kind) {
        "pill" -> Text(
            trailing.text.orEmpty(), style = IosType.subheadline, fontWeight = FontWeight.SemiBold, color = ios.accent, maxLines = 1,
            modifier = Modifier.clip(CircleShape).background(ios.tertiaryFill)
                .clickable { AppState.send("updates.update", JSONObject().put("item", update.id)) }
                .heightIn(min = 30.dp).padding(horizontal = 14.dp, vertical = 5.dp).testTag("host.updates.pill"),
        )
        "waiting" -> Text(trailing.text.orEmpty(), style = IosType.body, color = ios.secondaryLabel)
        "progress" -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = ios.secondaryLabel)
        "updated" -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text(trailing.text.orEmpty(), style = IosType.body, color = ios.secondaryLabel)
            Icon(Glyphs.Checkmark, stringResource(R.string.common_updated), Modifier.padding(start = 6.dp).size(17.dp), tint = ios.green)
        }
        else -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text(trailing.text.orEmpty(), style = IosType.body, color = ios.secondaryLabel, modifier = Modifier.weight(1f, fill = false).testTag("host.updates.value"))
            if (trailing.attention) Icon(Glyphs.ExclamationmarkTriangle, null, Modifier.padding(start = 6.dp).size(20.dp), tint = ios.orange)
        }
    }
}

/** Updates (HostUpdatesView) over Host detail, landing on [opening]'s page, as a failed row asks. */
@Composable
fun HostUpdatesSheet(opening: String, onClose: () -> Unit) {
    val state by HostUpdates.state.collectAsState()
    var item by remember { mutableStateOf<String?>(opening) }
    DisposableEffect(Unit) {
        AppState.send("updates.open")
        onDispose { AppState.send("updates.close") }
    }
    val detail = item?.let { id -> state.details.firstOrNull { it.id == id } }
    val ios = LocalIos.current
    IosSheet(
        if (item == null) state.title else detail?.title.orEmpty(), onClose,
        leading = { if (item != null) GlassCircle(Glyphs.ChevronLeft, stringResource(R.string.common_back)) { item = null } },
        trailing = { if (item == null) GlassTextButton(state.done, tag = "updates.done", onClick = onClose) },
        bottomBar = when {
            item != null -> detail?.retry?.let { { DetailBar(detail) } }
            state.progress != null -> ({ ListBar { ProgressBar(state.progress.orEmpty()) } })
            state.action != null -> ({ ListBar { IosProminentButton(state.action.orEmpty(), tag = "updates.primary") { AppState.send("updates.updateAll") } } })
            else -> null
        },
    ) {
        BackHandler(enabled = item != null) { item = null }
        if (item == null) {
            state.groups.forEach { group ->
                IosSection(
                    group.header,
                    footer = group.notes.takeIf { it.isNotEmpty() }?.joinToString("\n"),
                    footerContent = group.guide?.let { link -> { GuideLinkView(link, Modifier) } },
                ) {
                    group.rows.forEach { update -> row { UpdateRowView(update, onOpen = { item = update.id }) } }
                }
            }
            state.upToDateHeader?.let { header ->
                IosSection(header) {
                    state.upToDate.forEach { up ->
                        row {
                            IosRowFrame {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(up.title, style = IosType.body, color = ios.label)
                                    Text(up.subtitle, style = IosType.subheadline, color = ios.secondaryLabel)
                                }
                                Text(up.value, style = IosType.body, color = ios.secondaryLabel, modifier = Modifier.padding(start = 12.dp))
                            }
                        }
                    }
                }
            }
        } else if (detail == null) {
            Column(Modifier.fillMaxWidth().padding(top = 160.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Glyphs.ServerRack, null, Modifier.size(44.dp), tint = ios.secondaryLabel)
                Text(state.removed, style = IosType.title2, color = ios.label, modifier = Modifier.padding(top = 12.dp))
            }
        } else {
            DetailContent(detail)
        }
    }
}

@Composable
private fun DetailContent(detail: UpdateDetail) {
    val ios = LocalIos.current
    IosSection(detail.header, detail.footer) { detail.rows.forEach { (title, value) -> valueRow(title, value) } }
    val standing = detail.standing ?: return
    when (standing.kind) {
        "failure" -> IosSection(standing.title) {
            row {
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp).testTag("updates.detail.failure"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(standing.message.orEmpty(), style = IosType.body, color = ios.label)
                    standing.detail?.let { SelectionContainer { Text(it, style = IosType.caption, fontFamily = FontFamily.Monospace, color = ios.secondaryLabel) } }
                }
            }
            standing.guide?.let { link -> row { Box(Modifier.padding(horizontal = 20.dp, vertical = 10.dp)) { GuideLinkView(link, Modifier, body = true) } } }
        }
        "updating" -> IosSection {
            row {
                IosRowFrame {
                    Text(standing.title, style = IosType.body, color = ios.label, modifier = Modifier.weight(1f))
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = ios.secondaryLabel)
                }
            }
        }
        "upToDate" -> IosSection {
            row {
                IosRowFrame {
                    Text(standing.title, style = IosType.body, color = ios.label, modifier = Modifier.weight(1f))
                    Icon(Glyphs.Checkmark, null, Modifier.size(17.dp), tint = ios.green)
                }
            }
        }
        "update" -> IosSection { buttonRow(standing.title, tag = "updates.detail.update") { AppState.send("updates.update", JSONObject().put("item", detail.id)) } }
    }
}

/** HostUpdateGuideLink: the user guide's steps for doing it on the Host, in the browser. */
@Composable
private fun GuideLinkView(link: GuideLink, modifier: Modifier, body: Boolean = false) {
    val ios = LocalIos.current
    val uri = LocalUriHandler.current
    Row(
        modifier.heightIn(min = 32.dp).clickable { uri.openUri(link.url) }.testTag("updates.guide"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(link.title, style = if (body) IosType.body else IosType.footnote, color = ios.accent)
        Icon(Glyphs.ArrowUpRight, null, Modifier.padding(start = 4.dp).size(11.dp), tint = ios.accent)
    }
}

/** The bar under Updates: its one button, 20 pt in. */
@Composable
private fun ListBar(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 8.dp)) { content() }
}

/** A run under way: the button's place and shape, its spinner and words, with nothing to press. */
@Composable
private fun ProgressBar(text: String) {
    val ios = LocalIos.current
    Row(
        Modifier.fillMaxWidth().height(50.dp).clip(CircleShape).background(ios.tertiaryFill).testTag("updates.progress"),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = ios.secondaryLabel)
        Spacer(Modifier.width(8.dp))
        Text(text, style = IosType.headline, color = ios.secondaryLabel)
    }
}

/** A failed item's bar: Try Again or Repair, and Copy Details for a bug report. */
@Composable
private fun DetailBar(detail: UpdateDetail) {
    val ios = LocalIos.current
    val context = LocalContext.current
    var copied by remember(detail.details) { mutableStateOf(false) }
    ListBar {
        IosProminentButton(detail.retry.orEmpty(), tag = "updates.detail.retry") { AppState.send("updates.update", JSONObject().put("item", detail.id)) }
        Box(
            Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable {
                copyText(context, "Heeler", detail.details.orEmpty())
                copied = true
            }.testTag("updates.detail.copy"),
            contentAlignment = Alignment.Center,
        ) { Text(if (copied) detail.copied.orEmpty() else detail.copy.orEmpty(), style = IosType.body, color = ios.accent) }
    }
}
