// SPDX-License-Identifier: GPL-3.0-only
package do_.linux.lindo

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import do_.linux.lindo.ui.components.LinDoIcons as Icons

// Opening a thread creates a new list, even when changing filters on the same topic.
private data class BackPage(val panel: Panel, val board: Board, val list: LazyListState)

private fun WatchState.backPage(): BackPage? {
    if (writing || web != null || (panel == Panel.READER && target == null && board == Board())) return null
    return BackPage(panel, board, state)
}

private enum class SwipeEnd { REBOUND, DISMISS }

private class SwipeMotion {
    var progress by mutableFloatStateOf(0f)
    var end by mutableStateOf<SwipeEnd?>(null)
}

private suspend fun PointerInputScope.trackBackSwipe(motion: SwipeMotion) {
    val velocity = VelocityTracker()
    awaitEachGesture {
        velocity.resetTracking()
        trackDrag(motion, velocity)
    }
}

private suspend fun AwaitPointerEventScope.trackDrag(motion: SwipeMotion, velocity: VelocityTracker) {
    val down = awaitFirstDown(requireUnconsumed = false)
    val width = size.width
    if (motion.end != null || width <= 0) return
    velocity.addPointerInputChange(down)
    var dragging = false
    var dismiss = false
    try {
        while (true) {
            // Children see Main first, including code blocks, tables and text selection.
            val change = awaitPointerEvent(PointerEventPass.Main).changes.singleOrNull() ?: break
            if (change.id != down.id || change.isConsumed || size.width != width) break
            val delta = change.position - down.position
            velocity.addPointerInputChange(change)
            if (!dragging) {
                if (!change.pressed) break
                val held = change.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis
                when (backSwipeStart(delta.x, delta.y, viewConfiguration.touchSlop, held)) {
                    SwipeStart.WAIT -> continue
                    SwipeStart.PASS -> break
                    SwipeStart.DRAG -> dragging = true
                }
            }
            change.consume()
            motion.progress = backSwipeProgress(delta.x, width)
            if (!change.pressed) {
                dismiss = shouldSwipeBack(motion.progress, velocity.calculateVelocity().x / density)
                break
            }
        }
    } finally {
        if (dragging) motion.end = if (dismiss) SwipeEnd.DISMISS else SwipeEnd.REBOUND
    }
}

@Composable internal fun WatchSwipeBack(s: WatchState, content: @Composable () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val lifecycleState by lifecycle.currentStateAsState()
    val active = lifecycleState == Lifecycle.State.RESUMED
    val page = s.backPage()
    val motion = remember(page, active) { SwipeMotion() }
    val end = motion.end
    BackHandler(page != null || s.writing) {
        if (motion.end != SwipeEnd.DISMISS && (s.writing || page == s.backPage())) s.back()
    }
    LaunchedEffect(motion, end) {
        if (end == null) return@LaunchedEffect
        val dismiss = end == SwipeEnd.DISMISS
        animate(motion.progress, if (dismiss) 1f else 0f,
            animationSpec = if (dismiss) tween(160) else spring(dampingRatio = 1f, stiffness = 550f)
        ) { value, _ -> motion.progress = value }
        // Recheck synchronously in case another navigation arrived before recomposition.
        if (dismiss && page != null && lifecycle.currentState == Lifecycle.State.RESUMED &&
            page == s.backPage()) {
            // Leave this layer offscreen and locked until the new page replaces it.
            s.back()
            return@LaunchedEffect
        }
        motion.progress = 0f
        motion.end = null
    }

    // Keep pointer coordinates stationary. Only the two graphics layers read progress per frame.
    Box(Modifier.fillMaxSize().clipToBounds().background(Background).pointerInput(motion) {
        if (active && page != null) trackBackSwipe(motion)
    }) {
        Icon(Icons.ArrowLeft, null, tint = Gold,
            modifier = Modifier.align(AbsoluteAlignment.CenterLeft).absolutePadding(left = 14.dp).size(36.dp)
                .graphicsLayer {
                    val reveal = (motion.progress / BACK_SWIPE_DISTANCE).coerceIn(0f, 1f)
                    alpha = minOf(reveal, (1f - motion.progress) * 4f)
                    translationX = -size.width * .8f * (1f - reveal)
                    scaleX = .72f + .28f * reveal
                    scaleY = scaleX
                }.background(Color(0xff302613), CircleShape).padding(7.dp))
        Box(Modifier.matchParentSize().graphicsLayer {
            translationX = size.width * motion.progress
            scaleX = 1f - .045f * (motion.progress / BACK_SWIPE_DISTANCE).coerceIn(0f, 1f)
            scaleY = scaleX
        }) { content() }
        if (end != null) {
            // Keep taps off the moving buttons until the animation has settled.
            Box(Modifier.matchParentSize().pointerInput(Unit) {
                awaitEachGesture { awaitFirstDown(requireUnconsumed = false).consume() }
            })
        }
    }
}
