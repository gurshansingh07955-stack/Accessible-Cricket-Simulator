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
import com.cricketsim.logic.CoachMorale
import com.cricketsim.logic.CoachFieldPlan
import com.cricketsim.logic.CoachNets
import com.cricketsim.logic.CoachPlan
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
import com.cricketsim.ui.custom.OptionButton
import com.cricketsim.ui.match.MatchScreen
import com.cricketsim.ui.setup.TossScreen
import com.cricketsim.ui.theme.Space
import com.cricketsim.ui.theme.Touch

private enum class MatchStep { Card, Nets, Plan, FieldPlan, Toss, Play }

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
    onFinished: (TournamentState, CoachPlan.Verdict?, CoachFieldPlan.Verdict?) -> Unit,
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
    // Patch 700: the session in the nets before this match, if he takes one. The point it gives goes when the match is over.
    var nets by remember { mutableStateOf<CoachNets.Session?>(null) }
    // Patch 704: the plan he has set for this match, judged after it.
    var plan by remember { mutableStateOf<String?>(null) }
    // Patch 723: the field plan aimed at one of their batters, judged on that man after the match.
    var fieldTarget by remember { mutableStateOf<String?>(null) }
    var fieldKind by remember { mutableStateOf<String?>(null) }
    // The side that actually plays: his eleven, a point sharper in one part of the game if he has been to the nets.
    // Patch 706: the room behind them is worth a point of fielding either way, and the card says so before the match.
    val matchTeam: Team = CoachMorale.apply(nets?.team ?: xiTeam, coach.morale)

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
                // Patch 700: the session in the nets, and what it is worth, said before he takes it and again on the card.
                nets?.let { session ->
                    Spacer(modifier = Modifier.height(Space.s8))
                    Text("Your preparation: ${session.line}", style = MaterialTheme.typography.bodyLarge)
                }
                // Patch 704: the plan for this match, said before he sets it and shown once it is set.
                Spacer(modifier = Modifier.height(Space.s8))
                Text(
                    text = plan?.let { "Your plan: ${CoachPlan.title(it)}." } ?: "You have not set a plan for this match.",
                    style = MaterialTheme.typography.bodyLarge
                )
                // Patch 706: the dressing room, said with the number before it can bite.
                Spacer(modifier = Modifier.height(Space.s8))
                Text(CoachMorale.line(coach.morale), style = MaterialTheme.typography.bodyLarge)
                // Patch 723: the field plan for one of their men, said plainly on the card.
                Spacer(modifier = Modifier.height(Space.s8))
                val targeted = theirTeam.players.firstOrNull { it.id == fieldTarget }
                Text(
                    text = if (fieldKind == null || targeted == null) "You have not set a field plan for any of their batters."
                    else "Your field plan: ${CoachFieldPlan.title(fieldKind!!)} for ${targeted.name}.",
                    style = MaterialTheme.typography.bodyLarge
                )
                Spacer(modifier = Modifier.height(Space.s16))
                Button(
                    onClick = { step = MatchStep.Nets },
                    modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)
                ) { Text(if (nets == null) "The nets before this match" else "Change the nets session") }
                Spacer(modifier = Modifier.height(Space.s12))
                Button(
                    onClick = { step = MatchStep.Plan },
                    modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)
                ) { Text(if (plan == null) "Set your plan for this match" else "Change your plan") }
                Spacer(modifier = Modifier.height(Space.s12))
                Button(
                    onClick = { step = MatchStep.FieldPlan },
                    modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)
                ) { Text(if (fieldKind == null) "Set a field plan for one of their batters" else "Change the field plan") }
                Spacer(modifier = Modifier.height(Space.s12))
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

        MatchStep.Nets -> {
            val back = { step = MatchStep.Card }
            BackHandler(onBack = back)
            PageColumn {
                BackButton(back)
                Spacer(modifier = Modifier.height(Space.s16))
                PageHeading("The nets")
                Spacer(modifier = Modifier.height(Space.s8))
                Text(
                    text = "One session before this match. A drill makes every man in your side one point better in that part of the game for this match, and the point goes when it is over. Studying ${theirTeam.name} changes nothing in your side: it tells you who to plan for.",
                    style = MaterialTheme.typography.bodyLarge
                )
                Spacer(modifier = Modifier.height(Space.s16))
                listOf(CoachNets.BATTING, CoachNets.BOWLING, CoachNets.FIELDING, CoachNets.STUDY).forEach { kind ->
                    OptionButton(
                        title = CoachNets.label(kind),
                        description = when (kind) {
                            CoachNets.BATTING -> "Every man in your side is one point better with the bat for this match only."
                            CoachNets.BOWLING -> "Every man in your side is one point better with the ball for this match only."
                            CoachNets.FIELDING -> "Every man in your side is one point better in the field for this match only."
                            else -> "No change to your side. You learn who their danger is with the bat and with the ball."
                        },
                        enabled = true,
                        emphasised = false
                    ) {
                        nets = CoachNets.session(kind, xiTeam, theirTeam)
                        step = MatchStep.Card
                    }
                    Spacer(modifier = Modifier.height(Space.s8))
                }
                Spacer(modifier = Modifier.height(Space.s12))
                OutlinedButton(
                    onClick = back,
                    modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)
                ) { Text("Back to the card") }
            }
        }

        MatchStep.Plan -> {
            val back = { step = MatchStep.Card }
            BackHandler(onBack = back)
            PageColumn {
                BackButton(back)
                Spacer(modifier = Modifier.height(Space.s16))
                PageHeading("Your plan")
                Spacer(modifier = Modifier.height(Space.s8))
                Text(
                    text = "One plan for this match. It does not change any rating: it is what your side is trying to do, and after the match the game judges it against what actually happened.",
                    style = MaterialTheme.typography.bodyLarge
                )
                Spacer(modifier = Modifier.height(Space.s16))
                CoachPlan.PLANS.forEach { p ->
                    OptionButton(
                        title = p.title,
                        description = p.line,
                        enabled = true,
                        emphasised = plan == p.kind
                    ) {
                        plan = p.kind
                        step = MatchStep.Card
                    }
                    Spacer(modifier = Modifier.height(Space.s8))
                }
                Spacer(modifier = Modifier.height(Space.s12))
                OutlinedButton(
                    onClick = back,
                    modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)
                ) { Text("Back to the card") }
            }
        }

        MatchStep.FieldPlan -> {
            val back = { step = MatchStep.Card }
            BackHandler(onBack = back)
            var picked by remember { mutableStateOf<String?>(fieldTarget) }
            PageColumn {
                BackButton(back)
                Spacer(modifier = Modifier.height(Space.s16))
                PageHeading("The field plan")
                Spacer(modifier = Modifier.height(Space.s8))
                val target = theirTeam.players.firstOrNull { it.id == picked }
                if (target == null) {
                    Text(
                        text = "Choose the man to plan for. The list is their batters, best first.",
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Spacer(modifier = Modifier.height(Space.s16))
                    CoachFieldPlan.targets(theirTeam).forEach { p ->
                        OptionButton(
                            title = p.name,
                            description = "Batting ${p.battingRating}.",
                            enabled = true,
                            emphasised = false
                        ) { picked = p.id }
                        Spacer(modifier = Modifier.height(Space.s8))
                    }
                } else {
                    Text("What your side does about ${target.name}.", style = MaterialTheme.typography.bodyLarge)
                    Spacer(modifier = Modifier.height(Space.s16))
                    CoachFieldPlan.SETTINGS.forEach { s ->
                        OptionButton(s.title, s.line, true, fieldKind == s.kind) {
                            fieldTarget = target.id
                            fieldKind = s.kind
                            step = MatchStep.Card
                        }
                        Spacer(modifier = Modifier.height(Space.s8))
                    }
                    Spacer(modifier = Modifier.height(Space.s8))
                    OutlinedButton(
                        onClick = { picked = null },
                        modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)
                    ) { Text("Choose a different batter") }
                }
                Spacer(modifier = Modifier.height(Space.s12))
                OutlinedButton(
                    onClick = back,
                    modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)
                ) { Text("Back to the card") }
            }
        }

        MatchStep.Toss -> {
            val back = { step = MatchStep.Card }
            BackHandler(onBack = back)
            TossScreen(
                userTeam = matchTeam,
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
                    userTeam = matchTeam,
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
                        // Patch 723: what their target man scored here is the difference in his season figures before and after this match.
                        val beforeRuns = fieldTarget?.let { state.playerStats[it]?.runs ?: 0 } ?: 0
                        val beforeMatches = fieldTarget?.let { state.playerStats[it]?.matches ?: 0 } ?: 0
                        val updated = CplSimulator.recordPlayedMatch(state, fixture.id, finished, xiTeam, theirTeam)
                        // Patch 704: the plan is judged on the result that has just been recorded, with the competition's own average.
                        val r = updated.fixtures.firstOrNull { it.id == fixture.id }?.result
                        val verdict = if (plan == null || r == null) null else {
                            val mine = if (r.firstBattingId == state.userTeamId) r.firstRuns else r.secondRuns
                            val theirs = if (r.firstBattingId == state.userTeamId) r.secondRuns else r.firstRuns
                            CoachPlan.judge(plan!!, mine, theirs, r.winnerId == state.userTeamId, CoachPlan.baseline(updated))
                        }
                        val fieldVerdict = if (fieldKind == null || fieldTarget == null) null else {
                            val after = updated.playerStats[fieldTarget!!]
                            val inMatch = (after?.runs ?: beforeRuns) - beforeRuns
                            val average = if (beforeMatches > 0) beforeRuns / beforeMatches else null
                            val name = theirTeam.players.firstOrNull { it.id == fieldTarget }?.name ?: "their batter"
                            CoachFieldPlan.judge(fieldKind!!, name, inMatch, average)
                        }
                        onFinished(updated, verdict, fieldVerdict)
                    }
                )
            }
        }
    }
}
