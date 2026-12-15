package com.cricketsim.ui.tournament

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.cricketsim.audio.LocalGameServices
import com.cricketsim.ui.theme.Space
import com.cricketsim.logic.AsiaCup
import com.cricketsim.logic.AsianGames
import com.cricketsim.logic.ChampionsTrophy
import com.cricketsim.logic.CplData
import com.cricketsim.logic.CustomTournaments
import com.cricketsim.logic.CountyCricket
import com.cricketsim.logic.DomesticWhiteBall
import com.cricketsim.logic.TournamentRules
import com.cricketsim.logic.T20WorldCup
import com.cricketsim.logic.TournamentState

/**
 * The Table tab of the T20 World Cup: one table per group (A to D), then one per Super 8 group once the
 * groups are over. Each table has a heading a screen reader can jump to.
 */
@Composable
internal fun WorldCupTableTab(state: TournamentState) {
    val champions = state.tournamentId == ChampionsTrophy.TOURNAMENT_ID
    val asia = state.tournamentId == AsiaCup.TOURNAMENT_ID
    val games = state.tournamentId == AsianGames.TOURNAMENT_ID
    val wb = DomesticWhiteBall.isWhiteBall(state.tournamentId)
    val county = CountyCricket.isCounty(state.tournamentId)
    val tables = remember(state) {
        when {
            county -> CountyCricket.tables(state)
            wb -> DomesticWhiteBall.tables(state)
            champions -> ChampionsTrophy.tables(state)
            asia -> AsiaCup.tables(state)
            games -> AsianGames.tables(state)
            TournamentRules.isCustom(state.tournamentId) -> CustomTournaments.tables(state)
            else -> T20WorldCup.tables(state)
        }
    }
    // Patch 482: the Graphics switch, read once for the whole table. Off, nothing below is drawn and this page is what it was.
    val graphics = LocalGameServices.current?.settings?.graphics == true
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item(key = "intro") {
            Text(
                text = if (county) {
                    CountyCricket.introOf(state.tournamentId)
                } else if (wb) {
                    DomesticWhiteBall.introOf(state.tournamentId)
                } else if (TournamentRules.isCustom(state.tournamentId)) {
                    "Two points for a win, one each for no result. A knockout tournament has no table."
                } else if (games) {
                    "Two points for a win, one each for no result. The top two of each group of three join India, Pakistan, " +
                        "Sri Lanka and Bangladesh in the quarter-finals."
                } else if (asia) {
                    "Two points for a win, one each for no result. The top two of each group go to the Super 4, " +
                        "and the top two of the Super 4 play the Final."
                } else if (champions) {
                    "Two points for a win, one each for no result. The top two of each group go to the semi-finals."
                } else {
                    "Two points for a win, one each for no result. The top two of each group of five go to the Super 8, " +
                        "and the top two of each Super 8 group go to the semi-finals."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = Space.s8)
            )
        }
        tables.forEach { (title, rows) ->
            item(key = "title_$title") {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier
                        .padding(top = Space.s12, bottom = Space.s4)
                        .semantics { heading() }
                )
            }
            item(key = "head_$title") {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = Space.s4).semantics(mergeDescendants = true) {},
                    horizontalArrangement = Arrangement.spacedBy(Space.s4)
                ) {
                    Text("#", modifier = Modifier.weight(0.5f), style = MaterialTheme.typography.labelLarge)
                    Text("Team", modifier = Modifier.weight(2.6f), style = MaterialTheme.typography.labelLarge)
                    Text("P", modifier = Modifier.weight(0.6f), style = MaterialTheme.typography.labelLarge)
                    Text("W", modifier = Modifier.weight(0.6f), style = MaterialTheme.typography.labelLarge)
                    Text("L", modifier = Modifier.weight(0.6f), style = MaterialTheme.typography.labelLarge)
                    Text("Pts", modifier = Modifier.weight(0.8f), style = MaterialTheme.typography.labelLarge)
                    Text("NRR", modifier = Modifier.weight(1.2f), style = MaterialTheme.typography.labelLarge)
                }
            }
            val best = rows.maxOfOrNull { it.points } ?: 0
            itemsIndexed(rows, key = { _, r -> title + r.team.id }) { index, r ->
                val nrr = (if (r.netRunRate >= 0) "+" else "") + String.format(java.util.Locale.US, "%.3f", r.netRunRate)
                val mine = r.team.id == state.userTeamId
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = Space.s8)
                            .semantics(mergeDescendants = true) {},
                        horizontalArrangement = Arrangement.spacedBy(Space.s4)
                    ) {
                        Text("${index + 1}", modifier = Modifier.weight(0.5f))
                        Text(
                            text = CplData.shortName(r.team.id) + if (mine) " (you)" else "",
                            modifier = Modifier.weight(2.6f),
                            fontWeight = if (mine) FontWeight.Bold else FontWeight.Normal
                        )
                        Text("${r.played}", modifier = Modifier.weight(0.6f))
                        Text("${r.won}", modifier = Modifier.weight(0.6f))
                        Text("${r.lost}", modifier = Modifier.weight(0.6f))
                        Text("${r.points}", modifier = Modifier.weight(0.8f), fontWeight = FontWeight.Bold)
                        Text(nrr, modifier = Modifier.weight(1.2f))
                    }
                    // Patch 482: the same points, drawn, under the row they belong to.
                    if (graphics) {
                        TablePointsBar(points = r.points, best = best, mine = mine)
                    }
                }
            }
        }
    }
}
