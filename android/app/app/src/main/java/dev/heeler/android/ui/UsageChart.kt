package dev.heeler.android.ui

import androidx.compose.ui.res.stringResource
import dev.heeler.android.R
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.heeler.android.core.UsageCalendar
import dev.heeler.android.core.UsageCell
import dev.heeler.android.core.UsageChart
import dev.heeler.android.core.UsageDay
import dev.heeler.android.core.UsageDayRow
import kotlin.math.roundToInt

// The Usage tab's daily chart (AgentUsageDailyChart: the programs stacked,
// the last one at the bottom, monotone curves, touch and hold to read a day)
// and its 30-day calendar (AgentUsageCalendar), drawn with Compose.

private val ChartHeight = 150.dp

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun UsageDailyChart(chart: UsageChart, days: Map<String, UsageDay>, held: String?, onHold: (String?) -> Unit) {
    val ios = LocalIos.current
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                chart.legend.forEach { entry ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(entry.color.color()))
                        Spacer(Modifier.width(6.dp))
                        Text(entry.name, style = IosType.footnote, color = ios.label, maxLines = 1)
                    }
                }
            }
            Text(stringResource(R.string.usage_chart_hold_to_read), style = IosType.footnote, color = ios.secondaryLabel, maxLines = 1)
        }
        Plot(chart, days, held, onHold)
    }
}

@Composable
private fun Plot(chart: UsageChart, days: Map<String, UsageDay>, held: String?, onHold: (String?) -> Unit) {
    val ios = LocalIos.current
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val labelStyle = IosType.caption2.merge(Figures).copy(color = ios.secondaryLabel)
    val bands = chart.bands.map { Triple(it, it.color.color(), if (ios.dark) it.fillDark else it.fillLight) }
    var width by remember { mutableStateOf(0) }
    // The y labels sit right of the plot, as Swift Charts puts trailing marks.
    val axisWidth = with(density) {
        (chart.ticks.maxOfOrNull { measurer.measure(it.text, labelStyle).size.width } ?: 0).toDp() + 8.dp
    }
    val labelHeight = 20.dp
    val count = chart.dates.size
    fun indexAt(x: Float): Int? {
        val plotWidth = width - with(density) { axisWidth.toPx() }
        if (count == 0 || plotWidth <= 0) return null
        return ((x / plotWidth) * count).toInt().coerceIn(0, count - 1)
    }
    Box(Modifier.fillMaxWidth().onSizeChanged { width = it.width }) {
        Canvas(
            Modifier.fillMaxWidth().height(ChartHeight + labelHeight)
                .semantics { contentDescription = chart.accessibility }
                .testTag("usage.chart")
                .pointerInput(chart.dates) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = { offset -> onHold(indexAt(offset.x)?.let { chart.dates[it] }) },
                        onDrag = { change, _ -> onHold(indexAt(change.position.x)?.let { chart.dates[it] }) },
                        onDragEnd = { onHold(null) },
                        onDragCancel = { onHold(null) },
                    )
                },
        ) {
            val plotWidth = size.width - axisWidth.toPx()
            val plotHeight = ChartHeight.toPx()
            val top = chart.top.takeIf { it > 0 } ?: 1.0
            fun x(index: Int) = ((index + 0.5f) / count) * plotWidth
            fun y(value: Double) = (plotHeight - (value / top) * plotHeight).toFloat()
            // Grid lines and their values.
            chart.ticks.forEach { tick ->
                val lineY = y(tick.value)
                drawLine(ios.separator, Offset(0f, lineY), Offset(plotWidth, lineY), strokeWidth = 0.5.dp.toPx())
                val text = measurer.measure(tick.text, labelStyle)
                drawText(text, topLeft = Offset(plotWidth + 6.dp.toPx(), (lineY - text.size.height / 2f).coerceIn(0f, plotHeight)))
            }
            if (count > 0) {
                clipRect(0f, 0f, plotWidth, plotHeight + 2.dp.toPx()) {
                    bands.forEach { (band, color, fill) ->
                        val upper = band.upper.mapIndexed { i, v -> Offset(x(i), y(v)) }
                        val lower = band.lower.mapIndexed { i, v -> Offset(x(i), y(v)) }
                        val area = Path().apply {
                            monotone(upper, moveFirst = true)
                            monotone(lower.reversed(), moveFirst = false)
                            close()
                        }
                        drawPath(area, color.copy(alpha = fill.toFloat()))
                        drawPath(Path().apply { monotone(upper, moveFirst = true) }, color, style = Stroke(1.6.dp.toPx(), join = StrokeJoin.Round))
                    }
                }
                val index = held?.let { chart.dates.indexOf(it) }?.takeIf { it >= 0 }
                if (index != null) {
                    drawLine(ios.secondaryLabel.copy(alpha = 0.6f), Offset(x(index), 0f), Offset(x(index), plotHeight), strokeWidth = 1.dp.toPx())
                    bands.forEach { (band, color, _) ->
                        val center = Offset(x(index), y(band.upper[index]))
                        drawCircle(ios.card, 5.dp.toPx(), center)
                        drawCircle(color, 4.dp.toPx(), center, style = Stroke(2.dp.toPx()))
                    }
                }
            }
            // Day labels: the first from its day's start, the last to its day's end.
            chart.labels.forEach { label ->
                val text = measurer.measure(label.text, labelStyle)
                val slot = plotWidth / count.coerceAtLeast(1)
                val left = when (label.anchor) {
                    "leading" -> x(label.index) - slot / 2
                    "trailing" -> x(label.index) + slot / 2 - text.size.width
                    else -> x(label.index) - text.size.width / 2f
                }
                drawText(text, topLeft = Offset(left.coerceIn(0f, size.width - text.size.width), plotHeight + 4.dp.toPx()))
            }
        }
        val day = held?.let { days[it] }
        val index = held?.let { chart.dates.indexOf(it) } ?: -1
        if (day != null && index >= 0 && width > 0) {
            val readoutWidth = with(density) { 256.dp.roundToPx() }
            val plotWidth = width - with(density) { axisWidth.roundToPx() }
            val center = ((index + 0.5f) / count * plotWidth).roundToInt()
            val left = (center - readoutWidth / 2).coerceIn(0, (width - readoutWidth).coerceAtLeast(0))
            DayReadout(day, Modifier.offset { IntOffset(left, -with(density) { 64.dp.roundToPx() }) })
        }
    }
}

/** A monotone cubic through [points], as Swift Charts' `.monotone` (d3's monotoneX). */
private fun Path.monotone(points: List<Offset>, moveFirst: Boolean) {
    if (points.isEmpty()) return
    if (moveFirst) moveTo(points[0].x, points[0].y) else lineTo(points[0].x, points[0].y)
    val n = points.size
    if (n == 1) return
    if (n == 2) {
        lineTo(points[1].x, points[1].y)
        return
    }
    fun sign(v: Float) = if (v < 0f) -1f else 1f
    val tangents = FloatArray(n)
    for (i in 1 until n - 1) {
        val h0 = points[i].x - points[i - 1].x
        val h1 = points[i + 1].x - points[i].x
        val s0 = if (h0 == 0f) 0f else (points[i].y - points[i - 1].y) / h0
        val s1 = if (h1 == 0f) 0f else (points[i + 1].y - points[i].y) / h1
        val p = if (h0 + h1 == 0f) 0f else (s0 * h1 + s1 * h0) / (h0 + h1)
        tangents[i] = (sign(s0) + sign(s1)) * minOf(kotlin.math.abs(s0), kotlin.math.abs(s1), 0.5f * kotlin.math.abs(p))
    }
    fun end(a: Offset, b: Offset, t: Float): Float {
        val h = b.x - a.x
        return if (h == 0f) t else (3f * (b.y - a.y) / h - t) / 2f
    }
    tangents[0] = end(points[0], points[1], tangents[1])
    tangents[n - 1] = end(points[n - 2], points[n - 1], tangents[n - 2])
    for (i in 0 until n - 1) {
        val p0 = points[i]
        val p1 = points[i + 1]
        val dx = (p1.x - p0.x) / 3f
        cubicTo(p0.x + dx, p0.y + dx * tangents[i], p1.x - dx, p1.y - dx * tangents[i + 1], p1.x, p1.y)
    }
}

/** One day's figures while the chart is held: each program, then each Host. */
@Composable
private fun DayReadout(day: UsageDay, modifier: Modifier) {
    val ios = LocalIos.current
    Column(
        modifier.width(256.dp).shadow(10.dp, RoundedCornerShape(14.dp), ambientColor = Color.Black.copy(alpha = 0.12f))
            .clip(RoundedCornerShape(14.dp)).background(ios.card)
            .border(0.5.dp, ios.separator, RoundedCornerShape(14.dp)).padding(10.dp)
            .testTag("usage.readout"),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(day.title, style = IosType.footnote, fontWeight = FontWeight.SemiBold, color = ios.label, modifier = Modifier.weight(1f), maxLines = 1)
            Text(stringResource(R.string.usage_chart_est_cost), style = IosType.caption2, color = ios.secondaryLabel, textAlign = TextAlign.End, modifier = Modifier.widthIn(min = 52.dp))
            Text(stringResource(R.string.usage_chart_tokens), style = IosType.caption2, color = ios.secondaryLabel, textAlign = TextAlign.End, modifier = Modifier.width(50.dp))
        }
        day.programs.forEach { ReadoutRow(it) { Box(Modifier.size(7.dp).clip(CircleShape).background(it.color?.color() ?: ios.secondaryLabel)) } }
        if (day.hosts.isNotEmpty()) {
            Box(Modifier.fillMaxWidth().padding(vertical = 2.dp).height(0.5.dp).background(ios.separator))
            day.hosts.forEach { ReadoutRow(it) { Icon(Glyphs.Desktopcomputer, null, Modifier.size(9.dp), tint = ios.secondaryLabel) } }
        }
    }
}

@Composable
private fun ReadoutRow(row: UsageDayRow, mark: @Composable () -> Unit) {
    val ios = LocalIos.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(10.dp), contentAlignment = Alignment.Center) { mark() }
        Spacer(Modifier.width(6.dp))
        Text(row.name, style = IosType.caption, color = ios.label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Text(row.cost, style = IosType.caption.merge(Figures), fontWeight = FontWeight.SemiBold, color = ios.label, textAlign = TextAlign.End, modifier = Modifier.widthIn(min = 52.dp), maxLines = 1)
        Text(row.tokens, style = IosType.caption.merge(Figures), color = ios.secondaryLabel, textAlign = TextAlign.End, modifier = Modifier.width(50.dp), maxLines = 1)
    }
}

// MARK: Calendar

/** A neutral ramp from barely there to near black (near white in dark). */
@Composable
internal fun ramp(level: Int): Color {
    val opacities = floatArrayOf(0.06f, 0.16f, 0.30f, 0.55f, 0.85f)
    return LocalIos.current.label.copy(alpha = opacities[level.coerceIn(0, 4)])
}

/** Diagonal hairlines for days nothing was recorded on. */
private fun DrawScope.hatch(color: Color) {
    var x = -size.height
    while (x < size.width) {
        drawLine(color, Offset(x, size.height), Offset(x + size.height, 0f), strokeWidth = 1.dp.toPx())
        x += 4.dp.toPx()
    }
}

@Composable
internal fun UsageCalendarCard(calendar: UsageCalendar, selected: String?, loading: Boolean = false, onSelect: (String) -> Unit) {
    val ios = LocalIos.current
    Column(Modifier.padding(top = 16.dp)) {
        UsageCard {
            Column(Modifier.padding(16.dp).testTag("usage.calendar"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(calendar.title, style = IosType.headline, color = ios.label, maxLines = 1)
                    Spacer(Modifier.width(8.dp).weight(1f))
                    var short by remember(calendar.caption) { mutableStateOf(false) }
                    Text(
                        if (short) calendar.shortCaption else calendar.caption, style = IosType.footnote, color = ios.secondaryLabel,
                        maxLines = 1, onTextLayout = { if (it.hasVisualOverflow) short = true },
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        calendar.weekdays.forEach {
                            Text(it, style = IosType.caption2, fontWeight = FontWeight.SemiBold, color = ios.secondaryLabel,
                                textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
                        }
                    }
                    calendar.cells.chunked(7).forEach { week ->
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            week.forEach { cell -> Cell(cell, selected == cell.day, loading, Modifier.weight(1f), onSelect) }
                        }
                    }
                }
                if (!loading) Legend(calendar.showsUncovered)
            }
        }
        calendar.note?.let {
            Text(it, style = IosType.footnote, color = ios.secondaryLabel, modifier = Modifier.padding(horizontal = 32.dp).padding(top = 7.dp))
        }
    }
}

@Composable
private fun Cell(cell: UsageCell, isSelected: Boolean, loading: Boolean, modifier: Modifier, onSelect: (String) -> Unit) {
    val ios = LocalIos.current
    val shape = RoundedCornerShape(8.dp)
    val fill = if (loading) {
        if (cell.uncovered || cell.future) Color.Transparent else ios.label.copy(alpha = 0.08f)
    } else if (cell.uncovered) Color.Transparent else ramp(cell.level)
    val dark = !loading && cell.level >= 3 && !cell.uncovered
    val ink = when {
        loading -> ios.tertiaryLabel
        dark -> ios.background
        cell.future || cell.uncovered -> ios.tertiaryLabel
        else -> ios.label
    }
    val hatchColor = ios.secondaryLabel.copy(alpha = 0.45f)
    Box(
        modifier.heightIn(min = 40.dp).clip(shape).background(fill)
            .drawBehind { if (cell.uncovered) hatch(hatchColor) }
            .then(
                when {
                    isSelected -> Modifier.border(2.dp, ios.label, shape)
                    cell.today -> Modifier.border(2.dp, if (loading) ios.accent.copy(alpha = 0.45f) else ios.accent, shape)
                    else -> Modifier
                },
            )
            .clickable(enabled = !loading && cell.selectable) { onSelect(cell.day) }
            .testTag("usage.day.${cell.day}"),
        contentAlignment = Alignment.Center,
    ) {
        if (!loading || cell.future || cell.uncovered) {
            Text(cell.number, style = IosType.footnote.merge(Figures), color = ink, maxLines = 1, modifier = Modifier.padding(horizontal = 2.dp))
        }
    }
}

@Composable
private fun Legend(showsUncovered: Boolean) {
    val ios = LocalIos.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        val style = IosType.caption2
        Text(stringResource(R.string.usage_chart_less), style = style, color = ios.secondaryLabel)
        (0..4).forEach { Box(Modifier.size(10.dp).clip(RoundedCornerShape(2.5.dp)).background(ramp(it))) }
        Text(stringResource(R.string.usage_chart_more), style = style, color = ios.secondaryLabel)
        Spacer(Modifier.weight(1f))
        Box(Modifier.size(10.dp).border(1.5.dp, ios.accent, RoundedCornerShape(2.5.dp)))
        Text(stringResource(R.string.usage_chart_today), style = style, color = ios.secondaryLabel)
        if (showsUncovered) {
            val hatchColor = ios.secondaryLabel.copy(alpha = 0.45f)
            Box(Modifier.padding(start = 6.dp).size(10.dp).clip(RoundedCornerShape(2.5.dp)).drawBehind { hatch(hatchColor) })
            Text(stringResource(R.string.usage_chart_not_recorded), style = style, color = ios.secondaryLabel, maxLines = 1)
        }
    }
}
