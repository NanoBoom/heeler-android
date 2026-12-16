package dev.heeler.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import dev.heeler.android.core.AppState
import dev.heeler.android.core.Auth
import dev.heeler.android.core.BridgeException
import dev.heeler.android.core.CoreState
import dev.heeler.android.core.FoundServer
import dev.heeler.android.core.HostState
import dev.heeler.android.core.Onboarding
import dev.heeler.android.core.OnboardingStep
import dev.heeler.android.core.Tone
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

private val devicePublicKey: String
    get() = (AppState.core.value as? CoreState.Ready)?.devicePublicKey.orEmpty()

/** The form's values; port stays text so a half-typed number is fine. */
private class HostFields(
    address: String = "", port: String = "22", username: String = "", auth: Auth = Auth.DEVICE_KEY, name: String = "",
    network: String? = null,
) {
    var address by mutableStateOf(address)
    var port by mutableStateOf(port)
    var username by mutableStateOf(username)
    var auth by mutableStateOf(auth)
    var password by mutableStateOf("")
    var name by mutableStateOf(name)
    /** The route's Overlay Network; null for Direct. */
    var network by mutableStateOf(network)
    val portNumber get() = port.toIntOrNull()?.takeIf { it in 1..65535 }

    /** HostDraft.canSave: an address, a valid port, a user, and a password for a new password login. */
    fun canSave(passwordRequired: Boolean) =
        address.isNotBlank() && portNumber != null && username.isNotBlank() &&
            !(passwordRequired && auth == Auth.PASSWORD && password.isEmpty())
}

@Composable
private fun ColumnScope.ConnectFields(fields: HostFields, enabled: Boolean, passwordLabel: String) {
    OutlinedTextField(
        fields.address, { fields.address = it.trim() }, label = { Text("Address") }, singleLine = true,
        enabled = enabled, modifier = Modifier.fillMaxWidth().testTag("field-address"),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
    )
    OutlinedTextField(
        fields.port, { fields.port = it.filter(Char::isDigit) }, label = { Text("Port") }, singleLine = true,
        enabled = enabled, modifier = Modifier.fillMaxWidth().testTag("field-port"),
        isError = fields.portNumber == null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
    NetworkPicker(fields.network, enabled) { fields.network = it }
    OutlinedTextField(
        fields.username, { fields.username = it.trim() }, label = { Text("User") }, singleLine = true,
        enabled = enabled, modifier = Modifier.fillMaxWidth().testTag("field-user"),
    )
    Spacer(Modifier.height(8.dp))
    Text("Authentication", style = MaterialTheme.typography.labelLarge)
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        listOf(Auth.DEVICE_KEY to "Device Key", Auth.PASSWORD to "Password").forEachIndexed { index, (auth, title) ->
            SegmentedButton(
                selected = fields.auth == auth, onClick = { fields.auth = auth }, enabled = enabled,
                shape = SegmentedButtonDefaults.itemShape(index, 2),
            ) { Text(title) }
        }
    }
    when (fields.auth) {
        Auth.DEVICE_KEY -> DeviceKeyLine(
            "Add this line to ~/.ssh/authorized_keys on the Host. The private key never leaves this device."
        )
        Auth.PASSWORD -> OutlinedTextField(
            fields.password, { fields.password = it }, label = { Text(passwordLabel) }, singleLine = true,
            enabled = enabled, modifier = Modifier.fillMaxWidth().testTag("field-password"),
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        )
    }
}

@Composable
private fun DeviceKeyLine(footer: String) {
    val key = devicePublicKey
    val (copied, copy) = rememberCopyAction(key)
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        SelectionContainer {
            Text(key, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp))
        }
    }
    OutlinedButton(onClick = copy) { Text(if (copied) "Copied" else "Copy authorized_keys Line") }
    Text(footer, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FormScaffold(
    title: String,
    snackbar: SnackbarHostState,
    navigation: @Composable () -> Unit,
    actions: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    val ios = LocalIos.current
    Scaffold(
        containerColor = ios.groupedBackground,
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(title, style = IosType.headline, color = ios.label, maxLines = 1) },
                navigationIcon = navigation, actions = { actions() },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                    containerColor = ios.groupedBackground, navigationIconContentColor = ios.accent, actionIconContentColor = ios.accent,
                ),
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
    }
}

// Add Host (NewHostWizardView): Connect, Trust, Servers.

@Composable
fun AddHostScreen(onClose: () -> Unit, prefill: HostPrefill? = null) {
    val onboarding by AppState.onboarding.collectAsState()
    val fields = remember {
        prefill?.let { HostFields(address = it.address, name = it.name, network = it.networkId) } ?: HostFields()
    }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var started by remember { mutableStateOf(false) }
    var trusted by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    val step = if (started) onboarding?.step ?: OnboardingStep.CONNECTING else OnboardingStep.IDLE

    DisposableEffect(Unit) {
        onDispose { if (!saved) AppState.send("onboarding.cancel") }
    }

    fun connect() {
        val args = JSONObject()
            .put("address", fields.address)
            .put("username", fields.username)
            .put("port", fields.portNumber ?: 22)
            .put("auth", fields.auth.wire)
        if (fields.auth == Auth.PASSWORD) args.put("password", fields.password)
        fields.network?.let { args.put("overlayNetworkId", it) }
        if (fields.name.isNotBlank()) args.put("name", fields.name.trim())
        AppState.clearOnboarding()
        started = true
        trusted = false
        scope.command(snackbar, "onboarding.start", args)
    }

    FormScaffold(
        "New Host", snackbar,
        navigation = { IconButton(onClick = onClose) { Icon(Icons.Default.Close, contentDescription = "Cancel") } },
    ) {
        StepIndicator(step)
        when (step) {
            OnboardingStep.TRUST -> TrustStep(onboarding!!, onAnswer = { accept ->
                if (accept) {
                    trusted = true
                    scope.command(snackbar, "onboarding.trust", JSONObject().put("accept", true))
                } else {
                    scope.command(snackbar, "onboarding.trust", JSONObject().put("accept", false)) { onClose() }
                }
            })
            OnboardingStep.SERVERS -> ServersStep(onboarding!!, onFinish = { servers, name ->
                scope.launch {
                    try {
                        val result = AppState.request("onboarding.finish", JSONObject().put("servers", servers))
                        saved = true
                        if (name.isNotBlank()) {
                            AppState.request("host.update", JSONObject().put("hostId", result.getString("hostId")).put("name", name))
                        }
                        onClose()
                    } catch (error: BridgeException) {
                        snackbar.showSnackbar("Could Not Finish: ${error.message}")
                    }
                }
            }, onScanAgain = ::connect)
            OnboardingStep.SAVED -> {
                saved = true
                LaunchedEffect(Unit) { onClose() }
            }
            else -> {
                val busy = step == OnboardingStep.CONNECTING
                if (step == OnboardingStep.FAILED) onboarding?.failure?.let { failure ->
                    FailureCard(failure.summary, failure.message, fields)
                    failure.signInURL?.let { SignInLinkButton(it) }
                }
                if (step == OnboardingStep.DECLINED) {
                    Text("The Host's key was not trusted, so nothing was saved.", color = MaterialTheme.colorScheme.error)
                }
                ConnectFields(fields, enabled = !busy, passwordLabel = "Password")
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = ::connect,
                    enabled = !busy && fields.canSave(passwordRequired = true),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (busy) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(if (trusted) "Looking for servers…" else "Connecting…")
                    } else {
                        Text(if (step == OnboardingStep.FAILED) "Try Again" else "Connect")
                    }
                }
            }
        }
    }
}

@Composable
private fun StepIndicator(step: OnboardingStep) {
    val current = when (step) {
        OnboardingStep.TRUST -> 1
        OnboardingStep.SERVERS, OnboardingStep.SAVED -> 2
        else -> 0
    }
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        listOf("Connect", "Trust", "Servers").forEachIndexed { index, title ->
            Text(
                "${index + 1}. $title",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (index == current) FontWeight.Bold else FontWeight.Normal,
                color = if (index == current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun FailureCard(summary: String, message: String, fields: HostFields) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                Spacer(Modifier.width(8.dp))
                Text(summary, style = MaterialTheme.typography.titleSmall)
            }
            if (message.isNotEmpty() && message != summary) Text(message, style = MaterialTheme.typography.bodySmall)
            if (fields.auth == Auth.DEVICE_KEY) {
                val (copied, copy) = rememberCopyAction(devicePublicKey)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = copy) { Text(if (copied) "Copied" else "Copy Device Key") }
                    TextButton(onClick = { fields.auth = Auth.PASSWORD }) { Text("Switch to Password") }
                }
            }
        }
    }
}

@Composable
private fun TrustStep(onboarding: Onboarding, onAnswer: (Boolean) -> Unit) {
    val fingerprint = onboarding.fingerprint ?: return
    val (copied, copy) = rememberCopyAction(fingerprint.printCommand)
    Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(32.dp), tint = MaterialTheme.colorScheme.primary)
    Text("Trust this Host?", style = MaterialTheme.typography.headlineSmall)
    Text("First connection to ${fingerprint.host}:${fingerprint.port}. Verify the fingerprint matches the Host's key before trusting.")
    Text("Key Fingerprint", style = MaterialTheme.typography.labelLarge)
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        SelectionContainer {
            Text(fingerprint.display, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(12.dp))
        }
    }
    OutlinedButton(onClick = copy) { Text(if (copied) "Copied" else "Copy the Command That Prints It") }
    Text(
        "Run the command on the Host and compare what it prints with this fingerprint.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(8.dp))
    Button(onClick = { onAnswer(true) }, modifier = Modifier.fillMaxWidth()) { Text("Trust and Continue") }
    TextButton(onClick = { onAnswer(false) }, modifier = Modifier.fillMaxWidth()) { Text("Don't Trust") }
}

private fun FoundServer.key() = "$kind/$name"

@Composable
private fun ServersStep(onboarding: Onboarding, onFinish: (JSONArray, String) -> Unit, onScanAgain: () -> Unit) {
    val checked = remember { mutableStateMapOf<String, Boolean>() }
    var name by remember { mutableStateOf("") }
    var finishing by remember { mutableStateOf(false) }
    val servers = onboarding.servers
    LaunchedEffect(servers) { servers.forEach { checked.putIfAbsent(it.key(), it.checked) } }
    Text("Servers on ${onboarding.address.orEmpty()}", style = MaterialTheme.typography.titleMedium)
    if (servers.isEmpty()) {
        Text("No servers found yet", style = MaterialTheme.typography.titleSmall)
        Text("Heeler looked for Herdr, Tmux and Rex.")
        Text(
            "Install or start a server (Herdr, Tmux, or Rex) on the Host, then scan again.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(onClick = onScanAgain) { Text("Scan Again") }
    }
    servers.forEach { server ->
        val on = checked[server.key()] ?: server.checked
        ListItem(
            headlineContent = { Text(serverLabel(server.kind) + if (server.name.isNotEmpty()) " · ${server.name}" else "") },
            supportingContent = {
                Text(
                    when {
                        server.alreadyOn -> "Already on"
                        else -> listOfNotNull(if (server.running) "Running" else "Not running", server.version).joinToString(" · ")
                    }
                )
            },
            trailingContent = { Checkbox(on, onCheckedChange = { checked[server.key()] = it }) },
        )
    }
    if (servers.isNotEmpty()) {
        Text(
            "Servers are Herdr, Tmux, or Rex instances on this machine. Checked servers bring their Agents into Heeler; the rest stay switched off.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    OutlinedTextField(name, { name = it }, label = { Text("Name (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("field-name"))
    val chosen = servers.filter { checked[it.key()] ?: it.checked }
    Button(
        onClick = {
            finishing = true
            onFinish(JSONArray(chosen.map { JSONObject().put("kind", it.kind).put("name", it.name) }), name)
        },
        enabled = !finishing,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            when (chosen.size) {
                0 -> "Add Host Without Servers"
                1 -> "Add Host with 1 Server"
                else -> "Add Host with ${chosen.size} Servers"
            }
        )
    }
}

// Host detail (HostMachineDetailView): status, the key prompt, retry, remove.

@Composable
fun HostDetailScreen(hostId: String, nav: NavHostController, onBack: () -> Unit, opensHelper: Boolean = false) {
    val machines by AppState.machines.collectAsState()
    val machine = machines.firstOrNull { m -> m.records.any { it.hostId == hostId } }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var confirmRemove by remember { mutableStateOf(false) }
    var confirmKey by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    if (machine == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val host = machine.primary
    FormScaffold(
        machine.title, snackbar,
        navigation = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
        actions = { TextButton(onClick = { nav.navigate(Routes.editHost(host.hostId)) }) { Text("Edit") } },
    ) {
        Text(machine.group.title, style = MaterialTheme.typography.titleLarge)
        host.networkName?.let { Text("Route: ${host.address} · $it", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        machine.subtitle?.let { Text(it, color = if (machine.isProblem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant) }
        Text("Servers", style = MaterialTheme.typography.labelLarge)
        machine.servers.forEach { server ->
            val record = machine.records.firstOrNull { it.hostId == server.hostId }
            Text("• " + server.label + (record?.status?.message?.let { " · $it" } ?: ""))
        }
        HostHelperSection(hostId, opensHelper)
        machine.keyIssue?.let { issue ->
            val command = "ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub"
            val (copied, copy) = rememberCopyAction(command)
            Spacer(Modifier.height(8.dp))
            Text(if (issue.known == null) "The host key is not trusted" else "The host key changed", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
            Text("New key", style = MaterialTheme.typography.labelLarge)
            SelectionContainer { Text(issue.presented, fontFamily = FontFamily.Monospace) }
            issue.known?.let {
                Text("Trusted key", style = MaterialTheme.typography.labelLarge)
                SelectionContainer { Text(it, fontFamily = FontFamily.Monospace) }
            }
            Text("On the Host, run")
            Text(command, fontFamily = FontFamily.Monospace)
            OutlinedButton(onClick = copy) { Text(if (copied) "Copied" else "Copy Command") }
            Button(
                onClick = { confirmKey = true },
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
            ) { Text("Trust New Host Key") }
            Text(
                "Trust the new key only if this prints the same fingerprint.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(8.dp))
        val stopped = machine.servers.filter { it.tone != Tone.CONNECTED }
        if (stopped.isNotEmpty()) {
            Button(onClick = {
                stopped.forEach { scope.command(snackbar, "host.retry", JSONObject().put("hostId", it.hostId)) }
            }) { Text("Retry Now") }
        }
        if (host.auth == Auth.DEVICE_KEY) {
            val (copied, copy) = rememberCopyAction(devicePublicKey)
            OutlinedButton(onClick = copy) { Text(if (copied) "Copied" else "Copy Device Key") }
        }
        Spacer(Modifier.height(16.dp))
        OutlinedButton(
            onClick = { confirmRemove = true },
            enabled = !removing,
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
        ) { Text(if (removing) "Removing…" else "Remove Host") }
    }
    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("Remove ${machine.title}?") },
            text = {
                Text("This permanently deletes the Host configuration, its trusted host key, and any saved password. This cannot be undone.")
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmRemove = false
                    removing = true
                    scope.launch {
                        try {
                            AppState.request("host.remove", JSONObject().put("hostId", host.hostId))
                            onBack()
                        } catch (error: BridgeException) {
                            removing = false
                            snackbar.showSnackbar("Could Not Remove Host: ${error.message}")
                        }
                    }
                }) { Text("Remove Host", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Cancel") } },
        )
    }
    if (confirmKey) {
        val issue = machine.keyIssue
        AlertDialog(
            onDismissRequest = { confirmKey = false },
            title = { Text(if (issue?.known == null) "Trust this Host?" else "Replace the trusted Host key?") },
            text = {
                Text(
                    if (issue?.known == null) {
                        "First connection to ${host.address}:${host.port}.\n\nKey fingerprint:\n${issue?.presented}\n\nVerify it matches the Host's key before trusting."
                    } else {
                        "Compare the new key with what the command prints on the Host first. A changed key can indicate a reinstalled Host or an attack."
                    }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmKey = false
                    scope.command(snackbar, "host.trustNewKey", JSONObject().put("hostId", host.hostId))
                }) { Text(if (issue?.known == null) "Trust" else "Trust New Key", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmKey = false }) { Text(if (issue?.known == null) "Don't Trust" else "Cancel") } },
        )
    }
}

// Edit Host (HostFormView).

@Composable
fun EditHostScreen(hostId: String, onClose: () -> Unit) {
    val host = remember { AppState.hosts.value.firstOrNull { it.hostId == hostId } }
    if (host == null) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    val fields = remember { HostFields(host.address, host.port.toString(), host.username, host.auth, host.name, host.overlayNetworkId) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    FormScaffold(
        "Edit Host", snackbar,
        navigation = { TextButton(onClick = onClose) { Text("Cancel") } },
        actions = {
            TextButton(
                enabled = !saving && fields.canSave(passwordRequired = false),
                onClick = {
                    saving = true
                    val args = JSONObject()
                        .put("hostId", hostId)
                        .put("name", fields.name.trim())
                        .put("address", fields.address)
                        .put("port", fields.portNumber ?: 22)
                        .put("username", fields.username)
                        .put("auth", fields.auth.wire)
                        .put("overlayNetworkId", fields.network.orEmpty())
                    if (fields.auth == Auth.PASSWORD && fields.password.isNotEmpty()) args.put("password", fields.password)
                    scope.launch {
                        try {
                            AppState.request("host.update", args)
                            onClose()
                        } catch (error: BridgeException) {
                            saving = false
                            snackbar.showSnackbar("Could not save the Host: ${error.message}")
                        }
                    }
                },
            ) { Text("Save") }
        },
    ) {
        OutlinedTextField(fields.name, { fields.name = it }, label = { Text("Name (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("field-name"))
        ConnectFields(fields, enabled = !saving, passwordLabel = "Password (blank keeps current)")
    }
}

// Device key (SSHIdentitySettingsView).

@Composable
fun DeviceKeyScreen(onBack: () -> Unit) {
    val snackbar = remember { SnackbarHostState() }
    FormScaffold(
        "Device Key", snackbar,
        navigation = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
    ) {
        DeviceKeyLine(
            "The private key never leaves this device. Add this line to ~/.ssh/authorized_keys on Linux/macOS, " +
                "or C:\\ProgramData\\ssh\\administrators_authorized_keys for an administrator account on Windows."
        )
    }
}
