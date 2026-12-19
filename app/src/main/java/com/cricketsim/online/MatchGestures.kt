package com.cricketsim.online

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/** Patch 518: the three gestures a player has on the match screen itself. */
internal enum class MatchGesture { LEFT, RIGHT, DOWN }

private const val MATCH_GESTURE_THRESHOLD_DP = 64f

/**
 * Patch 518: the match screen's own gestures - two fingers to the left for the ping, down for the chat, right for a voice message.
 *
 * WHY THE SCREEN-READER FLAG IS PASSED IN. With TalkBack running, a two-finger gesture reaches the app as ONE finger's drag, because TalkBack keeps
 * the other one for exploring; that is how every other gesture in this game already works (the run page, the batting surface, the fielding surface).
 * With TalkBack off, one finger's drag is a scroll and must stay one, so a gesture here only counts when the player really used two fingers. The flag
 * is what tells the two cases apart, and it is read by the caller, which has the context.
 *
 * WHY NOTHING IS CONSUMED. The page behind this scrolls, and a blind player scrolls it with a two-finger swipe. Consuming the drag would take that
 * away. Nothing here consumes, so the swipe still scrolls; it also asks for the thing the player asked for, and the page it opens covers the scroll.
 *
 * One decision per touch: the first direction that crosses the threshold is the whole gesture, and the rest of that touch is ignored, so a long drag
 * cannot ask for the ping and then the chat.
 */
internal fun Modifier.matchGestures(touchExploration: Boolean, onGesture: (MatchGesture) -> Unit): Modifier = composed {
    val latest = rememberUpdatedState(onGesture)
    pointerInput(touchExploration) {
        val threshold = MATCH_GESTURE_THRESHOLD_DP.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val startX = down.position.x
            val startY = down.position.y
            var fired = false
            while (!fired) {
                val event = awaitPointerEvent()
                if (event.changes.isEmpty()) break
                val pressed = event.changes.count { it.pressed }
                if (pressed == 0) break
                if (!touchExploration && pressed < 2) continue
                val change = event.changes.firstOrNull { it.pressed } ?: break
                val dx = change.position.x - startX
                val dy = change.position.y - startY
                if (abs(dx) >= threshold && abs(dx) > abs(dy)) {
                    fired = true
                    latest.value(if (dx < 0f) MatchGesture.LEFT else MatchGesture.RIGHT)
                } else if (dy >= threshold && abs(dy) > abs(dx)) {
                    fired = true
                    latest.value(MatchGesture.DOWN)
                }
            }
        }
    }
}
