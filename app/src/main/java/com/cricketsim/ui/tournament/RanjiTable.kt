package com.cricketsim.ui.tournament

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.cricketsim.audio.LocalGameServices
import com.cricketsim.ui.theme.Space
import com.cricketsim.logic.FirstClass
import com.cricketsim.logic.Ranji
import com.cricketsim.logic.TournamentState

/**
 * The Ranji Trophy's tables: one for each Elite group and the Plate group, each team as one line a screen reader reads whole
 * ("1. Mumbai. Played 3, won 2, drawn 1, lost 0. 15 points. Quotient 1.34.").
 */
@Composable
fun RanjiTableTab(state: TournamentState) {
    // Patch 483: the Graphics switch, read once for the whole screen. Off, nothing below is drawn and this page is what it was.
    val graphics = LocalGameServices.current?.settings?.graphics == true
    val tables = remember(state) { Ranji.STAGES.map { it to FirstClass.standings(state, it) } }
    Column(modifier = Modifier.padding(vertical = Space.s8)) {
        tables.forEach { (stage, rows) ->
            Text(
                text = stage,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() }
            )
            Spacer(modifier = Modifier.height(Space.s4))
            val best = rows.maxOfOrNull { it.points } ?: 0
            rows.forEachIndexed { index, row ->
                Column(modifier = Modifier.fillMaxWidth()) {
                    val mine = if (row.team.id == state.userTeamId) " Your team." else ""
                    Text(
                        text = "${index + 1}. ${row.team.name}. Played ${row.played}, won ${row.won}, drawn ${row.drawn}, lost ${row.lost}" +
                            (if (row.tied > 0) ", tied ${row.tied}" else "") +
                            ". ${row.points} points. Quotient ${"%.3f".format(row.quotient)}.$mine",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(vertical = Space.s4)
                    )
                    // Patch 483: the same points, drawn, under the line they belong to.
                    if (graphics) {
                        TablePointsBar(points = row.points, best = best, mine = row.team.id == state.userTeamId)
                    }
                }
            }
            Spacer(modifier = Modifier.height(Space.s16))
        }
        val endLines = remember(state) { Ranji.seasonEndLines(state) }
        if (endLines.isNotEmpty()) {
            Text(
                text = "Promotion and relegation",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() }
            )
            endLines.forEach {
                Text(text = it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = Space.s4))
            }
        }
    }
}
