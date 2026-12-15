package com.cricketsim.ui.match

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.cricketsim.logic.InningsData
import com.cricketsim.ui.theme.LineWidth
import com.cricketsim.ui.theme.Space
import kotlin.math.max

/**
 * Patch 476: the fall of wickets, drawn.
 *
 * WHAT IT IS. One line across the innings: overs along the bottom, runs up the side, a dot for each wicket at the over it fell and the score it
 * fell at, and the line joining them from the first ball. It is drawn on the scorecard's wickets section, so a sighted player can see the shape of
 * the innings - a collapse, a recovery, wickets in a heap - where the rows below say each one in words.
 *
 * NOTHING IS INVENTED. Every dot is a recorded fall of wicket: its over, its ball and the team score at that moment. There is no run curve here
 * because the engine does not keep the score at every ball, and a curve drawn from guesses would be a picture of something nobody recorded.
 *
 * IT SAYS NOTHING. The chart is cleared from the accessibility tree as a whole, so it adds no stop, no label and no reading; the rows below it say
 * every wicket in words. With Graphics off, or with no wickets down, it is not composed at all.
 *
 * COLOUR CARRIES NOTHING: a dot is a shape in a place, and its position is the fact. The line, the axes and the dots are the palette's own tokens.
 */
@Composable
internal fun FallOfWicketsChart(innings: InningsData, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(FALL_HEIGHT)
            .clearAndSetSemantics { }
    ) {
        val hairline = LineWidth.hairline.toPx()
        val left = Space.s8.toPx()
        val bottom = size.height - Space.s8.toPx()
        val top = Space.s8.toPx()
        val right = size.width - Space.s8.toPx()

        // How far the innings actually got, so the picture uses its own space rather than a nominal fifty overs.
        val lastWicket = innings.fallOfWickets.lastOrNull()
        val lastOver = max(
            innings.totalOvers + innings.totalBalls / 6.0,
            lastWicket?.let { it.overs + it.balls / 6.0 } ?: 0.0
        ).coerceAtLeast(1.0)
        val highestScore = max(innings.totalRuns, innings.fallOfWickets.maxOfOrNull { it.teamRuns } ?: 0).coerceAtLeast(1)

        fun point(over: Double, runs: Int): Offset = Offset(
            x = left + ((right - left) * (over / lastOver)).toFloat(),
            y = bottom - ((bottom - top) * (runs.toDouble() / highestScore)).toFloat()
        )

        // The two axes, so the shape has a frame to be read against.
        drawLine(colors.outlineVariant, Offset(left, bottom), Offset(right, bottom), strokeWidth = hairline)
        drawLine(colors.outlineVariant, Offset(left, bottom), Offset(left, top), strokeWidth = hairline)

        var previous = point(0.0, 0)
        for (wicket in innings.fallOfWickets) {
            val here = point(wicket.overs + wicket.balls / 6.0, wicket.teamRuns)
            drawLine(colors.outline, previous, here, strokeWidth = LineWidth.medium.toPx())
            previous = here
        }
        for (wicket in innings.fallOfWickets) {
            val here = point(wicket.overs + wicket.balls / 6.0, wicket.teamRuns)
            drawCircle(colors.tertiary, radius = Space.s8.toPx() * 0.6f, center = here)
            drawCircle(colors.outline, radius = Space.s8.toPx() * 0.6f, center = here, style = Stroke(width = hairline))
        }
    }
}

/** Tall enough to show a shape, short enough to leave the rows the room they need. */
private val FALL_HEIGHT = Space.s48 + Space.s24
