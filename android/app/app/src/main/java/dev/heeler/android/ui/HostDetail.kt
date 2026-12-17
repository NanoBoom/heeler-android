package dev.heeler.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.navigation.NavHostController
import dev.heeler.android.core.AddByNameSheet
import dev.heeler.android.core.AppState
import dev.heeler.android.core.BridgeException
import dev.heeler.android.core.HostDetailPage
import dev.heeler.android.core.HostDetailState
import dev.heeler.android.core.HostDetails
import dev.heeler.android.core.HostRouteRow
import dev.heeler.android.core.HostServerRow
import dev.heeler.android.core.KeyReplacement
import dev.heeler.android.core.LookFailure
import dev.heeler.android.core.SavedMachineRow
import dev.heeler.android.core.SetupGuideLink
import org.json.JSONObject

// Host detail (HostMachineDetailView): the Host's Servers, each on or off,
// then how it is reached and who signs in, every word from Swift.

@Composable
fun HostDetailScreen(hostId: String, nav: NavHostController, onBack: () -> Unit) {
    val latest by HostDetails.state.collectAsState()
    // Each time the page shows it looks at the Host, as iOS's does; a
    // pushed page closes it and stops the look, and the page comes back as
    // it was. While it opens again, and while it leaves, it keeps showing
    // what it last read.
    var shownBefore by rememberSaveable(hostId) { mutableStateOf(false) }
    DisposableEffect(hostId) {
        AppState.send("hostDetail.open", JSONObject().put("hostId", hostId).put("returning", shownBefore))
        shownBefore = true
        onDispose { AppState.send("hostDetail.close") }
    }
    val kept = remember { arrayOfNulls<HostDetailState>(1) }
    if (latest.hostId == hostId) kept[0] = latest
    val shown = kept[0] ?: return
    val page = shown.page
    if (page == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    var guide by remember { mutableStateOf<SetupGuideLink?>(null) }
    var addingByName by remember { mutableStateOf(false) }
    var confirmingRemoval by remember { mutableStateOf(false) }
    var confirmingKey by remember { mutableStateOf(false) }
    var updatesItem by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf(false) }
    IosFormScreen(
        page.title, onBack,
        trailing = { GlassTextButton(page.edit, tag = "host.edit") { editing = true } },
        tabBar = { HomeTabBar(HomeTab.HOSTS) { nav.showTab(it) } },
    ) {
        ServersSection(page, onServer = { nav.navigate(Routes.server(it)) }, onGuide = { guide = it }, onAddByName = { addingByName = true })
        page.savedMachines?.let { saved ->
            IosSection(saved.header, saved.footer, modifier = Modifier.testTag("host.savedMachines")) {
                val adding = saved.rows.any { it.state == "resolving" }
                saved.rows.forEach { savedMachine(it, adding) { id -> nav.navigate(Routes.host(id)) } }
            }
        }
        RoutesSection(page)
        page.keyReplacement?.let { KeyReplacementSection(it, "host") { confirmingKey = true } }
        page.updates?.let { updates ->
            PluginHelperSection(
                updates, page.recordId,
                onServer = { id, helper -> nav.navigate(Routes.server(id, helper)) },
                onOpen = { updatesItem = it },
            )
        }
        AccountSection(page)
        IosSection { destructiveRow(page.remove, tag = "host.remove") { confirmingRemoval = true } }
    }
    guide?.let { link -> SetupGuideSheet(connected = true, backend = link.backend, platform = link.platform) { guide = null } }
    if (addingByName) AddByNameSheetView(page.addByName) { addingByName = false }
    if (editing) EditHostSheet(page.recordId) { editing = false }
    updatesItem?.let { item -> HostUpdatesSheet(opening = item) { updatesItem = null } }
    shown.trust?.let { trust ->
        IosAlert(
            trust.title, trust.message,
            listOf(
                AlertButton(trust.decline, cancel = true) { AppState.send("hostDetail.trust", JSONObject().put("accept", false)) },
                AlertButton(trust.trust) { AppState.send("hostDetail.trust", JSONObject().put("accept", true)) },
            ),
            onDismiss = {},
        )
    }
    shown.alert?.let { alert ->
        IosAlert(alert.title, alert.message, listOf(AlertButton(alert.button, cancel = true)), onDismiss = { AppState.send("hostDetail.dismissAlert") })
    }
    if (confirmingRemoval) {
        val confirmation = page.removeConfirmation
        IosAlert(
            confirmation.title, confirmation.message,
            listOf(
                AlertButton(confirmation.cancel, cancel = true),
                AlertButton(confirmation.button, destructive = true) { AppState.send("hostDetail.remove") },
            ),
            onDismiss = { confirmingRemoval = false },
        )
    }
    val replacement = page.keyReplacement
    if (confirmingKey && replacement != null) {
        val confirmation = replacement.confirmation
        IosAlert(
            confirmation.title, confirmation.message,
            listOf(
                AlertButton(confirmation.cancel, cancel = true),
                AlertButton(confirmation.button, destructive = true) { AppState.send("hostDetail.trustNewKey") },
            ),
            onDismiss = { confirmingKey = false },
        )
    }
}

@Composable
private fun ServersSection(
    page: HostDetailPage,
    onServer: (String) -> Unit,
    onGuide: (SetupGuideLink) -> Unit,
    onAddByName: () -> Unit,
) {
    val ios = LocalIos.current
    val servers = page.servers
    IosSection(
        servers.header, servers.footer,
        accessory = {
            if (servers.looking) IosHeaderProgress()
            IosHeaderButton(servers.actionTitle, tag = if (servers.actionCancels) "host.cancelScan" else "host.scanAgain") {
                AppState.send(if (servers.actionCancels) "hostDetail.cancelScan" else "hostDetail.scan")
            }
        },
    ) {
        servers.failure?.let { failure -> row { LookFailureRow(failure) } }
        servers.placeholder?.let { text -> row { IosRowFrame { Text(text, style = IosType.body, color = ios.secondaryLabel) } } }
        servers.rows.forEach { server -> row { ServerRow(server, onServer) } }
        servers.missing.forEach { missing ->
            row {
                IosRowFrame(onClick = missing.guide?.let { link -> { onGuide(link) } }) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(missing.title, style = IosType.body, color = ios.secondaryLabel)
                        missing.note?.let { Text(it, style = IosType.footnote, color = ios.secondaryLabel) }
                    }
                    missing.guide?.let { Text(it.title, style = IosType.body, color = ios.accent, modifier = Modifier.padding(start = 12.dp)) }
                }
            }
        }
        buttonRow(servers.addByName, tag = "host.addByName", onClick = onAddByName)
    }
}

/** One Server: on, its title opens its page; off, only its switch. */
@Composable
private fun ServerRow(server: HostServerRow, onServer: (String) -> Unit) {
    val ios = LocalIos.current
    val key = "${server.kind}.${server.name}"
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
        val record = server.hostId
        Row(
            Modifier.weight(1f).heightIn(min = 52.dp)
                .let { if (record != null) it.clickable { onServer(record) }.testTag("host.serverPage.$key") else it }
                .padding(start = 20.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(server.title, style = IosType.body, color = ios.label)
                    server.newTag?.let { RouteTag(it, ios.accent, Modifier.padding(start = 6.dp)) }
                }
                server.line?.let {
                    Text(it, style = IosType.subheadline, color = if (server.problem) ios.errorInk else ios.secondaryLabel, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (record != null) {
                Spacer(Modifier.width(8.dp))
                IosChevron()
            }
        }
        Box(Modifier.padding(start = 12.dp, end = 20.dp), contentAlignment = Alignment.Center) {
            if (server.busy) {
                CircularProgressIndicator(Modifier.size(20.dp), color = ios.secondaryLabel, strokeWidth = 2.dp)
            } else {
                IosSwitch(server.on, description = server.title, tag = "host.server.$key") { on ->
                    if (on) {
                        AppState.send("hostDetail.serverOn", JSONObject().put("kind", server.kind).put("name", server.name))
                    } else if (record != null) {
                        AppState.send("hostDetail.serverOff", JSONObject().put("hostId", record))
                    }
                }
            }
        }
    }
}

/**
 * Why the last look found nothing (iOS's `HostFailureCopy` card): what
 * happened, and the rest behind Details, which close again when [attempt]
 * changes. Tagged [tag], its parts `[tag].detail` and `[tag].toggleDetails`.
 */
@Composable
fun LookFailureRow(failure: LookFailure, tag: String = "host.lookFailure", attempt: Any? = failure.detail) {
    val ios = LocalIos.current
    val uri = LocalUriHandler.current
    var expanded by rememberSaveable(attempt) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.testTag(tag)) {
            Icon(Glyphs.ExclamationmarkTriangleFill, null, Modifier.padding(top = 1.dp).size(20.dp), tint = ios.orange)
            Spacer(Modifier.width(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(failure.summary, style = IosType.headline, color = ios.label)
                Text(failure.brief, style = IosType.subheadline, color = ios.secondaryLabel)
            }
        }
        failure.detail?.let { detail ->
            if (expanded) Text(detail, style = IosType.footnote, color = ios.secondaryLabel, modifier = Modifier.testTag("$tag.detail"))
            Row(
                Modifier.clip(RoundedCornerShape(6.dp)).clickable { expanded = !expanded }.testTag("$tag.toggleDetails"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(if (expanded) failure.hideDetails else failure.details, style = IosType.subheadline, color = ios.secondaryLabel)
                Icon(if (expanded) Glyphs.ChevronUp else Glyphs.ChevronDown, null, Modifier.padding(start = 4.dp).size(13.dp), tint = ios.secondaryLabel)
            }
        }
        if (failure.signInTitle != null && failure.signInUrl != null) {
            Row(Modifier.clickable { uri.openUri(failure.signInUrl) }, verticalAlignment = Alignment.CenterVertically) {
                Icon(Glyphs.PersonBadgeKey, null, Modifier.size(22.dp), tint = ios.accent)
                Spacer(Modifier.width(12.dp))
                Text(failure.signInTitle, style = IosType.body, color = ios.accent)
            }
        }
    }
}

/** A machine saved in herdr: one added already opens its Host; Add reads it and opens Add Host through this one, one at a time. */
private fun IosSectionScope.savedMachine(saved: SavedMachineRow, adding: Boolean, onAdded: (String) -> Unit) = row {
    val ios = LocalIos.current
    val added = saved.hostId
    val onClick = when {
        added != null -> ({ onAdded(added) })
        saved.state == "add" && !adding -> ({ AppState.send("hostDetail.addSavedMachine", JSONObject().put("machine", saved.id)) })
        else -> null
    }
    IosRowFrame(onClick = onClick, tag = "host.savedMachine.${saved.state}.${saved.id}") {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(saved.title, style = IosType.body, color = if (saved.state == "blocked") ios.secondaryLabel else ios.label)
            Text(saved.subtitle, style = IosType.subheadline, color = ios.secondaryLabel, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (saved.state == "resolving") {
            CircularProgressIndicator(Modifier.padding(start = 12.dp).size(18.dp), color = ios.secondaryLabel, strokeWidth = 2.dp)
        }
        saved.trailing?.let {
            val add = saved.state == "add"
            Text(
                it, style = IosType.subheadline, fontWeight = if (add) FontWeight.Medium else FontWeight.Normal,
                color = if (!add) ios.secondaryLabel else if (adding) ios.tertiaryLabel else ios.accent, modifier = Modifier.padding(start = 12.dp),
            )
        }
        if (added != null) {
            Spacer(Modifier.width(8.dp))
            IosChevron()
        }
    }
}

/** Routes (HostRoutesSection): every route of the Host, the one in use or each one's failure tagged. */
@Composable
private fun RoutesSection(page: HostDetailPage) {
    val ios = LocalIos.current
    val routes = page.routes
    IosSection(
        routes.header, routes.footer, footerColor = if (routes.footerProblem) ios.errorInk else null,
        accessory = {
            if (routes.dialing) IosHeaderProgress()
            routes.actionTitle?.let { title ->
                IosHeaderButton(title, tag = if (routes.actionStops) "host.stopConnecting" else "host.reconnect") {
                    AppState.send(if (routes.actionStops) "hostDetail.stopConnecting" else "hostDetail.reconnect")
                }
            }
        },
    ) {
        routes.rows.forEach { route -> row(separatorStart = 62.dp) { RouteRow(route) } }
    }
}

@Composable
private fun RouteRow(row: HostRouteRow) {
    val ios = LocalIos.current
    IosRowFrame(tag = "host.route.${row.route.id}") {
        RouteKindTile(row.route.kind)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(row.route.endpoint, style = IosType.body, fontFamily = FontFamily.Monospace, color = ios.label)
            Text(row.subtitle, style = IosType.footnote, color = if (row.problem) ios.errorInk else ios.secondaryLabel)
        }
        row.tag?.let { RouteTag(it.text, if (it.tint == "red") ios.red else ios.green, Modifier.padding(start = 8.dp)) }
    }
}

/** HostRouteTag: a short capsule, In Use, Failed or New. */
@Composable
private fun RouteTag(text: String, tint: Color, modifier: Modifier = Modifier) {
    Text(
        text, style = IosType.caption, fontWeight = FontWeight.SemiBold, color = tint,
        modifier = modifier.clip(CircleShape).background(tint.copy(alpha = 0.14f)).padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

/** A changed host key, right under the status it left failed: the key, the command that prints it, the trust; [tags] prefixes its test tags. */
@Composable
internal fun KeyReplacementSection(replacement: KeyReplacement, tags: String, onTrust: () -> Unit) {
    val ios = LocalIos.current
    val context = LocalContext.current
    var copied by remember(replacement.key) { mutableStateOf(false) }
    IosSection(footer = replacement.footer) {
        row { KeyLine(replacement.newKey, replacement.key) }
        row { KeyLine(replacement.checkPrompt, replacement.command) }
        buttonRow(if (copied) replacement.copied else replacement.copy, icon = if (copied) Glyphs.Checkmark else Glyphs.DocOnDoc, tag = "$tags.copyKeyCommand") {
            copyText(context, "Heeler", replacement.command)
            copied = true
        }
        buttonRow(replacement.trust, icon = Glyphs.KeyHorizontal, tint = ios.red, tag = "$tags.trustNewKey", onClick = onTrust)
    }
}

/** A caption over a monospaced line that shrinks to fit, down to half size: a wrapped fingerprint gains hyphens it does not have. */
@Composable
private fun KeyLine(caption: String, value: String) {
    val ios = LocalIos.current
    var scale by remember(value) { mutableFloatStateOf(1f) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(caption, style = IosType.caption, color = ios.secondaryLabel)
        Text(
            value, style = IosType.callout.copy(fontSize = IosType.callout.fontSize * scale), fontFamily = FontFamily.Monospace,
            color = ios.label, maxLines = 1, softWrap = false,
            onTextLayout = { if (it.didOverflowWidth && scale > 0.5f) scale = (scale * 0.92f).coerceAtLeast(0.5f) },
        )
    }
}

/** Account: who signs in and how, and the Device Key to copy for a key login. */
@Composable
private fun AccountSection(page: HostDetailPage) {
    val ios = LocalIos.current
    val context = LocalContext.current
    val account = page.account
    var copied by remember { mutableStateOf(false) }
    IosSection(account.header) {
        account.rows.forEach { (title, value) -> valueRow(title, value) }
        val key = account.deviceKey
        if (account.copyDeviceKey != null && key != null) {
            buttonRow(
                if (copied) account.copied.orEmpty() else account.copyDeviceKey, tag = "host.copyDeviceKey",
                trailing = if (copied) ({ Icon(Glyphs.Checkmark, null, Modifier.size(15.dp), tint = ios.accent) }) else null,
            ) {
                copyText(context, "Heeler", key)
                copied = true
            }
        }
    }
}

/** Add by Name (HostServerNameSheet): a kind, a session or socket name, Turn On. */
@Composable
private fun AddByNameSheetView(sheet: AddByNameSheet, onDismiss: () -> Unit) {
    val ios = LocalIos.current
    var kind by remember { mutableStateOf(sheet.kinds.firstOrNull()?.kind.orEmpty()) }
    var name by remember { mutableStateOf("") }
    var footer by remember { mutableStateOf<String?>(null) }
    var refused by remember { mutableStateOf(true) }
    LaunchedEffect(kind, name) {
        try {
            val check = AppState.request("hostDetail.nameCheck", JSONObject().put("kind", kind).put("name", name))
            footer = check.optString("footer")
            refused = check.optBoolean("refused")
        } catch (_: BridgeException) {
            refused = true
        }
    }
    val choice = sheet.kinds.firstOrNull { it.kind == kind }
    IosSheet(
        sheet.title, onDismiss, half = true,
        leading = { GlassTextButton(sheet.cancel, tag = "addByName.cancel", onClick = onDismiss) },
        trailing = {
            GlassTextButton(sheet.turnOn, enabled = !refused, bold = true, tag = "addByName.turnOn") {
                AppState.send("hostDetail.serverOn", JSONObject().put("kind", kind).put("name", name))
                onDismiss()
            }
        },
    ) {
        IosSection(footer = footer, footerColor = if (refused) ios.errorInk else null) {
            pickerRow(sheet.kind, sheet.kinds.map { it.kind to it.title }, kind, tag = "addByName.kind") { kind = it }
            choice?.placeholder?.let { placeholder -> textFieldRow(name, { name = it }, placeholder, tag = "host.addByName.name") }
        }
    }
}
