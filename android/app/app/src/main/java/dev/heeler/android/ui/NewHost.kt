package dev.heeler.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.heeler.android.core.AppState
import dev.heeler.android.core.FoundServerRow
import dev.heeler.android.core.NewHostWizard
import dev.heeler.android.core.NewHosts
import dev.heeler.android.core.SetupGuideLink
import dev.heeler.android.core.WizardButton
import dev.heeler.android.core.WizardConnect
import dev.heeler.android.core.WizardServers
import dev.heeler.android.core.WizardSteps
import dev.heeler.android.core.WizardTrust
import org.json.JSONObject

// Add Host (NewHostWizardView): a sheet whose steps, Connect, Trust and
// Servers, Swift walks through with the Host's draft; More Options pushes
// the first route's page inside it. Every word comes from Swift.

/** Opens Add Host on a blank draft; the sheet shows once Swift has it open. */
fun openAddHost() = AppState.send("onboarding.open")

/** Add Host, while Swift has one open. */
@Composable
fun AddHostSheetView() {
    val wizard = NewHosts.wizard.collectAsState().value ?: return
    key(wizard.id) { AddHostSheet(wizard) }
}

private fun set(field: String, value: String) = AppState.send("onboarding.set", JSONObject().put("field", field).put("value", value))

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddHostSheet(wizard: NewHostWizard) {
    val focus = LocalFocusManager.current
    // iOS swaps the bottom bar for a toolbar capsule while the keyboard is up.
    val keyboardUp = WindowInsets.isImeVisible
    var moreOptions by remember { mutableStateOf(false) }
    var addingNetwork by remember { mutableStateOf(false) }
    var replacingKey by remember { mutableStateOf(false) }
    var guide by remember { mutableStateOf<SetupGuideLink?>(null) }
    // Typed once for every step; Swift keeps it in the draft.
    var password by remember { mutableStateOf("") }
    // Each attempt folds the failure's Details away again and forgets its Copied.
    var attempt by remember { mutableIntStateOf(0) }
    fun run(button: WizardButton) {
        focus.clearFocus()
        if (button.command == "connect") attempt++
        AppState.send("onboarding.${button.command}")
    }
    val route = wizard.moreOptions?.takeIf { moreOptions }
    IosSheet(
        title = route?.first ?: wizard.title,
        onDismiss = { if (route != null) moreOptions = false else if (wizard.dismissible) AppState.send("onboarding.close") },
        leading = {
            if (route != null) {
                GlassCircle(Glyphs.ChevronLeft, wizard.title, Modifier.testTag("route.back")) { moreOptions = false }
            } else {
                GlassTextButton(wizard.leading.title, tag = "hosts.wizard.leading") { run(wizard.leading) }
            }
        },
        trailing = {
            val button = wizard.keyboard
            if (route == null && keyboardUp && button != null) ProminentCapsule(button) { run(button) }
        },
        bottomBar = if (route == null && !keyboardUp) ({ ActionBar(wizard, ::run) }) else null,
        page = moreOptions,
    ) {
        if (route != null) {
            RouteFieldsSections(
                "moreOptions", route.second, wizard.fills,
                onSet = { field, value -> AppState.send("onboarding.setRoute", JSONObject().put("field", field).put("value", value)) },
                onFindLocal = { AppState.send("onboarding.findLocal") },
                onChoosePeer = { AppState.send("onboarding.choosePeer") },
                onAddNetwork = { addingNetwork = true },
            )
        } else {
            StepIndicator(wizard.steps)
            wizard.connect?.let { connect ->
                ConnectSections(
                    connect, wizard, attempt, password, onPassword = { password = it }, run = ::run,
                    onMoreOptions = {
                        focus.clearFocus()
                        moreOptions = true
                    },
                    onReplaceKey = { replacingKey = true },
                )
            }
            wizard.trust?.let { TrustSections(it) }
            wizard.servers?.let { ServersSections(it) { link -> guide = link } }
        }
    }
    LocalNetworkSheetView()
    OverlayPeerPickerSheetView()
    if (addingNetwork) {
        AddOverlayNetworkSheet(onDismiss = { addingNetwork = false }) { network ->
            AppState.send("onboarding.setRoute", JSONObject().put("field", "network").put("value", network))
        }
    }
    guide?.let { link -> SetupGuideSheet(connected = true, backend = link.backend, platform = link.platform) { guide = null } }
    wizard.alert?.let { alert ->
        IosAlert(alert.title, alert.message, listOf(AlertButton(alert.button, cancel = true)), onDismiss = { AppState.send("onboarding.dismissAlert") })
    }
    val confirmation = wizard.connect?.auth?.keyProblem?.confirmation
    if (replacingKey && confirmation != null) {
        IosConfirmation(
            confirmation.title, confirmation.message, confirmation.button,
            onConfirm = { AppState.send("onboarding.replaceKey") }, onDismiss = { replacingKey = false },
        )
    }
}

/** Where the wizard is: three bars, the tint up to the current step, and their captions. */
@Composable
private fun StepIndicator(steps: WizardSteps) {
    val ios = LocalIos.current
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 17.dp, bottom = 21.dp)
            .semantics(mergeDescendants = true) { contentDescription = steps.label }.testTag("hosts.wizard.steps"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        steps.titles.forEachIndexed { index, title ->
            val current = index == steps.current
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(if (index <= steps.current) ios.accent else ios.quaternaryLabel))
                Text(
                    title, style = IosType.caption, fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (current) ios.label else ios.secondaryLabel,
                )
            }
        }
    }
}

/** The bottom bar: the step's prominent action, and a plain one under it. */
@Composable
private fun ActionBar(wizard: NewHostWizard, run: (WizardButton) -> Unit) {
    val ios = LocalIos.current
    Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val primary = wizard.primary
        IosProminentButton(
            primary.title, enabled = primary.enabled, busy = primary.busy, spinnerFirst = true, weight = FontWeight.Normal,
            tag = "hosts.wizard.primary",
        ) { run(primary) }
        wizard.secondary?.let { secondary ->
            Box(
                Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(CircleShape).clickable(enabled = secondary.enabled) { run(secondary) }
                    .testTag("hosts.wizard.secondary"),
                contentAlignment = Alignment.Center,
            ) { Text(secondary.title, style = IosType.body, color = if (secondary.enabled) ios.accent else ios.tertiaryLabel) }
        }
    }
}

/** The toolbar's prominent capsule: white words on the tint. */
@Composable
private fun ProminentCapsule(button: WizardButton, onClick: () -> Unit) {
    val ios = LocalIos.current
    Box(
        Modifier.height(44.dp).clip(CircleShape).background(if (button.enabled) ios.accent else ios.tertiaryFill)
            .clickable(enabled = button.enabled, onClick = onClick).testTag("hosts.wizard.keyboardAction").padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) { Text(button.title, style = IosType.body, color = if (button.enabled) Color.White else ios.tertiaryLabel) }
}

@Composable
private fun ConnectSections(
    connect: WizardConnect,
    wizard: NewHostWizard,
    attempt: Int,
    password: String,
    onPassword: (String) -> Unit,
    run: (WizardButton) -> Unit,
    onMoreOptions: () -> Unit,
    onReplaceKey: () -> Unit,
) {
    val ios = LocalIos.current
    val context = LocalContext.current
    val uri = LocalUriHandler.current
    val userFocus = remember { FocusRequester() }
    val passwordFocus = remember { FocusRequester() }
    var address by remember(wizard.fills) { mutableStateOf(connect.address.value) }
    var user by remember(wizard.fills) { mutableStateOf(connect.user.value) }
    var copiedKey by remember(attempt) { mutableStateOf(false) }
    var focusesPassword by remember { mutableStateOf(false) }
    val usesPassword = connect.auth.password != null
    fun connect() {
        if (wizard.primary.command == "connect" && wizard.primary.enabled) run(wizard.primary)
    }
    // A filled-in address waits for its user, as iOS focuses it.
    LaunchedEffect(Unit) { if (address.isNotEmpty() && user.isEmpty()) userFocus.requestFocus() }
    connect.failure?.let { failure ->
        val look = failure.look
        IosSection {
            row { LookFailureRow(look.copy(signInTitle = null, signInUrl = null), tag = "hosts.wizard.failure", attempt = attempt) }
            failure.copyDeviceKey?.let { copy ->
                buttonRow(
                    if (copiedKey) copy.copied else copy.title, tag = "hosts.wizard.failure.copyDeviceKey",
                    trailing = if (copiedKey) ({ Icon(Glyphs.Checkmark, null, Modifier.size(18.dp), tint = ios.accent) }) else null,
                ) {
                    copyText(context, "Heeler", copy.text)
                    copiedKey = true
                }
            }
            failure.switchToPassword?.let { title ->
                buttonRow(title, tag = "hosts.wizard.failure.switchToPassword") {
                    set("auth", "password")
                    focusesPassword = true
                }
            }
            if (look.signInTitle != null && look.signInUrl != null) {
                buttonRow(look.signInTitle, tag = "hosts.wizard.failure.signIn") { uri.openUri(look.signInUrl) }
            }
        }
    }
    IosSection(connect.header, connect.footer) {
        textFieldRow(
            address, { address = it; set("address", it) }, connect.address.placeholder, enabled = connect.enabled,
            tag = "hosts.wizard.address", keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next, onSubmit = { userFocus.requestFocus() },
            trailing = {
                Box(
                    Modifier.padding(start = 12.dp).size(30.dp).clip(CircleShape).clickable(role = Role.Button) { AppState.send("onboarding.findLocal") }
                        .semantics { contentDescription = connect.findLocal }.testTag("hosts.wizard.findLocal"),
                    contentAlignment = Alignment.Center,
                ) { Icon(Glyphs.Wifi, null, Modifier.size(24.dp), tint = ios.accent) }
            },
        )
        textFieldRow(
            user, { user = it; set("user", it) }, connect.user.placeholder, enabled = connect.enabled, tag = "hosts.wizard.user",
            focus = userFocus, imeAction = if (usesPassword) ImeAction.Next else ImeAction.Go,
            onSubmit = { if (usesPassword) passwordFocus.requestFocus() else connect() },
        )
        navigationRow(connect.moreOptions, tag = "hosts.wizard.moreOptions", onClick = onMoreOptions)
    }
    AuthenticationSection(
        connect.auth, "hosts.wizard", password, onPassword = { onPassword(it); set("password", it) }, onMethod = { set("auth", it) },
        onRetryKey = { AppState.send("onboarding.retryKey") }, onReplaceKey = onReplaceKey, enabled = connect.enabled,
        passwordFocus = passwordFocus, onPasswordSubmit = ::connect,
    )
    // Switch to Password picks the method and puts the cursor in its field once it shows.
    if (focusesPassword && usesPassword) {
        LaunchedEffect(Unit) {
            passwordFocus.requestFocus()
            focusesPassword = false
        }
    }
}

@Composable
private fun TrustSections(trust: WizardTrust) {
    val ios = LocalIos.current
    val context = LocalContext.current
    // The next key, a Jump Host's then the Host's, has its own command.
    var copied by remember(trust.fingerprint) { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().padding(start = 36.dp, end = 36.dp, top = 30.dp, bottom = 26.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Glyphs.LockShield, null, Modifier.size(46.dp), tint = ios.accent)
        Text(trust.title, style = IosType.title3, color = ios.label)
        Text(trust.message, style = IosType.subheadline, color = ios.secondaryLabel, textAlign = TextAlign.Center)
    }
    IosSection(trust.header, trust.footer) {
        row { IosRowFrame { FingerprintLine(trust.fingerprint) } }
        buttonRow(
            if (copied) trust.copied else trust.copy, icon = if (copied) Glyphs.Checkmark else Glyphs.DocOnDoc, tag = "hosts.wizard.copyCommand",
        ) {
            copyText(context, "Heeler", trust.command)
            copied = true
        }
    }
}

/** The fingerprint on one line in callout monospace, shrunk to fit down to half size: a wrapped one gains breaks that are not in it. */
@Composable
private fun FingerprintLine(fingerprint: String) {
    val style = IosType.callout.copy(fontFamily = FontFamily.Monospace, color = LocalIos.current.label)
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = constraints.maxWidth
        val scale = remember(fingerprint, width) {
            val natural = measurer.measure(fingerprint, style, maxLines = 1, softWrap = false).size.width
            if (natural <= width) 1f else (width.toFloat() / natural).coerceAtLeast(0.5f)
        }
        Text(
            fingerprint, style = style.copy(fontSize = style.fontSize * scale), maxLines = 1, softWrap = false,
            modifier = Modifier.testTag("hosts.wizard.fingerprint"),
        )
    }
}

@Composable
private fun ServersSections(servers: WizardServers, onGuide: (SetupGuideLink) -> Unit) {
    val ios = LocalIos.current
    var name by remember { mutableStateOf(servers.name?.value.orEmpty()) }
    IosSection(servers.header, servers.footer) {
        servers.empty?.let { (title, detail) ->
            row {
                IosRowFrame {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(title, style = IosType.body, color = ios.label)
                        Text(detail, style = IosType.subheadline, color = ios.secondaryLabel)
                    }
                }
            }
        }
        servers.rows.forEach { server -> row(separatorStart = 56.dp) { ServerCheckRow(server) } }
    }
    servers.setUpHeader?.let { header ->
        IosSection(header, servers.setUpFooter) {
            servers.setUp.forEach { missing ->
                row {
                    val guide = missing.guide
                    IosRowFrame(onClick = guide?.let { link -> { onGuide(link) } }, tag = "hosts.wizard.setUp.${guide?.backend}") {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(missing.title, style = IosType.body, color = ios.label)
                            missing.note?.let { Text(it, style = IosType.footnote, color = ios.secondaryLabel) }
                        }
                        guide?.let { Text(it.title, style = IosType.body, color = ios.accent, modifier = Modifier.padding(start = 12.dp)) }
                    }
                }
            }
        }
    }
    servers.name?.let { field ->
        IosSection(servers.nameHeader) {
            textFieldRow(name, { name = it; set("name", it) }, field.placeholder, tag = "hosts.wizard.name")
        }
    }
    servers.savedMachines?.let { saved ->
        IosSection(saved.header, saved.footer, modifier = Modifier.testTag("hosts.wizard.savedMachines")) {
            saved.rows.forEach { (title, subtitle) ->
                row {
                    IosRowFrame {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(title, style = IosType.body, color = ios.label)
                            Text(subtitle, style = IosType.subheadline, color = ios.secondaryLabel)
                        }
                    }
                }
            }
        }
    }
}

/** A Server the look found: its check, which a tap flips, unless it is on already. */
@Composable
private fun ServerCheckRow(server: FoundServerRow) {
    val ios = LocalIos.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp)
            .toggleable(server.checked, enabled = !server.alreadyOn, role = Role.Checkbox) {
                AppState.send("onboarding.toggle", JSONObject().put("kind", server.kind).put("name", server.name))
            }
            .testTag("hosts.wizard.server.${server.kind}.${server.name}").padding(horizontal = 20.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (server.checked) Glyphs.CheckmarkCircleFill else Glyphs.Circle, null, Modifier.size(24.dp),
            tint = if (server.checked && !server.alreadyOn) ios.accent else ios.tertiaryLabel,
        )
        Spacer(Modifier.width(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(server.title, style = IosType.body, color = if (server.alreadyOn) ios.secondaryLabel else ios.label)
            Text(server.subtitle, style = IosType.subheadline, color = ios.secondaryLabel)
        }
    }
}
