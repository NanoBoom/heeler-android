package dev.heeler.android.ui

import androidx.compose.ui.res.stringResource
import dev.heeler.android.R
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import dev.heeler.android.core.AppState
import dev.heeler.android.core.UsageChoice
import dev.heeler.android.core.UsageColor
import dev.heeler.android.core.UsageDay
import dev.heeler.android.core.UsageHero
import dev.heeler.android.core.UsageHosts
import dev.heeler.android.core.UsageLimitChip
import dev.heeler.android.core.UsageLimits
import dev.heeler.android.core.UsagePrograms
import dev.heeler.android.core.UsageState
import kotlinx.coroutines.launch
import org.json.JSONObject

// The Usage tab as iOS draws it on an iPhone (AgentUsageTabView and
// AgentUsageDashboard): the scope menu, the metric and range pickers, the
// hero figure, Usage Limits chips, the daily chart, the 30-day calendar, the
// Hosts and Programs cards and the notes. Every figure and label is the
// core's (`usage` snapshot); this file only lays them out.

/** Tabular figures, as iOS's `.monospacedDigit()`. */
internal val Figures = TextStyle(fontFeatureSettings = "tnum")

@Composable
internal fun UsageColor.color(): Color {
    val hex = if (LocalIos.current.dark) dark else light
    return runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(Color.Gray)
}

/** Which sheet is up over the tab. */
internal sealed interface UsageSheet {
    data object Limits : UsageSheet
    data class Settings(val hostId: String?) : UsageSheet
    data class Day(val day: String) : UsageSheet
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UsageTab(nav: NavHostController, modifier: Modifier) {
    val usage by AppState.usage.collectAsState()
    val ios = LocalIos.current
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    var held by remember { mutableStateOf<String?>(null) }
    var sheet by remember { mutableStateOf<UsageSheet?>(null) }
    // The tab is mounted: from now on the core reads every Host's Usage.
    LaunchedEffect(Unit) { AppState.send("usage.open") }
    LaunchedEffect(usage?.scope) { held = null }
    val state = usage
    Box(modifier.background(ios.groupedBackground)) {
        Column(Modifier.fillMaxSize()) {
            ToolbarRow { if (state != null && state.menu.isNotEmpty()) ScopeButton(state) }
            when {
                state == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                state.content == "noHosts" -> {
                    LargeTitle(stringResource(R.string.tab_usage))
                    EmptyState(stringResource(R.string.hosts_empty_title), stringResource(R.string.usage_empty_message)) {
                        Button(onClick = ::openAddHost) { Text(stringResource(R.string.hosts_add_host)) }
                    }
                }
                else -> PullToRefreshBox(
                    isRefreshing = refreshing,
                    onRefresh = {
                        refreshing = true
                        scope.launch {
                            runCatching { AppState.request("usage.refresh") }
                            refreshing = false
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState(), enabled = held == null)
                            .padding(bottom = TabBarClearance + 24.dp).testTag("usage.page"),
                    ) {
                        // Usage's rows that wait on a Host Helper lead to that Host's sheet.
                        CompositionLocalProvider(LocalOpenHostHelper provides { nav.navigate(Routes.host(it)); nav.navigate(Routes.server(it, helper = true)) }) {
                            Dashboard(state, held, onHold = { held = it }, onSheet = { sheet = it })
                        }
                    }
                }
            }
        }
        if (state != null) UsageSheets(state, sheet, onSheet = { sheet = it })
    }
}

@Composable
private fun ScopeButton(state: UsageState) {
    val ios = LocalIos.current
    var open by remember { mutableStateOf(false) }
    Box {
        GlassCapsule(Modifier.clickable { open = true }.testTag("usage.scope")) {
            Text(
                state.title, style = IosType.body, color = ios.label, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 18.dp).widthIn(max = 220.dp),
            )
            Spacer(Modifier.width(6.dp))
            Icon(Glyphs.ChevronDown, null, Modifier.padding(end = 14.dp).size(20.dp), tint = ios.secondaryLabel)
        }
        IosMenu(
            expanded = open,
            onDismiss = { open = false },
            sections = state.menu.groupBy { item ->
                when {
                    item.hostId == null -> 0
                    item.enabled -> 1
                    else -> 2
                }
            }.toSortedMap().values.map { items ->
                MenuSection(items.map { item ->
                    MenuItem(
                        title = item.title,
                        icon = when (item.icon) {
                            "all" -> Glyphs.SquareStack3dUp
                            "offline" -> Glyphs.WifiSlash
                            else -> Glyphs.Desktopcomputer
                        },
                        subtitle = item.detail,
                        checked = item.chosen,
                        enabled = item.enabled,
                    ) { AppState.send("usage.scope", JSONObject().put("hostId", item.hostId ?: JSONObject.NULL)) }
                })
            },
        )
    }
}

@Composable
private fun Dashboard(state: UsageState, held: String?, onHold: (String?) -> Unit, onSheet: (UsageSheet) -> Unit) {
    val ios = LocalIos.current
    LargeTitle(stringResource(R.string.tab_usage))
    state.subtitle?.let {
        Text(
            it, style = IosType.footnote.merge(Figures), color = ios.secondaryLabel, maxLines = 1,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp).padding(bottom = 2.dp).offset(y = (-6).dp),
        )
    }
    if (state.content != "noHosts" && state.menu.isNotEmpty()) Controls(state)
    when (state.content) {
        "message" -> MessageCard(state, onSheet)
        "loading" -> LoadingContent(state, onSheet)
        "report" -> {
            state.failures.forEach { FailureBanner(it.message, it.note) }
            val heldDay = held?.let { state.days[it] }
            state.hero?.let { Hero(it, heldDay) { onHold(null) } }
            state.limits?.let { LimitsSection(it, onSheet) }
            state.chart?.let { chart ->
                UsageCard(Modifier.padding(top = 12.dp)) {
                    UsageDailyChart(chart, state.days, held, onHold)
                }
            }
            state.calendar?.let { UsageCalendarCard(it, selected = null) { day -> onSheet(UsageSheet.Day(day)) } }
            state.hosts?.let { HostsSection(it) }
            state.programs?.let { ProgramsSection(it) }
        }
    }
    Footer(state.footer)
}

/** A card of the page: iOS's secondarySystemGroupedBackground, rounded 24. */
@Composable
internal fun UsageCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val ios = LocalIos.current
    Column(
        modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(RoundedCornerShape(24.dp)).background(ios.card),
        content = content,
    )
}

/** "Usage Limits · per Host", with an action at the trailing edge. */
@Composable
private fun UsageSectionHeader(title: String, detail: String?, modifier: Modifier = Modifier, trailing: @Composable () -> Unit = {}) {
    val ios = LocalIos.current
    Row(
        modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = ios.label)) { append(title) }
                if (detail != null) withStyle(SpanStyle(color = ios.secondaryLabel)) { append(" · $detail") }
            },
            style = IosType.subheadline, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        trailing()
    }
}

// MARK: Controls

@Composable
private fun Controls(state: UsageState) {
    val metric: @Composable (Modifier, Boolean) -> Unit = { modifier, fill ->
        Segmented(state.metrics, state.metric, fill = fill, tag = "usage.metric", modifier = modifier) {
            AppState.send("usage.metric", JSONObject().put("metric", it))
        }
    }
    val range: @Composable (Modifier) -> Unit = { modifier ->
        Segmented(state.ranges, state.range, fill = true, tag = "usage.range", modifier = modifier) {
            AppState.send("usage.range", JSONObject().put("range", it))
        }
    }
    // Side by side when both fit, else stacked, as iOS's ViewThatFits picks.
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 6.dp)) {
        if (maxWidth >= 370.dp) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                metric(Modifier, false)
                range(Modifier.weight(1f))
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                metric(Modifier.fillMaxWidth(), true)
                range(Modifier.fillMaxWidth())
            }
        }
    }
}

/** iOS 26's segmented picker: a capsule track, the chosen segment raised. */
@Composable
private fun Segmented(
    options: List<UsageChoice>, selected: String, fill: Boolean, tag: String,
    modifier: Modifier = Modifier, onSelect: (String) -> Unit,
) {
    val ios = LocalIos.current
    val raised = if (ios.dark) Color(0xFF5A5A5F) else Color.White
    Row(
        modifier.height(34.dp).clip(CircleShape).background(ios.tertiaryFill).padding(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEach { option ->
            val chosen = option.id == selected
            Box(
                (if (fill) Modifier.weight(1f) else Modifier).fillMaxHeight().clip(CircleShape)
                    .background(if (chosen) raised else Color.Transparent)
                    .clickable { if (!chosen) onSelect(option.id) }
                    .testTag("$tag.${option.id}")
                    .padding(horizontal = if (fill) 2.dp else 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    option.title, style = IosType.subheadline, color = ios.label, maxLines = 1, softWrap = false,
                    fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Medium,
                )
            }
        }
    }
}

// MARK: Hero

@Composable
private fun Hero(hero: UsageHero, day: UsageDay?, onClear: () -> Unit) {
    val ios = LocalIos.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 18.dp).testTag("usage.hero")) {
        Text(
            if (day != null) {
                buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = ios.label)) { append(day.title) }
                    append(hero.dayLabel)
                }
            } else buildAnnotatedString { append(hero.label) },
            style = IosType.subheadline, color = ios.secondaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        val value = day?.hero?.value ?: hero.value
        val unit = day?.hero?.unit ?: hero.unit
        Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.clickable(enabled = day != null, onClick = onClear)) {
            Text(
                value, fontSize = 40.sp, lineHeight = 48.sp, fontWeight = FontWeight.SemiBold, color = ios.label,
                style = Figures, maxLines = 1, modifier = Modifier.testTag("usage.hero.value"),
            )
            if (unit != null) {
                Spacer(Modifier.width(6.dp))
                Text(unit, style = IosType.title3.copy(fontWeight = FontWeight.Normal), color = ios.label, modifier = Modifier.padding(bottom = 6.dp))
            }
        }
        (day?.hero?.lines ?: hero.lines).forEach {
            Text(it, style = IosType.subheadline.merge(Figures), color = ios.secondaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        (if (day != null) day.hero.unpriced else hero.unpriced)?.let {
            Text(it, style = IosType.footnote, color = ios.secondaryLabel, maxLines = 1)
        }
        hero.notIncluded?.let {
            Text(it, style = IosType.footnote, color = ios.secondaryLabel, modifier = Modifier.padding(top = 3.dp))
        }
    }
}

@Composable
private fun LoadingHero(hero: UsageHero?) {
    val ios = LocalIos.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 18.dp)) {
        Text(hero?.label.orEmpty(), style = IosType.subheadline, color = ios.secondaryLabel, maxLines = 1)
        Placeholder(Modifier.padding(vertical = 8.dp).width(220.dp).height(38.dp))
        Placeholder(Modifier.width(200.dp).height(16.dp))
        hero?.notIncluded?.let { Text(it, style = IosType.footnote, color = ios.secondaryLabel, modifier = Modifier.padding(top = 3.dp)) }
    }
}

/** A redacted figure, pulsing as iOS's `agentUsageShimmer()`. */
@Composable
internal fun Placeholder(modifier: Modifier) {
    val ios = LocalIos.current
    val pulse = rememberInfiniteTransition(label = "shimmer")
    val alpha by pulse.animateFloat(0.92f, 0.45f, infiniteRepeatable(tween(1050), RepeatMode.Reverse), label = "alpha")
    Box(modifier.alpha(alpha).clip(RoundedCornerShape(6.dp)).background(ios.secondaryFill))
}

// MARK: Usage Limits

@Composable
private fun LimitsSection(limits: UsageLimits, onSheet: (UsageSheet) -> Unit) {
    val ios = LocalIos.current
    Column(Modifier.padding(top = 22.dp)) {
        UsageSectionHeader(stringResource(R.string.usage_limits), limits.detail) {
            Text(
                stringResource(R.string.common_details), style = IosType.subheadline, color = ios.accent,
                modifier = Modifier.clickable { onSheet(UsageSheet.Limits) }.padding(vertical = 4.dp).testTag("usage.limits.details"),
            )
        }
        when {
            limits.off != null -> Text(
                limits.off, style = IosType.subheadline, color = ios.secondaryLabel,
                modifier = Modifier.fillMaxWidth().clickable { onSheet(UsageSheet.Limits) }.padding(horizontal = 20.dp),
            )
            limits.loading -> Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                repeat(2) { ChipPlaceholder() }
            }
            else -> Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp).testTag("usage.limits"),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                limits.chips.forEach { chip -> LimitChip(chip) { onSheet(UsageSheet.Limits) } }
            }
        }
    }
}

@Composable
private fun LimitChip(chip: UsageLimitChip, onClick: () -> Unit) {
    val ios = LocalIos.current
    val program = chip.color.color()
    val ring = when (chip.ring) {
        "red" -> ios.red
        "orange" -> ios.orange
        else -> program
    }
    Row(
        Modifier.height(56.dp).clip(RoundedCornerShape(18.dp)).background(ios.card).clickable(onClick = onClick)
            .padding(start = 10.dp, end = 14.dp).testTag("usage.chip.${chip.program}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
            UsageRing(chip.percent, ring, Modifier.size(36.dp))
            when {
                chip.percentText != null -> Text(chip.percentText, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = ios.label, style = Figures)
                chip.loading -> CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = ios.secondaryLabel)
            }
        }
        Spacer(Modifier.width(9.dp))
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(program))
                Spacer(Modifier.width(5.dp))
                Text(chip.top, style = IosType.caption, color = ios.secondaryLabel, maxLines = 1)
            }
            Text(
                chip.bottom, style = IosType.subheadline, fontWeight = FontWeight.SemiBold, maxLines = 1,
                color = if (chip.percent == null) ios.secondaryLabel else ios.label,
            )
        }
    }
}

/** A Usage Limits ring: the track, and [percent] of it in [tint] from the top. */
@Composable
internal fun UsageRing(percent: Double?, tint: Color, modifier: Modifier) {
    val track = LocalIos.current.tertiaryFill
    Canvas(modifier) {
        val stroke = 3.5.dp.toPx()
        val arcSize = Size(size.width - stroke, size.height - stroke)
        val topLeft = Offset(stroke / 2, stroke / 2)
        drawArc(track, 0f, 360f, false, topLeft, arcSize, style = Stroke(stroke))
        percent?.let {
            val sweep = (it / 100).coerceIn(0.0, 1.0).toFloat() * 360f
            drawArc(tint, -90f, sweep, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
        }
    }
}

@Composable
private fun ChipPlaceholder() {
    val ios = LocalIos.current
    Row(
        Modifier.height(56.dp).clip(RoundedCornerShape(18.dp)).background(ios.card).padding(start = 10.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        UsageRing(null, ios.tertiaryFill, Modifier.size(36.dp))
        Spacer(Modifier.width(9.dp))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Placeholder(Modifier.width(70.dp).height(10.dp))
            Placeholder(Modifier.width(110.dp).height(14.dp))
        }
    }
}

// MARK: Hosts and programs

@Composable
private fun HostsSection(hosts: UsageHosts) {
    val ios = LocalIos.current
    val openHostHelper = LocalOpenHostHelper.current
    Column(Modifier.padding(top = 26.dp)) {
        UsageSectionHeader(stringResource(R.string.tab_hosts), hosts.detail)
        UsageCard {
            hosts.rows.forEachIndexed { index, row ->
                if (index > 0) RowSeparator(start = 58.dp)
                Row(
                    Modifier.fillMaxWidth()
                        .clickable(enabled = !row.excluded || row.hostHelper != null) {
                            if (row.excluded) row.hostHelper?.let(openHostHelper)
                            else AppState.send("usage.scope", JSONObject().put("hostId", row.hostId))
                        }
                        .heightIn(min = 62.dp).padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(if (row.excluded) ios.secondaryFill else ios.accent),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(if (row.offline) Glyphs.WifiSlash else Glyphs.Desktopcomputer, null, Modifier.size(17.dp), tint = Color.White)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(row.name, style = IosType.body, color = if (row.excluded) ios.secondaryLabel else ios.label, maxLines = 1)
                        Text(row.subtitle, style = IosType.footnote.merge(Figures), color = ios.secondaryLabel, maxLines = 2)
                    }
                    row.value?.let {
                        Spacer(Modifier.width(8.dp))
                        Text(it, style = IosType.body.merge(Figures), fontWeight = FontWeight.SemiBold, color = ios.label, maxLines = 1)
                        Chevron()
                    }
                    if (row.excluded && row.hostHelper != null) Chevron()
                }
            }
        }
    }
}

@Composable
private fun ProgramsSection(programs: UsagePrograms) {
    val ios = LocalIos.current
    Column(Modifier.padding(top = 26.dp)) {
        UsageSectionHeader(stringResource(R.string.usage_programs), programs.detail)
        UsageCard {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp).testTag("usage.programs")) {
                Row(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    programs.bar.filter { it.share > 0 }.forEach { share ->
                        Box(Modifier.weight(share.share.toFloat()).fillMaxHeight().background(share.color.color()))
                    }
                }
                programs.rows.forEachIndexed { index, row ->
                    if (index > 0) Box(Modifier.fillMaxWidth().padding(start = 16.dp).height(0.5.dp).background(ios.separator))
                    Column(Modifier.padding(vertical = 12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(row.color.color()))
                            Spacer(Modifier.width(8.dp))
                            Text(row.name, style = IosType.body, color = ios.label, modifier = Modifier.weight(1f), maxLines = 1)
                            Text(row.value, style = IosType.body.merge(Figures), fontWeight = FontWeight.SemiBold, color = ios.label, maxLines = 1)
                        }
                        Text(row.detail, style = IosType.footnote.merge(Figures), color = ios.secondaryLabel, modifier = Modifier.padding(start = 16.dp))
                        row.unpriced?.let { Text(it, style = IosType.footnote, color = ios.secondaryLabel, modifier = Modifier.padding(start = 16.dp)) }
                    }
                }
            }
        }
    }
}

// MARK: Notes and states

@Composable
private fun Footer(lines: List<String>) {
    val ios = LocalIos.current
    Column(Modifier.padding(horizontal = 20.dp).padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        lines.forEach { Text(it, style = IosType.footnote, color = ios.secondaryLabel) }
    }
}

@Composable
private fun FailureBanner(message: String, note: String) {
    val ios = LocalIos.current
    UsageCard(Modifier.padding(top = 14.dp)) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Icon(Glyphs.ExclamationmarkTriangleFill, null, Modifier.size(18.dp), tint = ios.orange)
            Spacer(Modifier.width(11.dp))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.usage_last_refresh_failed), style = IosType.subheadline, fontWeight = FontWeight.SemiBold, color = ios.secondaryLabel)
                Text(message, style = IosType.subheadline, color = ios.secondaryLabel)
                Text(note, style = IosType.subheadline, color = ios.secondaryLabel)
            }
        }
    }
}

@Composable
private fun MessageCard(state: UsageState, onSheet: (UsageSheet) -> Unit) {
    val ios = LocalIos.current
    val message = state.message ?: return
    val openHostHelper = LocalOpenHostHelper.current
    UsageCard(Modifier.padding(top = 18.dp)) {
        // A Host that waits on its Host Helper leads to that Host's Helper sheet.
        val leads = message.hostHelper?.let { id -> Modifier.clickable { openHostHelper(id) } } ?: Modifier
        Row(leads.padding(16.dp).testTag("usage.message"), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                message.lines.forEach { Text(it, style = IosType.subheadline, color = ios.secondaryLabel) }
                if (message.kind == "usageOff") {
                    Text(
                        stringResource(R.string.usage_settings), style = IosType.subheadline, color = ios.accent,
                        modifier = Modifier.clickable { onSheet(UsageSheet.Settings(null)) },
                    )
                }
            }
            if (message.hostHelper != null) Chevron()
        }
    }
}

@Composable
private fun LoadingContent(state: UsageState, onSheet: (UsageSheet) -> Unit) {
    val ios = LocalIos.current
    LoadingHero(state.hero)
    state.limits?.let { LimitsSection(it, onSheet) }
    UsageCard(Modifier.padding(top = 12.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Placeholder(Modifier.width(220.dp).height(14.dp))
            Placeholder(Modifier.fillMaxWidth().height(150.dp))
        }
    }
    state.calendar?.let { UsageCalendarCard(it, selected = null, loading = true) {} }
    state.loadingHosts?.let { names ->
        Column(Modifier.padding(top = 26.dp)) {
            UsageSectionHeader(stringResource(R.string.tab_hosts), stringResource(R.string.usage_last_30_days))
            UsageCard {
                names.forEachIndexed { index, name ->
                    if (index > 0) RowSeparator(start = 58.dp)
                    Row(Modifier.fillMaxWidth().heightIn(min = 62.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(ios.accent.copy(alpha = 0.4f)), contentAlignment = Alignment.Center) {
                            Icon(Glyphs.Desktopcomputer, null, Modifier.size(17.dp), tint = Color.White)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(name, style = IosType.body, color = ios.label)
                            Placeholder(Modifier.padding(top = 4.dp).width(120.dp).height(12.dp))
                        }
                        Placeholder(Modifier.width(80.dp).height(16.dp))
                    }
                }
            }
        }
    }
}
