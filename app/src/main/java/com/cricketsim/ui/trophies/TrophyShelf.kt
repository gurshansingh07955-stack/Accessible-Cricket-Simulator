package com.cricketsim.ui.trophies

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.cricketsim.ui.theme.Corners
import com.cricketsim.ui.theme.LineWidth
import com.cricketsim.ui.theme.Space

/** How many marks fit on one row of the shelf before it wraps. */
private const val MARKS_PER_ROW = 10

/**
 * Patch 485: a competition's wins, drawn: one mark for each time it was won, ten to a row.
 *
 * WHAT IT IS. Under the button for a competition in the trophy list, one square for every time that competition was won: three
 * wins, three squares. The number of squares is the number of wins the list already holds for that competition, and nothing else
 * is drawn - no trophy shape, no years, no order.
 *
 * IT SAYS NOTHING. The whole shelf is cleared from the accessibility tree, so it adds no stop, no label and no reading. The button
 * above it is the same button TalkBack read before this patch, saying the same words.
 *
 * COLOUR CARRIES NOTHING. The count is the count of squares; the fill is one palette token (primary) inside an outlineVariant
 * border, and the squares are the same size and shape whatever the competition.
 */
@Composable
internal fun TrophyShelf(count: Int, modifier: Modifier = Modifier) {
    if (count <= 0) return
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(Corners.medium)
    val rows = (0 until count).toList().chunked(MARKS_PER_ROW)
    Column(
        modifier = modifier.clearAndSetSemantics { },
        verticalArrangement = Arrangement.spacedBy(Space.s4)
    ) {
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(Space.s4)) {
                row.forEach { _ ->
                    Box(
                        modifier = Modifier
                            .size(Space.s16)
                            .clip(shape)
                            .background(colors.primary)
                            .border(LineWidth.hairline, colors.outlineVariant, shape)
                    )
                }
            }
        }
    }
}
