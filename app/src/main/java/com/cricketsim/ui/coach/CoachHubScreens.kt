package com.cricketsim.ui.coach

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.cricketsim.logic.CoachOffers
import com.cricketsim.logic.CoachPress
import com.cricketsim.logic.CoachProfile
import com.cricketsim.logic.CoachProgress
import com.cricketsim.logic.CoachRollover
import com.cricketsim.logic.CoachSeason
import com.cricketsim.logic.CoachTraining
import com.cricketsim.logic.Player
import com.cricketsim.logic.PlayerRole
import com.cricketsim.logic.PressTrigger
import com.cricketsim.logic.Team
import com.cricketsim.logic.TournamentFixture
import com.cricketsim.logic.TournamentState
import com.cricketsim.persistence.CoachSeasonStore
import com.cricketsim.ui.accessibility.Button
import com.cricketsim.ui.accessibility.OutlinedButton
import com.cricketsim.ui.career.CareerPressScreen
import com.cricketsim.ui.custom.OptionButton
import com.cricketsim.ui.theme.Space
import com.cricketsim.ui.theme.Touch
import kotlinx.coroutines.launch

/**
 * Patch 673: the coach's hub - the page he lives on between matches. Patch 675: the season behind it.
 *
 * Six tabs, the same shape as My Player's hub and the same Material tab bar, so a TalkBack user meets one control he already knows:
 * Home, Squad, Game play, Calendar, Table, Coach. Each tab is one page of short spoken lines, and the tab bar is how he moves between
 * them; Back leaves the hub for the coach menu.
 *
 * THE SEASON. A coach with no season yet is offered "Start your season" on Home, on Squad and on Calendar. It makes the three
 * competitions (T20, 50-over and 3-day) with his club and the other clubs of his state, and saves them under his own file names, so
 * it is there next time he opens the app. Squad then lists the men he picks from, with their ratings; Calendar lists every fixture
 * of every competition, with the ground it is played on. Table says plainly that nothing has been played yet, because nothing has.
 *
 * WHAT IS STILL COMING, said on the page rather than implied: picking the eleven and the batting order, the toss, the match itself
 * (which he watches and calls) and the points table filling in. Those are the next parts of the mode.
 */
private enum class CoachTab(val label: String) {
    Home("Home"),
    Squad("Squad"),
    Play("Game play"),
    Calendar("Calendar"),
    Table("Table"),
    Coach("Coach")
}

private fun roleLabel(role: PlayerRole): String = when (role) {
    PlayerRole.BATSMAN -> "batsman"
    PlayerRole.BOWLER -> "bowler"
    PlayerRole.WICKETKEEPER -> "wicketkeeper"
    else -> "all-rounder"
}

/** One player, read out as one line: who he is and what he is worth. */
private fun playerLine(p: Player): String =
    "${p.name}, ${roleLabel(p.role)}. Batting ${p.battingRating}, bowling ${p.bowlingRating}, fielding ${p.fieldingRating}."

@Composable
fun CoachHub(coach: CoachProfile, onCoachChanged: (CoachProfile) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val store = remember(coach.id) { CoachSeasonStore(context, coach.id) }
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf(CoachTab.Home) }
    var season by remember { mutableStateOf<List<TournamentState>?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    // Patch 677: the eleven, the order and the captain, one page at a time.
    var picking by remember { mutableStateOf(false) }
    // Patch 679: match day, when he takes one on.
    var matchNow by remember { mutableStateOf<Pair<TournamentState, TournamentFixture>?>(null) }
    // Patch 692: the room he walks into, when he goes to face the press.
    var pressNow by remember { mutableStateOf<PressTrigger?>(null) }
    // Patch 696: the week's training, when he sits down with one of his players.
    var trainingNow by remember { mutableStateOf(false) }
    // Patch 690: the jobs on the table after a season ends.
    var offersNow by remember { mutableStateOf<List<CoachOffers.Offer>>(emptyList()) }

    // Patch 694: loaded once for the coach. A turn of the season sets the new fixtures itself, and reloading on the season number would race it.
    LaunchedEffect(coach.id) {
        season = store.load(coach.seasonNumber)
        loaded = true
    }

    // Patch 694: the turn of a season. The next fixtures are made and the squad is a year older, saved under the new season's number, so the old
    // season's file is never touched and nothing is ever deleted. The coach is saved after the new season is on disk.
    val turnSeason: (CoachProfile, String) -> Unit = { next, closing ->
        val rolled = CoachRollover.nextSeason(next, season ?: emptyList())
        if (rolled != null) {
            season = rolled.states
            scope.launch { store.save(next.seasonNumber, rolled.states) }
            message = rolled.line + " " + closing
        } else {
            message = closing
        }
        offersNow = emptyList()
        onCoachChanged(next)
    }

    // Makes the season the first time he asks for it: three competitions with his club and the rest of his state's clubs.
    val startSeason: () -> Unit = start@{
        if (busy) return@start
        busy = true
        message = null
        val made = CoachSeason.newSeason(coach, CoachSeason.clubs(coach))
        if (made == null) {
            busy = false
            message = "Your state has too few clubs to play a season."
        } else {
            season = made
            scope.launch {
                store.save(coach.seasonNumber, made)
                busy = false
                message = "Your season is made: three competitions, starting with the T20 league."
            }
        }
    }

    // Patch 692: the press conference takes the whole screen while it is open, and what he said is written onto the coach.
    val press = pressNow
    if (press != null) {
        // No Back here: the Skip button is the first thing on the page, exactly as in career mode.
        BackHandler { }
        CareerPressScreen(
            trigger = press,
            onFinish = { answers ->
                val done = CoachPress.finish(coach, press, answers)
                pressNow = null
                message = done.second
                onCoachChanged(done.first)
            },
            onSkip = {
                val done = CoachPress.skip(coach, press)
                pressNow = null
                message = done.second
                onCoachChanged(done.first)
            },
            questions = CoachPress.questionsFor(press),
            opening = "The reporters are waiting for you after ${press.place}. There are ${CoachPress.questionsFor(press).size} questions. Choose your answer to each one."
        )
        return
    }

    // Patch 677: the picking pages take the whole screen while they are open, and save straight back onto the coach.
    val seasonTeam: Team? = season?.firstOrNull()?.let { first -> first.teams.firstOrNull { it.id == first.userTeamId } }
    if (picking && seasonTeam != null) {
        CoachPickFlow(
            team = seasonTeam,
            startXi = coach.xi,
            startCaptain = coach.captainId,
            onSave = { chosenOrder, captain ->
                picking = false
                message = "Your eleven is saved: ${chosenOrder.size} players, captain ${seasonTeam.players.firstOrNull { it.id == captain }?.name ?: "named"}."
                onCoachChanged(coach.copy(xi = chosenOrder, captainId = captain))
            },
            onBack = { picking = false }
        )
        return
    }

    // Patch 696: the week's training takes the whole screen while it is open. The squad and the coach are both saved when he is done, and the
    // gains are counted on the coach so the cap survives closing the app.
    if (trainingNow && seasonTeam != null) {
        CoachTrainingFlow(
            team = seasonTeam,
            gains = coach.trainingGains ?: emptyMap(),
            onDone = { plan ->
                val week = CoachTraining.week(seasonTeam, plan, coach.trainingGains ?: emptyMap())
                if (week.changed) {
                    val updatedSeason = CoachTraining.applyToSeason(season ?: emptyList(), week.team)
                    season = updatedSeason
                    val gains = coach.trainingGains ?: emptyMap()
                    onCoachChanged(coach.copy(trainingGains = gains + (plan.playerId to ((gains[plan.playerId] ?: 0) + 1))))
                    scope.launch { store.save(coach.seasonNumber, updatedSeason) }
                }
                trainingNow = false
                message = week.line
            },
            onBack = { trainingNow = false }
        )
        return
    }

    // Patch 679: match day takes the whole screen while it is open; its result is written into the fixture and the season is saved.
    val playing = matchNow
    if (playing != null) {
        CoachMatchFlow(
            coach = coach,
            state = playing.first,
            fixture = playing.second,
            onFinished = { updated ->
                val updatedSeason = (season ?: emptyList()).map { if (it.tournamentId == updated.tournamentId) updated else it }
                season = updatedSeason
                matchNow = null
                scope.launch { store.save(coach.seasonNumber, updatedSeason) }
                message = "Result recorded: " + (updated.fixtures.firstOrNull { it.id == playing.second.id }?.result?.summary ?: "the match is in the book.")
            },
            onBack = { matchNow = null }
        )
        return
    }

    BackHandler(onBack = onBack)
    Scaffold(
        bottomBar = {
            NavigationBar {
                CoachTab.values().forEach { t ->
                    NavigationBarItem(
                        selected = tab == t,
                        onClick = { tab = t },
                        icon = { Spacer(modifier = Modifier.size(Space.s0)) },
                        label = { Text(t.label) },
                        alwaysShowLabel = true
                    )
                }
            }
        }
    ) { inner ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(inner)
                .verticalScroll(rememberScrollState())
                .padding(Space.s24)
        ) {
            when (tab) {
                CoachTab.Home -> {
                    Text(coach.fullName, style = MaterialTheme.typography.headlineMedium)
                    Spacer(modifier = Modifier.height(Space.s8))
                    Text(coach.describe(), style = MaterialTheme.typography.bodyLarge)
                    Spacer(modifier = Modifier.height(Space.s8))
                    Text(coach.levelLine(), style = MaterialTheme.typography.bodyLarge)
                    Spacer(modifier = Modifier.height(Space.s8))
                    Text(coach.standingLine(), style = MaterialTheme.typography.bodyLarge)
                    Spacer(modifier = Modifier.height(Space.s8))
                    // Patch 685: the board's objectives, read from the season he is actually playing when there is one.
                    val states = season
                    val objectives = if (states.isNullOrEmpty()) coach.objectiveLines() else CoachProgress.objectives(states)
                    Text(
                        text = if (objectives.isEmpty()) "The board has not set this season's objectives yet." else "The board wants: " + objectives.joinToString(" "),
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Spacer(modifier = Modifier.height(Space.s8))
                    Text(
                        text = when {
                            !loaded -> "Opening your season."
                            states == null || states.isEmpty() -> "You have no season yet. Start one and your fixtures, your squad and your table appear."
                            else -> "Your season: " + states.joinToString(" ") { CoachSeason.describe(it) }
                        },
                        style = MaterialTheme.typography.bodyLarge
                    )
                    if (loaded && (season == null || season!!.isEmpty())) {
                        Spacer(modifier = Modifier.height(Space.s16))
                        Button(onClick = startSeason, modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)) {
                            Text(if (busy) "Making your season" else "Start your season")
                        }
                    }
                }

                CoachTab.Squad -> {
                    Text("Squad", style = MaterialTheme.typography.headlineMedium)
                    Spacer(modifier = Modifier.height(Space.s8))
                    val states = season
                    if (states == null || states.isEmpty()) {
                        Text(
                            text = "Your squad is made with your season: the club's players with their ratings. Start the season and they are here.",
                            style = MaterialTheme.typography.bodyLarge
                        )
                        Spacer(modifier = Modifier.height(Space.s16))
                        Button(onClick = startSeason, modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)) {
                            Text(if (busy) "Making your season" else "Start your season")
                        }
                    } else {
                        val first = states.first()
                        val myTeam: Team? = first.teams.firstOrNull { it.id == first.userTeamId }
                        Text("${myTeam?.name ?: coach.club}: ${myTeam?.players?.size ?: 0} players.", style = MaterialTheme.typography.bodyLarge)
                        Spacer(modifier = Modifier.height(Space.s8))
                        myTeam?.players?.forEach { p ->
                            Text(playerLine(p), style = MaterialTheme.typography.bodyMedium)
                            Spacer(modifier = Modifier.height(Space.s4))
                        }
                        Spacer(modifier = Modifier.height(Space.s8))
                        // Patch 677: his eleven, his order and his captain, saved on the coach.
                        val picked = coach.xi
                        Text(
                            text = if (picked.isNullOrEmpty()) {
                                "You have not picked your eleven yet."
                            } else {
                                "Your eleven: " + picked.mapNotNull { id -> myTeam?.players?.firstOrNull { it.id == id }?.name }.joinToString(", ") +
                                    ". Captain: " + (myTeam?.players?.firstOrNull { it.id == coach.captainId }?.name ?: "not named") + "."
                            },
                            style = MaterialTheme.typography.bodyLarge
                        )
                        Spacer(modifier = Modifier.height(Space.s16))
                        Button(
                            onClick = { picking = true },
                            modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)
                        ) { Text(if (picked.isNullOrEmpty()) "Pick your eleven" else "Change your eleven") }
                        Spacer(modifier = Modifier.height(Space.s16))
                        // Patch 696: the week, spent with one man on one part of his game.
                        Button(
                            onClick = { trainingNow = true },
                            modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)
                        ) { Text("The week's training") }
                        Spacer(modifier = Modifier.height(Space.s8))
                        Text(
                            text = "One man, one part of his game, one point a week. Each man can take ${CoachTraining.MAX_GAIN_PER_SEASON} points in a season.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                CoachTab.Play -> {
                    Text("Game play", style = MaterialTheme.typography.headlineMedium)
                    Spacer(modifier = Modifier.height(Space.s8))
                    val states = season
                    if (states == null || states.isEmpty()) {
                        Text("Your next match comes with your season. Start it and the first fixture is here.", style = MaterialTheme.typography.bodyLarge)
                        Spacer(modifier = Modifier.height(Space.s16))
                        Button(onClick = startSeason, modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)) {
                            Text(if (busy) "Making your season" else "Start your season")
                        }
                    } else {
                        val next = states.firstNotNullOfOrNull { state ->
                            CoachSeason.nextFixture(state)?.let { state to it }
                        }
                        if (next == null) {
                            Text("Every match of this season has been played.", style = MaterialTheme.typography.bodyLarge)
                        } else {
                            val (state, fixture) = next
                            Text(
                                text = "Next: ${CoachSeason.competitionOf(state).label}. ${CoachSeason.nameOf(state, fixture.homeId)} v ${CoachSeason.nameOf(state, fixture.awayId)}, match ${fixture.number} of ${state.fixtures.size}.",
                                style = MaterialTheme.typography.bodyLarge
                            )
                            Spacer(modifier = Modifier.height(Space.s16))
                            Button(
                                onClick = { matchNow = state to fixture },
                                modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)
                            ) { Text("To the match") }
                            Spacer(modifier = Modifier.height(Space.s8))
                            Text(
                                text = "The side, the toss, and then the match you watch and call. The result goes into the table.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                CoachTab.Calendar -> {
                    Text("Calendar", style = MaterialTheme.typography.headlineMedium)
                    Spacer(modifier = Modifier.height(Space.s8))
                    val states = season
                    if (states == null || states.isEmpty()) {
                        Text("The season's fixtures, competition by competition. Start your season and they are here.", style = MaterialTheme.typography.bodyLarge)
                        Spacer(modifier = Modifier.height(Space.s16))
                        Button(onClick = startSeason, modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)) {
                            Text(if (busy) "Making your season" else "Start your season")
                        }
                    } else {
                        // Patch 683: the other clubs' matches, played by the game itself so the table is a real table.
                        Button(
                            onClick = {
                                val updated = CoachSeason.advanceSeason(states, kotlin.random.Random(System.nanoTime()))
                                season = updated
                                scope.launch { store.save(coach.seasonNumber, updated) }
                                message = "The other clubs' matches in this season have been played."
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)
                        ) { Text("Play the other clubs' matches") }
                        Spacer(modifier = Modifier.height(Space.s16))
                        states.forEach { state ->
                            Text(CoachSeason.describe(state), style = MaterialTheme.typography.titleMedium)
                            Spacer(modifier = Modifier.height(Space.s4))
                            state.fixtures.forEach { f ->
                                Text(
                                    text = "Match ${f.number}: ${CoachSeason.nameOf(state, f.homeId)} v ${CoachSeason.nameOf(state, f.awayId)}.",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                            Spacer(modifier = Modifier.height(Space.s12))
                        }
                    }
                }

                CoachTab.Table -> {
                    Text("Table", style = MaterialTheme.typography.headlineMedium)
                    Spacer(modifier = Modifier.height(Space.s8))
                    val states = season
                    if (states == null || states.isEmpty()) {
                        Text("No matches have been played yet, so the table is empty.", style = MaterialTheme.typography.bodyLarge)
                    } else {
                        // Patch 682: the table the game itself keeps, one line a club, competition by competition.
                        states.forEach { state ->
                            Text(state.name, style = MaterialTheme.typography.titleMedium)
                            Spacer(modifier = Modifier.height(Space.s4))
                            CoachSeason.tableLines(state).forEach { line ->
                                Text(line, style = MaterialTheme.typography.bodyMedium)
                            }
                            Spacer(modifier = Modifier.height(Space.s12))
                        }
                    }
                }

                CoachTab.Coach -> {
                    Text("Coach", style = MaterialTheme.typography.headlineMedium)
                    Spacer(modifier = Modifier.height(Space.s8))
                    Text(coach.standingLine(), style = MaterialTheme.typography.bodyLarge)
                    Spacer(modifier = Modifier.height(Space.s8))
                    // Patch 692: the room he walks into, whenever he wants to be asked about the season he has just had.
                    val pressSeason = season
                    if (!pressSeason.isNullOrEmpty() && pressSeason.any { s -> s.fixtures.any { f -> f.result != null } }) {
                        Button(
                            onClick = {
                                pressNow = CoachPress.afterSeason(
                                    CoachSeason.competitionOf(pressSeason.first()).label,
                                    won = CoachSeason.recordOfSeason(pressSeason).won > 0
                                )
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)
                        ) { Text("Face the press about this season") }
                        Spacer(modifier = Modifier.height(Space.s8))
                    }
                    // Patch 682: his record, counted from the fixtures his club has actually played.
                    val states = season
                    if (states.isNullOrEmpty()) {
                        Text("No matches coached yet this season.", style = MaterialTheme.typography.bodyLarge)
                    } else {
                        Text(
                            text = "This season: ${CoachSeason.recordOfSeason(states).line()} Competitions: ${states.size}.",
                            style = MaterialTheme.typography.bodyLarge
                        )
                        Spacer(modifier = Modifier.height(Space.s8))
                        // Patch 685: the board's verdict on the season, and the one button that ends it.
                        Text(CoachProgress.verdict(states).line, style = MaterialTheme.typography.bodyLarge)
                        // Patch 690: the jobs on the table, each one line and one tap, and a way to stay where he is.
                        if (offersNow.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(Space.s16))
                            Text("Offers on the table", style = MaterialTheme.typography.titleMedium)
                            Spacer(modifier = Modifier.height(Space.s8))
                            offersNow.forEach { offer ->
                                OptionButton(offer.club, offer.line, true, true) {
                                    turnSeason(CoachOffers.accept(coach, offer), "You have taken the job at ${offer.club}.")
                                }
                                Spacer(modifier = Modifier.height(Space.s8))
                            }
                            OptionButton("Stay where I am", "Turn every offer down and coach ${coach.club} again next season.", true, false) {
                                turnSeason(CoachOffers.decline(coach), "You have stayed at ${coach.club}.")
                            }
                            Spacer(modifier = Modifier.height(Space.s16))
                        }
                        Spacer(modifier = Modifier.height(Space.s16))
                        if (offersNow.isEmpty()) {
                        Button(
                            onClick = {
                                val outcome = CoachProgress.endOfSeason(coach, states)
                                val settled = coach.copy(
                                    boardConfidence = outcome.confidence,
                                    reputation = outcome.reputation,
                                    honours = (coach.honours ?: emptyList()) + outcome.line
                                )
                                // Patch 690: the board's verdict first, then whoever comes to the door.
                                val offered = CoachOffers.offers(settled, outcome)
                                if (offered.isEmpty()) {
                                    // Patch 694: nobody came to the door, so the next season starts now, with a squad a year older.
                                    turnSeason(CoachOffers.decline(settled), "The next season begins.")
                                } else {
                                    offersNow = offered
                                    onCoachChanged(settled)
                                    message = outcome.line
                                }
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)
                        ) { Text("End the season") }
                        Spacer(modifier = Modifier.height(Space.s8))
                        Text(
                            text = "The board's verdict is kept in your record, and the next season starts fresh. Nothing is ever deleted.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        }
                    }
                }
            }
            message?.let {
                Spacer(modifier = Modifier.height(Space.s8))
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                )
            }
            Spacer(modifier = Modifier.height(Space.s24))
            OutlinedButton(
                onClick = onBack,
                modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)
            ) { Text("Back to coach mode") }
        }
    }
}
