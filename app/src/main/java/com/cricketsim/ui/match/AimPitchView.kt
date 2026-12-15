package com.cricketsim.ui.match

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.cricketsim.logic.BowlingLine
import com.cricketsim.ui.theme.LineWidth
import com.cricketsim.ui.theme.Space

/**
 * Patch 471: where the ball is being aimed, drawn.
 *
 * NOT TO SCALE, DELIBERATELY. A real pitch is six times longer than it is wide, and a panel that shape on this screen would be a pencil
 * line too thin to put a ball on. The panel is a strip: the length is a position along it, not a measurement, and the words above give the
 * answer in full ("Good Length").
 *
 * WHAT IT IS. A pitch seen from above, the bowler's crease at the top and the striker's at the bottom, with a disc where the ball is
 * meant to pitch. Left and right is the line across the pitch, with the off side on the left, the way every other ground in this app is
 * mirrored; up and down is the length, the bowler's end at the top and the striker's at the bottom.
 *
 * NOTHING NEW IS SAID. The line and the length are printed and spoken just above this, in the words the rest of the screen uses, and the
 * drawing is cleared from the accessibility tree as a whole: no stop, no label, no reading. With Graphics off it is not composed at all.
 *
 * NOTHING IS CARRIED BY COLOUR. The disc is a shape, not a hue, and the two facts it shows are both written above it.
 *
 * NO MARKER UNTIL A LENGTH IS CHOSEN. Before the bowler has dragged a length there is nothing to draw, and a marker in the middle would
 * claim a length nobody chose.
 */
@Composable
internal fun AimPitchView(line: BowlingLine, lengthFraction: Float?, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(AIM_PITCH_HEIGHT)
            .clearAndSetSemantics { }
    ) {
        val hairline = LineWidth.hairline.toPx()
        val pitchWidth = size.width * 0.14f
        val left = (size.width - pitchWidth) / 2f
        val top = size.height * 0.06f
        val bottom = size.height * 0.94f
        val corner = CornerRadius(Space.s4.toPx())

        drawRoundRect(
            color = colors.surface,
            topLeft = Offset(left, top),
            size = Size(pitchWidth, bottom - top),
            cornerRadius = corner
        )
        drawRoundRect(
            color = colors.outlineVariant,
            topLeft = Offset(left, top),
            size = Size(pitchWidth, bottom - top),
            cornerRadius = corner,
            style = Stroke(width = hairline)
        )
        // The two creases: the bowler's at the top, the striker's at the bottom.
        drawLine(colors.outline, Offset(left, top + (bottom - top) * 0.04f), Offset(left + pitchWidth, top + (bottom - top) * 0.04f), strokeWidth = hairline)
        drawLine(colors.outline, Offset(left, bottom - (bottom - top) * 0.04f), Offset(left + pitchWidth, bottom - (bottom - top) * 0.04f), strokeWidth = hairline)

        if (lengthFraction != null) {
            val x = left + pitchWidth * lineFraction(line)
            // 1 is the striker's end (a yorker), 0 the bowler's end: the same fraction the length bands are read from.
            // The fraction the length bands are read from: 0 is a bouncer at the bowler's end, 1 a yorker at the striker's, and the
            // striker's end is the bottom of this picture. Kept clear of both creases so neither is drawn on top of a line.
            val y = top + (bottom - top) * (0.08f + 0.84f * lengthFraction.coerceIn(0f, 1f))
            val radius = Space.s8.toPx()
            drawCircle(color = colors.tertiary, radius = radius, center = Offset(x, y))
            drawCircle(color = colors.outline, radius = radius, center = Offset(x, y), style = Stroke(width = LineWidth.medium.toPx()))
        }
    }
}

/** How far across the pitch each line is, with the off side on the left. Only the drawing's own choice; the engine is untouched. */
private fun lineFraction(line: BowlingLine): Float = when (line) {
    BowlingLine.OUTSIDE_OFF -> 0.18f
    BowlingLine.OFF_STUMP -> 0.36f
    BowlingLine.MIDDLE_STUMP -> 0.50f
    BowlingLine.LEG_STUMP -> 0.64f
    BowlingLine.OUTSIDE_LEG -> 0.82f
}

/**
 * How tall the picture is. Kept small on purpose: everything in this column is taken from the gesture area below it, and the gesture
 * area is where a player who cannot see the drawing does the whole job.
 */
private val AIM_PITCH_HEIGHT = Space.s48 + Space.s24
