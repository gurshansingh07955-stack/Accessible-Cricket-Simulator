package com.cricketsim.logic

import com.cricketsim.ui.match.MatchSimulation
import kotlin.random.Random

/** How much of the tournament to simulate in one go. */
enum class SimMode { NEXT, UNTIL_MINE, ALL }

/**
 * Plays the tournament's matches without anyone watching: picks each side's XI for the ground,
 * does the toss, then plays the match ball by ball through the game's own match code (scorecard,
 * strike rotation, bowling changes, fields, rain and DLS, Super Overs). Each ball's result comes
 * from AiBallModel, which depends on the real context of the ball and not on dice alone:
 *
 *  - the STADIUM: its pitch type, boundary size, dew and altitude (WeatherSystem's stadium
 *    effects), and the weather rolled for that ground, including rain and DLS;
 *  - the PLAYERS: batter against bowler ratings, how set the batter is, the phase of the
 *    innings, and the pressure of a chase;
 *  - the PLAN: each captain picks his XI for the pitch (an extra spinner on a dusty pitch, a
 *    seamer on a green one) and chooses to bat or bowl from the pitch and the dew.
 * The only dice are the coin toss and the ball-by-ball cricket itself. A tied match goes to a Super
 * Over with the game's real Super Over rules (see SuperOver), repeated until one side wins.
 *
 * WHY NOT THE LIVE ENGINE'S DICE: MatchEngine.simulateBall is built for a person on one side; with
 * two AI sides it scored 230-260 and made bowlers wicketless. See AiBallModel for how the
 * replacement was calibrated.
 *
 * Runs on a background thread: a whole tournament is some eight thousand balls.
 */
object CplSimulator {

    private const val OBSERVER_ID = "cpl_observer"
    private const val MAX_DELIVERIES = 2500
private const val FIRST_CLASS_MAX_LOOPS = 20000
    private const val MAX_OVERSEAS = 4

    class SimResult(val result: FixtureResult, val scorecard: MatchState, val home: Team, val away: Team, val finished: MatchState)

    // ---- Picking the XI ----------------------------------------------------------------------

    /**
     * The XI for a match at this ground, in batting order. The CPL rules: at most four overseas
     * players, and at least one breakout player. Beyond that: a wicketkeeper, at least five
     * bowling options, and the best players for the PITCH (spinners earn a bonus on a dusty pitch,
     * seamers on a green or bowling one, batters on a flat one).
     */
    fun pickXI(team: Team, tags: Map<String, SquadTag>, stadium: Stadium?): Team {
        val pitch = stadium?.pitchType ?: PitchType.BALANCED
        fun bowlingOption(p: Player) = p.role == PlayerRole.BOWLER || p.role == PlayerRole.ALL_ROUNDER
        fun overseas(p: Player) = tags[p.id] == SquadTag.OVERSEAS
        fun breakout(p: Player) = tags[p.id] == SquadTag.BREAKOUT
        fun uae(p: Player) = tags[p.id] == SquadTag.UAE
        fun afghan(p: Player) = tags[p.id] == SquadTag.AFGHAN
        fun associate(p: Player) = tags[p.id] == SquadTag.ASSOCIATE
        // The International League T20 has quotas instead (tags exist only in its squads): at least two UAE, two
        // Afghanistan and one further Associate player in the XI, and no cap on overseas players.
        val quotas = tags.containsValue(SquadTag.AFGHAN)
        // Major League Cricket (tags USA exist only in its squads) allows six overseas players in the XI.
        val overseasCap = when {
            quotas -> 11
            tags.containsValue(SquadTag.USA) -> 6
            else -> MAX_OVERSEAS
        }
        val locked = HashSet<Player>() // players the quotas need: never dropped for a spare bowler
        fun value(p: Player): Double {
            var v = maxOf(p.battingRating, p.bowlingRating) + p.fieldingRating * 0.1
            if (bowlingOption(p)) {
                val spin = p.bowlingStyle == BowlingStyle.SPIN
                v += when (pitch) {
                    PitchType.DUSTY -> if (spin) 6.0 else -2.0
                    PitchType.GREEN, PitchType.BOWLING -> if (spin) -2.0 else 5.0
                    else -> 0.0
                }
            } else if (pitch == PitchType.BATTING) {
                v += 2.0
            }
            return v
        }

        val pool = team.players.sortedByDescending { value(it) }
        val xi = ArrayList<Player>()
        pool.firstOrNull { it.role == PlayerRole.WICKETKEEPER }?.let { xi.add(it) }
        pool.firstOrNull { breakout(it) && it !in xi }?.let { xi.add(it) }
        if (quotas) {
            repeat(maxOf(0, 2 - xi.count { uae(it) })) { pool.firstOrNull { uae(it) && it !in xi }?.let { p -> xi.add(p); locked.add(p) } }
            repeat(maxOf(0, 2 - xi.count { afghan(it) })) { pool.firstOrNull { afghan(it) && it !in xi }?.let { p -> xi.add(p); locked.add(p) } }
            if (xi.count { uae(it) } - 2 + xi.count { associate(it) } < 1) {
                pool.firstOrNull { (associate(it) || uae(it)) && it !in xi }?.let { p -> xi.add(p); locked.add(p) }
            }
        }
        for (p in pool) {
            if (xi.size >= 11) break
            if (p in xi) continue
            if (overseas(p) && xi.count { overseas(it) } >= overseasCap) continue
            xi.add(p)
        }
        // At least five bowling options: a spare bowler replaces the weakest non-bowling batter.
        while (xi.count { bowlingOption(it) } < 5) {
            val spare = pool.firstOrNull {
                bowlingOption(it) && it !in xi && !(overseas(it) && xi.count { x -> overseas(x) } >= overseasCap)
            } ?: break
            val drop = xi.filter {
                !bowlingOption(it) && it.role != PlayerRole.WICKETKEEPER && it !in locked &&
                    !(breakout(it) && xi.count { x -> breakout(x) } == 1)
            }.minByOrNull { value(it) } ?: break
            xi[xi.indexOf(drop)] = spare
        }

        val ordered = Lineup.battingOrder(xi, team.players)
        val keeper = ordered.firstOrNull { it.role == PlayerRole.WICKETKEEPER } ?: ordered.first()
        val byValue = ordered.sortedByDescending { value(it) }
        val captain = byValue.first()
        val vice = byValue.firstOrNull { it.id != captain.id } ?: captain
        return CricketData.buildMatchSquad(team, ordered.map { it.id }, captain.id, vice.id, keeper.id)
    }

    /**
     * Bat or bowl, from the ground and the conditions: heavy dew under lights makes the chase
     * easier, a dusty pitch wears and turns (bat first), a green or bowling pitch helps the
     * seamers early (bowl first); otherwise a big-scoring ground favours setting a total.
     */
    private fun tossDecision(stadium: Stadium, weather: WeatherSnapshot): TossDecision = when {
        stadium.dewFactor >= 0.5 && weather.isDayNight -> TossDecision.BOWL
        stadium.pitchType == PitchType.DUSTY -> TossDecision.BAT
        stadium.pitchType == PitchType.GREEN || stadium.pitchType == PitchType.BOWLING -> TossDecision.BOWL
        stadium.avgT20FirstInningsScore >= 170 -> TossDecision.BAT
        else -> TossDecision.BOWL
    }

    // ---- One match ---------------------------------------------------------------------------

    fun simulateMatch(
        homeSquad: Team,
        awaySquad: Team,
        tags: Map<String, SquadTag>,
        stadium: Stadium,
        random: Random,
        format: MatchFormat = MatchFormat.T20,
        powerSurge: Boolean = false,
        rules: MatchRules? = null,
        // Patch 608: the injury a career match was given before it was played. A simulated match is not a career match -
        // it has no career player on the state and makes no choices for one - so the injury names its own man and the
        // rest of the match is exactly as it was. Null for every caller that is not a career match, which is every
        // other caller there is.
        careerInjury: CareerHealth.Injury? = null,
        careerInjuryPlayerId: String? = null,
        careerInjuryOver: Int = -1
    ): SimResult? {
        val home = pickXI(homeSquad, tags, stadium)
        val away = pickXI(awaySquad, tags, stadium)
        val weather = WeatherSystem.generateWeatherForStadium(stadium)
        val tossWinner = if (random.nextBoolean()) home else away
        val decision = tossDecision(stadium, weather)

        var s = MatchStateMachine.createNewMatch(
            format, stadium.pitchType, home, away, tossWinner.id, decision, stadium.id, weather, rules = rules,
            // Patch 496: neither side is the user, so neither side's opener or bowler is a question for a person.
            userSelects = false
        )
        // Neither side is "the user": the engine then treats both as AI-controlled everywhere
        // (next batter, bowling changes, fields), and its difficulty setting favours nobody.
        s = s.copy(
            userTeam = home.copy(id = OBSERVER_ID),
            surge = if (powerSurge) SurgeState() else null,
            fieldPlacements = FieldingSystem.generateAiFieldPlacements(
                FieldingSystem.getFieldingPlayers(s.bowlingTeam, s.currentBowler.id),
                FieldingSystem.isRestrictedOver(s, 0)
            )
        )
        // Patch 608: the career injury, if this match was given one.
        s = withCareerInjury(s, careerInjury, careerInjuryPlayerId, careerInjuryOver)

        s = playInnings(s, stadium, random)
        if (s.currentInnings != 2) return null

        // The regulation result; a tie goes to a Super Over (and more, until one side wins), played
        // on the same engine, ground and weather as the match itself.
        var finished = MatchSimulation.finishMatch(s)
        if (SuperOver.isTieAtEnd(s)) {
            playSuperOvers(s, home, away, stadium, random)?.let { finished = it }
        }
        val result = buildResult(finished, home, away) ?: return null
        // The scorecard needs only the two innings; the ball-by-ball history would only bloat the save.
        val slim = finished.copy(
            ballByBall = emptyList(), lastSixBalls = emptyList(), fieldPlacements = emptyList(),
            regulationState = null, drinksBreak = null, activeRainDelay = null
        )
        return SimResult(result, slim, home, away, finished)
    }

    /** A team's short code for a result line; a team without one (a career club) is written by its name, never by its id. */
    private fun teamLabel(id: String, home: Team, away: Team): String {
        val short = CplData.shortName(id)
        return if (short != id) short else listOf(home, away).firstOrNull { it.id == id }?.name ?: short
    }

    /** The fixture result (scores, winner, summary line) for a finished match, whoever played it. */
    private fun buildResult(finished: MatchState, home: Team, away: Team): FixtureResult? {
        val first = finished.firstInningsData ?: return null
        val second = finished.currentInningsData
        val firstScore = finished.firstInningsScore ?: return null

        val tied = finished.superOverResults.isNotEmpty()
        // Only if no Super Over could settle it (should never happen): fewer wickets lost, then batting strength.
        // With the Super Over switched off a tied league match has no winner: the points are shared.
        val sharedTie = finished.winnerId == null && finished.rules?.noSuperOver == true
        val winnerId: String? = if (sharedTie) null else finished.winnerId ?: when {
            second.totalWickets < first.totalWickets -> second.battingTeamId
            second.totalWickets > first.totalWickets -> first.battingTeamId
            else -> listOf(home, away).maxByOrNull { it.battingRating }?.id ?: home.id
        }
        val winnerName = if (winnerId == null) "" else listOf(home, away).first { it.id == winnerId }.name
        val resultText = when {
            sharedTie -> "Match tied. The points are shared."
            tied -> (SuperOver.resultText(finished) ?: "Match tied. $winnerName won.") + " " +
                SuperOver.summaryLines(finished).joinToString(" ")
            else -> (MatchSimulation.matchResultText(finished) ?: "$winnerName won.") +
                // After rain the margin is measured against the revised (DLS) target, not the first-innings score.
                (if (finished.dlsRevised && finished.target != null) " Target revised to ${finished.target} by DLS." else "")
        }
        val summary = "${teamLabel(first.battingTeamId, home, away)} ${firstScore.runs}/${firstScore.wickets}, " +
            "${teamLabel(second.battingTeamId, home, away)} ${finished.score.runs}/${finished.score.wickets}. $resultText"

        val award = PlayerAwards.playerOfTheMatch(finished)
        val result = FixtureResult(
            winnerId = winnerId,
            summary = summary,
            firstBattingId = first.battingTeamId,
            firstRuns = firstScore.runs,
            firstWickets = firstScore.wickets,
            firstBalls = firstScore.overs * 6 + firstScore.balls,
            secondRuns = finished.score.runs,
            secondWickets = finished.score.wickets,
            secondBalls = finished.score.overs * 6 + finished.score.balls,
            playerOfMatchId = award?.playerId,
            playerOfMatch = award?.let { "${it.name} (${teamLabel(it.teamId, home, away)}), ${it.summary}" }
        )
        return result
    }

    /**
     * Plays an innings, then (for a first innings) the chase, ball by ball, until the match or
     * Super Over is over. Both sides are AI-controlled here, so a batter who is out is replaced
     * at once, rain delays and drinks breaks are skipped, and the loop cannot run forever.
     */
    private fun playInnings(start: MatchState, stadium: Stadium, random: Random): MatchState {
        var s = start
        var deliveries = 0
        var loops = 0
        while (deliveries < MAX_DELIVERIES && loops < MAX_DELIVERIES * 3) {
            loops++
            if (s.drinksBreak != null) s = s.copy(drinksBreak = null)
            if (s.activeRainDelay != null) s = MatchStateMachine.resumeFromRainDelay(s)
            if (s.pendingDismissal != null) {
                // Only happens in a Super Over, where the home side is flagged as "the user's".
                val next = MatchStateMachine.getAvailableBatsmen(s).firstOrNull()
                s = if (next != null) MatchSimulation.completeWicketReplacement(s, next, stadium, random) else s.copy(pendingDismissal = null)
                continue
            }
            if (MatchSimulation.isInningsOver(s) || MatchSimulation.isTargetReached(s)) {
                if (s.currentInnings == 1) {
                    s = MatchStateMachine.switchInnings(s)
                    continue
                }
                break
            }
            // Patch 554: the simulation's own generator reaches the delivery, so a simulated season repeats.
            val delivery = MatchSimulation.prepareAiDelivery(s, random)
            // The ball itself comes from AiBallModel (ratings, pitch, ground, phase, chase); the match
            // code then applies it exactly as it applies any ball.
            val outcome = AiBallModel.sample(delivery.state, stadium, random)
            s = MatchSimulation.simulateOneBall(
                state = delivery.state,
                stadium = stadium,
                difficulty = Difficulty.MEDIUM,
                presetBowlingDecision = delivery.bowling,
                outcomeOverride = outcome
            ).state
            deliveries++
        }
        return s
    }

    /**
     * The Super Over(s) after a tied match, with the real rules from SuperOver: one over each, two
     * wickets, the chasers bat first, and another Super Over if that is level too. Each side
     * nominates its best three batters and best bowler. Returns the finished match with the
     * winner recorded, or null if it could not be played.
     */
    private fun playSuperOvers(regulationEnd: MatchState, home: Team, away: Team, stadium: Stadium, random: Random): MatchState? {
        // The Super Over machinery looks the full squads up through userTeam / opponentTeam.
        var s = regulationEnd.copy(userTeam = home, opponentTeam = away)
        var rounds = 0
        while (rounds < 8) {
            rounds++
            s = SuperOver.begin(s)
            val nomination = SuperOver.aiNomination(home, s.superOverUsedIds)
            val batters = nomination.batterIds.mapNotNull { id -> home.players.firstOrNull { it.id == id } }
            val bowler = home.players.firstOrNull { it.id == nomination.bowlerId } ?: home.players.first()
            s = SuperOver.nominate(s, batters, bowler)
            s = playInnings(s, stadium, random)
            if (s.currentInnings != 2 || !SuperOver.isTieAtEnd(s)) break
        }
        return SuperOver.finalise(s)
    }

    // ---- Stats -------------------------------------------------------------------------------

    fun applyStats(prev: Map<String, PlayerStats>, finished: MatchState, home: Team, away: Team): Map<String, PlayerStats> {
        val all = home.players + away.players
        val byId = all.associateBy { it.id }
        val teamOf = HashMap<String, String>()
        home.players.forEach { teamOf[it.id] = home.id }
        away.players.forEach { teamOf[it.id] = away.id }
        val m = HashMap(prev)
        fun get(id: String): PlayerStats =
            m[id] ?: PlayerStats(playerId = id, teamId = teamOf[id] ?: "", name = byId[id]?.name ?: "")

        all.forEach { p -> m[p.id] = get(p.id).let { it.copy(matches = it.matches + 1) } }

        for (data in (if (finished.test != null) TestMatch.allInnings(finished) else listOfNotNull(finished.firstInningsData, finished.currentInningsData))) {
            val fielders = if (data.bowlingTeamId == home.id) home.players else away.players
            for (b in data.batsmanStats) {
                val cur = get(b.playerId)
                val notOut = !b.isOut
                val newHigh = b.runs > cur.highScore || (b.runs == cur.highScore && notOut && !cur.highScoreNotOut)
                m[b.playerId] = cur.copy(
                    innings = cur.innings + 1,
                    notOuts = cur.notOuts + (if (notOut) 1 else 0),
                    runs = cur.runs + b.runs,
                    balls = cur.balls + b.ballsFaced,
                    fours = cur.fours + b.fours,
                    sixes = cur.sixes + b.sixes,
                    highScore = if (newHigh) b.runs else cur.highScore,
                    highScoreNotOut = if (newHigh) notOut else cur.highScoreNotOut,
                    fifties = cur.fifties + (if (b.runs in 50..99) 1 else 0),
                    hundreds = cur.hundreds + (if (b.runs >= 100) 1 else 0)
                )
                if (b.isOut) {
                    val catcherName = when (b.dismissalType) {
                        DismissalType.CAUGHT -> b.caughtBy
                        DismissalType.CAUGHT_AND_BOWLED -> b.dismissedBy
                        else -> null
                    }
                    val catcher = fielders.firstOrNull { it.name == catcherName }
                    if (catcher != null) {
                        m[catcher.id] = get(catcher.id).let { it.copy(catches = it.catches + 1) }
                    }
                }
            }
            for (w in data.bowlerStats) {
                val cur = get(w.playerId)
                val better = w.wickets > cur.bestWickets || (w.wickets == cur.bestWickets && w.wickets > 0 && w.runsConceded < cur.bestRuns)
                m[w.playerId] = cur.copy(
                    ballsBowled = cur.ballsBowled + w.overs * 6 + w.balls,
                    runsConceded = cur.runsConceded + w.runsConceded,
                    wickets = cur.wickets + w.wickets,
                    fiveWickets = cur.fiveWickets + (if (w.wickets >= 5) 1 else 0),
                    bestWickets = if (better) w.wickets else cur.bestWickets,
                    bestRuns = if (better) w.runsConceded else cur.bestRuns
                )
            }
        }
        // Impact points (for Player of the Series) and Player of the Match awards.
        PlayerAwards.impacts(finished).forEachIndexed { index, a ->
            val cur = get(a.playerId)
            m[a.playerId] = cur.copy(impact = cur.impact + a.points, awards = cur.awards + (if (index == 0) 1 else 0))
        }
        return m
    }

    // ---- The tournament ----------------------------------------------------------------------

    /**
     * The squad as the Playing XI screen should show it: the XI this ground and these rules
     * suggest FIRST (so "Auto-pick" gives a legal, sensible XI), then everyone else.
     */
    fun squadForSelection(team: Team, tags: Map<String, SquadTag>, stadium: Stadium?): Team {
        val xi = pickXI(team, tags, stadium).players
        val ids = xi.map { it.id }.toSet()
        val rest = team.players.filter { it.id !in ids }
        return team.copy(players = xi + rest)
    }

    /** Why this XI breaks the CPL rules (at most four overseas players, at least one breakout player), or null if it does not. */
    fun xiProblem(xi: Team, tags: Map<String, SquadTag>, tournamentId: String? = null): String? {
        if (tags.containsValue(SquadTag.AFGHAN)) {
            // International League T20: quotas, no overseas cap.
            val uae = xi.players.count { tags[it.id] == SquadTag.UAE }
            val afghan = xi.players.count { tags[it.id] == SquadTag.AFGHAN }
            val associate = xi.players.count { tags[it.id] == SquadTag.ASSOCIATE }
            if (uae < 2) return "Your XI needs at least two UAE players. Please change your team."
            if (afghan < 2) return "Your XI needs at least two Afghanistan players. Please change your team."
            if ((uae - 2) + associate < 1) {
                return "Your XI needs at least one more Associate player: a third UAE player, or one from another Associate nation. Please change your team."
            }
            return null
        }
        val overseas = xi.players.count { tags[it.id] == SquadTag.OVERSEAS }
        val overseasCap = if (tags.containsValue(SquadTag.USA)) 6 else MAX_OVERSEAS
        if (overseas > overseasCap) {
            return "Your XI has $overseas overseas players. The rules allow at most $overseasCap. Please change your team."
        }
        // The breakout-player rule belongs to the CPL: it applies only when the squads have breakout players.
        if (tags.containsValue(SquadTag.BREAKOUT) && xi.players.none { tags[it.id] == SquadTag.BREAKOUT }) {
            val kindOfPlayer = if (tournamentId == LankaPremierLeague.TOURNAMENT_ID) "under-23 player" else "breakout player"
            return "Your XI needs at least one $kindOfPlayer. Please change your team."
        }
        return null
    }

    /**
     * Records a match the user played on the live match screen: result, scorecard, stats, and the
     * play-offs as they become known. Does nothing if that fixture already has a result.
     */
    fun recordPlayedMatch(state: TournamentState, fixtureId: Int, finished: MatchState, userXI: Team, opponentXI: Team): TournamentState {
        val fixture = state.fixtures.find { it.id == fixtureId } ?: return state
        if (fixture.result != null) return state
        val home = if (fixture.homeId == userXI.id) userXI else opponentXI
        val away = if (fixture.homeId == userXI.id) opponentXI else userXI
        val result = (if (finished.test != null) {
            buildFirstClassResult(TestMatch.recordIfTest(finished), home, away, DomesticFc.isKnockout(state.tournamentId, fixture.stage) || (!DomesticFc.isFirstClass(state.tournamentId) && !TournamentRules.isLeagueStage(fixture.stage)), CountyCricket.isChampionship(state.tournamentId), AusDomestic.isShield(state.tournamentId), SaDomestic.isFourDay(state.tournamentId), custom = !DomesticFc.isFirstClass(state.tournamentId))
        } else {
            buildResult(finished, home, away)
        }) ?: return state
        val slim = finished.copy(
            ballByBall = emptyList(), lastSixBalls = emptyList(), fieldPlacements = emptyList(),
            regulationState = null, drinksBreak = null, activeRainDelay = null, pendingDismissal = null
        )
        val fixtures = state.fixtures.map { if (it.id == fixtureId) it.copy(result = result, scorecard = slim) else it }
        val updated = state.copy(
            fixtures = fixtures,
            playerStats = applyStats(state.playerStats, finished, home, away)
        )
        return advancePlayoffs(updated)
    }

    /** The next match to be played: the first one without a result whose teams are known. */
    fun nextFixture(state: TournamentState): TournamentFixture? =
        state.fixtures.firstOrNull { it.result == null && it.homeId != null && it.awayId != null }

    /** Winner of the Final, once it has been played. */
    fun champion(state: TournamentState): Team? {
        if (TournamentRules.isCustom(state.tournamentId)) CustomTournaments.leagueChampion(state)?.let { return it }
        // The County Championship has no final: the top of Division One at the end of the season.
        if (CountyCricket.isChampionship(state.tournamentId)) return CountyCricket.champion(state)
        // The Plunket Shield has no final either: the top of the table.
        if (NzDomestic.isPlunket(state.tournamentId)) return NzDomestic.champion(state)
        if (BdDomestic.isNcl(state.tournamentId)) return BdDomestic.champion(state)
        val finalMatch = state.fixtures.firstOrNull { it.stage == "Final" } ?: return null
        val id = finalMatch.result?.winnerId ?: return null
        return state.teams.find { it.id == id }
    }

    /** Player of the Series: the most impact over the whole tournament; only once the Final is played. */
    fun playerOfTheSeries(state: TournamentState): PlayerStats? {
        if (champion(state) == null) return null
        val best = state.playerStats.values.maxWithOrNull(
            compareBy<PlayerStats>({ it.impact }, { it.runs + it.wickets * 20 })
        ) ?: return null
        return if (best.impact > 0.0) best else null
    }

    /** The Final's Player of the Match, then the Player of the Series, as one sentence pair. */
    fun seriesAwardsText(state: TournamentState): String? {
        val finalMatch = state.fixtures.firstOrNull { it.stage == "Final" }
        val finalAward = finalMatch?.result?.playerOfMatch
        val series = playerOfTheSeries(state)
        val parts = ArrayList<String>()
        if (!finalAward.isNullOrEmpty()) parts.add("Player of the match in the Final: $finalAward.")
        if (series != null) {
            val team = CplData.shortName(series.teamId)
            parts.add("Player of the series: ${series.name}, $team, with ${series.runs} runs and ${series.wickets} wickets.")
        }
        // The IPL also crowns the Orange Cap (most runs) and the Purple Cap (most wickets).
        if (state.tournamentId == IplSeason.TOURNAMENT_ID && champion(state) != null) {
            IplSeason.orangeCap(state.playerStats.values)?.let {
                parts.add("Orange Cap: ${it.name}, ${CplData.shortName(it.teamId)}, with ${it.runs} runs.")
            }
            IplSeason.purpleCap(state.playerStats.values)?.let {
                parts.add("Purple Cap: ${it.name}, ${CplData.shortName(it.teamId)}, with ${it.wickets} wickets.")
            }
        }
        return if (parts.isEmpty()) null else parts.joinToString(" ")
    }

    /** The fixture a saved match belongs to: the earliest unplayed one between these two teams. */
    fun fixtureFor(state: TournamentState, userId: String, opponentId: String): Int? =
        state.fixtures.firstOrNull {
            it.result == null &&
                ((it.homeId == userId && it.awayId == opponentId) || (it.homeId == opponentId && it.awayId == userId))
        }?.id

    fun involves(f: TournamentFixture, teamId: String) = f.homeId == teamId || f.awayId == teamId

    private fun winnerOf(f: TournamentFixture?): String? = f?.result?.winnerId

    private fun loserOf(f: TournamentFixture?): String? {
        val fx = f ?: return null
        val w = winnerOf(fx) ?: return null
        return if (w == fx.homeId) fx.awayId else fx.homeId
    }

    /** Fills in the play-offs as their teams become known. Safe to call after every match. */
    fun advancePlayoffs(state: TournamentState): TournamentState {
        // The T20 World Cup has groups, a Super 8 and semi-finals of its own.
        if (state.tournamentId == T20WorldCup.TOURNAMENT_ID) return T20WorldCup.advance(state)
        if (state.tournamentId == ChampionsTrophy.TOURNAMENT_ID) return ChampionsTrophy.advance(state)
        if (state.tournamentId == AsiaCup.TOURNAMENT_ID) return AsiaCup.advance(state)
        if (state.tournamentId == AsianGames.TOURNAMENT_ID) return AsianGames.advance(state)
        if (state.tournamentId.startsWith(CareerInternational.WC_PREFIX)) return CareerInternational.advanceWc(state)
        if (state.tournamentId == Ranji.TOURNAMENT_ID) return Ranji.advance(state)
        if (DomesticFc.isSmall(state.tournamentId)) return DomesticFc.advance(state)
        if (DomesticWhiteBall.isWhiteBall(state.tournamentId)) return DomesticWhiteBall.advance(state)
        if (CountyCricket.isCounty(state.tournamentId)) return CountyCricket.advance(state)
        if (AusDomestic.isAus(state.tournamentId)) return AusDomestic.advance(state)
        if (SaDomestic.isSa(state.tournamentId)) return SaDomestic.advance(state)
        if (NzDomestic.isNz(state.tournamentId)) return NzDomestic.advance(state)
        if (WiDomestic.isWi(state.tournamentId)) return WiDomestic.advance(state)
        if (PakDomestic.isPak(state.tournamentId)) return PakDomestic.advance(state)
        // The National Cricket League has no later stage: the table decides the champions.
        if (BdDomestic.isNcl(state.tournamentId)) return state
        if (TournamentRules.isCustom(state.tournamentId) && !CustomTournaments.usesDefaultPlayoffs(state.tournamentId)) return CustomTournaments.advance(state)
        val league = state.fixtures.filter { it.stage == CplData.LEAGUE }
        if (league.isEmpty() || league.any { it.result == null }) return state
        val table = CplData.standings(state)
        if (table.size < 4) return state
        var fixtures = state.fixtures
        fun stage(name: String) = fixtures.firstOrNull { it.stage == name }
        fun setTeams(name: String, home: String?, away: String?) {
            if (home == null || away == null) return
            fixtures = fixtures.map { if (it.stage == name && it.homeId == null) it.copy(homeId = home, awayId = away) else it }
        }
        if (state.tournamentId == AbuDhabiT10.TOURNAMENT_ID) {
            // Abu Dhabi T10: the table leader goes straight to the Final; 2nd v 3rd play the Qualifier for the other place.
            setTeams("Qualifier", table[1].team.id, table[2].team.id)
            val qualifier = stage("Qualifier")
            if (qualifier?.result != null) setTeams("Final", table[0].team.id, winnerOf(qualifier))
            return state.copy(fixtures = fixtures)
        }
        if (state.tournamentId == LegendsLeague.TOURNAMENT_ID) {
            // Legends League Cricket: Semi-final 1 (1st v 4th), Semi-final 2 (2nd v 3rd), then the Final; all three at Haldwani.
            setTeams("Semi-final 1", table[0].team.id, table[3].team.id)
            setTeams("Semi-final 2", table[1].team.id, table[2].team.id)
            val semi1 = stage("Semi-final 1")
            val semi2 = stage("Semi-final 2")
            if (semi1?.result != null && semi2?.result != null) setTeams("Final", winnerOf(semi1), winnerOf(semi2))
            return state.copy(fixtures = fixtures)
        }
        if (state.tournamentId == MajorLeagueCricket.TOURNAMENT_ID) {
            // Major League Cricket: Qualifier (1st v 2nd), Eliminator (3rd v 4th), Challenger (Qualifier loser v Eliminator
            // winner), Final (Qualifier winner v Challenger winner); all four at Oakland.
            setTeams("Qualifier", table[0].team.id, table[1].team.id)
            setTeams("Eliminator", table[2].team.id, table[3].team.id)
            val qualifier = stage("Qualifier")
            val eliminator = stage("Eliminator")
            if (qualifier?.result != null && eliminator?.result != null) setTeams("Challenger", loserOf(qualifier), winnerOf(eliminator))
            val challenger = stage("Challenger")
            if (qualifier?.result != null && challenger?.result != null) setTeams("Final", winnerOf(qualifier), winnerOf(challenger))
            return state.copy(fixtures = fixtures)
        }
        if (state.tournamentId == BigBashLeague.TOURNAMENT_ID) {
            // Big Bash League: Qualifier (1st v 2nd), Knockout (3rd v 4th), Challenger (Qualifier loser v Knockout winner),
            // Final (Qualifier winner v Challenger winner). Each is played at the higher-placed side's home ground.
            fun setTeamsAtHome(name: String, home: String?, away: String?) {
                if (home == null || away == null) return
                val ground = BigBashLeague.homeGround(home)
                fixtures = fixtures.map {
                    if (it.stage == name && it.homeId == null) it.copy(homeId = home, awayId = away, stadiumId = ground) else it
                }
            }
            setTeamsAtHome("Qualifier", table[0].team.id, table[1].team.id)
            setTeamsAtHome("Knockout", table[2].team.id, table[3].team.id)
            val qualifier = stage("Qualifier")
            val knockout = stage("Knockout")
            if (qualifier?.result != null && knockout?.result != null) setTeamsAtHome("Challenger", loserOf(qualifier), winnerOf(knockout))
            val challenger = stage("Challenger")
            if (qualifier?.result != null && challenger?.result != null) setTeamsAtHome("Final", winnerOf(qualifier), winnerOf(challenger))
            return state.copy(fixtures = fixtures)
        }
        setTeams("Qualifier 1", table[0].team.id, table[1].team.id)
        setTeams("Eliminator", table[2].team.id, table[3].team.id)
        val q1 = stage("Qualifier 1")
        val eliminator = stage("Eliminator")
        if (q1?.result != null && eliminator?.result != null) setTeams("Qualifier 2", loserOf(q1), winnerOf(eliminator))
        val q2 = stage("Qualifier 2")
        if (q1?.result != null && q2?.result != null) setTeams("Final", winnerOf(q1), winnerOf(q2))
        return state.copy(fixtures = fixtures)
    }

    /**
     * A first-class match between two computer sides (the Ranji Trophy): `days` long, with the rules of logic/TestMatch.kt
     * (follow-on, declarations, the new ball, a draw when the overs run out). Null if it could not be played.
     */
    fun simulateFirstClass(
        homeSquad: Team,
        awaySquad: Team,
        tags: Map<String, SquadTag>,
        stadium: Stadium,
        random: Random,
        days: Int,
        knockout: Boolean = false,
        county: Boolean = false,
        shield: Boolean = false,
        sa: Boolean = false,
        /** The rules of a custom multi-day format (null = the Ranji-style first-class rules for [days]). */
        rules: MatchRules? = null,
        // Patch 608: the same three, for a career match in a multi-day competition.
        careerInjury: CareerHealth.Injury? = null,
        careerInjuryPlayerId: String? = null,
        careerInjuryOver: Int = -1
    ): SimResult? {
        val home = pickXI(homeSquad, tags, stadium)
        val away = pickXI(awaySquad, tags, stadium)
        val weather = WeatherSystem.generateWeatherForStadium(stadium)
        val tossWinner = if (random.nextBoolean()) home else away
        val decision = tossDecision(stadium, weather)
        var s = MatchStateMachine.createNewMatch(
            MatchFormat.TEST, stadium.pitchType, home, away, tossWinner.id, decision, stadium.id, weather,
            rules = rules ?: TestMatch.rulesForDays(days),
            // Patch 496: neither side is the user, so neither side's opener or bowler is a question for a person.
            userSelects = false
        )
        s = s.copy(
            userTeam = home.copy(id = OBSERVER_ID),
            fieldPlacements = FieldingSystem.generateAiFieldPlacements(
                FieldingSystem.getFieldingPlayers(s.bowlingTeam, s.currentBowler.id),
                false
            )
        )
        // Patch 608: the career injury, if this match was given one.
        s = withCareerInjury(s, careerInjury, careerInjuryPlayerId, careerInjuryOver)
        s = playFirstClass(s, stadium, random)
        val finished = TestMatch.finish(s) ?: return null
        val result = buildFirstClassResult(finished, home, away, knockout, county, shield, sa, custom = rules != null) ?: return null
        val slim = finished.copy(
            ballByBall = emptyList(), lastSixBalls = emptyList(), fieldPlacements = emptyList(),
            regulationState = null, drinksBreak = null, activeRainDelay = null, firstInningsData = null
        )
        return SimResult(result, slim, home, away, finished)
    }

    /** Ball by ball until the match is decided or the overs run out; the computer declares, enforces the follow-on and takes the new ball. */
    private fun playFirstClass(start: MatchState, stadium: Stadium, random: Random): MatchState {
        var s = start
        var loops = 0
        while (loops < FIRST_CLASS_MAX_LOOPS) {
            loops++
            if (s.drinksBreak != null) s = s.copy(drinksBreak = null)
            if (s.activeRainDelay != null) s = MatchStateMachine.resumeFromRainDelay(s)
            // A rain stoppage in the computer's own first-class match: the overs are lost, play goes on.
            if (s.test?.breakPhase == 3) s = TestMatch.continueBreak(s)
            if (s.pendingDismissal != null) {
                val next = MatchStateMachine.getAvailableBatsmen(s).firstOrNull()
                s = if (next != null) MatchSimulation.completeWicketReplacement(s, next, stadium, random) else s.copy(pendingDismissal = null)
                continue
            }
            val declare = s.score.balls == 0 && TestMatch.aiShouldDeclare(s, random)
            if (declare || MatchSimulation.isInningsOver(s) || MatchSimulation.isTargetReached(s) || TestMatch.timeUp(s)) {
                val recorded = TestMatch.recordCurrent(s, declare)
                if (TestMatch.outcome(recorded) != null || TestMatch.timeUp(recorded)) return recorded
                val next = if (TestMatch.followOnAvailable(recorded)) {
                    TestMatch.setFollowOn(recorded, TestMatch.aiEnforcesFollowOn(recorded, random))
                } else {
                    recorded
                }
                s = TestMatch.startNextInnings(next)
                continue
            }
            if (s.score.balls == 0 && TestMatch.aiShouldTakeNewBall(s, random)) s = TestMatch.takeNewBall(s)
            // Patch 554: the simulation's own generator reaches the delivery, so a simulated season repeats.
            val delivery = MatchSimulation.prepareAiDelivery(s, random)
            val outcome = AiBallModel.sample(delivery.state, stadium, random)
            s = MatchSimulation.simulateOneBall(
                state = delivery.state,
                stadium = stadium,
                difficulty = Difficulty.MEDIUM,
                presetBowlingDecision = delivery.bowling,
                outcomeOverride = outcome
            ).state
        }
        return TestMatch.recordIfTest(s)
    }

    /** A first-class result. A knockout is never left without a winner: a draw or a tie goes to the first-innings leader (the first-named side if level). */
    private fun buildFirstClassResult(finished: MatchState, home: Team, away: Team, knockout: Boolean = false, county: Boolean = false, shield: Boolean = false, sa: Boolean = false, custom: Boolean = false): FixtureResult? {
        val knockoutWinner: String? = if (knockout && finished.winnerId == null) {
            if (shield) AusDomestic.finalWinnerOnDraw(finished, home.id, away.id) else (FirstClass.firstInningsLeaderId(finished) ?: home.id)
        } else null
        val innings = FirstClass.innings(finished)
        if (innings.isEmpty()) return null
        val homePoints = DomesticFc.otherPoints(finished, home.id) ?: if (sa) SaDomestic.points(finished, home.id) else if (shield) AusDomestic.points(finished, home.id) else if (county) CountyCricket.points(finished, home.id) else FirstClass.points(finished, home.id)
        val awayPoints = DomesticFc.otherPoints(finished, away.id) ?: if (sa) SaDomestic.points(finished, away.id) else if (shield) AusDomestic.points(finished, away.id) else if (county) CountyCricket.points(finished, away.id) else FirstClass.points(finished, away.id)
        val first = innings.first()
        val last = innings.last()
        val award = PlayerAwards.playerOfTheMatch(finished)
        return FixtureResult(
            winnerId = knockoutWinner ?: finished.winnerId,
            summary = if (knockoutWinner != null) {
                FirstClass.summary(finished, home, away, homePoints, awayPoints, withPoints = false) + " " +
                    (if (knockoutWinner == home.id) home.name else away.name) + (if (shield) " win the Final on first-innings bonus points." else " go through on the first innings.")
            } else {
                FirstClass.summary(finished, home, away, homePoints, awayPoints, withPoints = !knockout && !shield && !sa && !custom) +
                    (if (shield && !knockout) AusDomestic.pointsText(home, away, homePoints, awayPoints) else if (sa && !knockout) SaDomestic.pointsText(home, away, homePoints, awayPoints) else "")
            },
            firstBattingId = first.teamId,
            firstRuns = first.runs,
            firstWickets = first.wickets,
            firstBalls = first.balls,
            secondRuns = last.runs,
            secondWickets = last.wickets,
            secondBalls = last.balls,
            playerOfMatchId = award?.playerId,
            playerOfMatch = award?.let { "${it.name} (${teamLabel(it.teamId, home, away)}), ${it.summary}" },
            fcInnings = innings,
            fcKind = FirstClass.kind(finished),
            homePoints = homePoints,
            awayPoints = awayPoints
        )
    }

    /** Simulates one fixture and records its result, scorecard and the players' stats. */
    /**
     * Patch 608: puts a career match's injury on a simulated match. Nothing is rolled here and nothing else about the
     * match changes: the injury names the man it belongs to (matchInjuryPlayerId), so the match stays an ordinary
     * simulated match in every other way. A caller that passes nothing gets the state back untouched.
     */
    private fun withCareerInjury(s: MatchState, injury: CareerHealth.Injury?, playerId: String?, over: Int): MatchState {
        if (injury == null || playerId == null) return s
        return s.copy(
            matchInjury = injury.name,
            matchInjuryMatches = injury.matches,
            matchInjuryOver = over,
            matchInjuryPlayerId = playerId
        )
    }

    fun simulateFixture(
        state: TournamentState,
        fixture: TournamentFixture,
        random: Random,
        // Patch 608: passed straight through to whichever builder plays this fixture; null for every caller that is not
        // a career match.
        careerInjury: CareerHealth.Injury? = null,
        careerInjuryPlayerId: String? = null,
        careerInjuryOver: Int = -1
    ): TournamentState {
        // Patch 615: a man who is out of this series is not picked, so both sides go in with whoever is available.
        val home = SeriesAvailability.available(state.teams.find { it.id == fixture.homeId } ?: return state, state)
        val away = SeriesAvailability.available(state.teams.find { it.id == fixture.awayId } ?: return state, state)
        val stadium = CplData.stadium(fixture.stadiumId) ?: return state
        // Patch 615: his side can lose a man before the match. One roll per match, and only when this is not a career match,
        // because a career match brings its own injury from the career roll and must not roll a second time.
        val series = if (careerInjury == null && (fixture.homeId == state.userTeamId || fixture.awayId == state.userTeamId))
            SeriesInjury.rollFor(state, fixture.stage, random) else null
        val careerInjury = series?.injury ?: careerInjury
        val careerInjuryPlayerId = series?.playerId ?: careerInjuryPlayerId
        val careerInjuryOver = series?.over ?: careerInjuryOver
        val sim = (if (DomesticFc.isFirstClass(state.tournamentId)) {
            simulateFirstClass(home, away, state.tags, stadium, random, DomesticFc.daysFor(state.tournamentId, fixture.stage), DomesticFc.isKnockout(state.tournamentId, fixture.stage), CountyCricket.isChampionship(state.tournamentId), AusDomestic.isShield(state.tournamentId), SaDomestic.isFourDay(state.tournamentId),
                careerInjury = careerInjury, careerInjuryPlayerId = careerInjuryPlayerId, careerInjuryOver = careerInjuryOver)
        } else if (TournamentRules.rulesFor(state.tournamentId, fixture.stage)?.let { it.testDays > 0 } == true) {
            // A custom multi-day format: played like a Test, with the player's own days, overs, innings and rules.
            val customRules = TournamentRules.rulesFor(state.tournamentId, fixture.stage)
            simulateFirstClass(home, away, state.tags, stadium, random, customRules?.testDays ?: 4, !TournamentRules.isLeagueStage(fixture.stage), rules = customRules,
                careerInjury = careerInjury, careerInjuryPlayerId = careerInjuryPlayerId, careerInjuryOver = careerInjuryOver)
        } else {
            simulateMatch(home, away, state.tags, stadium, random, AbuDhabiT10.formatFor(state.tournamentId, fixture.stage),
                state.tournamentId == BigBashLeague.TOURNAMENT_ID, TournamentRules.rulesFor(state.tournamentId, fixture.stage),
                careerInjury, careerInjuryPlayerId, careerInjuryOver)
        }) ?: return state
        val fixtures = state.fixtures.map {
            if (it.id == fixture.id) it.copy(result = sim.result, scorecard = sim.scorecard) else it
        }
        val updated = state.copy(
            fixtures = fixtures,
            playerStats = applyStats(state.playerStats, sim.finished, sim.home, sim.away)
        )
        // Patch 615: one match of this series has been played, so everyone who was out misses one fewer, and the man hurt in
        // this match starts missing the ones after it - not this one, which he played.
        val settled = SeriesAvailability.afterMatch(updated)
        val withSeries = if (series != null) SeriesAvailability.note(settled, series.playerId, series.injury.matches) else settled
        return advancePlayoffs(withSeries)
    }

    fun run(state: TournamentState, mode: SimMode, random: Random): TournamentState {
        var s = state
        var guard = 0
        while (guard < 250) { // a 74-match season needs more than the CPL's 39
            guard++
            val next = nextFixture(s) ?: break
            if (mode == SimMode.UNTIL_MINE && involves(next, s.userTeamId)) break
            val after = simulateFixture(s, next, random)
            if (after === s) break // could not be played; do not loop forever
            s = after
            if (mode == SimMode.NEXT) break
        }
        return s
    }
}
