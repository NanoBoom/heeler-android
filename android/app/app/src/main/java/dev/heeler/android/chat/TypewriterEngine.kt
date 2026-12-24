package dev.heeler.android.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.flow.first
import java.text.BreakIterator

/**
 * 60/90/120Hz grapheme-safe typewriter progression engine.
 *
 * Uses `BreakIterator.getCharacterInstance()` so CJK, combining marks, and ZWJ
 * emoji are never split mid-cluster. Adapts reveal speed dynamically to backlog
 * so large bursts converge cleanly within ~0.5–1.2 seconds.
 */
object TypewriterEngine {
    const val DEFAULT_BASE_RATE = 70f
    const val DEFAULT_CATCH_UP_GAIN = 3.5f
    const val DEFAULT_MAX_RATE = 900f

    /** Returns character end indices for every grapheme cluster in [text]. */
    fun graphemeBoundaries(text: String): IntArray {
        if (text.isEmpty()) return IntArray(0)
        val iter = BreakIterator.getCharacterInstance()
        iter.setText(text)
        val result = ArrayList<Int>(text.length)
        var end = iter.next()
        while (end != BreakIterator.DONE) {
            result.add(end)
            end = iter.next()
        }
        return result.toIntArray()
    }

    /** Counts total Unicode grapheme clusters in [text]. */
    fun graphemeCount(text: String): Int = graphemeBoundaries(text).size

    /** Counts matching leading Unicode grapheme clusters shared by [a] and [b]. */
    fun commonPrefixGraphemes(a: String, b: String): Int {
        if (a.isEmpty() || b.isEmpty()) return 0
        val boundsA = graphemeBoundaries(a)
        val boundsB = graphemeBoundaries(b)
        val limit = minOf(boundsA.size, boundsB.size)
        var startA = 0
        var startB = 0
        var matched = 0
        for (i in 0 until limit) {
            val endA = boundsA[i]
            val endB = boundsB[i]
            val lenA = endA - startA
            val lenB = endB - startB
            if (lenA != lenB || !a.regionMatches(startA, b, startB, lenA)) {
                break
            }
            matched += 1
            startA = endA
            startB = endB
        }
        return matched
    }

    /** Slices [text] to at most [maxGraphemes] complete Unicode grapheme clusters. */
    fun sliceGraphemes(text: String, maxGraphemes: Int): String {
        if (maxGraphemes <= 0) return ""
        val boundaries = graphemeBoundaries(text)
        if (maxGraphemes >= boundaries.size) return text
        return text.substring(0, boundaries[maxGraphemes - 1])
    }

    /**
     * Advances [revealed] toward [target] using frame delta [dtSeconds].
     * Clamps `dtSeconds` to 50ms so background pauses never teleport abruptly.
     */
    fun computeAdvance(
        revealed: Float,
        target: Int,
        dtSeconds: Float,
        baseRate: Float = DEFAULT_BASE_RATE,
        catchUpGain: Float = DEFAULT_CATCH_UP_GAIN,
        maxRate: Float = DEFAULT_MAX_RATE,
    ): Float {
        if (target <= 0) return 0f
        if (revealed >= target.toFloat()) return target.toFloat()
        val backlog = (target - revealed).coerceAtLeast(0f)
        val rate = (baseRate + backlog * catchUpGain).coerceAtMost(maxRate)
        val clampedDt = dtSeconds.coerceIn(0f, 0.05f)
        val next = (revealed + rate * clampedDt).coerceAtMost(target.toFloat())
        return if (target - next < 0.5f) target.toFloat() else next
    }

    /**
     * Strict replay policy: cached history, initial-mount messages, and older
     * pages always appear immediately with `Int.MAX_VALUE`.
     */
    fun shouldAnimate(isFromCache: Boolean, wasPresentAtMount: Boolean, isLiveArrival: Boolean): Boolean =
        !isFromCache && !wasPresentAtMount && isLiveArrival
}

/**
 * Drives a grapheme reveal budget via `withFrameNanos`, synchronized to the
 * display refresh rate (60/90/120Hz).
 */
@Composable
fun rememberTypewriterBudget(
    key: Any,
    targetGraphemes: Int,
    animate: Boolean,
    initialGraphemes: Int = 0,
): Int {
    if (!animate) return Int.MAX_VALUE
    val latestTarget by rememberUpdatedState(targetGraphemes)
    var revealed by remember(key) {
        mutableFloatStateOf(initialGraphemes.coerceIn(0, targetGraphemes.coerceAtLeast(0)).toFloat())
    }
    LaunchedEffect(key) {
        var lastNanos = 0L
        while (true) {
            val target = latestTarget
            if (revealed > target.toFloat()) {
                revealed = target.toFloat()
                lastNanos = 0L
            }
            if (revealed >= target.toFloat()) {
                lastNanos = 0L
                snapshotFlow { latestTarget }.first { it != target }
                continue
            }
            withFrameNanos { nanos ->
                val dt = if (lastNanos == 0L) 1f / 60f else (nanos - lastNanos) / 1_000_000_000f
                lastNanos = nanos
                revealed = TypewriterEngine.computeAdvance(revealed, latestTarget, dt)
            }
        }
    }
    return revealed.toInt().coerceIn(0, targetGraphemes.coerceAtLeast(0))
}
