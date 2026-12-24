package dev.heeler.android.ui

import androidx.annotation.StringRes
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.staticCompositionLocalOf
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.heeler.android.R
import dev.heeler.android.core.AgentMark
import dev.heeler.android.core.AgentStatus
import dev.heeler.android.core.Tone

/** Optional Haze state for real-time Liquid Glass blur on API 31+ (with tinted fallback on API 28–30). */
val LocalHazeState = staticCompositionLocalOf<HazeState?> { null }

/** Applies Liquid Glass blur + subtle rim stroke when [hazeState] is provided; falls back cleanly otherwise. */
fun Modifier.liquidGlass(
    shape: Shape,
    fallbackColor: Color,
    rimColor: Color,
    hazeState: HazeState?,
    blurRadius: Dp = 20.dp,
): Modifier {
    val clipped = this.clip(shape)
    val surface = if (hazeState != null) {
        clipped.hazeEffect(
            state = hazeState,
            style = HazeStyle(
                backgroundColor = fallbackColor,
                tint = HazeTint(fallbackColor.copy(alpha = 0.72f)),
                blurRadius = blurRadius,
            ),
        )
    } else {
        clipped.background(fallbackColor)
    }
    return surface.border(1.dp, rimColor, shape)
}

// The pieces of iOS chrome the screens share: the glass toolbar capsule and
// circle, the large title, the search field, inset grouped cards, the
// floating tab bar and an agent's status ring with its program mark.

/** The toolbar row above a large title: glass controls at the trailing edge. */
@Composable
fun ToolbarRow(leading: @Composable RowScope.() -> Unit = {}, trailing: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars).padding(horizontal = 20.dp).padding(top = 6.dp).height(44.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        leading()
        Spacer(Modifier.weight(1f))
        trailing()
    }
}

@Composable
fun LargeTitle(title: String) {
    val ios = LocalIos.current
    Text(
        title, style = IosType.largeTitle, color = ios.label,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 10.dp),
    )
}

/** A glass capsule holding toolbar buttons side by side. */
@Composable
fun GlassCapsule(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    val ios = LocalIos.current
    Row(
        modifier.height(44.dp).liquidGlass(CircleShape, ios.glass, ios.glassRim, LocalHazeState.current),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** One button in a [GlassCapsule]. */
@Composable
fun GlassButton(icon: ImageVector, description: String, width: Dp = 52.dp, onClick: () -> Unit) {
    val ios = LocalIos.current
    Box(
        Modifier.width(width).height(44.dp).clickable(onClick = onClick).semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, Modifier.size(22.dp), tint = ios.label) }
}

/** A lone glass circle, as the back button. */
@Composable
fun GlassCircle(icon: ImageVector, description: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    GlassCapsule(modifier) { GlassButton(icon, description, width = 44.dp, onClick = onClick) }
}

/** The search field under a large title. */
@Composable
fun SearchField(query: String, onQuery: (String) -> Unit, placeholder: String) {
    val ios = LocalIos.current
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 8.dp).height(44.dp)
            .clip(CircleShape).background(ios.tertiaryFill).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Glyphs.Magnifyingglass, null, Modifier.size(22.dp), tint = ios.secondaryLabel)
        Spacer(Modifier.width(8.dp))
        BasicTextField(
            query, onQuery, singleLine = true, textStyle = IosType.body.copy(color = ios.label),
            cursorBrush = SolidColor(ios.accent), modifier = Modifier.weight(1f),
            decorationBox = { field ->
                Box {
                    if (query.isEmpty()) Text(placeholder, style = IosType.body, color = ios.secondaryLabel, maxLines = 1)
                    field()
                }
            },
        )
    }
}

/** An inset grouped list's card. */
@Composable
fun InsetCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val ios = LocalIos.current
    Column(
        modifier.fillMaxWidth().padding(horizontal = 20.dp).clip(RoundedCornerShape(24.dp)).background(ios.card),
        content = content,
    )
}

/** A hairline between rows of a card, from [start] to the card's edge. */
@Composable
fun RowSeparator(start: Dp) {
    val ios = LocalIos.current
    Box(Modifier.fillMaxWidth().padding(start = start).height(0.5.dp).background(ios.separator))
}

@Composable
fun Chevron(modifier: Modifier = Modifier) {
    Icon(Glyphs.ChevronRight, null, modifier.size(22.dp), tint = LocalIos.current.tertiaryLabel)
}

/** A section header: the title, then quieter text, then a disclosure chevron. */
@Composable
fun SectionHeader(
    title: String, detail: String?, collapsed: Boolean, onToggle: () -> Unit,
    titleColor: Color = LocalIos.current.label, modifier: Modifier = Modifier,
) {
    val ios = LocalIos.current
    Row(
        modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 20.dp).height(44.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = IosType.subheadline, fontWeight = FontWeight.SemiBold, color = titleColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.width(6.dp))
        Text(detail.orEmpty(), style = IosType.subheadline, color = ios.tertiaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Icon(
            Glyphs.ChevronRight, null,
            Modifier.size(18.dp).rotate(if (collapsed) 0f else 90f), tint = ios.secondaryLabel,
        )
    }
}

enum class HomeTab(@StringRes val titleRes: Int) {
    AGENTS(R.string.tab_agents),
    TERMINALS(R.string.tab_terminals),
    USAGE(R.string.tab_usage),
    HOSTS(R.string.tab_hosts),
}

/** How far a tab's content keeps clear of the floating tab bar. */
val TabBarClearance = 61.dp + 21.dp + 12.dp

/** iOS 26's floating tab bar: a glass capsule, the selected tab in an inner capsule. */
@Composable
fun FloatingTabBar(selected: HomeTab, icons: (HomeTab) -> ImageVector, onSelect: (HomeTab) -> Unit, modifier: Modifier = Modifier) {
    val ios = LocalIos.current
    Row(
        modifier.windowInsetsPadding(WindowInsets.navigationBars).padding(horizontal = 21.dp).padding(bottom = 12.dp)
            .fillMaxWidth().height(61.dp)
            .liquidGlass(CircleShape, ios.glass, ios.glassRim, LocalHazeState.current)
            .padding(horizontal = 4.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HomeTab.entries.forEach { tab ->
            val isSelected = tab == selected
            val tint = if (isSelected) ios.accent else ios.label
            val title = stringResource(tab.titleRes)
            Column(
                Modifier.weight(1f).height(55.dp).clip(CircleShape)
                    .background(if (isSelected) ios.glassSelected else Color.Transparent)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onSelect(tab) }
                    .semantics { contentDescription = title },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(icons(tab), null, Modifier.size(24.dp), tint = tint)
                Text(title, fontSize = 10.sp, fontWeight = FontWeight.Medium, color = tint, maxLines = 1)
            }
        }
    }
}

/** The ink of a status (AgentStatusPalette). */
@Composable
fun AgentStatus.ink(): Color {
    val ios = LocalIos.current
    return when (this) {
        AgentStatus.WORKING -> ios.workingInk
        AgentStatus.DONE -> ios.doneInk
        AgentStatus.BLOCKED, AgentStatus.ERROR -> ios.blockedInk
        else -> ios.mutedInk
    }
}

/** The program's mark, tinted as iOS tints its template, or its monogram. */
@Composable
fun MarkGlyph(mark: AgentMark, size: Dp, tint: Color? = null) {
    val ios = LocalIos.current
    val color = tint ?: (if (ios.dark) mark.tintDark else mark.tint)?.let { Color(android.graphics.Color.parseColor(it)) } ?: ios.label
    val drawable = mark.asset?.let { agentMarks[it] }
    if (drawable != null) {
        Image(painterResource(drawable), null, Modifier.size(size), colorFilter = ColorFilter.tint(color))
    } else {
        Text(mark.monogram, fontSize = (size.value * 0.72f).sp, fontWeight = FontWeight.SemiBold, color = ios.secondaryLabel)
    }
}

/**
 * An agent's avatar (AgentStatusAvatar): the program's mark on a disc inside
 * a ring in its status ink; an open turning arc while working, a hairline
 * when idle.
 */
@Composable
fun AgentAvatar(mark: AgentMark, status: AgentStatus, diameter: Dp = 34.dp) {
    val ios = LocalIos.current
    val ink = status.ink()
    val working = status == AgentStatus.WORKING
    val strong = working || status == AgentStatus.DONE || status == AgentStatus.BLOCKED || status == AgentStatus.ERROR
    val angle = if (working) {
        val turn = rememberInfiniteTransition(label = "ring")
        val value by turn.animateFloat(0f, 360f, infiniteRepeatable(tween(1200, easing = LinearEasing), RepeatMode.Restart), label = "angle")
        value
    } else 0f
    Box(Modifier.size(diameter), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(diameter)) {
            val stroke = if (strong) 2.dp.toPx() else 1.dp.toPx()
            val inset = stroke / 2
            val arcSize = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke)
            val topLeft = androidx.compose.ui.geometry.Offset(inset, inset)
            if (working) {
                drawArc(ink, -50f + angle, 360f * 0.72f, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            } else {
                drawArc(if (strong) ink else ios.separator, 0f, 360f, false, topLeft, arcSize, style = Stroke(stroke))
            }
        }
        val disc = diameter - 8.dp
        Box(Modifier.size(disc).clip(CircleShape).background(ios.tertiaryFill), contentAlignment = Alignment.Center) {
            MarkGlyph(mark, disc * 0.68f)
        }
    }
}

/** A Host's connection state in its badge: a dot, a dashed ring while pending, an arc while reconnecting. */
@Composable
fun ToneBadge(tone: Tone, size: Dp = 8.dp) {
    val ios = LocalIos.current
    val color = when (tone) {
        Tone.CONNECTED -> ios.green.copy(alpha = 0.7f)
        Tone.PENDING, Tone.PAUSED -> ios.secondaryLabel
        Tone.RECONNECTING, Tone.WARNING -> ios.orange.copy(alpha = 0.7f)
        Tone.UNAVAILABLE -> ios.red.copy(alpha = 0.7f)
    }
    val angle = if (tone == Tone.RECONNECTING) {
        val turn = rememberInfiniteTransition(label = "badge")
        val value by turn.animateFloat(0f, 360f, infiniteRepeatable(tween(1000, easing = LinearEasing)), label = "angle")
        value
    } else 0f
    Canvas(Modifier.size(size)) {
        val stroke = 1.5.dp.toPx()
        when (tone) {
            Tone.RECONNECTING -> drawArc(
                color, angle, 360f * 0.7f, false,
                androidx.compose.ui.geometry.Offset(stroke / 2, stroke / 2),
                androidx.compose.ui.geometry.Size(this.size.width - stroke, this.size.height - stroke), style = Stroke(stroke, cap = StrokeCap.Round),
            )
            Tone.PENDING -> drawCircle(
                color, radius = this.size.minDimension / 2 - stroke / 2,
                style = Stroke(stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 1.6.dp.toPx()))),
            )
            else -> drawCircle(color)
        }
    }
}

/** The content padding of a list that scrolls under the floating tab bar. */
val ListUnderTabBar = PaddingValues(bottom = TabBarClearance + 24.dp)
