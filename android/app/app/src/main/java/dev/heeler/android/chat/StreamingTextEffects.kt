package dev.heeler.android.chat

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.dp

/**
 * Lightweight streaming text effects compatible with API 28–37 with zero
 * offscreen/AGSL overhead.
 */
object StreamingTextEffects {
    private val trailingAlphas = floatArrayOf(0.88f, 0.76f, 0.62f, 0.48f, 0.32f, 0.16f)

    /**
     * Slices [source] at a safe grapheme cluster boundary and applies a
     * descending alpha fade across the trailing 6 graphemes while [isStreaming].
     */
    fun sliceWithTrailingFade(
        source: AnnotatedString,
        visibleGraphemes: Int,
        baseColor: Color,
        isStreaming: Boolean,
    ): AnnotatedString {
        if (visibleGraphemes <= 0) return AnnotatedString("")
        val boundaries = TypewriterEngine.graphemeBoundaries(source.text)
        val total = boundaries.size
        val shown = visibleGraphemes.coerceAtMost(total)
        val endChar = if (shown == total) source.length else boundaries[shown - 1]
        val sliced = source.subSequence(0, endChar)
        if (!isStreaming || shown == 0) return sliced

        val fadeCount = minOf(trailingAlphas.size, shown)
        return buildAnnotatedString {
            append(sliced)
            for (offset in 0 until fadeCount) {
                val graphemeIndex = shown - fadeCount + offset
                val charStart = if (graphemeIndex == 0) 0 else boundaries[graphemeIndex - 1]
                val charEnd = boundaries[graphemeIndex]
                addStyle(
                    SpanStyle(color = baseColor.copy(alpha = trailingAlphas[offset])),
                    charStart,
                    charEnd,
                )
            }
        }
    }
}

/** Subtle breathing cursor pill displayed at the end of live streaming text. */
@Composable
fun StreamingCursor(color: Color, modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "stream-cursor")
    val alpha by transition.animateFloat(
        initialValue = 0.25f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 520, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "cursor-alpha",
    )
    Box(
        modifier
            .size(width = 6.dp, height = 14.dp)
            .background(color.copy(alpha = alpha), RoundedCornerShape(3.dp)),
    )
}

/** Soft horizontal shimmer sweep for "Thinking…" / "Working for …" headers. */
@Composable
fun ShimmerText(
    text: String,
    style: TextStyle,
    baseColor: Color,
    highlightColor: Color,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "thinking-shimmer")
    val progress by transition.animateFloat(
        initialValue = -1f,
        targetValue = 2f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "shimmer-x",
    )
    val brush = Brush.linearGradient(
        colors = listOf(baseColor, highlightColor, baseColor),
        start = Offset(progress * 260f, 0f),
        end = Offset(progress * 260f + 160f, 0f),
    )
    Text(text = text, style = style.copy(brush = brush), modifier = modifier)
}
