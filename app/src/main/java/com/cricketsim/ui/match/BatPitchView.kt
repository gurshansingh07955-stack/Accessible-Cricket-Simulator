package com.cricketsim.ui.match

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import com.cricketsim.logic.BowlingLength
import com.cricketsim.logic.BowlingQualityTier
import com.cricketsim.logic.BowlingLine
import com.cricketsim.logic.DeliveryLength
import com.cricketsim.logic.FieldPlacement
import com.cricketsim.logic.MisExecutedLength
import com.cricketsim.logic.NamedShot
import android.os.SystemClock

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
 * THE SHOT LEAVING THE BAT (patch 466). Once the swing is scored the ball leaves the bat along the shot the player chose, for about
 * half a second, so the shot can be seen rather than only heard. That half second is presentation and nothing else: the ball is
 * simulated and its result is spoken the instant the swing is scored, exactly as before, and the screen's exit is the only thing
 * that waits - and only when Graphics is on. With Graphics off this whole file draws nothing and the screen closes on the tap as it
 * always did.
 *
 * WHAT THE DEPARTURE IS AND IS NOT. It is the shot's own direction (a cut goes square on the off side, a pull square on the leg, a
 * drive through the covers) and it is longer for better timing. It is not the ball's simulated result: whether that shot was caught
 * at deep point or ran away for four is decided by the engine and said out loud, and is not claimed by this drawing.
 */
@Composable
internal fun BatPitchView(
    fielders: List<FieldPlacement>,
    line: BowlingLine,
    length: DeliveryLength,
    startMs: Long,
    expectedMs: Double,
    // Patch 466: the shot, once it has been played. Null shot = the swing has not been scored yet, so nothing has left the bat.
    shot: NamedShot? = null,
    tier: BowlingQualityTier? = null,
    modifier: Modifier = Modifier
) {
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

    // The departure, from the moment the swing is scored: 0 at the bat, 1 where the shot ends.
    var out by remember(shot) { mutableStateOf(0f) }
    LaunchedEffect(shot) {
        if (shot == null) return@LaunchedEffect
        val started = SystemClock.elapsedRealtime()
        while (out < 1f) {
            withFrameNanos { }
            val elapsed = (SystemClock.elapsedRealtime() - started).toDouble()
            out = (elapsed / SHOT_HOLD_MS).coerceIn(0.0, 1.0).toFloat()
        }
    }

    val p = progress
    val away = out
    val across = lineFraction(line)
    val bounce = bounceFraction(length)
    // The ball's own line, from the bowler's end to the crease, in the ground picture's coordinates.
    val releaseX = 0.5f
    val releaseY = 0.20f
    val arrivalX = 0.5f + (across - 0.5f) * 0.22f
    val arrivalY = 0.80f
    val ballX = releaseX + (arrivalX - releaseX) * p
    val ballY = releaseY + (arrivalY - releaseY) * p
    val pitchMark = if (p > bounce) {
        val mx = releaseX + (arrivalX - releaseX) * bounce
        mx to (releaseY + (arrivalY - releaseY) * bounce)
    } else {
        null
    }
    val ball: BallMark = if (shot == null) {
        BallMark(ballX, ballY, 0.035f)
    } else {
        val path = departurePath(shot, tier)
        val toX = arrivalX + path.first
        val toY = arrivalY + path.second
        val bx = arrivalX + (toX - arrivalX) * away
        val by = arrivalY + (toY - arrivalY) * away
        BallMark(bx, by, 0.035f * (1f - 0.45f * away), from = arrivalX to arrivalY)
    }
    FieldGroundView(
        spots = fieldSpots(fielders),
        ball = ball,
        pitchMark = pitchMark,
        // The striker is at the bottom of this picture, so the pitch runs most of the way down it.
        pitchTop = 0.18f,
        pitchBottom = 0.82f,
        // Three quarters of the screen: big enough to read the gaps, small enough to leave room for the rhythm's own words.
        modifier = modifier.fillMaxWidth(0.72f)
    )
}

/** How long the shot is drawn leaving the bat. Presentation only: the ball is simulated and spoken before this starts. */
internal const val SHOT_HOLD_MS = 480L

/**
 * Where a shot sends the ball, as a fraction of the drawing: x positive is the leg side (right), y positive is behind the striker
 * (down). Longer for better timing, so a well-timed shot visibly travels further than a mishit.
 */
private fun departurePath(shot: NamedShot?, tier: BowlingQualityTier?): Pair<Float, Float> {
    val base: Pair<Float, Float> = when (shot) {
        null, NamedShot.LEAVE -> 0.00f to 0.55f
        NamedShot.FORWARD_DEFENSE, NamedShot.BACKWARD_DEFENSE, NamedShot.SHORT_PUNCH -> 0.08f to -0.18f
        NamedShot.STRAIGHT_DRIVE, NamedShot.ON_DRIVE -> 0.22f to -0.52f
        NamedShot.OFF_DRIVE, NamedShot.COVER_DRIVE -> -0.48f to -0.42f
        NamedShot.SQUARE_DRIVE, NamedShot.CUT_SHOT, NamedShot.LATE_CUT, NamedShot.UPPER_CUT -> -0.60f to -0.14f
        NamedShot.PULL_SHOT, NamedShot.HOOK_SHOT -> 0.60f to -0.14f
        NamedShot.LEG_GLANCE_FLICK -> 0.42f to -0.18f
        NamedShot.SWEEP_SHOT -> 0.50f to -0.10f
        NamedShot.REVERSE_SWEEP -> -0.50f to -0.10f
        NamedShot.SCOOP_SHOT -> 0.18f to 0.62f
        NamedShot.HELICOPTER_SHOT, NamedShot.SWITCH_HIT -> -0.28f to -0.58f
    }
    val scale = when (tier) {
        BowlingQualityTier.PERFECT -> 1.00f
        BowlingQualityTier.IDEAL -> 0.94f
        BowlingQualityTier.GOOD -> 0.82f
        BowlingQualityTier.BAD -> 0.52f
        BowlingQualityTier.VERY_BAD -> 0.34f
        null -> 0.70f
    }
    return (base.first * scale) to (base.second * scale)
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
