package dev.heeler.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.heeler.android.core.AppState
import dev.heeler.android.core.UsageDay
import dev.heeler.android.core.UsageDayRow
import dev.heeler.android.core.UsageDetailsHost
import dev.heeler.android.core.UsageHostSettings
import dev.heeler.android.core.UsageLimitsCard
import dev.heeler.android.core.UsageState
import dev.heeler.android.core.UsageWindow
import org.json.JSONObject

// The Usage tab's sheets, as iOS presents them: Usage Limits (Details, every
// window and its reset per Host), Usage Settings (which Hosts and limits are
// read), and a day of the calendar.

@Composable
internal fun UsageSheets(state: UsageState, sheet: UsageSheet?, onSheet: (UsageSheet?) -> Unit) {
    when (sheet) {
        null -> {}
        UsageSheet.Limits -> SheetFrame("Usage Limits", onClose = { onSheet(null) }, trailing = {
            CircleButton(Icons.Default.Settings, "Usage Settings", Modifier.testTag("usage.settings")) { onSheet(UsageSheet.Settings(null)) }
        }) { LimitsDetails(state) { onSheet(UsageSheet.Settings(it)) } }
        is UsageSheet.Settings -> {
            val host = sheet.hostId?.let { id -> state.settings.firstOrNull { it.hostId == id } }
            SheetFrame(
                host?.name ?: "Usage", onClose = { onSheet(null) },
                leading = { CircleButton(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Back") { onSheet(if (host != null) UsageSheet.Settings(null) else UsageSheet.Limits) } },
            ) {
                if (host != null) HostSettings(host) else SettingsList(state.settings) { onSheet(UsageSheet.Settings(it)) }
            }
        }
        is UsageSheet.Day -> {
            val dates = state.calendar?.cells?.filter { it.selectable }?.map { it.day }.orEmpty()
            val day = state.days[sheet.day] ?: return
            DaySheet(day, dates, onDay = { onSheet(UsageSheet.Day(it)) }, onClose = { onSheet(null) })
        }
    }
}

/** A sheet over the tab, iOS's grouped page with a close button. */
@Composable
private fun SheetFrame(
    title: String,
    onClose: () -> Unit,
    leading: @Composable () -> Unit = {},
    trailing: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    val ios = LocalIos.current
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().testTagsAsIds(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.fillMaxWidth().padding(top = 48.dp).clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                    .background(ios.groupedBackground).fillMaxSize(),
            ) {
                Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(60.dp)) {
                    Row(Modifier.align(Alignment.CenterStart), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircleButton(Icons.Default.Close, "Close", Modifier.testTag("usage.sheet.close"), onClose)
                        leading()
                    }
                    Text(title, style = IosType.headline, color = ios.label, maxLines = 1, modifier = Modifier.align(Alignment.Center))
                    Box(Modifier.align(Alignment.CenterEnd)) { trailing() }
                }
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).windowInsetsPadding(WindowInsets.navigationBars)
                        .padding(bottom = 24.dp),
                    content = content,
                )
            }
        }
    }
}

@Composable
private fun CircleButton(icon: ImageVector, description: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val ios = LocalIos.current
    Box(
        modifier.size(40.dp).clip(CircleShape).background(ios.tertiaryFill).clickable(onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, Modifier.size(20.dp), tint = ios.label) }
}

/** A section of a grouped list: an optional header, a card, an optional footer. */
@Composable
private fun Section(
    header: (@Composable () -> Unit)? = null,
    footer: List<String> = emptyList(),
    content: @Composable ColumnScope.() -> Unit,
) {
    val ios = LocalIos.current
    Column(Modifier.padding(top = 18.dp)) {
        header?.let { Box(Modifier.padding(horizontal = 20.dp).padding(bottom = 8.dp)) { it() } }
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(RoundedCornerShape(24.dp)).background(ios.card),
            content = content,
        )
        if (footer.isNotEmpty()) {
            Column(Modifier.padding(horizontal = 32.dp).padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                footer.forEach { Text(it, style = IosType.footnote, color = ios.secondaryLabel) }
            }
        }
    }
}

// MARK: Usage Limits

@Composable
private fun LimitsDetails(state: UsageState, onSettings: (String) -> Unit) {
    val ios = LocalIos.current
    state.details.hosts.forEach { host ->
        val header: @Composable () -> Unit = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Computer, null, Modifier.size(20.dp), tint = ios.label)
                Spacer(Modifier.width(8.dp))
                Text(host.name, style = IosType.title3.copy(fontWeight = FontWeight.Bold), color = ios.label)
            }
        }
        when {
            host.state != null -> Section(header) { StateRow(host) }
            host.off != null -> Section(header) {
                Row(
                    Modifier.fillMaxWidth().clickable { onSettings(host.hostId) }.padding(horizontal = 18.dp).heightIn(min = 52.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(host.off, style = IosType.body, color = ios.secondaryLabel, modifier = Modifier.weight(1f))
                    Chevron()
                }
            }
            else -> host.cards.forEachIndexed { index, card ->
                Section(if (index == 0) header else null) { LimitsCard(card) }
            }
        }
    }
    Column(Modifier.padding(horizontal = 32.dp).padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        state.details.footer.forEach { Text(it, style = IosType.footnote, color = ios.secondaryLabel) }
    }
}

@Composable
private fun StateRow(host: UsageDetailsHost) {
    val ios = LocalIos.current
    Row(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        if (host.stateLoading) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = ios.secondaryLabel)
            Spacer(Modifier.width(8.dp))
        }
        Text(host.state.orEmpty(), style = IosType.body, color = ios.secondaryLabel)
    }
}

@Composable
private fun LimitsCard(card: UsageLimitsCard) {
    val ios = LocalIos.current
    Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp).testTag("usage.card.${card.program}"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(card.color.color()))
            Spacer(Modifier.width(7.dp))
            Text(card.title, style = IosType.headline, color = ios.label)
            card.plan?.let {
                Spacer(Modifier.width(7.dp))
                Text(
                    it, style = IosType.caption2, fontWeight = FontWeight.SemiBold, color = ios.secondaryLabel,
                    modifier = Modifier.clip(RoundedCornerShape(5.dp)).background(ios.tertiaryFill).padding(horizontal = 6.dp, vertical = 1.dp),
                )
            }
        }
        card.warning?.let {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Warning, null, Modifier.size(15.dp), tint = ios.orange)
                Spacer(Modifier.width(5.dp))
                Text(it, style = IosType.subheadline, color = ios.secondaryLabel)
            }
        }
        card.loading?.let {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = ios.secondaryLabel)
                Spacer(Modifier.width(8.dp))
                Text(it, style = IosType.subheadline, color = ios.secondaryLabel)
            }
        }
        card.notes.forEach { Text(it, style = IosType.caption, color = ios.secondaryLabel) }
        card.message?.let { Text(it, style = IosType.subheadline, color = ios.secondaryLabel) }
        card.groups.forEach { group ->
            Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(0.5.dp).background(ios.separator))
            group.name?.let { Text(it, style = IosType.footnote, fontWeight = FontWeight.SemiBold, color = ios.secondaryLabel) }
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                group.windows.forEach { WindowRow(it, card.color.color()) }
            }
        }
    }
}

@Composable
private fun WindowRow(window: UsageWindow, tint: Color) {
    val ios = LocalIos.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.testTag("usage.window")) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(window.name, style = IosType.subheadline, color = ios.label, modifier = Modifier.weight(1f))
            window.percentText?.let { Text(it, style = IosType.headline.merge(Figures), color = ios.label) }
        }
        window.note?.let { Text(it, style = IosType.subheadline, color = ios.secondaryLabel) }
        window.percent?.let { percent ->
            Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(ios.tertiaryFill)) {
                Box(Modifier.fillMaxWidth((percent / 100).toFloat().coerceIn(0f, 1f)).fillMaxHeight().clip(CircleShape).background(tint))
            }
        }
        if (window.reset != null) {
            Row {
                Text(window.reset, style = IosType.caption.merge(Figures), color = ios.secondaryLabel, modifier = Modifier.weight(1f))
                window.countdown?.let { Text(it, style = IosType.caption.merge(Figures), color = ios.secondaryLabel) }
            }
        }
    }
}

// MARK: Usage Settings

@Composable
private fun SettingsList(hosts: List<UsageHostSettings>, onHost: (String) -> Unit) {
    val ios = LocalIos.current
    Section(header = { Text("Hosts", style = IosType.footnote, color = ios.secondaryLabel) }, footer = listOf(
        "Heeler reads usage only from the Hosts that are on. A Host that is off is left out of the Usage tab and the widgets. Saved on this device.",
    )) {
        hosts.forEachIndexed { index, host ->
            if (index > 0) RowSeparator(start = 52.dp)
            Row(
                Modifier.fillMaxWidth().clickable { onHost(host.hostId) }.padding(horizontal = 16.dp).heightIn(min = 60.dp)
                    .testTag("usage.settings.host"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Default.Computer, null, Modifier.size(22.dp), tint = ios.accent)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(host.name, style = IosType.body, color = ios.label)
                    if (host.readsUsage) Text(host.summary, style = IosType.footnote, color = ios.secondaryLabel)
                }
                Text(if (host.readsUsage) "On" else "Off", style = IosType.body, color = ios.secondaryLabel)
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(22.dp), tint = ios.tertiaryLabel)
            }
        }
    }
}

@Composable
private fun HostSettings(host: UsageHostSettings) {
    fun set(field: String, on: Boolean) =
        AppState.send("usage.setChoice", JSONObject().put("hostId", host.hostId).put(field, on))
    Section(footer = listOf(host.readsFooter)) {
        ToggleRow("Read Usage", host.readsUsage, "usage.host.reads") { set("readsUsage", it) }
    }
    if (host.readsUsage) {
        Section(header = { Text("Usage Limits", style = IosType.footnote, color = LocalIos.current.secondaryLabel) }, footer = host.notes) {
            host.limits.forEachIndexed { index, toggle ->
                if (index > 0) RowSeparator(start = 16.dp)
                ToggleRow(toggle.title, toggle.on, "usage.${toggle.id}-limits") { set(toggle.id, it) }
            }
        }
    }
}

@Composable
private fun ToggleRow(title: String, on: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    val ios = LocalIos.current
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!on) }.padding(horizontal = 16.dp).heightIn(min = 52.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = IosType.body, color = ios.label, modifier = Modifier.weight(1f))
        Switch(
            checked = on, onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedTrackColor = ios.green, checkedThumbColor = Color.White, checkedBorderColor = Color.Transparent,
                uncheckedTrackColor = ios.secondaryFill, uncheckedThumbColor = Color.White, uncheckedBorderColor = Color.Transparent,
            ),
        )
    }
}

// MARK: A day

@Composable
private fun DaySheet(day: UsageDay, dates: List<String>, onDay: (String) -> Unit, onClose: () -> Unit) {
    val ios = LocalIos.current
    val index = dates.indexOf(day.date)
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().testTagsAsIds().clickable(onClick = onClose), contentAlignment = Alignment.BottomCenter) {
            Column(
                Modifier.fillMaxWidth().fillMaxHeight(0.68f).clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                    .background(ios.background).clickable(enabled = false) {}
                    .verticalScroll(rememberScrollState()).windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(horizontal = 20.dp).padding(bottom = 20.dp).testTag("usage.daysheet"),
            ) {
                Row(Modifier.padding(top = 20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(day.title, style = IosType.title2, color = ios.label)
                        Text(day.place, style = IosType.footnote, color = ios.secondaryLabel)
                    }
                    DayButton(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous Day", index > 0) { onDay(dates[index - 1]) }
                    DayButton(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next Day", index in 0 until dates.size - 1) { onDay(dates[index + 1]) }
                    CircleButton(Icons.Default.Close, "Close", onClick = onClose)
                }
                Text(day.cost, fontSize = 34.sp, fontWeight = FontWeight.SemiBold, color = ios.label, style = Figures, modifier = Modifier.padding(top = 10.dp))
                Text(day.line, style = IosType.subheadline.merge(Figures), color = ios.secondaryLabel)
                if (day.hosts.isNotEmpty()) {
                    Text("By Host", style = IosType.footnote, fontWeight = FontWeight.SemiBold, color = ios.secondaryLabel, modifier = Modifier.padding(top = 18.dp, bottom = 6.dp))
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(ios.tertiaryFill).padding(horizontal = 14.dp)) {
                        day.hosts.forEachIndexed { i, host ->
                            if (i > 0) RowSeparator(start = 30.dp)
                            HostDayRow(host)
                        }
                    }
                }
                Text("By program", style = IosType.footnote, fontWeight = FontWeight.SemiBold, color = ios.secondaryLabel, modifier = Modifier.padding(top = 16.dp))
                day.programs.forEach { ProgramDayRow(it) }
                day.programs.firstOrNull()?.split?.let { types ->
                    Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        types.forEach { type ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(10.dp).clip(RoundedCornerShape(2.5.dp)).background(type.color.color()))
                                Spacer(Modifier.width(4.dp))
                                Text(type.title, style = IosType.caption2, color = ios.secondaryLabel, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DayButton(icon: ImageVector, description: String, enabled: Boolean, onClick: () -> Unit) {
    val ios = LocalIos.current
    Box(
        Modifier.size(40.dp).clip(CircleShape).background(ios.tertiaryFill).clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, Modifier.size(22.dp), tint = if (enabled) ios.label else ios.tertiaryLabel) }
}

@Composable
private fun HostDayRow(row: UsageDayRow) {
    val ios = LocalIos.current
    Row(Modifier.heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.Computer, null, Modifier.width(20.dp).size(18.dp), tint = ios.secondaryLabel)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(row.name, style = IosType.subheadline, fontWeight = FontWeight.Medium, color = ios.label)
            row.detail?.let { Text(it, style = IosType.caption, color = ios.secondaryLabel) }
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(row.cost, style = IosType.subheadline.merge(Figures), fontWeight = FontWeight.SemiBold, color = ios.label)
            row.tokensLine?.let { Text(it, style = IosType.caption.merge(Figures), color = ios.secondaryLabel) }
        }
    }
}

@Composable
private fun ProgramDayRow(row: UsageDayRow) {
    val ios = LocalIos.current
    Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(row.color?.color() ?: ios.secondaryLabel))
            Spacer(Modifier.width(8.dp))
            Text(row.name, style = IosType.subheadline, fontWeight = FontWeight.SemiBold, color = ios.label, modifier = Modifier.weight(1f))
            Text(row.cost, style = IosType.subheadline.merge(Figures), fontWeight = FontWeight.SemiBold, color = ios.label)
            Text(row.tokensLine.orEmpty(), style = IosType.footnote.merge(Figures), color = ios.secondaryLabel, textAlign = TextAlign.End, modifier = Modifier.width(92.dp))
        }
        val total = row.split.sumOf { it.value }.coerceAtLeast(1)
        Row(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(2.dp)), horizontalArrangement = Arrangement.spacedBy(1.5.dp)) {
            row.split.filter { it.value > 0 }.forEach { type ->
                Box(Modifier.weight(type.value.toFloat() / total).fillMaxHeight().background(type.color.color()))
            }
        }
    }
}
