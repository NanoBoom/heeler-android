package dev.heeler.android.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import dev.heeler.android.core.FormAuth

/**
 * HostAuthenticationSection, as Edit Host and Add Host share it: the method,
 * then the line to register on the Host or the password field. Its controls
 * are tagged `[tag].auth`, `[tag].copyKey`, `[tag].retryKey`,
 * `[tag].replaceKey` and `[tag].password`; [onPasswordSubmit] makes the
 * keyboard's action Go.
 */
@Composable
fun AuthenticationSection(
    auth: FormAuth,
    tag: String,
    password: String,
    onPassword: (String) -> Unit,
    onMethod: (String) -> Unit,
    onRetryKey: () -> Unit,
    onReplaceKey: () -> Unit,
    enabled: Boolean = true,
    passwordFocus: FocusRequester? = null,
    onPasswordSubmit: (() -> Unit)? = null,
) {
    val ios = LocalIos.current
    val context = LocalContext.current
    var copied by remember(auth.method) { mutableStateOf(false) }
    IosSection(auth.header, auth.footer) {
        row {
            Box(Modifier.padding(horizontal = 20.dp, vertical = 14.dp)) {
                IosSegmented(auth.methods.map { it.id to it.title }, auth.method, enabled = enabled, tag = "$tag.auth", onSelect = onMethod)
            }
        }
        auth.key?.let { key ->
            row { Box(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) { KeyLineText(key.line) } }
            buttonRow(
                if (copied) key.copied else key.copy, icon = if (copied) Glyphs.Checkmark else Glyphs.DocOnDoc, tag = "$tag.copyKey",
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
                destructiveRow(problem.action, tag = "$tag.replaceKey", onClick = onReplaceKey)
            } else {
                buttonRow(problem.action, tag = "$tag.retryKey", onClick = onRetryKey)
            }
        }
        auth.password?.let { placeholder ->
            textFieldRow(
                password, onPassword, placeholder, enabled = enabled, tag = "$tag.password", keyboardType = KeyboardType.Password,
                focus = passwordFocus, imeAction = if (onPasswordSubmit != null) ImeAction.Go else ImeAction.Default, onSubmit = onPasswordSubmit,
            )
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
