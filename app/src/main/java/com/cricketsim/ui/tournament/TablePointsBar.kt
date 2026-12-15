package com.cricketsim.ui.tournament

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.cricketsim.ui.theme.Corners
import com.cricketsim.ui.theme.Space

/**
 * Patch 482: a team's points in a league table, drawn as a bar as long as its share of the best points in that same table.
 *
 * WHAT IT IS. One thin bar per team, under the team's line: the track is the whole width of the row and the fill is that team's
 * points out of the best points in the table it is in, so the top team's bar is full and the rest are in proportion. A team on
 * no points gets an empty track, which is what its line already says.
 *
 * NOTHING IS INVENTED. The two numbers it is drawn from - the team's points and the best points in the same table - are both
 * already printed in the rows above it. The bar is a second way of reading them, not a new figure.
 *
 * IT SAYS NOTHING. It is cleared from the accessibility tree as a whole, so it adds no stop, no label and no reading: the row it
 * sits under is the same one TalkBack read before this patch, with the same words in the same order.
 *
 * COLOUR CARRIES NOTHING. The length is the meaning. The player's own team is filled in the primary token rather than the
 * secondary one, and that only repeats the "(you)" that is already printed in its row, so nothing is lost if the two colours
 * cannot be told apart. Every colour is a palette token, measured in light and dark by patch 425.
 */
@Composable
internal fun TablePointsBar(points: Int, best: Int, mine: Boolean, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(Corners.medium)
    val share = if (best > 0) (points.toFloat() / best.toFloat()).coerceIn(0f, 1f) else 0f
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(Space.s8)
            .clip(shape)
            .background(colors.surfaceVariant)
            .clearAndSetSemantics { }
    ) {
        if (share > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(share)
                    .fillMaxHeight()
                    .clip(shape)
                    .background(if (mine) colors.primary else colors.secondary)
            )
        }
    }
}
