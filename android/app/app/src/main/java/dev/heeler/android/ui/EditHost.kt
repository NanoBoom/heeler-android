package dev.heeler.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dev.heeler.android.core.AppState
import dev.heeler.android.core.BridgeException
import dev.heeler.android.core.FormAuth
import dev.heeler.android.core.FormRoutes
import dev.heeler.android.core.HostForm
import dev.heeler.android.core.HostForms
import kotlinx.coroutines.launch
import org.json.JSONObject
import kotlin.math.roundToInt

// Edit Host (HostFormView): a sheet over Host detail or the Hosts list, its
// route pages pushed inside it. Swift holds the draft and writes every word.

/** What the sheet shows: the form, one route's page, or Add Route's. */
private sealed interface EditPage {
    data object Form : EditPage
    data class Route(val route: String) : EditPage
    data object NewRoute : EditPage
}

@Composable
fun EditHostSheet(hostId: String, onDismiss: () -> Unit) {
    val state by HostForms.state.collectAsState()
    val scope = rememberCoroutineScope()
    // The record Swift edits: the snapshot that names it is this sheet's.
    var record by remember { mutableStateOf<String?>(null) }
    DisposableEffect(hostId) {
        scope.launch {
            try {
                record = AppState.request("hostForm.open", JSONObject().put("hostId", hostId)).optString("hostId")
            } catch (_: BridgeException) {
                onDismiss()
            }
        }
        onDispose { AppState.send("hostForm.close") }
    }
    val form = state.form?.takeIf { record != null && state.hostId == record } ?: return
    var page by remember { mutableStateOf<EditPage>(EditPage.Form) }
    var addingNetwork by remember { mutableStateOf<String?>(null) }
    var replacingKey by remember { mutableStateOf(false) }

    fun back() {
        if (page == EditPage.NewRoute) AppState.send("hostForm.discardNewRoute")
        page = EditPage.Form
    }
    fun save() = scope.launch {
        try {
            if (AppState.request("hostForm.save").optBoolean("saved")) onDismiss()
        } catch (_: BridgeException) {
        }
    }

    val shown = when (val current = page) {
        EditPage.Form -> null
        is EditPage.Route -> form.pages.firstOrNull { it.route == current.route }
        EditPage.NewRoute -> form.newRoute
    }
    // A route gone from the draft takes its page with it. Add Route's page
    // fills in once Swift's snapshot carries it.
    if (page is EditPage.Route && shown == null) page = EditPage.Form
    val onForm = page == EditPage.Form
    IosSheet(
        title = shown?.title ?: if (onForm) form.title else "",
        // iOS keeps a sheet with unsaved changes from being swiped away; Back leaves a pushed page.
        onDismiss = { if (!onForm) back() else if (!form.unsaved) onDismiss() },
        leading = {
            if (onForm) {
                GlassTextButton(form.cancel, tag = "hostForm.cancel", onClick = onDismiss)
            } else {
                GlassCircle(Glyphs.ChevronLeft, "Back", Modifier.testTag("route.back"), onClick = ::back)
            }
        },
        trailing = {
            if (onForm) {
                GlassTextButton(form.save, enabled = form.canSave, bold = true, tag = "hostForm.save") { save() }
            } else {
                shown?.save?.let { title ->
                    GlassTextButton(title, enabled = shown.canSave, bold = true, tag = "route.save") {
                        AppState.send("hostForm.saveNewRoute")
                        page = EditPage.Form
                    }
                }
            }
        },
        page = page,
    ) {
        if (onForm) {
            FormSections(form, onRoute = { page = EditPage.Route(it) }, onNewRoute = {
                AppState.send("hostForm.newRoute")
                page = EditPage.NewRoute
            }, onReplaceKey = { replacingKey = true })
        } else if (shown != null) {
            val route = shown.route
            RouteFieldsSections(
                route, shown.fields, form.fills,
                onSet = { field, value ->
                    AppState.send("hostForm.setRoute", JSONObject().put("route", route).put("field", field).put("value", value))
                },
                onFindLocal = { AppState.send("hostForm.findLocal", JSONObject().put("route", route)) },
                onChoosePeer = { AppState.send("hostForm.choosePeer", JSONObject().put("route", route)) },
                onAddNetwork = { addingNetwork = route },
            )
            shown.delete?.let { delete ->
                IosSection {
                    destructiveRow(delete, tag = "route.delete") {
                        AppState.send("hostForm.deleteRoute", JSONObject().put("route", route))
                        page = EditPage.Form
                    }
                }
            }
        }
    }
    LocalNetworkSheetView()
    OverlayPeerPickerSheetView()
    addingNetwork?.let { route ->
        AddOverlayNetworkSheet(onDismiss = { addingNetwork = null }) { network ->
            AppState.send("hostForm.setRoute", JSONObject().put("route", route).put("field", "network").put("value", network))
        }
    }
    form.alert?.let { alert ->
        IosAlert(alert.title, alert.message, listOf(AlertButton(alert.button, cancel = true)), onDismiss = { AppState.send("hostForm.dismissAlert") })
    }
    val confirmation = form.auth.keyProblem?.confirmation
    if (replacingKey && confirmation != null) {
        IosConfirmation(
            confirmation.title, confirmation.message, confirmation.button,
            onConfirm = { AppState.send("hostForm.replaceKey") }, onDismiss = { replacingKey = false },
        )
    }
}

@Composable
private fun FormSections(form: HostForm, onRoute: (String) -> Unit, onNewRoute: () -> Unit, onReplaceKey: () -> Unit) {
    val host = form.host
    var name by remember(form.fills) { mutableStateOf(host.name.value) }
    var user by remember(form.fills) { mutableStateOf(host.user.value) }
    fun set(field: String, value: String) = AppState.send("hostForm.set", JSONObject().put("field", field).put("value", value))
    IosSection(host.header) {
        textFieldRow(name, { name = it; set("name", it) }, host.name.placeholder, tag = "hostForm.name")
        pickerRow(
            host.iconTitle, host.icons.map { it.icon to it.title }, host.icon, tag = "hostForm.icon",
            icons = host.icons.mapNotNull { choice -> glyph(choice.symbol)?.let { choice.icon to it } }.toMap(), secondary = true,
        ) { set("icon", it) }
        textFieldRow(user, { user = it; set("user", it) }, host.user.placeholder, tag = "hostForm.user")
    }
    RoutesSection(form.routes, onRoute, onNewRoute)
    AuthenticationSection(form.auth, ::set, onReplaceKey)
}

/** The Host's routes, each opening its page; in edit mode, delete and drag to reorder (HostFormView.routesSection). */
@Composable
private fun RoutesSection(routes: FormRoutes, onRoute: (String) -> Unit, onNewRoute: () -> Unit) {
    val ios = LocalIos.current
    var revealed by remember(routes.editing) { mutableStateOf<String?>(null) }
    var dragging by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    var rowHeight by remember { mutableIntStateOf(1) }
    IosSection(
        routes.header, routes.footer,
        accessory = routes.toggle?.let { (title, label) ->
            {
                IosHeaderButton(title, tag = "hostForm.editRoutes", description = label) {
                    AppState.send("hostForm.editRoutes", JSONObject().put("editing", !routes.editing))
                }
            }
        },
    ) {
        routes.rows.forEachIndexed { index, route ->
            row(separatorStart = if (routes.editing) 102.dp else 62.dp) {
                val moving = dragging == route.route
                Box(
                    Modifier.fillMaxWidth().onSizeChanged { rowHeight = it.height }
                        .zIndex(if (moving) 1f else 0f).graphicsLayer { translationY = if (moving) dragOffset else 0f }
                        .let { if (moving) it.shadow(8.dp).background(formCardColor()) else it },
                ) {
                    Row(
                        // Swiped open: the row slides aside, rounded where it ends, for its Delete.
                        Modifier.fillMaxWidth().offset(x = if (revealed == route.route) (-80).dp else 0.dp)
                            .let { if (revealed == route.route) it.clip(RoundedCornerShape(topEnd = 26.dp, bottomEnd = 26.dp)).background(ios.tertiaryFill) else it }
                            .heightIn(min = 52.dp)
                            .clickable { if (revealed != null) revealed = null else onRoute(route.route) }
                            .testTag("hostForm.route.$index").padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (routes.editing && routes.delete != null) {
                            Icon(
                                Glyphs.MinusCircleFill, routes.delete, tint = ios.red,
                                modifier = Modifier.size(26.dp).clip(CircleShape).clickable { revealed = route.route }.testTag("hostForm.route.$index.minus"),
                            )
                            Spacer(Modifier.width(14.dp))
                        }
                        RouteKindTile(route.kind)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(route.title, style = IosType.body, fontFamily = FontFamily.Monospace, color = if (route.valid) ios.label else ios.errorInk)
                            Text(route.subtitle, style = IosType.footnote, color = ios.secondaryLabel)
                        }
                        IosChevron()
                        if (routes.editing) {
                            Spacer(Modifier.width(14.dp))
                            Icon(
                                Glyphs.LineHorizontal3, null, tint = ios.tertiaryLabel,
                                modifier = Modifier.size(26.dp).testTag("hostForm.route.$index.handle").pointerInput(route.route, index) {
                                    detectDragGestures(
                                        onDragStart = { dragging = route.route; dragOffset = 0f },
                                        onDrag = { change, amount -> change.consume(); dragOffset += amount.y },
                                        onDragEnd = {
                                            val to = (index + (dragOffset / rowHeight).roundToInt()).coerceIn(0, routes.rows.lastIndex)
                                            if (to != index) AppState.send("hostForm.moveRoute", JSONObject().put("from", index).put("to", to))
                                            dragging = null
                                        },
                                        onDragCancel = { dragging = null },
                                    )
                                },
                            )
                        }
                    }
                    if (revealed == route.route && routes.delete != null) {
                        Column(
                            Modifier.align(Alignment.CenterEnd).padding(end = 10.dp).clickable {
                                AppState.send("hostForm.deleteRoute", JSONObject().put("route", route.route))
                                revealed = null
                            }.testTag("hostForm.route.$index.delete"),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(Modifier.size(width = 60.dp, height = 40.dp).clip(CircleShape).background(ios.red), contentAlignment = Alignment.Center) {
                                Icon(Glyphs.Trash, null, Modifier.size(20.dp), tint = Color.White)
                            }
                            Text(routes.delete, style = IosType.footnote, color = ios.secondaryLabel)
                        }
                    }
                }
            }
        }
        routes.addRoute?.let { buttonRow(it, icon = Glyphs.Plus, tag = "hostForm.addRoute", onClick = onNewRoute) }
    }
}

/** HostAuthenticationSection: the method, then the line to register on the Host or the password field. */
@Composable
private fun AuthenticationSection(auth: FormAuth, set: (String, String) -> Unit, onReplaceKey: () -> Unit) {
    val ios = LocalIos.current
    val context = LocalContext.current
    var password by remember { mutableStateOf("") }
    var copied by remember(auth.method) { mutableStateOf(false) }
    IosSection(auth.header, auth.footer) {
        row {
            Box(Modifier.padding(horizontal = 20.dp, vertical = 14.dp)) {
                IosSegmented(auth.methods.map { it.id to it.title }, auth.method, tag = "hostForm.auth") { set("auth", it) }
            }
        }
        auth.key?.let { key ->
            row { Box(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) { KeyLineText(key.line) } }
            buttonRow(
                if (copied) key.copied else key.copy, icon = if (copied) Glyphs.Checkmark else Glyphs.DocOnDoc, tag = "hostForm.copyKey",
            ) {
                copyText(context, "Heeler", key.line)
                copied = true
            }
        }
        auth.keyProblem?.let { problem ->
            row {
                IosRowFrame {
                    Icon(Glyphs.ExclamationmarkTriangle, null, Modifier.size(22.dp), tint = ios.errorInk)
                    Spacer(Modifier.width(12.dp))
                    Text(problem.label, style = IosType.body, color = ios.errorInk)
                }
            }
            if (problem.confirmation != null) {
                destructiveRow(problem.action, tag = "hostForm.replaceKey", onClick = onReplaceKey)
            } else {
                buttonRow(problem.action, tag = "hostForm.retryKey") { AppState.send("hostForm.retryKey") }
            }
        }
        auth.password?.let { placeholder ->
            textFieldRow(password, { password = it; set("password", it) }, placeholder, tag = "hostForm.password", keyboardType = KeyboardType.Password)
        }
    }
}

/** The public key line in caption monospace, three lines at most, cut in the middle of the last as iOS's `.middle` truncation does. */
@Composable
private fun KeyLineText(line: String) {
    val ios = LocalIos.current
    val style = IosType.caption.copy(fontFamily = FontFamily.Monospace, color = ios.label)
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = constraints.maxWidth
        val shown = remember(line, width) {
            val full = measurer.measure(line, style, maxLines = 3, constraints = Constraints(maxWidth = width))
            if (!full.hasVisualOverflow) return@remember line
            val perLine = (width / measurer.measure("M", style).size.width).coerceAtLeast(2) - 1
            val kept = full.getLineEnd(1)
            line.substring(0, kept) + line.substring(kept, kept + perLine / 2) + "…" + line.takeLast(perLine - perLine / 2)
        }
        Text(shown, style = style, maxLines = 3)
    }
}
