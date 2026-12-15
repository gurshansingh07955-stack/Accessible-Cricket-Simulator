package com.cricketsim.ui.match

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import com.cricketsim.logic.FieldPlacement
import com.cricketsim.logic.FieldingSystem
import com.cricketsim.ui.theme.LineWidth
import com.cricketsim.ui.theme.Space

/**
 * Patch 467: the ground, drawn once, for every screen that needs it.
 *
 * WHY IT IS ITS OWN FILE. The match view draws the field, and the batting screen is about to draw the same field with the ball coming
 * in over it. Two copies of the same geometry drift: one gets the mirror fixed and the other does not. So the drawing lives here, and
 * both screens call it. The engine's own layout function, FieldingSystem.getPositionCoords, stays the only thing that decides where a
 * fielder stands.
 *
 * MIRRORED ON PURPOSE. The engine's sector angles run clockwise from straight, which puts the off side on the right of its own grid.
 * Drawn from behind the striker the off side is on the left, so x is mirrored here (1 - x). The engine is untouched: each man is still
 * in his own sector and depth, and the depth still decides how far out he stands.
 *
 * IT IS A SCHEMATIC, not a survey: the engine's CLOSE radius is a tenth of the ground, so a slip stands nearer the middle of the
 * picture than he does in life. Making that true to life is a change to the engine's geometry, not to this drawing.
 *
 * NO SEMANTICS OF ITS OWN. Nothing here is focusable or clickable, so it cannot swallow a tap or add a stop. The screen that uses it
 * decides what, if anything, is said about the picture.
 */

/** One fielder as the drawing needs him: his number, and where he stands in the picture (0-1 across, 0-1 down). */
internal data class FieldSpot(val number: Int, val x: Float, val y: Float)

/** The ball, in the same picture coordinates, with the trail it has already travelled if it has one. */
internal data class BallMark(val x: Float, val y: Float, val radius: Float, val from: Pair<Float, Float>? = null)

/** Every fielder, from the engine's own sector and depth, mirrored so the off side falls on the left. */
internal fun fieldSpots(placements: List<FieldPlacement>): List<FieldSpot> =
    placements.mapIndexed { index, spot ->
        val coords = FieldingSystem.getPositionCoords(spot)
        FieldSpot(number = index + 1, x = (1.0 - coords.x).toFloat(), y = coords.y.toFloat())
    }

/**
 * The ground: the rope, the pitch, the creases, the stumps and the fielders, with the ball on top if the caller has one.
 *
 * @param pitchTop where the bowler's end of the pitch sits, 0 at the top of the picture. A top-down ground view uses a short pitch
 *   near the middle; the batting screen, where the striker is at the bottom of the picture, uses a long one.
 */
@Composable
internal fun FieldGroundView(
    spots: List<FieldSpot>,
    modifier: Modifier = Modifier,
    ball: BallMark? = null,
    // Where the ball pitched, if it has: a small ring, so a length is still visible once the ball has gone past it.
    pitchMark: Pair<Float, Float>? = null,
    pitchTop: Float = 0.30f,
    pitchBottom: Float = 0.70f
) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(modifier = modifier.fillMaxWidth().aspectRatio(1f)) {
        val side = maxWidth
        Canvas(modifier = Modifier.fillMaxSize()) {
            val edge = LineWidth.medium.toPx()
            drawCircle(color = colors.surfaceVariant, radius = size.minDimension / 2f)
            drawCircle(color = colors.outline, radius = size.minDimension / 2f - edge, style = Stroke(width = edge))
            // The pitch, and the popping crease at each end of it.
            val pitchWidth = Space.s12.toPx()
            val left = (size.width - pitchWidth) / 2f
            drawRect(
                color = colors.outlineVariant,
                topLeft = Offset(left, size.height * pitchTop),
                size = Size(pitchWidth, size.height * (pitchBottom - pitchTop))
            )
            drawLine(
                color = colors.outline,
                start = Offset(left, size.height * pitchBottom),
                end = Offset(left + pitchWidth, size.height * pitchBottom),
                strokeWidth = edge
            )
            drawLine(
                color = colors.outline,
                start = Offset(left, size.height * pitchTop),
                end = Offset(left + pitchWidth, size.height * pitchTop),
                strokeWidth = edge
            )
            if (pitchMark != null) {
                drawCircle(
                    color = colors.outline,
                    radius = size.width * 0.018f,
                    center = Offset(pitchMark.first * size.width, pitchMark.second * size.height),
                    style = Stroke(width = edge)
                )
            }
            // The ball's trail, then the ball itself.
            if (ball != null) {
                if (ball.from != null) {
                    drawLine(
                        color = colors.outlineVariant,
                        start = Offset(ball.from.first * size.width, ball.from.second * size.height),
                        end = Offset(ball.x * size.width, ball.y * size.height),
                        strokeWidth = edge
                    )
                }
                drawCircle(
                    color = colors.tertiary,
                    radius = ball.radius * size.width,
                    center = Offset(ball.x * size.width, ball.y * size.height)
                )
            }
        }
        // The fielders, numbered. Drawn after the canvas so a ball never hides one.
        val dot = Space.s32
        spots.forEach { spot ->
            Box(
                modifier = Modifier
                    .offset(x = side * spot.x - dot / 2, y = side * spot.y - dot / 2)
                    .size(dot)
                    .clip(CircleShape)
                    .background(colors.primary),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "${spot.number}",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.onPrimary
                )
            }
        }
    }
}
