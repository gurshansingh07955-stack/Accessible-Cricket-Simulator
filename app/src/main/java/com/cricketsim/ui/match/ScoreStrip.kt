package com.cricketsim.ui.match

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.cricketsim.logic.MatchState
import com.cricketsim.ui.theme.Corners
import com.cricketsim.ui.theme.LineWidth
import com.cricketsim.ui.theme.Space

/**
 * Patch 468: the score, drawn as a scoreboard, for a player who can see it.
 *
 * WHAT IT IS. A slim strip: the score as the biggest thing on it, the overs beside it, the two teams under them, and the chase line
 * when there is one. It goes on the match screen above the buttons and at the top of the batting screen, so a sighted player always
 * knows where the game stands without hunting.
 *
 * WHAT IT IS NOT. It is not a second thing to read. Everything on it is already spoken on those screens, and the strip is cleared from
 * the accessibility tree as a whole: it adds no stop, no label and no reading, and a screen reader passes straight over it. It is drawn
 * only when Graphics is on; with Graphics off it is not composed at all and the screens are exactly what they were.
 *
 * COLOUR IS NOT CARRYING ANYTHING HERE: every figure is printed. The fills and the edge are the palette's own tokens, the same panel
 * treatment as the match view, so patch 425's measurements still hold in light and dark.
 */
/** What the strip shows, worked out once from the match state so the batting screen does not have to carry a whole match into it. */
data class ScoreStripData(
    val runs: Int,
    val wickets: Int,
    val overs: Int,
    val balls: Int,
    val battingName: String,
    val bowlingName: String,
    val neededLine: String?,
    val targetLine: String?
)

/** The strip's own figures, from the same MatchLines the match screen speaks, so the picture and the voice cannot drift apart. */
internal fun scoreStripData(state: MatchState): ScoreStripData = ScoreStripData(
    runs = state.score.runs,
    wickets = state.score.wickets,
    overs = state.score.overs,
    balls = state.score.balls,
    battingName = state.battingTeam.name,
    bowlingName = state.bowlingTeam.name,
    neededLine = MatchLines.runsNeededLine(state),
    targetLine = MatchLines.targetLine(state)
)

@Composable
internal fun ScoreStrip(data: ScoreStripData, modifier: Modifier = Modifier) {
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
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = "${data.runs}/${data.wickets}",
                style = MaterialTheme.typography.displaySmall,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "${data.overs}.${data.balls} overs",
                style = MaterialTheme.typography.titleMedium,
                color = colors.onSurfaceVariant
            )
        }
        Text(
            text = "${data.battingName} batting, ${data.bowlingName} in the field",
            style = MaterialTheme.typography.labelLarge,
            color = colors.onSurfaceVariant
        )
        data.neededLine?.let { Text(text = it, style = MaterialTheme.typography.bodyMedium) }
        data.targetLine?.let { Text(text = it, style = MaterialTheme.typography.bodyMedium) }
    }
}
