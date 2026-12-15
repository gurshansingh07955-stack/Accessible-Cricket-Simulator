package com.cricketsim.ui.match

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.cricketsim.logic.BallOutcome
import com.cricketsim.logic.FieldPlacement
import com.cricketsim.logic.FieldingDepth
import com.cricketsim.logic.FieldingSector
import com.cricketsim.logic.FieldingSystem
import com.cricketsim.ui.theme.Corners
import com.cricketsim.ui.theme.LineWidth
import com.cricketsim.ui.theme.Space
import com.cricketsim.ui.theme.Touch

/**
 * Patch 470: the ball that has just been bowled, drawn.
 *
 * WHAT IT IS. The result as the biggest thing on the card, then what the batter did with it and where it went, then how it ended or how
 * fast it was, and a small ground with the ball marked in the sector it went to. It sits on the match screen under the over strip, so a
 * sighted player can see what the last ball did without reading the commentary.
 *
 * WHAT IT IS NOT. It is not a second thing to read. Everything on it is already spoken on that screen, in the commentary line the ball
 * produced, and the card is cleared from the accessibility tree as a whole: no stop, no label, no reading. It is drawn only when
 * Graphics is on; with Graphics off it is not composed at all.
 *
 * COLOUR CARRIES NOTHING: every figure and every word is printed. The fills and the edge are the palette's own tokens.
 *
 * WHERE IT WENT IS DRAWN, NOT INVENTED. The engine records the sector a shot went to; the mark is that sector on the same ground the
 * match view draws, at the boundary for a four, a six or a ball in the air and inside the circle otherwise. The engine is not touched.
 */
@Composable
internal fun LastBallCard(ball: BallOutcome, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(Corners.large)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surfaceVariant)
            .border(LineWidth.hairline, colors.outlineVariant, shape)
            .padding(horizontal = Space.s16, vertical = Space.s12)
            .clearAndSetSemantics { }
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = ballLabel(ball),
                style = MaterialTheme.typography.displaySmall
            )
            Spacer(modifier = Modifier.width(Space.s12))
            Column(modifier = Modifier.weight(1f)) {
                Text(text = shotLine(ball), style = MaterialTheme.typography.titleMedium)
                Text(
                    text = outcomeLine(ball),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant
                )
            }
            markFor(ball)?.let { mark ->
                Spacer(modifier = Modifier.width(Space.s12))
                FieldGroundView(
                    spots = emptyList(),
                    modifier = Modifier.size(Touch.minimum),
                    ball = BallMark(x = mark.first, y = mark.second, radius = 0.11f)
                )
            }
        }
    }
}

/** Where the ball went, as picture coordinates on the same ground the match view draws: mirrored so the off side is on the left. */
private fun markFor(ball: BallOutcome): Pair<Float, Float>? {
    val sector: FieldingSector = ball.shotSector ?: return null
    val depth = if (ball.runs >= 4 || ball.shotAerial) FieldingDepth.DEEP else FieldingDepth.SHORT
    val coords = FieldingSystem.getPositionCoords(FieldPlacement(playerId = "", sector = sector, depth = depth))
    return (1.0 - coords.x).toFloat() to coords.y.toFloat()
}

/** What the batter did, and the sector it went to, in the engine's own words rather than a second set written by hand. */
private fun shotLine(ball: BallOutcome): String {
    if (ball.leftAlone) return "Left alone"
    val shot = ball.shot ?: return "No shot"
    val sector = ball.shotSector ?: return words(shot.name)
    return "${words(shot.name)} to ${words(sector.name)}"
}

/** How it ended, or failing that how fast it came. */
private fun outcomeLine(ball: BallOutcome): String = when {
    ball.isWicket -> {
        val how = ball.dismissalType?.let { words(it.name).replaceFirstChar { c -> c.uppercase() } } ?: "Out"
        val where = ball.fielderPosition?.let { " $it" }.orEmpty()
        "$how$where"
    }
    ball.isWide -> "Wide"
    ball.isNoBall -> "No ball"
    ball.byes > 0 -> if (ball.byes == 1) "1 bye" else "${ball.byes} byes"
    ball.legByes > 0 -> if (ball.legByes == 1) "1 leg bye" else "${ball.legByes} leg byes"
    ball.droppedCatch -> "Caught dropped"
    ball.speedKmh != null -> "${ball.speedKmh} km/h"
    else -> "Off the bat"
}

/** The engine's own name, printed: "COVER_DRIVE" reads as "cover drive", so the drawing cannot drift from the model. */
private fun words(name: String): String = name.lowercase().replace('_', ' ')
