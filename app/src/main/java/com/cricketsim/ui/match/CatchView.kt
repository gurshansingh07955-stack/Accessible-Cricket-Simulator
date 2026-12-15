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
import com.cricketsim.logic.CatchDirection
import com.cricketsim.ui.theme.LineWidth
import com.cricketsim.ui.theme.Space

/**
 * Patch 474: the catch, drawn: where you are standing and which way the ball is coming from.
 *
 * WHAT IT IS. The fielder at the near side of the picture and the ball where it is coming from - straight on, from the left or from the right -
 * with the line it is travelling on between them. It is the same fact the phone says out loud and the same direction the swipe has to match, so a
 * sighted player can see the catch instead of holding the sentence in his head.
 *
 * NOTHING IS INVENTED. The direction is the chance's own (CatchChance.direction), recorded when the ball was simulated; this drawing places the
 * ball on the side the engine says it is coming from and nowhere else.
 *
 * IT SAYS NOTHING AND TAKES NOTHING. It is drawn inside the column that is already cleared from the accessibility tree, so it adds no stop, no
 * label and no reading, and it sits inside the swipe box, so it takes no height from the gesture area and no tap from the catch. The buzzes, the
 * window and the swipe are untouched. With Graphics off it is not composed at all.
 *
 * COLOUR CARRIES NOTHING: the ball and the fielder are separate shapes in separate places, and the words beside the picture say the same thing.
 */
@Composable
internal fun CatchView(direction: CatchDirection, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Canvas(
        modifier = modifier
            .fillMaxWidth(0.42f)
            .aspectRatio(1f)
            .clearAndSetSemantics { }
    ) {
        val fielder = Offset(size.width * 0.5f, size.height * 0.78f)
        val ball = when (direction) {
            CatchDirection.STRAIGHT -> Offset(size.width * 0.5f, size.height * 0.16f)
            CatchDirection.LEFT -> Offset(size.width * 0.16f, size.height * 0.34f)
            CatchDirection.RIGHT -> Offset(size.width * 0.84f, size.height * 0.34f)
        }
        // The line the ball is on, then the ball itself, then the fielder waiting for it.
        drawLine(color = colors.outlineVariant, start = ball, end = fielder, strokeWidth = LineWidth.medium.toPx())
        drawCircle(color = colors.tertiary, radius = Space.s8.toPx() * 0.75f, center = ball)
        drawCircle(
            color = colors.outline,
            radius = Space.s8.toPx() * 0.75f,
            center = ball,
            style = Stroke(width = LineWidth.medium.toPx())
        )
        drawCircle(color = colors.primary, radius = Space.s8.toPx(), center = fielder)
    }
}
