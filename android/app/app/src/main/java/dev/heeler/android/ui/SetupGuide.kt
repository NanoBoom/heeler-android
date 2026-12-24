package dev.heeler.android.ui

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.heeler.android.core.AppState
import dev.heeler.android.core.BridgeException
import dev.heeler.android.core.SetupGuide
import dev.heeler.android.core.SetupGuideStep
import org.json.JSONObject

/**
 * The Setup Guide (HostSetupGuideView) as a sheet: a backend and a platform,
 * then the steps for them, SSH working already (Host detail's missing
 * Servers and Add Host's Set One Up).
 */
@Composable
fun SetupGuideSheet(backend: String, platform: String, onClose: () -> Unit) {
    var guide by remember { mutableStateOf<SetupGuide?>(null) }
    var backendChoice by remember { mutableStateOf(backend) }
    var platformChoice by remember { mutableStateOf(platform) }
    LaunchedEffect(Unit) {
        guide = try {
            SetupGuide.parse(AppState.request("host.setupGuide", JSONObject()))
        } catch (_: BridgeException) {
            null
        }
    }
    val loaded = guide ?: return
    val page = loaded.page(backendChoice, platformChoice) ?: return
    val ios = LocalIos.current
    val uri = LocalUriHandler.current
    IosSheet(
        page.title, onClose,
        leading = { GlassTextButton(loaded.done, tag = "setupGuide.done", onClick = onClose) },
    ) {
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            IosSegmented(loaded.backends.map { it.id to it.title }, backendChoice, tag = "setupGuide.backendPicker") { backendChoice = it }
            IosSegmented(loaded.platforms.map { it.id to it.title }, platformChoice, tag = "setupGuide.platformPicker") { platformChoice = it }
        }
        Text(
            loaded.footer, style = IosType.footnote, color = ios.secondaryLabel,
            modifier = Modifier.padding(start = 36.dp, end = 36.dp, top = 7.dp, bottom = 9.dp),
        )
        IosSection {
            if (page.unsupportedTitle != null) {
                row {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp)) {
                        Icon(Glyphs.InfoCircle, null, Modifier.size(22.dp), tint = ios.accent)
                        Spacer(Modifier.width(14.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(page.unsupportedTitle, style = IosType.headline, color = ios.label)
                            page.unsupportedDetail?.let { Text(it, style = IosType.subheadline, color = ios.secondaryLabel) }
                        }
                    }
                }
            }
            page.connected?.let { line ->
                row(separatorStart = 58.dp) {
                    IosRowFrame {
                        Icon(Glyphs.CheckmarkCircleFill, null, Modifier.size(22.dp), tint = ios.green)
                        Spacer(Modifier.width(16.dp))
                        Text(line, style = IosType.subheadline, color = ios.secondaryLabel)
                    }
                }
            }
            page.steps.forEach { step -> row(separatorStart = 58.dp) { StepRow(step) { uri.openUri(it) } } }
        }
        if (loaded.fullGuideTitle != null && loaded.fullGuideUrl != null) {
            IosSection {
                row(separatorStart = 58.dp) {
                    IosRowFrame(onClick = { uri.openUri(loaded.fullGuideUrl) }, tag = "setupGuide.fullGuide") {
                        Box(Modifier.width(26.dp), contentAlignment = Alignment.Center) { Icon(Glyphs.Book, null, Modifier.size(22.dp), tint = ios.accent) }
                        Spacer(Modifier.width(12.dp))
                        Text(loaded.fullGuideTitle, style = IosType.body, color = ios.label, modifier = Modifier.weight(1f))
                        Icon(Glyphs.ArrowUpRight, null, Modifier.size(15.dp), tint = ios.tertiaryLabel)
                    }
                }
            }
        }
    }
}

/** A numbered step: its title and detail, then its links and commands. */
@Composable
private fun StepRow(step: SetupGuideStep, open: (String) -> Unit) {
    val ios = LocalIos.current
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 16.dp)) {
        Box(Modifier.size(26.dp).clip(CircleShape).background(ios.accent.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
            Text("${step.number}", style = IosType.subheadline, fontWeight = FontWeight.SemiBold, color = ios.accent)
        }
        Spacer(Modifier.width(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(step.title, style = IosType.headline, color = ios.label)
                Text(step.detail, style = IosType.subheadline, color = ios.secondaryLabel)
            }
            step.items.forEach { item ->
                val command = item.command
                if (item.linkTitle != null && item.url != null) {
                    Text(item.linkTitle, style = IosType.subheadline, color = ios.accent, modifier = Modifier.clickable { open(item.url) })
                } else if (command != null) {
                    CommandBlock(command)
                }
            }
        }
    }
}

/** CommandBlock: a command in monospace on a tinted block, with a copy button. */
@Composable
internal fun CommandBlock(command: String) {
    val ios = LocalIos.current
    val (copied, copy) = rememberCopyAction(command)
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(ios.tertiaryFill), verticalAlignment = Alignment.CenterVertically) {
        Text(
            command, style = IosType.footnote, fontFamily = FontFamily.Monospace, color = ios.label,
            modifier = Modifier.weight(1f).padding(start = 10.dp, top = 10.dp, bottom = 10.dp),
        )
        Box(Modifier.size(44.dp).clickable(onClick = copy).testTag("setupGuide.copy"), contentAlignment = Alignment.Center) {
            Icon(if (copied) Glyphs.Checkmark else Glyphs.DocOnDoc, stringResource(if (copied) R.string.common_copied else R.string.common_copy_command), Modifier.size(16.dp), tint = ios.accent)
        }
    }
}
