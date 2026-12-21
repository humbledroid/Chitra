package com.humbledroid.chitra.player

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/**
 * What the player does with each gesture. All values are cumulative since the
 * gesture started, so the handler never has to integrate deltas itself.
 */
interface PlayerGestureHandler {
    fun onTap(position: Offset, size: IntSize)

    /** Horizontal swipe: scrub. [fraction] is horizontal travel / screen width. */
    fun onScrubStart()
    fun onScrub(fraction: Float)
    fun onScrubEnd()

    /** Long press: speed. [steps] is how many speed rungs the finger has slid, signed. */
    fun onHoldStart()
    fun onHoldStep(steps: Int)
    fun onHoldEnd()

    /** Vertical swipe: brightness (left half) / volume (right half). [fraction] > 0 is up. */
    fun onVerticalStart(leftHalf: Boolean)
    fun onVertical(fraction: Float)
    fun onVerticalEnd()

    /** Two-finger pinch. */
    fun onPinchEnd(totalScale: Float)
}

private sealed interface Decision {
    data class Tap(val position: Offset) : Decision
    data object Horizontal : Decision
    data object Vertical : Decision
    data object Hold : Decision
    data object Pinch : Decision
}

/** How long a still finger waits before it becomes a speed hold. */
private const val HOLD_MS = 300L

/**
 * One gesture detector for the whole video area, so the gestures can't fight each other.
 *
 * The first 300 ms decide what the touch is:
 *  - finger lifts            → tap (single/double handled by the handler)
 *  - moves past slop, mostly sideways → scrub
 *  - moves past slop, mostly vertical → brightness / volume
 *  - a second finger lands    → pinch
 *  - stays still for 300 ms   → speed hold; sliding left/right afterwards changes the speed
 *    instead of seeking, one rung per 36 dp.
 */
fun Modifier.playerGestures(enabled: Boolean, handler: PlayerGestureHandler): Modifier =
    pointerInput(enabled, handler) {
        if (!enabled) return@pointerInput
        val holdStepPx = 36.dp.toPx()

        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val slop = viewConfiguration.touchSlop
            val decision = withTimeoutOrNull(HOLD_MS) { decide(down, slop) } ?: Decision.Hold

            when (decision) {
                is Decision.Tap -> handler.onTap(decision.position, size)

                Decision.Horizontal -> {
                    handler.onScrubStart()
                    track(down.id, down.position) { handler.onScrub(it.x / size.width) }
                    handler.onScrubEnd()
                }

                Decision.Vertical -> {
                    handler.onVerticalStart(leftHalf = down.position.x < size.width / 2f)
                    track(down.id, down.position) { handler.onVertical(-it.y / size.height) }
                    handler.onVerticalEnd()
                }

                Decision.Hold -> {
                    handler.onHoldStart()
                    var lastStep = 0
                    track(down.id, down.position) {
                        val step = (it.x / holdStepPx).toInt()
                        if (step != lastStep) {
                            lastStep = step
                            handler.onHoldStep(step)
                        }
                    }
                    handler.onHoldEnd()
                }

                Decision.Pinch -> {
                    var scale = 1f
                    do {
                        val event = awaitPointerEvent()
                        scale *= event.calculateZoom()
                        event.changes.forEach { it.consume() }
                    } while (event.changes.any { it.pressed })
                    handler.onPinchEnd(scale)
                }
            }
        }
    }

private suspend fun AwaitPointerEventScope.decide(down: PointerInputChange, slop: Float): Decision {
    while (true) {
        val event = awaitPointerEvent()
        if (event.changes.count { it.pressed } >= 2) return Decision.Pinch
        val change = event.changes.firstOrNull { it.id == down.id } ?: return Decision.Tap(down.position)
        if (!change.pressed) {
            change.consume()
            return Decision.Tap(change.position)
        }
        val travel = change.position - down.position
        if (travel.getDistance() > slop) {
            change.consume()
            return if (abs(travel.x) > abs(travel.y)) Decision.Horizontal else Decision.Vertical
        }
    }
}

/** Follows one finger until it lifts, reporting its offset from [origin]. */
private suspend fun AwaitPointerEventScope.track(id: PointerId, origin: Offset, onMove: (Offset) -> Unit) {
    while (true) {
        val event = awaitPointerEvent()
        val change = event.changes.firstOrNull { it.id == id } ?: return
        change.consume()
        if (!change.pressed) return
        onMove(change.position - origin)
    }
}
