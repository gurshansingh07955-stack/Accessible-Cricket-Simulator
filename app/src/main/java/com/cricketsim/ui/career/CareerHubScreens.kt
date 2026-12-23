package com.cricketsim.ui.career

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import com.cricketsim.ui.accessibility.Button
import com.cricketsim.ui.accessibility.TextButton
import androidx.compose.runtime.key
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import com.cricketsim.ui.accessibility.OutlinedButton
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.cricketsim.ui.theme.Space
import com.cricketsim.ui.theme.Touch
import com.cricketsim.audio.LocalGameServices
import com.cricketsim.logic.AbuDhabiT10
import com.cricketsim.logic.CareerProfile
import com.cricketsim.logic.CareerProgress
import com.cricketsim.logic.CareerSeason
import com.cricketsim.logic.CareerDomestic
import com.cricketsim.logic.CareerFinance
import com.cricketsim.logic.CareerInternational
import com.cricketsim.logic.BigBashLeague
import com.cricketsim.logic.CareerLeagues
import com.cricketsim.logic.CareerMove
import com.cricketsim.logic.CareerWorld
import com.cricketsim.logic.CareerNews
import com.cricketsim.logic.CareerPress
import com.cricketsim.logic.CareerStudent
import com.cricketsim.logic.CareerRecords
import com.cricketsim.logic.CareerStatistics
import com.cricketsim.logic.LeagueOffer
import com.cricketsim.logic.CareerSelection
import com.cricketsim.logic.CareerTables
import com.cricketsim.logic.CplData
import com.cricketsim.logic.CplSimulator
import com.cricketsim.logic.Team
import com.cricketsim.logic.TossResult
import com.cricketsim.logic.TossRoles
import com.cricketsim.logic.TournamentFixture
import com.cricketsim.logic.TournamentRules
import com.cricketsim.logic.TournamentState
import com.cricketsim.persistence.MatchSaveStore
import com.cricketsim.persistence.MatchSnapshot
import com.cricketsim.persistence.TournamentSaveStore
import com.cricketsim.persistence.summary
import com.cricketsim.ui.custom.OptionButton
import com.cricketsim.ui.custom.PageHeading
import com.cricketsim.ui.accessibility.QuickAction
import com.cricketsim.ui.accessibility.RegisterScreenActions
import com.cricketsim.ui.accessibility.quickActions
import com.cricketsim.ui.match.MatchScreen
import com.cricketsim.ui.match.ScorecardScreen
import com.cricketsim.logic.CareerSquad
import com.cricketsim.ui.setup.PlayingXIScreen
import com.cricketsim.ui.setup.TossScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

private enum class HubTab(val label: String) { Home("Home"), Play("Game play"), Calendar("Calendar"), Table("Points table"), Career("Career") }

/** Where the player is in playing one of his club's matches (full screen: the tabs are hidden while a match is set up or played). */
private sealed interface CPlay {
    class PickXI(val comp: Int, val fixtureId: Int, val attempt: Int = 0) : CPlay
    class PickSquad(val comp: Int, val fixtureId: Int) : CPlay
    class Toss(val comp: Int, val fixtureId: Int, val userXI: Team, val oppXI: Team) : CPlay
    class Match(val comp: Int, val fixtureId: Int, val userXI: Team, val oppXI: Team, val toss: TossResult, val resume: MatchSnapshot? = null) : CPlay
}

/**
 * The career's home page: four tabs along the bottom of the screen, next to the phone's own buttons.
 *  Home: the squad information and everything made so far (the club squad, the clubs of the state, the player profile).
 *  Game play: the player's next match (T20, 50-over or 3-day), to play or simulate; the selectors' decision.
 *  Calendar: the whole season, week by week, with dates, formats and results.
 *  Points table: pick a competition; its points table, and its statistics (All players, or My team), as sub-tabs.
 * The season is three leagues of the state's district clubs ([CareerSeason]), each saved in its own file per career.
 */
@Composable
fun CareerHub(
    career: CareerProfile,
    onBack: () -> Unit,
    onOpenSquad: () -> Unit,
    onOpenClubs: () -> Unit,
    onOpenProfile: () -> Unit,
    onCareerChanged: (CareerProfile) -> Unit
) {
    val context = LocalContext.current
    val services = LocalGameServices.current
    val scope = rememberCoroutineScope()
    // The competitions of the current season: the three club leagues, or the state's domestic tournaments once he has been called up.
    val seasonKeys = career.seasonKeys ?: CareerSeason.CLUB_KEYS
    val seasonStores = remember(career.id, career.season, seasonKeys) {
        seasonKeys.map { TournamentSaveStore(context, CareerSeason.seasonFile(career.id, career.season, it)) }
    }
    val matchStore = remember(career.id) { MatchSaveStore(context, "career_match_${career.id}.json") }

    var tab by remember { mutableStateOf(HubTab.Home) }
    var seasons by remember { mutableStateOf<List<TournamentState>?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var pendingMatch by remember { mutableStateOf<MatchSnapshot?>(null) }
    var play by remember { mutableStateOf<CPlay?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    // -1 = the list of competitions on the Points table tab.
    var compTab by remember { mutableStateOf(-1) }
    var tableTab by remember { mutableStateOf(0) }
    var statsTab by remember { mutableStateOf(0) }
    var xiProblem by remember { mutableStateOf<String?>(null) }
    // The scorecard open from the Calendar: (competition index, fixture id).
    var viewCard by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    // The scorecard of a trophy's final, opened from Career > Trophies.
    var trophyCard by remember { mutableStateOf<com.cricketsim.logic.MatchState?>(null) }
    // The selectors' decision for the player's next match (his rank in his role at the club, the difficulty and his form).
    // At the club: his rank among his club-mates. Once called up: his rank in the state squad. Read for the match that comes next.
    val sList = seasons
    val nextForDecision = if (sList != null) CareerSeason.nextMine(sList) else null
    val decision = if (sList != null && nextForDecision != null) CareerSeason.selectionFor(career, sList, nextForDecision.first, nextForDecision.second) else CareerSelection.decide(career)

    LaunchedEffect(career.id, career.season, seasonKeys) {
        seasons = null
        loaded = false
        val existing = seasonStores.map { it.load() }
        val list = if (existing.isNotEmpty() && existing.all { it != null }) {
            existing.filterNotNull()
        } else {
            // The first time a season is opened: make its competitions (the club leagues, or the state's tournaments) and remember their files.
            val fresh = withContext(Dispatchers.Default) {
                when {
                    career.isInternational -> CareerInternational.newSeason(career)
                    career.isState -> CareerDomestic.newSeason(career)
                    else -> CareerSeason.newSeason(career)
                }
            }
            if (fresh != null) {
                val keys = fresh.map { CareerSeason.keyOf(it) }
                fresh.forEachIndexed { i, s -> TournamentSaveStore(context, CareerSeason.seasonFile(career.id, career.season, keys[i])).save(s) }
                if (keys != seasonKeys) onCareerChanged(career.copy(seasonKeys = keys))
            }
            fresh
        }
        seasons = list
        pendingMatch = matchStore.load()
        loaded = true
    }

    // Where the player stands on the road to the next level (worked out off the main thread: it builds the squads he is compared with).
    var pathway by remember { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(career.id, career.season, career.level, career.matchesPlayed, career.role, career.difficulty, career.batting, career.bowling, career.fielding) {
        pathway = withContext(Dispatchers.Default) { try { CareerInternational.pathway(career) } catch (e: Exception) { emptyList() } }
    }

    // The crowd, as in the game's tournaments: from the toss to the end of the match.
    val crowdWanted = play != null
    val effectsOn = services?.settings?.soundEffects ?: false
    LaunchedEffect(crowdWanted, effectsOn) {
        val sound = services?.sound ?: return@LaunchedEffect
        if (!crowdWanted) sound.stopCrowdAmbience() else if (effectsOn) sound.startCrowdAmbience()
    }

    BackHandler(enabled = play == null) { if (tab != HubTab.Home) tab = HubTab.Home else onBack() }

    val saveSeasons: (List<TournamentState>) -> Unit = { list -> scope.launch { list.forEachIndexed { i, s -> seasonStores[i].save(s) } } }

    // Simulates off the main thread, then saves. includeMine plays the player's own next match too (the selectors' decision applies:
    // he is in the XI or left out), whole goes on to the end of the season. His form and ratings follow what he does.
    val simulate: (Boolean, Boolean) -> Unit = { includeMine, whole ->
        val current = seasons
        if (current != null && !busy) {
            busy = true
            message = "Simulating."
            scope.launch {
                val adv = withContext(Dispatchers.Default) { CareerSeason.advance(current, career, Random.Default, includeMine, whole) }
                seasons = adv.states
                adv.states.forEachIndexed { i, s -> seasonStores[i].save(s) }
                if (adv.career !== career) onCareerChanged(adv.career)
                busy = false
                message = adv.lines.joinToString("\n")
            }
        }
    }

    // Part twelve: retiring by his own choice (offered when the season is finished): the season is settled first, then the career ends.
    val retireNow: () -> Unit = {
        if (!busy && !career.retired) {
            busy = true
            scope.launch {
                val settled = CareerRecords.settleSeason(career, seasons.orEmpty())
                busy = false
                message = (if (settled.text.isEmpty()) "" else settled.text + " ") + "You have retired from cricket. Your career summary is on the Career tab."
                onCareerChanged(settled.career.copy(retired = true, retiredSeason = career.season))
            }
        }
    }

    // Part eleven: his place among the players of the game, worked out off the main thread (it builds the national teams).
    var rankLines by remember { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(career.id, career.season, career.matchesPlayed, career.role, career.difficulty, career.batting, career.bowling, career.fielding) {
        rankLines = withContext(Dispatchers.Default) { try { CareerRecords.rankings(career) } catch (e: Exception) { emptyList() } }
    }

    // League offers (part ten): ask the franchises, sign for one league for the season, or turn them all down. A signed league's season is saved in its
    // own file first and then added to the season's competitions, so the season loads again with it.
    val checkOffers: () -> Unit = {
        if (!busy) {
            busy = true
            message = "The franchises are looking at you."
            scope.launch {
                val offers = withContext(Dispatchers.Default) { try { CareerLeagues.offersFor(career) } catch (e: Exception) { emptyList() } }
                busy = false
                message = if (offers.isEmpty()) CareerLeagues.noOfferReason(career) else "You have ${offers.size} league offers."
                onCareerChanged(career.copy(leagueOffers = offers, leagueOffersSeason = career.season))
            }
        }
    }
    val acceptOffer: (LeagueOffer) -> Unit = { offer ->
        val list = seasons
        if (!busy && list != null) {
            busy = true
            message = "Joining ${offer.teamName}."
            scope.launch {
                val startAt = CareerLeagues.startAt(list, offer.leagueId)
                val signed = withContext(Dispatchers.Default) { CareerLeagues.buildSeason(career, offer, startAt) }
                if (signed == null) {
                    busy = false
                    message = "That league could not be set up. Please try another offer."
                } else {
                    val leagueKey = CareerSeason.keyOf(signed)
                    val deal = CareerFinance.contract(career, offer)
                    val sameSeason = career.leagueDecidedSeason == career.season
                    TournamentSaveStore(context, CareerSeason.seasonFile(career.id, career.season, leagueKey)).save(signed)
                    busy = false
                    message = "You have signed for ${offer.teamName} in the ${offer.leagueName}. Its matches are in your calendar."
                    onCareerChanged(
                        career.copy(
                            seasonKeys = seasonKeys + leagueKey,
                            // The offers of the other leagues stay on the table: he can sign for as many leagues as he likes (one franchise in each).
                            leagueOffers = career.leagueOffers.orEmpty().filter { it.leagueId != offer.leagueId },
                            leagueDecidedSeason = career.season,
                            leagueContract = (if (sameSeason) career.leagueContract else 0) + deal,
                            signedLeagues = (if (sameSeason) career.signedLeagues.orEmpty() else emptyList()) + offer.leagueId,
                            // What each league pays, kept league by league so one can be left later (part twenty-eight).
                            leagueDeals = (if (sameSeason) CareerFinance.signedThisSeason(career).associateWith { CareerFinance.dealOf(career, it) } else emptyMap()) + (offer.leagueId to deal),
                            leftLeagues = if (sameSeason) career.leftLeagues else null,
                            leagueCaptainLeft = if (sameSeason) career.leagueCaptainLeft else null,
                            leagueCaptainTeamIds = (if (sameSeason) career.leagueCaptainTeamIds.orEmpty() + listOfNotNull(career.leagueCaptainTeamId) else emptyList()) +
                                (if (offer.captain) listOf(offer.teamId) else emptyList()),
                            leagueCaptainTeamId = null,
                            retainedTeamIds = (career.retainedTeamIds.orEmpty() + offer.teamId).distinct().takeLast(8),
                            honours = if (offer.captain) (career.honours.orEmpty() + "Season ${career.season}: appointed captain of ${offer.teamName}.").takeLast(60) else career.honours,
                            lastLeagueId = offer.leagueId,
                            lastLeagueTeamId = offer.teamId,
                            leagueLine = (if (sameSeason && career.leagueLine != null) career.leagueLine + " " else "") + "This season you also play for ${offer.teamName} in the ${offer.leagueName}. Your contract is worth ${CareerFinance.money(deal.toLong())}.${if (offer.captain) " You are the captain." else ""}"
                        )
                    )
                }
            }
        }
    }
    val declineOffers: () -> Unit = {
        message = "You turned the offers down."
        val signedSome = career.leagueDecidedSeason == career.season && !career.signedLeagues.isNullOrEmpty()
        onCareerChanged(
            career.copy(
                leagueOffers = null, leagueDecidedSeason = career.season, leagueClosedSeason = career.season,
                leagueLine = if (signedSome) (career.leagueLine ?: "") + " You turned down the other offers." else "You turned down this season's league offers."
            )
        )
    }

    // Part twenty-eight: he leaves a league he signed for. His contract is cut to the matches he played, the league goes on without him. Returns the sentence to show.
    val leaveLeague: (String) -> String = { leagueId ->
        val list = seasons
        val idx = list?.indexOfFirst { CareerLeagues.leagueIdOf(it) == leagueId } ?: -1
        if (busy) {
            "Please wait a moment."
        } else if (pendingMatch != null) {
            "You have a half-played match. Finish it, or discard it on the Game play tab, before you leave a league."
        } else if (list == null || idx < 0) {
            "That league is not in your season."
        } else {
            val done = CareerLeagues.leave(career, list[idx])
            seasons = list.mapIndexed { i, s -> if (i == idx) done.state else s }
            scope.launch { seasonStores[idx].save(done.state) }
            onCareerChanged(done.career)
            done.text
        }
    }

    // ---------------------------------------------------------------- a press conference after an award (full screen, part twenty-four)
    val pressNow = career.pendingPress
    if (pressNow != null && play == null && !busy) {
        // No Back here: the Skip button is the first thing on the page.
        BackHandler { }
        CareerPressScreen(
            trigger = pressNow,
            onFinish = { answers ->
                val done = CareerPress.finish(career, pressNow, answers)
                message = done.second
                onCareerChanged(done.first)
            },
            onSkip = {
                val done = CareerPress.skip(career, pressNow)
                message = done.second
                onCareerChanged(done.first)
            }
        )
        return
    }

    // ---------------------------------------------------------------- a school leaver chooses his college (full screen, part twenty-six)
    if (career.pendingCollege && play == null && !busy) {
        // No Back here: he has to choose.
        BackHandler { }
        CollegeChoiceScreen(
            colleges = CareerWorld.colleges(career.country, career.state),
            onChoose = { name ->
                busy = true
                scope.launch {
                    val chosen = CareerStudent.joinCollege(career, name, java.util.Random(System.nanoTime())).copy(pendingCollege = false)
                    val rebuilt = withContext(Dispatchers.Default) { CareerSeason.newSeason(chosen) } ?: emptyList()
                    val keys = rebuilt.map { CareerSeason.keyOf(it) }
                    rebuilt.forEachIndexed { i, s ->
                        TournamentSaveStore(context, CareerSeason.seasonFile(chosen.id, chosen.season, keys[i])).save(s)
                    }
                    seasons = rebuilt
                    message = "You join $name for a season of college cricket."
                    busy = false
                    onCareerChanged(chosen.copy(seasonKeys = keys))
                }
            }
        )
        return
    }

    // ---------------------------------------------------------------- a scorecard opened from the Calendar (full screen)
    val cardWanted = viewCard
    val cardSeasons = seasons
    if (cardWanted != null && cardSeasons != null) {
        val card = cardSeasons.getOrNull(cardWanted.first)?.fixtures?.find { it.id == cardWanted.second }?.scorecard
        if (card != null) {
            BackHandler { viewCard = null }
            ScorecardScreen(state = card, onBack = { viewCard = null })
            return
        }
    }

    // ---------------------------------------------------------------- the scorecard of a trophy's final, from Career > Trophies (full screen)
    val trophyCardNow = trophyCard
    if (trophyCardNow != null) {
        BackHandler { trophyCard = null }
        ScorecardScreen(state = trophyCardNow, onBack = { trophyCard = null })
        return
    }

    // ---------------------------------------------------------------- playing a match (full screen)
    val flow = play
    val current = seasons
    if (flow != null && current != null) {
        when (flow) {
            // Patch 184: an international captain names his squad of 15 to 18 for the series or tournament, before his first match of it.
            is CPlay.PickSquad -> {
                val back = { play = null }
                BackHandler(onBack = back)
                val squadState = current[flow.comp]
                val squadPid = CareerSeason.playerIdIn(squadState, career)
                val squadPool = remember(squadState.tournamentId) { CareerSquad.pool(career, squadState) }
                if (squadPid != null && squadPool.isNotEmpty()) {
                    SquadPickScreen(
                        title = squadState.name,
                        pool = squadPool,
                        myId = squadPid,
                        log = career.intlLog.orEmpty(),
                        lastSquadNames = career.lastIntlSquad,
                        onConfirm = { ids ->
                            val cut = CareerSquad.apply(squadState, squadPool, ids)
                            val newList = current.mapIndexed { i, s -> if (i == flow.comp) cut else s }
                            val names = squadPool.filter { it.id in ids }.map { it.name }
                            seasons = newList
                            saveSeasons(newList)
                            onCareerChanged(career.copy(intlSquads = career.intlSquads.orEmpty() + (squadState.tournamentId to names), lastIntlSquad = names))
                            play = CPlay.PickXI(flow.comp, flow.fixtureId)
                        },
                        onBack = back
                    )
                } else {
                    Column(modifier = Modifier.padding(Space.s24)) { OutlinedButton(onClick = back) { Text("Back") } }
                }
            }

            is CPlay.PickXI -> {
                // The captain picks the XI himself.
                val back = { play = null }
                BackHandler(onBack = back)
                val state = current[flow.comp]
                val fixture = state.fixtures.find { it.id == flow.fixtureId }
                val userSquad = state.teams.find { it.id == state.userTeamId }
                val oppId = if (fixture?.homeId == state.userTeamId) fixture?.awayId else fixture?.homeId
                val oppSquad = state.teams.find { it.id == oppId }
                val stadium = fixture?.let { CplData.stadium(it.stadiumId) }
                val pid = CareerSeason.playerIdIn(state, career)
                if (fixture != null && userSquad != null && oppSquad != null && stadium != null && pid != null) {
                    val selection = remember(flow.fixtureId) { CplSimulator.squadForSelection(userSquad, state.tags, stadium) }
                    key(flow.attempt) {
                        PlayingXIScreen(
                            userTeam = selection,
                            fixedCaptainId = pid,
                            onXIConfirmed = { xi ->
                                val problem = CplSimulator.xiProblem(xi, state.tags, state.tournamentId)
                                if (problem != null) {
                                    xiProblem = problem
                                    play = CPlay.PickXI(flow.comp, flow.fixtureId, flow.attempt + 1)
                                } else if (xi.players.none { it.id == pid }) {
                                    xiProblem = "You are the captain and a player: your own name must be in your XI."
                                    play = CPlay.PickXI(flow.comp, flow.fixtureId, flow.attempt + 1)
                                } else {
                                    play = CPlay.Toss(flow.comp, flow.fixtureId, xi, CplSimulator.pickXI(oppSquad, state.tags, stadium))
                                }
                            },
                            onBack = back
                        )
                    }
                    val problem = xiProblem
                    if (problem != null) {
                        AlertDialog(
                            onDismissRequest = { xiProblem = null },
                            title = { Text("Change your team") },
                            text = { Text(problem) },
                            confirmButton = { TextButton(onClick = { xiProblem = null }) { Text("OK") } }
                        )
                    }
                } else {
                    Column(modifier = Modifier.padding(Space.s24)) { OutlinedButton(onClick = back) { Text("Back") } }
                }
            }

            is CPlay.Toss -> {
                val back = { play = if (CareerSeason.captainIn(career, current[flow.comp])) CPlay.PickXI(flow.comp, flow.fixtureId) else null }
                BackHandler(onBack = back)
                val state = current[flow.comp]
                val fixture = state.fixtures.find { it.id == flow.fixtureId }
                val userHome = fixture?.homeId == state.userTeamId
                // The toss presentation (a presenter, the match referee, both captains speaking) only in international and franchise league matches.
                val tossReferee = if (CareerInternational.isInternational(state) || CareerLeagues.isLeague(state)) com.cricketsim.logic.MatchReferees.forMatch("${state.tournamentId}:${flow.fixtureId}") else null
                if (CareerSeason.captainIn(career, state)) {
                    // The captain does the toss himself: he calls or flips, and chooses to bat or bowl.
                    TossScreen(
                        userTeam = flow.userXI,
                        opponentTeam = flow.oppXI,
                        userCalls = if (TossRoles.CAREER_HOME_CALLS) TossRoles.userCalls(userHome, !userHome) else null,
                        onTossComplete = { toss -> play = CPlay.Match(flow.comp, flow.fixtureId, flow.userXI, flow.oppXI, toss) },
                        onBack = back,
                        referee = tossReferee,
                        stadium = fixture?.let { CplData.stadium(it.stadiumId) }
                    )
                } else {
                    // The captains do it: the screen only says who flipped, who called and who chose.
                    CareerTossScreen(
                        userXI = flow.userXI,
                        oppXI = flow.oppXI,
                        userIsHome = userHome,
                        onDone = { toss -> play = CPlay.Match(flow.comp, flow.fixtureId, flow.userXI, flow.oppXI, toss) },
                        onBack = back,
                        referee = tossReferee,
                        stadium = fixture?.let { CplData.stadium(it.stadiumId) }
                    )
                }
            }

            is CPlay.Match -> {
                val back = {
                    play = null
                    scope.launch { pendingMatch = matchStore.load() }
                    Unit
                }
                val state = current[flow.comp]
                val fixture = state.fixtures.find { it.id == flow.fixtureId }
                val stadium = flow.resume?.stadium ?: fixture?.let { CplData.stadium(it.stadiumId) }
                // Patch 182: the last match of his career is called the farewell match on the match screen (and said aloud as it starts).
                val isFarewell = fixture != null && CareerSeason.isFarewellMatch(career, current, fixture)
                FarewellAnnouncement(isFarewell && flow.resume == null)
                // Patch 613: the injury this fixture is played with, decided once for the fixture - not on a recomposition,
                // and not after the match the way it used to be. A resumed match already carries its own, so it is left alone.
                val matchInjury = androidx.compose.runtime.remember(flow.comp, flow.fixtureId) {
                    val rolled = if (flow.resume != null || fixture == null) null
                    else com.cricketsim.logic.CareerMatchInjury.forFixture(career, state, fixture)
                    // Patch 617: the value is left for the match screen inside the same remember that decides it, so a
                    // recomposition of this page cannot arm it again after the match has already taken it.
                    com.cricketsim.logic.CareerMatchInjuryCache.put(rolled)
                    rolled
                }
                if (stadium != null) {
                    MatchScreen(
                        tournamentName = state.name + (fixture?.let { if (it.stage == CplData.LEAGUE) "" else CareerSeason.matchSuffix(it) } ?: "") + (if (isFarewell) ", farewell match" else ""),
                        format = AbuDhabiT10.formatFor(state.tournamentId),
                        rules = TournamentRules.rulesFor(state.tournamentId, fixture?.stage),
                        careerPlayerId = CareerSeason.playerIdIn(state, career),
                        careerCaptain = CareerSeason.captainIn(career, state),
                        maxPaceKmh = if (career.stage == "School" && career.schoolPaceCap == true) 135 else null,
                        referee = com.cricketsim.logic.MatchReferees.forMatch("${state.tournamentId}:${flow.fixtureId}"),
                        powerSurge = state.tournamentId == BigBashLeague.TOURNAMENT_ID,
                        impact = CareerLeagues.impactFor(state, flow.userXI, flow.oppXI, CareerSeason.captainIn(career, state)),
                        stadium = stadium,
                        userTeam = CareerSeason.withLeaders(flow.userXI, career, state),
                        opponentTeam = flow.oppXI,
                        toss = flow.toss,
                        onBack = back,
                        onMatchFinished = { play = null },
                        resume = flow.resume,
                        saveStore = matchStore,
                        onMatchComplete = { finished ->
                            pendingMatch = null
                            val latestList = seasons ?: current
                            val latest = latestList[flow.comp]
                            val pid = CareerSeason.playerIdIn(latest, career)
                            val recorded = CplSimulator.recordPlayedMatch(latest, flow.fixtureId, finished, flow.userXI, flow.oppXI)
                            // What the match did to the player: his form and his ratings.
                            val progress = CareerProgress.afterMatch(
                                career,
                                if (pid != null) latest.playerStats[pid] else null,
                                if (pid != null) recorded.playerStats[pid] else null,
                                Random.Default,
                                CareerInternational.formatKeyOf(latest),
                                CareerLeagues.isLeague(latest),
                                // Patch 613: the injury this match was played with, so the post-match step uses it instead of
                                // rolling a second one. Null on a match that had none, and it rolls exactly as before.
                                matchInjury?.injury
                            )
                            // The full career record (part nineteen) reads the scorecard of the match.
                            val recordedDetail = CareerStatistics.record(
                                progress.career, recorded, flow.fixtureId,
                                if (pid != null) latest.playerStats[pid] else null,
                                if (pid != null) recorded.playerStats[pid] else null
                            )
                            // The fastest 50, 100, 150 and 200 of the match, from the balls as they were played (patch 141).
                            // Patch 184: the match goes into the log of recent matches that the international captain's squad page shows.
                            val detailed = CareerSquad.withMatch(CareerStatistics.withFastest(recordedDetail, recorded, finished), recorded, flow.fixtureId)
                            // The news after the match: about him, and about the rest of cricket (part twenty-four).
                            val afterMyMatch = CareerNews.afterMyMatch(
                                detailed, recorded, flow.fixtureId,
                                if (pid != null) latest.playerStats[pid] else null,
                                if (pid != null) recorded.playerStats[pid] else null,
                                Random.Default
                            )
                            val playedList = latestList.mapIndexed { i, s -> if (i == flow.comp) recorded else s }
                            val newsed = CareerNews.afterMatches(afterMyMatch, latestList, playedList, Random.Default)
                            // A Player of the Match or Player of the Series award calls a press conference (it comes when he is back in the hub).
                            val noted = CareerPress.afterSeries(
                                CareerPress.afterMyMatch(
                                    newsed, recorded, flow.fixtureId,
                                    if (pid != null) latest.playerStats[pid] else null,
                                    if (pid != null) recorded.playerStats[pid] else null,
                                    Random.Default
                                ),
                                latestList, playedList, Random.Default
                            )
                            val newList = playedList.map { CareerSeason.withUserPlayer(it, noted) }
                            seasons = newList
                            if (noted !== career) onCareerChanged(noted)
                            message = lastResultText(newList[flow.comp]) + " " + progress.text
                            saveSeasons(newList)
                        }
                    )
                } else {
                    Column(modifier = Modifier.padding(Space.s24)) { OutlinedButton(onClick = back) { Text("Back") } }
                }
            }
        }
        return
    }

    // ---------------------------------------------------------------- the four tabs
    Scaffold(
        bottomBar = {
            NavigationBar {
                HubTab.values().forEach { t ->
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
            // Patch 172: TalkBack actions to switch tab from anywhere on a tab (a small composable, called from the tab content, not from the long hub body).
            HubTabActions(tab, current) { tab = it }
            when (tab) {
                HubTab.Home -> HomeTab(career, decision, pathway, { LeagueSection(career, busy, message, checkOffers, acceptOffer, declineOffers) }, onBack, onOpenSquad, onOpenClubs, onOpenProfile)
                HubTab.Play -> PlayTab(
                    career = career,
                    seasons = current,
                    loaded = loaded,
                    busy = busy,
                    message = message,
                    pending = pendingMatch,
                    decision = decision,
                    onPlay = {
                        val list = seasons
                        if (list != null && !busy) {
                            busy = true
                            message = "Getting ready."
                            scope.launch {
                                if (pendingMatch != null) {
                                    pendingMatch = null
                                    matchStore.clear()
                                }
                                // The other clubs' matches that come before yours (in that competition) are played first, so the table is up to date.
                                val adv = withContext(Dispatchers.Default) { CareerSeason.advance(list, career, Random.Default, false, false) }
                                seasons = adv.states
                                adv.states.forEachIndexed { i, s -> seasonStores[i].save(s) }
                                // The news of the matches just played by the other clubs.
                                if (adv.career !== career) onCareerChanged(adv.career)
                                busy = false
                                message = ""
                                val next = CareerSeason.nextMine(adv.states)
                                if (next != null) {
                                    val ci = next.first
                                    val mine = next.second
                                    val updated = adv.states[ci]
                                    val pid = CareerSeason.playerIdIn(updated, career)
                                    val chosen = CareerSeason.selectionFor(career, adv.states, ci, mine)
                                    val squad = updated.teams.find { it.id == updated.userTeamId }
                                    val oppId = if (mine.homeId == updated.userTeamId) mine.awayId else mine.homeId
                                    val oppSquad = updated.teams.find { it.id == oppId }
                                    val stadium = CplData.stadium(mine.stadiumId)
                                    if (!chosen.selected) {
                                        message = chosen.reason + " You can simulate the match instead."
                                    } else if (CareerSeason.captainIn(career, updated)) {
                                        // Patch 184: an international captain names his squad first (once for each series or tournament).
                                        // The captain picks his own XI, then does the toss.
                                        play = if (CareerSquad.needsSquad(career, updated)) CPlay.PickSquad(ci, mine.id) else CPlay.PickXI(ci, mine.id)
                                    } else if (pid != null && squad != null && oppSquad != null && stadium != null) {
                                        // The selectors name the XI (you are in it, at your batting number): straight to the toss.
                                        val xi = CareerSelection.matchXI(squad, updated.tags, stadium, pid, career.battingNumber)
                                        play = CPlay.Toss(ci, mine.id, xi, CplSimulator.pickXI(oppSquad, updated.tags, stadium))
                                    }
                                }
                            }
                        }
                    },
                    onSimulateMine = { simulate(true, false) },
                    onSimulateAll = { simulate(true, true) },
                    onResume = {
                        val snapshot = pendingMatch
                        val list = seasons
                        if (snapshot != null && list != null) {
                            // Patch 180: the competition and fixture are found by CareerSeason.resumeTarget (the saved name carries ", match N, stage"), and a match that cannot be matched says so.
                            val target = CareerSeason.resumeTarget(list, snapshot.state.tournamentName, snapshot.state.userTeam.id, snapshot.state.opponentTeam.id)
                            if (target != null) {
                                play = CPlay.Match(target.first, target.second, snapshot.state.userTeam, snapshot.state.opponentTeam, snapshot.toss, snapshot)
                            } else {
                                message = "This half-played match does not belong to a match left in your season, so it cannot be resumed. Use Discard the half-played match on this tab."
                            }
                        }
                    },
                    onDiscard = {
                        pendingMatch = null
                        scope.launch { matchStore.clear() }
                    },
                    onNextSeason = {
                        if (career.retired) {
                            message = "You have retired. Your career summary is on the Career tab."
                        } else if (!busy) {
                            busy = true
                            message = "The selectors are meeting."
                            scope.launch {
                                if (pendingMatch != null) {
                                    pendingMatch = null
                                    matchStore.clear()
                                }
                                // The season's honours and objectives are settled first (ratings, honours), then the selectors meet.
                                val settled = CareerRecords.settleSeason(career, seasons.orEmpty())
                                if (settled.career.retired) {
                                    // The ageing selectors' season ends his career: no new season.
                                    busy = false
                                    message = settled.text
                                    onCareerChanged(settled.career)
                                    return@launch
                                }
                                // A planned move abroad happens now: the player starts again at district level in the new country.
                                val moved = CareerMove.apply(settled.career.copy(represents = null), System.nanoTime())
                                val next = withContext(Dispatchers.Default) { CareerSeason.nextSeason(moved) }
                                next.states.forEachIndexed { i, s ->
                                    TournamentSaveStore(context, CareerSeason.seasonFile(career.id, next.career.season, next.keys[i])).save(s)
                                }
                                message = (if (settled.text.isEmpty()) "" else settled.text + " ") + CareerMove.text(settled.career, moved) + next.text
                                busy = false
                                onCareerChanged(next.career)
                            }
                        }
                    }
                )
                HubTab.Calendar -> CalendarTab(current, loaded) { comp, id -> viewCard = Pair(comp, id) }
                HubTab.Table -> TableTab(current, loaded, compTab, { compTab = it }, tableTab, { tableTab = it }, statsTab, { statsTab = it })
                HubTab.Career -> CareerRecordTab(career, current, rankLines, { focus -> onCareerChanged(career.copy(trainingFocus = focus)) }, { spec -> onCareerChanged(career.copy(specialism = spec)) }, { move -> onCareerChanged(career.copy(pendingMove = move)) }, retireNow, { bought -> onCareerChanged(bought) }, leaveLeague, { card -> trophyCard = card })
            }
        }
    }
}

/** TalkBack actions of the career hub (patch 172): switch tab from anywhere on a tab, and hear how the season stands. */
@Composable
private fun HubTabActions(current: HubTab, seasons: List<TournamentState>?, onTab: (HubTab) -> Unit) {
    val speaker = LocalGameServices.current
    val list = ArrayList<QuickAction>()
    HubTab.values().forEach { t ->
        if (t != current) list.add(QuickAction("Show the ${t.label} tab") { onTab(t) })
    }
    list.add(QuickAction("Hear the season progress") {
        val all = seasons
        if (all == null) {
            speaker?.announceSpoken("The season is not loaded yet.")
        } else {
            val played = all.sumOf { s -> s.fixtures.count { it.result != null } }
            val total = all.sumOf { it.fixtures.size }
            speaker?.announceSpoken("$played of $total matches played this season.")
        }
    })
    RegisterScreenActions(list)
}

/** TalkBack actions of the Game play tab (patch 172): play, simulate, resume, and hear the next match. */
@Composable
private fun PlayTabActions(
    seasons: List<TournamentState>?,
    busy: Boolean,
    pending: MatchSnapshot?,
    decision: CareerSelection.Decision,
    onPlay: () -> Unit,
    onSimulateMine: () -> Unit,
    onSimulateAll: () -> Unit,
    onResume: () -> Unit
) {
    val speaker = LocalGameServices.current
    val list = ArrayList<QuickAction>()
    if (!busy && seasons != null) {
        if (pending != null) list.add(QuickAction("Resume my match") { onResume() })
        if (decision.selected) list.add(QuickAction("Play my match") { onPlay() })
        list.add(QuickAction("Simulate my match") { onSimulateMine() })
        list.add(QuickAction("Simulate the whole season") { onSimulateAll() })
    }
    list.add(QuickAction("Hear my next match") {
        val all = seasons
        val next = if (all == null) null else CareerSeason.nextMine(all)
        if (all == null || next == null) {
            speaker?.announceSpoken("No match of yours is waiting.")
        } else {
            val state = all[next.first]
            speaker?.announceSpoken("${CareerSeason.competitionOf(state).label}: ${fixtureText(state, next.second)}. ${CareerSeason.whenText(state, next.second)}.")
        }
    })
    RegisterScreenActions(list)
}

/** TalkBack actions of the Points table tab (patch 172): open a competition, or go back to the list of them. */
@Composable
private fun TableTabActions(seasons: List<TournamentState>?, onCompTab: (Int) -> Unit) {
    val list = ArrayList<QuickAction>()
    seasons.orEmpty().forEachIndexed { i, s -> list.add(QuickAction("Open ${s.name}") { onCompTab(i) }) }
    if (list.isNotEmpty()) list.add(QuickAction("Back to the list of competitions") { onCompTab(-1) })
    RegisterScreenActions(list)
}

/** Career mode (patch 182): the match that ends his career says so, spoken once as it starts. */
@Composable
private fun FarewellAnnouncement(show: Boolean) {
    val speaker = LocalGameServices.current
    LaunchedEffect(show) {
        if (show) {
            kotlinx.coroutines.delay(800L)
            speaker?.announceSpoken("This is your farewell match, the last match of your career.")
        }
    }
}

/** One line about the player's latest finished match in a competition. */
private fun lastResultText(state: TournamentState): String {
    val last = state.fixtures.lastOrNull { it.result != null && CplSimulator.involves(it, state.userTeamId) } ?: return ""
    val r = last.result ?: return ""
    return "Latest result, ${CareerSeason.competitionOf(state).label}: ${CareerSeason.nameOf(state, last.homeId)} v ${CareerSeason.nameOf(state, last.awayId)}. ${CareerSeason.readable(state, r.summary)}"
}

private fun fixtureText(state: TournamentState, f: TournamentFixture): String {
    val ground = CplData.stadium(f.stadiumId)?.name ?: ""
    return "${CareerSeason.nameOf(state, f.homeId)} v ${CareerSeason.nameOf(state, f.awayId)}${if (ground.isNotEmpty()) " at $ground" else ""}"
}

@Composable
private fun HomeTab(
    career: CareerProfile,
    decision: CareerSelection.Decision,
    pathway: List<String>,
    leagueSection: @Composable () -> Unit,
    onBack: () -> Unit,
    onOpenSquad: () -> Unit,
    onOpenClubs: () -> Unit,
    onOpenProfile: () -> Unit
) {
    OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("Back to My Player") }
    Spacer(modifier = Modifier.height(Space.s16))
    val speaker = LocalGameServices.current
    // TalkBack actions on the name (patch 168): hear the player, and the three pages that open from here.
    PageHeading(
        career.fullName,
        listOf(
            QuickAction("Hear my player") {
                speaker?.announceSpoken("${career.fullName}. ${career.club}, ${career.state}, ${career.country}. ${career.playingStyle()} ${career.levelLine()}")
            },
            QuickAction("Open my squad", onOpenSquad),
            QuickAction("Open the clubs", onOpenClubs),
            QuickAction("Open my profile", onOpenProfile),
            QuickAction("Back to My Player", onBack)
        )
    )
    Spacer(modifier = Modifier.height(Space.s8))
    CareerPhoto(career)
    Text("${career.club}, ${career.state}, ${career.country}. Jersey number ${career.jersey}.", style = MaterialTheme.typography.bodyLarge)
    Spacer(modifier = Modifier.height(Space.s4))
    Text(career.playingStyle(), style = MaterialTheme.typography.bodyMedium)
    if (career.plan().isNotEmpty()) {
        Spacer(modifier = Modifier.height(Space.s4))
        Text(career.plan(), style = MaterialTheme.typography.bodyMedium)
    }
    Spacer(modifier = Modifier.height(Space.s4))
    Text(career.levelLine(), style = MaterialTheme.typography.bodyMedium)
    if (pathway.isNotEmpty()) {
        Spacer(modifier = Modifier.height(Space.s12))
        Text("Your pathway", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        pathway.forEach { line ->
            Spacer(modifier = Modifier.height(Space.s4))
            Text(line, style = MaterialTheme.typography.bodyMedium)
        }
        Spacer(modifier = Modifier.height(Space.s4))
    }
    leagueSection()
    if (career.leadershipLine().isNotEmpty()) {
        Spacer(modifier = Modifier.height(Space.s4))
        Text(career.leadershipLine(), style = MaterialTheme.typography.bodyMedium)
    }
    if (career.growthLine().isNotEmpty()) {
        Spacer(modifier = Modifier.height(Space.s4))
        Text(career.growthLine(), style = MaterialTheme.typography.bodyMedium)
    }
    if (career.clubs.isNotEmpty() && decision.reason.isNotEmpty()) {
        Spacer(modifier = Modifier.height(Space.s8))
        Text("Selection for your next match: ${decision.reason}", style = MaterialTheme.typography.bodyMedium)
    }
    Spacer(modifier = Modifier.height(Space.s16))
    if (career.clubs.isEmpty()) {
        Text(
            text = "This career was made before the club teams existed, so it has no squads or season. Delete it from the player profile and start a new one.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error
        )
        Spacer(modifier = Modifier.height(Space.s16))
    } else {
        OptionButton("My club squad", "${career.club}: ${career.myClub?.players?.size ?: 0} players.", true, true) { onOpenSquad() }
        Spacer(modifier = Modifier.height(Space.s12))
        OptionButton("Clubs of ${career.state}", "${career.clubs.size} district clubs and their squads.", true, false) { onOpenClubs() }
        Spacer(modifier = Modifier.height(Space.s12))
    }
    OptionButton("Player profile", "Your details, ratings and choices. Edit or delete this career here.", true, false) { onOpenProfile() }
}

private fun ordinal(n: Int): String = when {
    n % 100 in 11..13 -> "${n}th"
    n % 10 == 1 -> "${n}st"
    n % 10 == 2 -> "${n}nd"
    n % 10 == 3 -> "${n}rd"
    else -> "${n}th"
}

@Composable
private fun PlayTab(
    career: CareerProfile,
    seasons: List<TournamentState>?,
    loaded: Boolean,
    busy: Boolean,
    message: String,
    pending: MatchSnapshot?,
    decision: CareerSelection.Decision,
    onPlay: () -> Unit,
    onSimulateMine: () -> Unit,
    onSimulateAll: () -> Unit,
    onResume: () -> Unit,
    onDiscard: () -> Unit,
    onNextSeason: () -> Unit
) {
    PlayTabActions(seasons, busy, pending, decision, onPlay, onSimulateMine, onSimulateAll, onResume)
    PageHeading("Game play")
    Spacer(modifier = Modifier.height(Space.s8))
    if (!loaded) {
        Text("Loading the season.", style = MaterialTheme.typography.bodyLarge)
        return
    }
    if (seasons == null) {
        Text(
            text = if (career.clubs.isEmpty()) "This career has no season: it was made before the club teams existed." else "The season could not be made.",
            style = MaterialTheme.typography.bodyLarge
        )
        return
    }
    val played = seasons.sumOf { s -> s.fixtures.count { it.result != null } }
    val total = seasons.sumOf { it.fixtures.size }
    Text("$played of $total matches played this season. ${career.levelLine()}", style = MaterialTheme.typography.bodyMedium)
    if (CareerSeason.isFinalSeason(career)) {
        Text("This is your final season: your career ends when it is over.", style = MaterialTheme.typography.bodyMedium)
    }
    Spacer(modifier = Modifier.height(Space.s12))
    val next = CareerSeason.nextMine(seasons)
    if (next == null) {
        val allDone = seasons.all { CareerSeason.isComplete(it) }
        if (!allDone) {
            Text(
                text = "You have played all your matches so far. Some matches of the other teams are still to be played. Play on to finish them and see whether your team goes through to a knockout match, which you then play yourself.",
                style = MaterialTheme.typography.bodyLarge
            )
            Spacer(modifier = Modifier.height(Space.s12))
            OptionButton("Play on", "The other teams' matches are played until your team has a knockout match. Then you play it. If your team is out, the season ends.", !busy, true) { onPlay() }
        } else {
            Text("Your season is complete.", style = MaterialTheme.typography.bodyLarge)
            seasons.forEach { s ->
                val champion = CareerSeason.champion(s)
                val position = CplData.standings(s).indexOfFirst { it.team.id == s.userTeamId } + 1
                Text(
                    text = (if (CareerInternational.isSeries(s)) CareerInternational.resultLine(s) else "${CareerSeason.competitionOf(s).label}: champions ${champion?.name ?: "not decided"}.") +
                        (if (CareerInternational.isInternational(s) || CareerLeagues.isLeague(s)) " " + CareerInternational.awardLine(s, career) else "") +
                        (if (position > 0 && CareerSeason.isClub(s)) " ${career.club} finished ${ordinal(position)}." else ""),
                    style = MaterialTheme.typography.bodyLarge
                )
            }
            Spacer(modifier = Modifier.height(Space.s12))
            Text(
                text = if (career.isInternational) "The national selectors will decide whether you keep your place in the national squad for next season. If you are dropped you go back to state cricket."
                else if (career.isState) "The national selectors look at you first, then the state selectors decide whether you keep your place in the squad for next season. If you are dropped you go back to district cricket."
                else "The state selectors will look at your ratings and your form and decide whether to call you up to your state squad. Either way, a new season begins and you are a year older.",
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(modifier = Modifier.height(Space.s12))
            OptionButton("Start next season", "The selectors decide, then the new season's competitions are made.", !busy, true) { onNextSeason() }
        }
    } else {
        val state = seasons[next.first]
        val mine = next.second
        val comp = CareerSeason.competitionOf(state)
        // Patch 182: the last match of his career says so.
        val farewell = CareerSeason.isFarewellMatch(career, seasons, mine)
        val knockout = mine.stage.startsWith("Semi-final") || mine.stage.startsWith("Quarter-final")
        Text(if (farewell) "Your farewell match" else "Your next match", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        Text(
            text = (if (farewell) "Farewell match. " else "") +
                "${comp.label}${CareerSeason.matchSuffix(mine)}: ${fixtureText(state, mine)}. ${CareerSeason.whenText(state, mine)}." +
                (if (mine.stage == "Final") " This is the final." else if (knockout) " This is a knockout match: lose and you are out." else "") +
                (if (farewell) " This is the last match of your career." else if (CareerSeason.isFinalSeason(career) && (knockout || mine.stage == "Final")) " It may be the last match of your career." else ""),
            style = MaterialTheme.typography.bodyLarge
        )
        if (decision.reason.isNotEmpty()) {
            Spacer(modifier = Modifier.height(Space.s8))
            Text(decision.reason, style = MaterialTheme.typography.bodyLarge)
        }
        Spacer(modifier = Modifier.height(Space.s16))
        if (pending != null) {
            OptionButton("Resume my match", pending.summary(), !busy, true) { onResume() }
            Spacer(modifier = Modifier.height(Space.s8))
            OptionButton("Discard the half-played match", "Start it again from the beginning instead.", !busy, false) { onDiscard() }
            Spacer(modifier = Modifier.height(Space.s12))
        }
        OptionButton(
            title = "Play my match",
            description = if (next != null && CareerSeason.captainIn(career, seasons[next.first])) "You are the captain: you pick the XI and do the toss, choose the bowlers, set the field and decide the batting order. You face and bowl your own balls; the game plays the rest."
            else if (decision.selected) "The selectors name the XI with you in it. The captains do the toss. You take over only your own batting and bowling; the game plays the rest of your team." else "You are not in the XI, so you cannot play this match.",
            enabled = !busy && decision.selected,
            emphasised = pending == null
        ) { onPlay() }
        Spacer(modifier = Modifier.height(Space.s12))
        OptionButton("Simulate my match", "The other clubs' earlier matches are played too. You play if you are in the XI.", !busy, false) { onSimulateMine() }
        Spacer(modifier = Modifier.height(Space.s12))
        OptionButton("Simulate the whole season", "Every match that is left, in every competition.", !busy, false) { onSimulateAll() }
    }
    if (message.isNotEmpty()) {
        Spacer(modifier = Modifier.height(Space.s16))
        Text(message, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
}

@Composable
private fun CalendarTab(seasons: List<TournamentState>?, loaded: Boolean, onScorecard: (Int, Int) -> Unit) {
    PageHeading("Calendar")
    Spacer(modifier = Modifier.height(Space.s8))
    if (!loaded) {
        Text("Loading the season.", style = MaterialTheme.typography.bodyLarge)
        return
    }
    if (seasons == null) {
        Text("This career has no season.", style = MaterialTheme.typography.bodyLarge)
        return
    }
    Text(
        text = "In the club leagues every match is listed; in the state tournaments, your team's matches. One match a week.",
        style = MaterialTheme.typography.bodyMedium
    )
    Spacer(modifier = Modifier.height(Space.s12))
    val entries = seasons.flatMap { s ->
        s.fixtures
            .filter { it.homeId != null && it.awayId != null && (CareerSeason.isClub(s) || CplSimulator.involves(it, s.userTeamId)) }
            .map { f -> Pair(s, f) }
    }.sortedWith(compareBy({ CareerSeason.dateMillis(it.first, it.second) }, { it.second.number }))
    entries.groupBy { (s, f) -> CareerSeason.dateMillis(s, f) }.forEach { (_, list) ->
        val (firstState, firstFixture) = list.first()
        Text(
            text = CareerSeason.whenText(firstState, firstFixture),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() }
        )
        Spacer(modifier = Modifier.height(Space.s4))
        list.forEach { (s, f) ->
            val yours = CplSimulator.involves(f, s.userTeamId)
            val result = f.result
            Text(
                text = "${CareerSeason.competitionOf(s).label}${if (f.stage != CplData.LEAGUE) ", ${f.stage}" else ""}, match ${f.number}: ${fixtureText(s, f)}." +
                    (if (yours) " Your match." else "") + (if (result != null) " Result: ${CareerSeason.readable(s, result.summary)}" else " Not played yet."),
                style = MaterialTheme.typography.bodyLarge
            )
            // Every played match has its scorecard (the player's own and the other clubs').
            if (result != null && f.scorecard != null) {
                Spacer(modifier = Modifier.height(Space.s4))
                OutlinedButton(
                    onClick = { onScorecard(seasons.indexOf(s), f.id) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = Touch.minimum)
                ) { Text("View scorecard, ${CareerSeason.competitionOf(s).label}, match ${f.number}") }
            }
            Spacer(modifier = Modifier.height(Space.s8))
        }
        Spacer(modifier = Modifier.height(Space.s8))
    }
}

/** A row of tabs inside a page: the chosen one is filled and announced as selected. */
@Composable
private fun SubTabs(labels: List<String>, selectedIndex: Int, onSelect: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(Space.s8), modifier = Modifier.fillMaxWidth()) {
        labels.forEachIndexed { i, label ->
            val chosen = i == selectedIndex
            val modifier = Modifier
                .weight(1f)
                .heightIn(min = Touch.minimum)
                .semantics { role = Role.Tab; selected = chosen }
            if (chosen) Button(onClick = { onSelect(i) }, modifier = modifier) { Text(label) }
            else OutlinedButton(onClick = { onSelect(i) }, modifier = modifier) { Text(label) }
        }
    }
}

/** What kind of competition this is, for the list on the Points table tab. */
private fun competitionKind(s: TournamentState): String = when {
    CareerInternational.isInternational(s) -> "International cricket"
    CareerLeagues.isLeague(s) -> "Franchise league"
    CareerSeason.isClub(s) -> "League"
    else -> "State tournament"
}

/** One sentence about a competition for the list on the Points table tab: its kind, the player's team, how many matches are played, the champions. */
private fun competitionStatus(s: TournamentState): String {
    val played = s.fixtures.count { it.result != null }
    val team = if (s.userTeamId.isEmpty()) "You have left this league." else "Your team: ${CareerSeason.nameOf(s, s.userTeamId)}."
    val champion = CareerSeason.champion(s)
    val end = if (champion != null) " Champions: ${champion.name}." else ""
    return "${competitionKind(s)}. $team $played of ${s.fixtures.size} matches played.$end"
}

@Composable
private fun TableTab(
    seasons: List<TournamentState>?,
    loaded: Boolean,
    compTab: Int,
    onCompTab: (Int) -> Unit,
    tableTab: Int,
    onTableTab: (Int) -> Unit,
    statsTab: Int,
    onStatsTab: (Int) -> Unit
) {
    TableTabActions(seasons, onCompTab)
    PageHeading("Points table")
    Spacer(modifier = Modifier.height(Space.s8))
    if (!loaded) {
        Text("Loading the season.", style = MaterialTheme.typography.bodyLarge)
        return
    }
    if (seasons == null || seasons.isEmpty()) {
        Text("This career has no season.", style = MaterialTheme.typography.bodyLarge)
        return
    }
    // Which competition: a list of every competition of the season (club leagues, state tournaments, international cricket, franchise leagues), each with its own table and statistics.
    val open = compTab
    if (open < 0 || open > seasons.size - 1) {
        Text("Every competition you play this season is listed here. Choose one to see its points table and its statistics.", style = MaterialTheme.typography.bodyMedium)
        Spacer(modifier = Modifier.height(Space.s12))
        seasons.forEachIndexed { i, s ->
            OptionButton(title = s.name, description = competitionStatus(s), enabled = true, emphasised = false) { onCompTab(i) }
            Spacer(modifier = Modifier.height(Space.s8))
        }
        return
    }
    OutlinedButton(onClick = { onCompTab(-1) }, modifier = Modifier.fillMaxWidth().heightIn(min = Touch.minimum)) { Text("Back to the list of competitions") }
    Spacer(modifier = Modifier.height(Space.s12))
    val state = seasons[open]
    SubTabs(listOf("Points table", "Stats"), tableTab, onTableTab)
    Spacer(modifier = Modifier.height(Space.s12))
    Text(state.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
    Spacer(modifier = Modifier.height(Space.s8))
    if (tableTab == 0) {
        val champion = CareerSeason.champion(state)
        if (champion != null) {
            Text("Champions: ${champion.name}.", style = MaterialTheme.typography.bodyLarge)
            Spacer(modifier = Modifier.height(Space.s8))
        }
        val tables = CareerTables.tables(state)
        if (tables.isEmpty()) Text("No matches have been played in this competition yet, so there is no table.", style = MaterialTheme.typography.bodyLarge)
        tables.forEach { table ->
            if (tables.size > 1) {
                Text(table.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                Spacer(modifier = Modifier.height(Space.s4))
            }
            table.rows.forEach { (teamId, text) ->
                Text(text + if (teamId == state.userTeamId) " (your team)" else "", style = MaterialTheme.typography.bodyLarge)
                Spacer(modifier = Modifier.height(Space.s8))
            }
            Spacer(modifier = Modifier.height(Space.s8))
        }
    } else {
        SubTabs(listOf("All", "My team"), statsTab, onStatsTab)
        Spacer(modifier = Modifier.height(Space.s12))
        val stats = if (statsTab == 0) state.playerStats.values else state.playerStats.values.filter { it.teamId == state.userTeamId }
        val categories = CplData.statCategories(stats, teamNameOf = { id -> CareerSeason.nameOf(state, id) }).filter { it.entries.isNotEmpty() }
        if (categories.isEmpty()) {
            Text("No matches have been played in this competition yet, so there are no statistics.", style = MaterialTheme.typography.bodyLarge)
        }
        categories.forEach { c ->
            Text(c.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Spacer(modifier = Modifier.height(Space.s4))
            c.entries.forEachIndexed { i, e ->
                Text("${i + 1}. ${e.name}, ${e.teamName}: ${e.value}", style = MaterialTheme.typography.bodyLarge)
                Spacer(modifier = Modifier.height(Space.s4))
            }
            Spacer(modifier = Modifier.height(Space.s12))
        }
    }
}
