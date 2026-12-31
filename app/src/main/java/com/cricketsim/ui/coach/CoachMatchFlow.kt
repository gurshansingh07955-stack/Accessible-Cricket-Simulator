package com.cricketsim.ui.coach

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.cricketsim.logic.AllStadiums
import com.cricketsim.logic.CoachProfile
import com.cricketsim.logic.CoachSeason
import com.cricketsim.logic.CoachSelection
import com.cricketsim.logic.CoachWeather
import com.cricketsim.logic.MatchFormat
import com.cricketsim.logic.MatchRules
import com.cricketsim.logic.Stadium
import com.cricketsim.logic.StadiumData
import com.cricketsim.logic.Team
import com.cricketsim.logic.TossResult
import com.cricketsim.logic.TournamentFixture
import com.cricketsim.logic.CplSimulator
import com.cricketsim.logic.TournamentState
import com.cricketsim.ui.accessibility.Button
import com.cricketsim.ui.accessibility.OutlinedButton
import com.cricketsim.ui.custom.BackButton
import com.cricketsim.ui.custom.PageColumn
import com.cricketsim.ui.custom.PageHeading
import com.cricketsim.ui.match.MatchScreen
import com.cricketsim.ui.setup.TossScreen
import com.cricketsim.ui.theme.Space
import com.cricketsim.ui.theme.Touch

private enum class MatchStep { Card, Toss, Play }

/**
 * Patch 679: match day for a coach - the card, the toss, and then the match he watches.
 *
 * THE CARD is the fixture read out before anything happens: the competition, the two sides, the ground, and which side is his. It carries the
 * one thing he must have decided before the first ball - his eleven - and says where that is if he has not picked it.
 *
 * THE TOSS is the game's own toss screen, unchanged, so the coin, the call and the advice are the ones he already knows. His side calls only
 * when the toss gives him the call, exactly as in any other match.
 *
 * THE MATCH is the game's own match screen with the coach flag on (patch 678): every ball is played by his players, the batting and bowling
 * gesture screens never open, and his page is the coach's panel. When it finishes, the result is written into the fixture
 * (CplSimulator.recordPlayedMatch) and handed back to the hub, which saves the season - so the table, the calendar and the next fixture all
 * move on from a match he actually watched.
 *
 * NOTHING HERE SAVES A CAREER OR TOUCHES ITS FILES: the match writes no Resume slot (autosave is off for a coach's match), so a coach's match
 * can never take the place of the player's saved match either.
 */
@Composable
fun CoachMatchFlow(
    coach: CoachProfile,
    state: TournamentState,
    fixture: TournamentFixture,
    onFinished: (TournamentState) -> Unit,
    onBack: () -> Unit
) {
    val home = state.teams.firstOrNull { it.id == fixture.homeId } ?: return
    val away = state.teams.firstOrNull { it.id == fixture.awayId } ?: return
    val myTeam = if (home.id == state.userTeamId) home else away
    val theirTeam = if (home.id == state.userTeamId) away else home
    val ground: Stadium = StadiumData.getStadiumById(fixture.stadiumId) ?: AllStadiums.builtIn().first()
    val compKey = CoachSeason.keyOf(state)
    val format = when (compKey) {
        "t20" -> MatchFormat.T20
        "odi" -> MatchFormat.ODI
        else -> MatchFormat.TEST
    }
    val rules: MatchRules? = CoachSeason.rulesFor(state.tournamentId)

    // His eleven, in the order he set it; the game's own pick when he has not picked one (or when his squad has changed under it).
    val xiIds = remember(coach.xi, myTeam) {
        val saved = coach.xi ?: emptyList()
        if (CoachSelection.problem(myTeam, saved) == null) saved else CoachSelection.auto(myTeam)
    }
    val xiTeam: Team = remember(xiIds, myTeam) {
        val chosen = xiIds.mapNotNull { id -> myTeam.players.firstOrNull { it.id == id } }
        myTeam.copy(players = chosen)
    }

    var step by remember { mutableStateOf(MatchStep.Card) }
    var toss by remember { mutableStateOf<TossResult?>(null) }

    when (step) {
        MatchStep.Card -> {
            BackHandler(onBack = onBack)
            PageColumn {
                BackButton(onBack)
                Spacer(modifier = Modifier.height(Space.s16))
                PageHeading("Match day")
                Spacer(modifier = Modifier.height(Space.s8))
                Text(
                    text = "${CoachSeason.competitionOf(state).label}. Match ${fixture.number} of ${state.fixtures.size}.",
                    style = MaterialTheme.typography.bodyLarge
                )
                Spacer(modifier = Modifier.height(Space.s8))
                Text("${myTeam.name} against ${theirTeam.name}, at ${ground.name}, ${ground.city}.", style = MaterialTheme.typography.bodyLarge)
                // Patch 698: the weather this fixture will be played in, said in one line before anything else is decided.
                fixture.weather?.let { w ->
                    Spacer(modifier = Modifier.height(Space.s8))
                    Text("The weather: ${CoachWeather.line(w)}", style = MaterialTheme.typography.bodyLarge)
                }
                Spacer(modifier = Modifier.height(Space.s8))
                Text(CoachSelection.describe(myTeam, xiIds, coach.captainId), style = MaterialTheme.typography.bodyLarge)
                Spacer(modifier = Modifier.height(Space.s16))
                Button(
                    onClick = { step = MatchStep.Toss },
                    modifier = Modifier.fillMaxWidth().heightIn(min = Touch.huge)
                ) { Text("To the toss") }
                Spacer(modifier = Modifier.height(Space.s12))
                OutlinedButton(
                    onClick = onBack,
                    modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)
                ) { Text("Back to the hub") }
            }
        }

        MatchStep.Toss -> {
            val back = { step = MatchStep.Card }
            BackHandler(onBack = back)
            TossScreen(
                userTeam = xiTeam,
                opponentTeam = theirTeam,
                stadium = ground,
                onTossComplete = { result ->
                    toss = result
                    step = MatchStep.Play
                },
                onBack = back
            )
        }

        MatchStep.Play -> {
            val result = toss
            if (result == null) {
                step = MatchStep.Toss
            } else {
                MatchScreen(
                    format = format,
                    stadium = ground,
                    userTeam = xiTeam,
                    opponentTeam = theirTeam,
                    toss = result,
                    onBack = onBack,
                    onMatchFinished = onBack,
                    // A coach's match never writes the Resume slot: that belongs to the player's own match.
                    autosave = false,
                    coachMode = true,
                    rules = rules,
                    tournamentName = state.name,
                    // Patch 698: the match is played in the weather the fixture was given when the season was made.
                    weatherOverride = fixture.weather,
                    // The result goes into the fixture, and the hub saves the season with it.
                    onMatchComplete = { finished ->
                        onFinished(CplSimulator.recordPlayedMatch(state, fixture.id, finished, xiTeam, theirTeam))
                    }
                )
            }
        }
    }
}
