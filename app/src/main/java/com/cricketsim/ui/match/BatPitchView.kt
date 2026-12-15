package com.cricketsim.ui.match

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import com.cricketsim.logic.BowlingLength
import com.cricketsim.logic.BowlingLine
import com.cricketsim.logic.DeliveryLength
import com.cricketsim.logic.MisExecutedLength
import com.cricketsim.ui.theme.LineWidth
import android.os.SystemClock
import kotlin.math.sin

/**
 * Patch 464: the ball, coming in, for a player who can see the screen.
 *
 * WHY IT EXISTS. Gurshan asked on 15 December for the game to be playable with the eyes as well as the ears: "if someone wants
 * to play with their vision they can also do that". Everything about the delivery is already decided and already said out loud
 * before the rhythm starts (length, line, angle, speed). This draws that same delivery travelling down the pitch, so the words
 * and the picture are one thing rather than two.
 *
 * THE ONE RULE THAT DOES NOT MOVE. The rhythm is the game. The five pulses, their interval (from the ball's speed), the lead-in,
 * the tap that scores the swing, and the vibration and tick on every pulse are untouched: this file draws and nothing else. The
 * ball's position is READ from the same clock the pulses run on — [startMs] and [expectedMs] come straight out of BatTimingStep —
 * and the ball reaches the batter on the fifth pulse, which is the moment the rhythm has always told the player to swing on. If
 * this drawing ever disagreed with the pulses, the pulses would still be right: nothing here feeds back into the timing.
 *
 * WHAT IS DRAWN, and where it comes from. The pitch, the creases and the stumps are decoration. The ball's line across the pitch
 * is the delivery's own [BowlingLine] (outside off, off, middle, leg, outside leg), its bounce is the delivery's own
 * [DeliveryLength] (a bouncer bounces early, a yorker at the batter's feet), and it arrives when the rhythm says it does, which is
 * the ball's speed. Seen from behind the striker, the off side is on the left, the same as the match view's field map.
 *
 * NOT HERE YET: the shot leaving the bat. That needs the screen to stay up for a moment after the tap, which is a change to how
 * every ball feels, and it is a question for Gurshan rather than a change to make quietly.
 */
@Composable
internal fun BatPitchView(
    line: BowlingLine,
    length: DeliveryLength,
    startMs: Long,
    expectedMs: Double,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    // 0 at the moment the rhythm starts, 1 as the ball reaches the bat on the fifth pulse.
    var progress by remember(startMs, expectedMs) { mutableStateOf(0f) }
    LaunchedEffect(startMs, expectedMs) {
        if (startMs == 0L || expectedMs <= 0.0) return@LaunchedEffect
        while (progress < 1f) {
            withFrameNanos { }
            val elapsed = (SystemClock.elapsedRealtime() - startMs).toDouble()
            progress = (elapsed / expectedMs).coerceIn(0.0, 1.0).toFloat()
        }
    }

    // Read into a plain value here so every frame's change recomposes this small composable, rather than relying on a
    // state read inside the draw lambda.
    val p = progress
    val across = lineFraction(line)
    val bounce = bounceFraction(length)

    Canvas(modifier = modifier.fillMaxWidth(0.62f).aspectRatio(0.58f)) {
        val w = size.width
        val h = size.height
        val edge = LineWidth.medium.toPx()
        val pitchWidth = w * 0.30f
        val pitchLeft = (w - pitchWidth) / 2f
        // The pitch, from the bowler's end (top) to the striker's (bottom).
        drawRect(
            color = colors.surfaceVariant,
            topLeft = Offset(pitchLeft, h * 0.04f),
            size = androidx.compose.ui.geometry.Size(pitchWidth, h * 0.92f)
        )
        // The popping crease at the striker's end, and the stumps behind it.
        drawLine(
            color = colors.outline,
            start = Offset(pitchLeft, h * 0.80f),
            end = Offset(pitchLeft + pitchWidth, h * 0.80f),
            strokeWidth = edge
        )
        drawLine(
            color = colors.outline,
            start = Offset(pitchLeft, h * 0.04f),
            end = Offset(pitchLeft + pitchWidth, h * 0.04f),
            strokeWidth = edge
        )
        for (i in 0..2) {
            val x = pitchLeft + pitchWidth * (0.30f + i * 0.20f)
            drawLine(
                color = colors.outline,
                start = Offset(x, h * 0.84f),
                end = Offset(x, h * 0.92f),
                strokeWidth = edge
            )
        }
        // The ball: released from over the stumps at the far end, bouncing where its length says, reaching the crease on the
        // fifth pulse. Its side of the pitch is its line.
        val releaseX = w * 0.5f
        val arrivalX = w * (0.5f + (across - 0.5f) * 0.55f)
        val x = releaseX + (arrivalX - releaseX) * p
        val y = h * (0.08f + 0.76f * p)
        val lift = if (p <= bounce) {
            -h * 0.02f * (p / bounce)
        } else {
            -h * 0.10f * sin(((p - bounce) / (1f - bounce)) * Math.PI).toFloat()
        }
        drawCircle(color = colors.tertiary, radius = w * 0.035f, center = Offset(x, y + lift))
        // Where it pitched, once it has: a faint mark so the length is visible after the ball has gone past it.
        if (p > bounce) {
            drawCircle(
                color = colors.outline,
                radius = w * 0.018f,
                center = Offset(releaseX + (arrivalX - releaseX) * bounce, h * (0.08f + 0.76f * bounce)),
                style = Stroke(width = edge)
            )
        }
    }
}

/** Where across the pitch a line puts the ball, seen from behind the striker: off side on the left, leg side on the right. */
private fun lineFraction(line: BowlingLine): Float = when (line) {
    BowlingLine.OUTSIDE_OFF -> 0.24f
    BowlingLine.OFF_STUMP -> 0.38f
    BowlingLine.MIDDLE_STUMP -> 0.5f
    BowlingLine.LEG_STUMP -> 0.62f
    BowlingLine.OUTSIDE_LEG -> 0.76f
}

/** How far down the pitch the ball pitches, 0 at the bowler's end and 1 at the striker's, from the delivery's own length. */
private fun bounceFraction(length: DeliveryLength): Float = when (length) {
    is BowlingLength -> when (length) {
        BowlingLength.BOUNCER -> 0.16f
        BowlingLength.SHORT -> 0.28f
        BowlingLength.BACK_OF_LENGTH -> 0.44f
        BowlingLength.GOOD_LENGTH -> 0.58f
        BowlingLength.FULL -> 0.74f
        BowlingLength.HALF_VOLLEY -> 0.84f
        BowlingLength.YORKER -> 0.93f
    }
    is MisExecutedLength -> when (length) {
        MisExecutedLength.FULL_TOSS -> 0.80f
        MisExecutedLength.LOW_FULL_TOSS -> 0.90f
        else -> 0.58f
    }
}
