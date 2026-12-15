package com.cricketsim.ui.statistics

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.cricketsim.ui.theme.Corners
import com.cricketsim.ui.theme.Space

/**
 * Patch 484: one tab's record, drawn: the matches played, split into the ones won, the ones lost and the rest.
 *
 * WHAT IT IS. A bar the width of the page, in three parts: each part as long as its share of the matches in this tab. The bar is
 * the same three figures the Overview section prints in words directly under it, and nothing else: no run curve, no form, no
 * figure the statistics do not keep.
 *
 * IT SAYS NOTHING. The whole drawing - the bar and the line under it - is cleared from the accessibility tree, so it adds no
 * stop, no label and no reading. The Overview section below is the same one TalkBack read before this patch, word for word.
 *
 * COLOUR CARRIES NOTHING. Every part of the bar is named and counted in the line printed under it, so the drawing can be read
 * without telling the three colours apart at all. The colours are palette tokens: primary for a win, secondary for a loss,
 * outlineVariant for a draw, a tie or no result, on a surfaceVariant track.
 */
@Composable
internal fun RecordBar(won: Int, lost: Int, other: Int, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(Corners.medium)
    val total = won + lost + other
    if (total <= 0) return
    Column(modifier = modifier.fillMaxWidth().clearAndSetSemantics { }) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(Space.s16)
                .clip(shape)
                .background(colors.surfaceVariant)
        ) {
            if (won > 0) {
                Box(modifier = Modifier.weight(won.toFloat()).fillMaxHeight().background(colors.primary))
            }
            if (lost > 0) {
                Box(modifier = Modifier.weight(lost.toFloat()).fillMaxHeight().background(colors.secondary))
            }
            if (other > 0) {
                Box(modifier = Modifier.weight(other.toFloat()).fillMaxHeight().background(colors.outlineVariant))
            }
        }
        Spacer(modifier = Modifier.height(Space.s4))
        Text(
            text = "Won $won, lost $lost, drawn, tied or no result $other, out of $total.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant
        )
    }
}
