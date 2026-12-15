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
import com.cricketsim.logic.PakDomestic
import com.cricketsim.logic.TournamentState

/**
 * The tables of the Quaid-e-Azam Trophy Gold (one table) or Silver (two group tables): one line per team that a screen reader reads whole
 * ("1. Karachi Blues. Played 3, won 2, drawn 1, lost 0. 41 points.").
 */
@Composable
fun PakTableTab(state: TournamentState) {
    // Patch 483: the Graphics switch, read once for the whole screen. Off, nothing below is drawn and this page is what it was.
    val graphics = LocalGameServices.current?.settings?.graphics == true
    val tables = remember(state) { PakDomestic.tables(state) }
    Column(modifier = Modifier.padding(vertical = Space.s8)) {
        Text(text = PakDomestic.introOf(state.tournamentId), style = MaterialTheme.typography.bodyMedium)
        Spacer(modifier = Modifier.height(Space.s12))
        tables.forEach { (title, rows) ->
            Text(text = title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Spacer(modifier = Modifier.height(Space.s4))
            val best = rows.maxOfOrNull { it.points } ?: 0
            rows.forEachIndexed { index, row ->
                Column(modifier = Modifier.fillMaxWidth()) {
                    val mine = if (row.team.id == state.userTeamId) " Your team." else ""
                    Text(
                        text = "${index + 1}. ${row.team.name}. Played ${row.played}, won ${row.won}, drawn ${row.drawn}, lost ${row.lost}" +
                            (if (row.tied > 0) ", tied ${row.tied}" else "") + ". ${row.points} points.$mine",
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
    }
}
