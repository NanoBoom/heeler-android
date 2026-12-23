package dev.heeler.android.ui

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.heeler.android.core.AppState
import dev.heeler.android.core.BridgeException
import dev.heeler.android.core.Overlays
import kotlinx.coroutines.launch
import org.json.JSONObject

// MARK: Add and Edit

@Composable
fun OverlayNetworkForm(networkId: String?, onClose: () -> Unit, onAdded: (String) -> Unit) {
    val ios = LocalIos.current
    val existing = remember { Overlays.networks.value.firstOrNull { it.networkId == networkId } }
    if (networkId != null && existing == null) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    var name by remember { mutableStateOf(existing?.name.orEmpty()) }
    var hostname by remember { mutableStateOf(existing?.hostname ?: "heeler") }
    var controlURL by remember { mutableStateOf(existing?.controlURL.orEmpty()) }
    var authKey by remember { mutableStateOf("") }
    var advanced by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val serverValid = isControlURL(controlURL)
    val canSave = hostname.isNotBlank() && serverValid && !saving

    fun save() {
        saving = true
        val args = JSONObject().put("name", name).put("hostname", hostname).put("controlURL", controlURL.trim())
        if (authKey.isNotBlank()) args.put("authKey", authKey.trim())
        scope.launch {
            try {
                if (existing == null) {
                    onAdded(AppState.request("overlay.add", args).getString("networkId"))
                } else {
                    AppState.request("overlay.update", args.put("networkId", existing.networkId))
                    onClose()
                }
            } catch (error: BridgeException) {
                saving = false
                failure = error.message
            }
        }
    }

    if (advanced) {
        GroupedScreen("Advanced", snackbar, navigation = { BackButton { advanced = false } }) {
            Section(
                header = "Coordination Server",
                footer = if (serverValid) "Leave blank for a Tailscale account. Enter an https URL to use your own Headscale server."
                else "Enter an https URL, such as https://headscale.example.com.",
                footerColor = if (serverValid) null else ios.errorInk,
            ) {
                FormField("Coordination server", controlURL, { controlURL = it }, placeholder = "Tailscale", keyboard = KeyboardType.Uri, tag = "field-control-url")
            }
            Section(header = "Auth Key", footer = "Signs this device in without the browser. Heeler keeps it in its encrypted store.") {
                FormField(
                    "Auth key", authKey, { authKey = it },
                    placeholder = if (existing?.hasAuthKey == true) "Blank keeps current" else "None",
                    secret = true, tag = "field-auth-key",
                )
            }
        }
        return
    }

    val title = if (existing == null) "Add Network" else "Edit Network"
    GroupedScreen(
        title, snackbar,
        navigation = { TextButton(onClick = onClose) { Text("Cancel") } },
        actions = { if (existing != null) TextButton(onClick = ::save, enabled = canSave) { Text("Save", fontWeight = FontWeight.SemiBold) } },
        bottomBar = if (existing != null) null else {
            {
                Button(
                    onClick = ::save, enabled = canSave, shape = CircleShape,
                    modifier = Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 20.dp, vertical = 12.dp)
                        .height(50.dp).testTag("overlay-add"),
                ) {
                    Text(if (authKey.isBlank()) "Continue to Sign In" else "Add and Connect", style = IosType.headline)
                }
            }
        },
    ) {
        Section(footer = "How this device appears in your tailnet.") {
            if (existing != null) {
                CardRow(trailing = { Text("Tailscale", style = IosType.body, color = ios.secondaryLabel) }) {
                    Text("Type", style = IosType.body, color = ios.label)
                }
                RowSeparator(start = 16.dp)
            }
            FormField("Name", name, { name = it }, placeholder = "Optional", tag = "field-network-name")
            RowSeparator(start = 16.dp)
            FormField("Device name", hostname, { hostname = it }, placeholder = "heeler", tag = "field-device-name")
        }
        Section(
            footer = if (serverValid) null else "The coordination server must be an https URL. Fix it in Advanced.",
            footerColor = ios.errorInk,
        ) {
            val summary = listOfNotNull(
                controlURL.trim().takeIf { it.isNotEmpty() }?.let { if (serverValid) Uri.parse(it).host else "Invalid server" },
                when {
                    authKey.isNotBlank() -> "Auth key"
                    existing?.hasAuthKey == true -> "Auth key saved"
                    else -> null
                },
            ).joinToString(", ").ifEmpty { "Optional" }
            CardRow(
                onClick = { advanced = true }, modifier = Modifier.testTag("overlay-advanced"),
                trailing = {
                    Text(summary, style = IosType.body, color = ios.secondaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Chevron()
                },
            ) { Text("Advanced", style = IosType.body, color = ios.label) }
        }
        existing?.nodeId?.let { nodeId ->
            Section(header = "This Device", footer = "Support and admin tools may ask for it.") { CopyRow("Node ID", nodeId) }
        }
    }
    failure?.let { message ->
        AlertDialog(
            onDismissRequest = { failure = null },
            title = { Text("Could not save the network") },
            text = { Text(message.ifEmpty { "The network or its secret could not be saved." }) },
            confirmButton = { TextButton(onClick = { failure = null }) { Text("OK") } },
        )
    }
}

/** A blank server is Tailscale's own; otherwise an http(s) URL with a host. */
private fun isControlURL(text: String): Boolean {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return true
    val url = Uri.parse(trimmed)
    return url.scheme?.lowercase() in setOf("https", "http") && !url.host.isNullOrEmpty()
}

/** A form row: its title on the left, the field trailing, as FORM's fields. */
@Composable
private fun FormField(
    title: String, value: String, onValue: (String) -> Unit, placeholder: String,
    keyboard: KeyboardType = KeyboardType.Text, secret: Boolean = false, tag: String,
) {
    val ios = LocalIos.current
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = IosType.body, color = ios.label)
        Spacer(Modifier.width(16.dp))
        BasicTextField(
            value, onValue, singleLine = true,
            textStyle = IosType.body.copy(
                color = ios.label, textAlign = TextAlign.End,
                fontFamily = if (secret) FontFamily.Monospace else FontFamily.Default,
            ),
            cursorBrush = SolidColor(ios.accent),
            keyboardOptions = KeyboardOptions(
                keyboardType = if (secret) KeyboardType.Password else keyboard, autoCorrectEnabled = false,
                capitalization = KeyboardCapitalization.None,
            ),
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            modifier = Modifier.weight(1f).testTag(tag),
            decorationBox = { field ->
                Box(contentAlignment = Alignment.CenterEnd) {
                    if (value.isEmpty()) Text(placeholder, style = IosType.body, color = ios.tertiaryLabel, maxLines = 1)
                    field()
                }
            },
        )
    }
}

/** OverlayCopyableRow: a title, a monospaced value, and a copy glyph that turns into a check. */
@Composable
private fun CopyRow(title: String, value: String) {
    val ios = LocalIos.current
    val (copied, copy) = rememberCopyAction(value)
    CardRow(
        onClick = copy,
        trailing = {
            Icon(
                if (copied) Glyphs.Checkmark else Glyphs.DocOnDoc, "Copy $title",
                Modifier.size(18.dp), tint = if (copied) ios.green else ios.accent,
            )
        },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = IosType.body, color = ios.label)
            Spacer(Modifier.width(12.dp))
            Text(
                value, style = IosType.body, fontFamily = FontFamily.Monospace, color = ios.secondaryLabel,
                maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End, modifier = Modifier.weight(1f).padding(end = 8.dp),
            )
        }
    }
}
