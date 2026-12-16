package dev.heeler.android.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

// A list row's swipe actions and context menu, as SwiftUI's `swipeActions`
// and `contextMenu` give an iOS list row.

/** One button a row's swipe reveals. */
data class SwipeAction(val title: String, val icon: ImageVector, val tint: Color, val onClick: () -> Unit)

private val SwipeButtonWidth = 74.dp

/**
 * A row that opens on tap, shows [menu] on a long press, and reveals
 * [leading] actions when swiped right and [trailing] ones when swiped left; a
 * full swipe runs the first. [background] is the row's resting fill, which
 * hides the buttons until the row moves.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ActionRow(
    background: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leading: List<SwipeAction> = emptyList(),
    trailing: List<SwipeAction> = emptyList(),
    menu: List<MenuSection> = emptyList(),
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val offset = remember { Animatable(0f) }
    var width by remember { mutableIntStateOf(0) }
    var menuOpen by remember { mutableStateOf(false) }
    val button = with(LocalDensity.current) { SwipeButtonWidth.toPx() }
    val open = remember(leading.size, trailing.size, button) { button * leading.size to -button * trailing.size }

    fun settle(to: Float) = scope.launch { offset.animateTo(to, spring(stiffness = Spring.StiffnessMediumLow)) }
    fun run(action: SwipeAction) {
        settle(0f)
        action.onClick()
    }

    Box(modifier.fillMaxWidth().clipToBounds().onSizeChanged { width = it.width }) {
        val x = offset.value
        if (x != 0f) Box(Modifier.matchParentSize()) {
            val revealed = with(LocalDensity.current) { abs(x).toDp() }
            if (x > 0f) SwipeButtons(leading, Modifier.align(Alignment.CenterStart).width(revealed), ::run)
            else SwipeButtons(trailing, Modifier.align(Alignment.CenterEnd).width(revealed), ::run)
        }
        Box(
            Modifier
                .offset { IntOffset(offset.value.roundToInt(), 0) }
                .background(background)
                .draggable(
                    orientation = Orientation.Horizontal,
                    enabled = leading.isNotEmpty() || trailing.isNotEmpty(),
                    state = rememberDraggableState { delta ->
                        val min = if (trailing.isEmpty()) 0f else -width.toFloat()
                        val max = if (leading.isEmpty()) 0f else width.toFloat()
                        scope.launch { offset.snapTo((offset.targetValue + delta).coerceIn(min, max)) }
                    },
                    onDragStopped = { velocity ->
                        val at = offset.value
                        val full = width * 0.6f
                        when {
                            at > full -> run(leading.first())
                            -at > full -> run(trailing.first())
                            at > 0f && (at > open.first / 2 || velocity > 1500f) -> settle(open.first)
                            at < 0f && (-at > -open.second / 2 || velocity < -1500f) -> settle(open.second)
                            else -> settle(0f)
                        }
                    },
                )
                .combinedClickable(
                    onClick = { if (abs(offset.value) > 1f) settle(0f) else onClick() },
                    onLongClick = if (menu.isEmpty()) null else {
                        {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            settle(0f)
                            menuOpen = true
                        }
                    },
                ),
        ) { content() }
        IosMenu(menuOpen, { menuOpen = false }, menu)
    }
}

/** The revealed buttons, sharing the uncovered width, each its tint with a white symbol and title. */
@Composable
private fun SwipeButtons(actions: List<SwipeAction>, modifier: Modifier, run: (SwipeAction) -> Unit) {
    Row(modifier.fillMaxHeight()) {
        actions.forEach { action ->
            Column(
                Modifier.weight(1f).fillMaxHeight().background(action.tint).clickable { run(action) },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
            ) {
                Icon(action.icon, null, Modifier.size(20.dp), tint = Color.White)
                Text(action.title, style = IosType.caption, fontWeight = FontWeight.Medium, color = Color.White, maxLines = 1, overflow = TextOverflow.Clip)
            }
        }
    }
}
