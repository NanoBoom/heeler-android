package dev.heeler.android.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.heeler.android.R
import dev.heeler.android.core.AgentStatus
import dev.heeler.android.core.AppState
import dev.heeler.android.core.BridgeException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

/** iOS's server names (HostServerKind). */
@Composable
fun serverLabel(kind: String): String = when (kind) {
    "tmux" -> "Tmux"
    "herdrTUI" -> "Herdr TUI"
    "herdrCore" -> "Herdr Core"
    "rex" -> "Rex"
    "unconfirmed" -> stringResource(R.string.server_no_servers_on)
    else -> kind
}

/** iOS's status wording (ConsoleAgent); unknown shows nothing. */
@StringRes
fun AgentStatus.labelRes(): Int? = when (this) {
    AgentStatus.IDLE -> R.string.agent_status_idle
    AgentStatus.WORKING -> R.string.agent_status_working
    AgentStatus.BLOCKED -> R.string.agent_status_blocked
    AgentStatus.DONE -> R.string.agent_status_done
    AgentStatus.ERROR -> R.string.agent_status_error
    AgentStatus.UNKNOWN -> null
}

fun copyText(context: Context, label: String, text: String) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, text))
}

/** A copy action whose title reads "Copied" for a moment after it ran. */
@Composable
fun rememberCopyAction(text: String): Pair<Boolean, () -> Unit> {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }
    return copied to {
        copyText(context, "Heeler", text)
        copied = true
    }
}

/** Runs [cmd], hands its result to [done], and shows a failure as a snackbar. */
fun CoroutineScope.command(
    snackbar: SnackbarHostState,
    cmd: String,
    args: JSONObject = JSONObject(),
    done: (JSONObject) -> Unit = {},
) = launch {
    try {
        done(AppState.request(cmd, args))
    } catch (error: BridgeException) {
        snackbar.showSnackbar(error.message)
    }
}

/** iOS's ContentUnavailableView: a title, a line of text and optional actions, centred. */
@Composable
fun EmptyState(title: String, text: String?, modifier: Modifier = Modifier, actions: @Composable () -> Unit = {}) {
    Box(modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.widthIn(max = 420.dp)) {
            Text(title, style = IosType.title2, color = LocalIos.current.label, textAlign = TextAlign.Center)
            if (text != null) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text,
                    style = IosType.subheadline,
                    color = LocalIos.current.secondaryLabel,
                    textAlign = TextAlign.Center,
                )
            }
            Spacer(Modifier.height(16.dp))
            actions()
        }
    }
}
