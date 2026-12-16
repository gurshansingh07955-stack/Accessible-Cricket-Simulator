package com.cricketsim.ui.match

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import com.cricketsim.logic.BallOutcome
import com.cricketsim.ui.theme.Corners
import com.cricketsim.ui.theme.LineWidth
import com.cricketsim.ui.theme.Space
import com.cricketsim.ui.theme.Touch

/**
 * Patch 469: this over's balls, drawn once, for the screens that want them.
 *
 * WHAT IT IS. One box per ball of the over: the runs, or W for a wicket, wd for a wide and nb for a no-ball. It is the same strip the
 * match view has had since patch 463, moved here so the match screen can show it too without a second copy of the drawing that could
 * drift from the first.
 *
 * ONE STOP, OR NONE. On the match view the strip is one TalkBack stop that says each ball in order, so a player who cannot see it hears
 * exactly what it shows. On the match screen the same information is already spoken by the lines above it, so there the strip is drawn
 * with nothing to say at all: it adds no stop, no label and no reading.
 *
 * COLOUR CARRIES NOTHING: a wicket box has a W in it, a boundary has its number. The fills are the palette's own tokens, measured in
 * light and dark by patch 425.
 */
@Composable
internal fun OverStrip(
    balls: List<BallOutcome>,
    spoken: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    val semantics = if (spoken) {
        Modifier.clearAndSetSemantics { contentDescription = overDescription(balls) }
    } else {
        Modifier.clearAndSetSemantics { }
    }
    if (balls.isEmpty()) {
        Text(
            text = "No ball bowled yet in this over.",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
            modifier = modifier.then(semantics)
        )
    } else {
        Row(
            modifier = modifier.fillMaxWidth().then(semantics),
            horizontalArrangement = Arrangement.spacedBy(Space.s8)
        ) {
            balls.forEach { ball -> BallBox(ball = ball, modifier = Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun BallBox(ball: BallOutcome, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(Corners.medium)
    val boundary = ball.runs >= 4 && !ball.isWide && !ball.isNoBall
    val fill = when {
        ball.isWicket -> colors.error
        boundary -> colors.primary
        else -> colors.surface
    }
    val ink = when {
        ball.isWicket -> colors.onError
        boundary -> colors.onPrimary
        else -> colors.onSurface
    }
    Box(
        modifier = modifier
            .height(Touch.minimum)
            .clip(shape)
            .background(fill)
            .border(LineWidth.medium, colors.outline, shape),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = ballLabel(ball),
            style = MaterialTheme.typography.titleMedium,
            color = ink,
            textAlign = TextAlign.Center
        )
    }
}

internal fun ballLabel(ball: BallOutcome): String = when {
    ball.isWicket -> "W"
    ball.isWide -> "wd"
    ball.isNoBall -> "nb"
    else -> ball.runs.toString()
}

/** What the strip says when it is the only way to know: one sentence, the balls in the order they were bowled. */
private fun overDescription(balls: List<BallOutcome>): String {
    if (balls.isEmpty()) return "This over. No ball bowled yet in this over."
    val words = balls.joinToString(", ") { ball ->
        when {
            // Patch 487: a run out can now happen on a no-ball, and a stumping on a wide, so a wicket can arrive with one.
            // The box shows W - it is the size of a postage stamp - and the sentence says the whole of it.
            ball.isWicket && ball.isNoBall -> "wicket off a no ball"
            ball.isWicket && ball.isWide -> "wicket off a wide"
            ball.isWicket -> "wicket"
            ball.isWide -> "wide"
            ball.isNoBall -> "no ball"
            ball.runs == 0 -> "no run"
            ball.runs == 1 -> "one run"
            else -> "${ball.runs} runs"
        }
    }
    return "This over: $words."
}
