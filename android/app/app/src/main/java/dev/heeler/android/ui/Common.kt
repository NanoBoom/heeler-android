package dev.heeler.android.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.heeler.android.core.AgentStatus
import dev.heeler.android.core.AppState
import dev.heeler.android.core.BridgeException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

@Composable
fun HeelerTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme(),
        content = content,
    )
}

/** iOS's server names (HostServerKind). */
fun serverLabel(kind: String) = when (kind) {
    "tmux" -> "Tmux"
    "herdrTUI" -> "Herdr TUI"
    "herdrCore" -> "Herdr Core"
    "rex" -> "Rex"
    "unconfirmed" -> "No servers on"
    else -> kind
}

/** iOS's status wording (ConsoleAgent); unknown shows nothing. */
fun AgentStatus.label(): String? = when (this) {
    AgentStatus.IDLE -> "Idle"
    AgentStatus.WORKING -> "Working"
    AgentStatus.BLOCKED -> "Blocked"
    AgentStatus.DONE -> "Done"
    AgentStatus.ERROR -> "Error"
    AgentStatus.UNKNOWN -> null
}

/** AgentStatusPalette: Catppuccin Latte in light mode, Mocha in dark. */
@Composable
fun AgentStatus.color(): Color {
    val dark = isSystemInDarkTheme()
    return when (this) {
        AgentStatus.BLOCKED, AgentStatus.ERROR -> if (dark) Color(0xFFF38BA8) else Color(0xFFD20F39)
        AgentStatus.DONE -> if (dark) Color(0xFFA6E3A1) else Color(0xFF40A02B)
        AgentStatus.WORKING -> if (dark) Color(0xFFF9E2AF) else Color(0xFFDF8E1D)
        else -> if (dark) Color(0xFF7F849C) else Color(0xFF6C6F85)
    }
}

/** A ring in the status color: closed for blocked, error and done, a hairline when idle. */
@Composable
fun StatusRing(status: AgentStatus, size: Dp = 14.dp) {
    val color = status.color()
    val strong = status == AgentStatus.BLOCKED || status == AgentStatus.ERROR || status == AgentStatus.DONE ||
        status == AgentStatus.WORKING
    Box(
        Modifier
            .size(size)
            .border(if (strong) 3.dp else 1.dp, color, CircleShape)
            .padding(4.dp)
            .background(if (status == AgentStatus.WORKING) color else Color.Transparent, CircleShape)
    )
}

@Composable
fun StatusBadge(status: AgentStatus) {
    val label = status.label() ?: return
    val color = status.color()
    Text(
        label,
        style = MaterialTheme.typography.labelSmall,
        color = color,
        modifier = Modifier
            .background(color.copy(alpha = 0.15f), CircleShape)
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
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
            Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
            if (text != null) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            Spacer(Modifier.height(16.dp))
            actions()
        }
    }
}
