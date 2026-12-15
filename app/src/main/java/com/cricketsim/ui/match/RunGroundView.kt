package com.cricketsim.ui.match

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.cricketsim.logic.FieldPlacement
import com.cricketsim.logic.FieldingDepth
import com.cricketsim.logic.FieldingSector
import com.cricketsim.logic.FieldingSystem
import com.cricketsim.ui.theme.LineWidth
import com.cricketsim.ui.theme.Space

/**
 * Patch 473: the run, drawn: the two batters between the wickets and the ball where it went.
 *
 * WHAT IT IS. The ground from above, the striker's crease at the near end and the bowler's at the far end, the striker and his partner
 * between them, and the ball in the sector the engine recorded for the shot, at the depth the engine recorded for the fielder. A sighted
 * player deciding whether to run can see where the ball is instead of holding the sentence in his head.
 *
 * NOTHING IS INVENTED. The sector and the depth are the engine's own for this ball. When the sector is not known (an online match, or a
 * ball from an older save) no ball is drawn rather than a guess at where it might be.
 *
 * IT SAYS NOTHING. The screen's own voice does the talking, and this is drawn inside the column that is already cleared from the
 * accessibility tree, so it adds no stop, no label and no reading. With Graphics off it is not composed at all.
 *
 * COLOUR CARRIES NOTHING: the two batters and the ball are separate shapes in separate places, and the words beside the picture say the
 * same thing.
 */
@Composable
internal fun RunGroundView(sector: FieldingSector?, depth: FieldingDepth, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Canvas(
        modifier = modifier
            .fillMaxWidth(0.62f)
            .aspectRatio(1f)
            .clearAndSetSemantics { }
    ) {
        val hairline = LineWidth.hairline.toPx()
        val radius = size.minDimension / 2f
        val middle = Offset(size.width / 2f, size.height / 2f)

        drawCircle(color = colors.surfaceVariant, radius = radius, center = middle)
        drawCircle(color = colors.outlineVariant, radius = radius, center = middle, style = Stroke(width = hairline))

        // The pitch, running away from the striker, with a crease at each end.
        val pitchWidth = size.width * 0.08f
        drawLine(
            color = colors.outlineVariant,
            start = Offset(middle.x, size.height * 0.18f),
            end = Offset(middle.x, size.height * 0.82f),
            strokeWidth = pitchWidth
        )
        drawLine(colors.outline, Offset(middle.x - pitchWidth, size.height * 0.24f), Offset(middle.x + pitchWidth, size.height * 0.24f), strokeWidth = hairline)
        drawLine(colors.outline, Offset(middle.x - pitchWidth, size.height * 0.76f), Offset(middle.x + pitchWidth, size.height * 0.76f), strokeWidth = hairline)

        // The striker at the near end, his partner at the far end, both on the pitch.
        val batter = Space.s8.toPx()
        drawCircle(color = colors.primary, radius = batter, center = Offset(middle.x, size.height * 0.76f))
        drawCircle(color = colors.primary, radius = batter, center = Offset(middle.x, size.height * 0.24f))

        if (sector != null) {
            val coords = FieldingSystem.getPositionCoords(FieldPlacement(playerId = "", sector = sector, depth = depth))
            // Mirrored, as every ground in this app is: the off side on the left.
            val ball = Offset(((1.0 - coords.x) * size.width).toFloat(), (coords.y * size.height).toFloat())
            val ballRadius = Space.s8.toPx() * 0.75f
            drawCircle(color = colors.tertiary, radius = ballRadius, center = ball)
            drawCircle(color = colors.outline, radius = ballRadius, center = ball, style = Stroke(width = LineWidth.medium.toPx()))
        }
    }
}
