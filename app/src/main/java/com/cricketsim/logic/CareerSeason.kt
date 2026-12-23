package com.cricketsim.logic

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.random.Random

/**
 * The season a career plays in: THREE competitions between the district clubs of the player's state, each a league in which every club plays the
 * others once: a T20 League (20 overs a side), a 50-Over League and a 3-Day League (three-day matches, two innings each, played like a Test).
 * Each competition is a [TournamentState], the game's own tournament record (fixtures, results, scorecards, player statistics), with its own
 * table and statistics; its id is "career_<career id>_<t20|odi|3day>". The matches take turns week by week: a T20 match on a Saturday, a
 * 50-over match the next week, a three-day match (Friday to Sunday) the week after, and so on.
 */
object CareerSeason {

    class Competition(val key: String, val label: String, val shortLabel: String, val days: Int)

    val COMPETITIONS = listOf(
        Competition("t20", "T20 League", "T20", 1),
        Competition("odi", "50-Over League", "50-over", 1),
        Competition("3day", "3-Day League", "3-day", 3)
    )

    fun tournamentId(careerId: String, key: String): String = "career_${careerId}_$key"

    val CLUB_KEYS = COMPETITIONS.map { it.key }

    /** A club league ("career_<id>_t20" ...), as opposed to a state tournament of the domestic level. */
    fun isClub(state: TournamentState): Boolean = state.tournamentId.startsWith("career_")

    /** A competition's file key: "t20", "odi", "3day" for the club leagues, the tournament id for a state tournament. */
    fun keyOf(state: TournamentState): String = if (isClub(state)) state.tournamentId.substringAfterLast('_') else state.tournamentId

    /** The file a competition of a season is saved in (the first season's club leagues keep the names the first versions gave them). */
    fun seasonFile(careerId: String, season: Int, key: String): String =
        if (season <= 1 && key in CLUB_KEYS) "career_season_${careerId}_$key.json" else "career_season_${careerId}_s${maxOf(season, 1)}_$key.json"

    fun compIndex(state: TournamentState): Int = COMPETITIONS.indexOfFirst { it.key == keyOf(state) }.coerceAtLeast(0)

    fun competitionOf(state: TournamentState): Competition {
        if (isClub(state)) return COMPETITIONS[compIndex(state)]
        if (CareerInternational.isInternational(state)) return CareerInternational.competition(state)
        if (CareerLeagues.isLeague(state)) return CareerLeagues.competition(state)
        val def = CareerDomestic.defFor(state.tournamentId)
        return Competition(state.tournamentId, def?.label ?: state.name, def?.shortLabel ?: "Domestic", def?.days ?: 1)
    }

    /** The player's id in a competition: his club player's id in the club leagues, his one fixed id in a state tournament. */
    fun playerIdIn(state: TournamentState, career: CareerProfile): String? =
        if (isClub(state)) userPlayerId(career) else CareerDomestic.playerId(career.id)

    /** The rules a competition is played by (TournamentRules asks for them by tournament id). */
    fun rulesFor(tournamentId: String): MatchRules? = when (tournamentId.substringAfterLast('_')) {
        "t20" -> MatchRules(overs = 20, restrictionBalls = 36, fieldersOutside = 2, drsReviews = 0, rainEnabled = true, maxOversPerBowler = 4, noSuperOver = true)
        "odi" -> MatchRules(overs = 50, restrictionBalls = 60, fieldersOutside = 2, drsReviews = 0, rainEnabled = true, maxOversPerBowler = 10, noSuperOver = true)
        "3day" -> TestMatch.rulesForDays(3)
        else -> null
    }

    fun clubId(careerId: String, index: Int): String = "career_${careerId}_c$index"

    /** The team id of the player's own club in the season. */
    fun userClubId(career: CareerProfile): String? {
        val index = career.clubs.indexOfFirst { it.name == career.club }
        return if (index < 0) null else clubId(career.id, index)
    }

    internal fun roleOf(label: String): PlayerRole = when (label) {
        "Batsman" -> PlayerRole.BATSMAN
        "Wicketkeeper-batsman" -> PlayerRole.WICKETKEEPER
        "Bowler" -> PlayerRole.BOWLER
        else -> PlayerRole.ALL_ROUNDER
    }

    internal fun styleOf(label: String): BowlingStyle =
        if (label == "Off break" || label == "Leg break" || label == "Orthodox spin" || label == "Wrist spin") BowlingStyle.SPIN else BowlingStyle.PACE

    /** A club as the game's team: its made-up players become the game's players (ids "<club id>_p<number>"). */
    fun clubTeam(careerId: String, index: Int, club: CareerClub): Team {
        val teamId = clubId(careerId, index)
        val players = club.players.mapIndexed { i, p ->
            Player(
                id = "${teamId}_p$i",
                teamId = teamId,
                name = p.name,
                role = roleOf(p.role),
                battingRating = p.batting.coerceIn(1, 95),
                bowlingRating = p.bowling.coerceIn(1, 95),
                fieldingRating = p.fielding.coerceIn(1, 95),
                bowlingStyle = styleOf(p.bowlingStyle)
            )
        }
        fun avg(f: (Player) -> Int) = if (players.isEmpty()) 40 else players.sumOf(f) / players.size
        return Team(teamId, club.name, "", avg { it.battingRating }, avg { it.bowlingRating }, avg { it.fieldingRating }, players)
    }

    /** Every pair once, round by round (the circle method). */
    private fun roundRobin(ids: List<String>): List<Pair<String, String>> {
        val rot = ids.toMutableList()
        if (rot.size % 2 == 1) rot.add("")
        val n = rot.size
        val out = ArrayList<Pair<String, String>>()
        repeat(n - 1) { round ->
            for (i in 0 until n / 2) {
                val a = rot[i]
                val b = rot[n - 1 - i]
                if (a.isNotEmpty() && b.isNotEmpty()) out.add(if ((i + round) % 2 == 0) a to b else b to a)
            }
            rot.add(1, rot.removeAt(n - 1))
        }
        return out
    }

    /** The year of the first season of a career made from patch 138 on (older careers have no start year and keep the calendar's year). */
    const val FIRST_SEASON_YEAR = 2026

    /** The game year of a career's current season: 2026 in the first season, 2027 in the next, and so on. Null for a career made before patch 138. */
    fun seasonYear(career: CareerProfile): Int? = career.startYear?.let { it + maxOf(1, career.season) - 1 }

    /** A tournament's name with its year ("Ranji Trophy 2028"); an older career keeps the old "Ranji Trophy, season 3". */
    fun nameWithYear(career: CareerProfile, label: String, season: Int): String =
        seasonYear(career)?.let { "$label $it" } ?: "$label, season $season"

    /** The year to put after a name ("World Test Championship final 2027"), or "" for an older career. */
    fun yearTag(career: CareerProfile): String = seasonYear(career)?.let { " $it" } ?: ""

    /** " in 2027" to end a series name, or "" for an older career. */
    fun inYear(career: CareerProfile): String = seasonYear(career)?.let { " in $it" } ?: ""

    /** A sentence for the start of a new season's text ("The year is 2027. "), or "" for an older career. */
    fun yearSentence(career: CareerProfile): String = seasonYear(career)?.let { "The year is $it. " } ?: ""

    /** The first Saturday of the career's season: the calendar's, moved into the career's own year for a new career (an older career is unchanged). */
    internal fun firstSaturday(career: CareerProfile): Calendar {
        val c = firstSaturday()
        val year = seasonYear(career) ?: return c
        c.set(Calendar.YEAR, year)
        // Moving to another year changes the weekday: go on to the next Saturday.
        c.add(Calendar.DAY_OF_YEAR, (Calendar.SATURDAY - c.get(Calendar.DAY_OF_WEEK) + 7) % 7)
        return c
    }

    /** The first Saturday at least a week away, at nine in the morning. */
    internal fun firstSaturday(): Calendar {
        val c = Calendar.getInstance()
        c.set(Calendar.HOUR_OF_DAY, 9); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
        var ahead = (Calendar.SATURDAY - c.get(Calendar.DAY_OF_WEEK) + 7) % 7
        if (ahead == 0) ahead = 7
        c.add(Calendar.DAY_OF_YEAR, ahead)
        return c
    }

    /** The three competitions of a career's season (T20, 50-over, 3-day), or null if its state has fewer than two clubs. */
    fun newSeason(career: CareerProfile): List<TournamentState>? {
        val clubs = career.clubs
        if (clubs.size < 2) return null
        val teams = clubs.mapIndexed { i, c -> clubTeam(career.id, i, c) }
        val tags = LinkedHashMap<String, SquadTag>()
        teams.forEach { t -> t.players.forEach { tags[it.id] = SquadTag.DOMESTIC } }
        val all = AllStadiums.builtIn()
        val grounds = all.filter { it.country == career.country }.ifEmpty { all }
        val offset = abs(career.state.hashCode()) % grounds.size
        val groundOf = teams.indices.associate { teams[it].id to grounds[(offset + it * 3) % grounds.size].id }
        val start = firstSaturday(career)
        val year = start.get(Calendar.YEAR)
        return COMPETITIONS.map { comp ->
            val fixtures = ArrayList<TournamentFixture>()
            // A school or college league has only three teams, so every pair plays twice (home and away); a district league once, as always.
            repeat(if (career.stage.isNotEmpty()) 2 else 1) { lap ->
                roundRobin(teams.map { it.id }).forEach { (a, b) ->
                    val home = if (lap % 2 == 0) a else b
                    val away = if (lap % 2 == 0) b else a
                    fixtures.add(TournamentFixture(fixtures.size, fixtures.size + 1, CplData.LEAGUE, home, away, groundOf.getValue(home)))
                }
            }
            TournamentState(
                version = CplData.SAVE_VERSION,
                tournamentId = tournamentId(career.id, comp.key),
                name = "${career.state} ${if (career.stage == "School") "School " else if (career.stage == "College") "College " else ""}${comp.label} $year",
                userTeamId = userClubId(career) ?: teams.first().id,
                teams = teams,
                tags = tags,
                fixtures = fixtures,
                createdAt = start.timeInMillis
            )
        }
    }

    /** The round of a competition a fixture is in: half the clubs (rounded down) play in a round, so each club plays once. */
    fun roundOf(state: TournamentState, fixture: TournamentFixture): Int = (fixture.number - 1) / maxOf(1, state.teams.size / 2)

    /** The weeks of the three competitions take turns: T20 in week 1, 50-over in week 2, 3-day in week 3, T20 in week 4... */
    fun weekOf(state: TournamentState, fixture: TournamentFixture): Int = roundOf(state, fixture) * COMPETITIONS.size + compIndex(state)

    /** Days between the player's matches in a competition: a franchise league plays its player's matches about every four days, everything else weekly. */
    fun stepDays(state: TournamentState): Int = if (CareerLeagues.isLeague(state)) 4 else 7

    /** Which competition wins when two of his matches fall on the same day (part twenty-two): international cricket, then the better league, then state cricket, then club cricket. */
    fun priorityOf(state: TournamentState): Int = when {
        CareerInternational.isInternational(state) -> 1000
        CareerLeagues.isLeague(state) -> 500 + CareerLeagues.prestigeOf(state)
        isClub(state) -> 100
        else -> 200
    }

    private fun dayNumber(millis: Long): Long {
        val c = Calendar.getInstance()
        c.timeInMillis = millis
        c.set(Calendar.HOUR_OF_DAY, 0)
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        return Math.round(c.timeInMillis / 86_400_000.0)
    }

    /** The days a match takes up: one, three for a three-day match, five for a Test. */
    private fun daysOf(state: TournamentState, fixture: TournamentFixture): LongRange {
        val first = dayNumber(dateMillis(state, fixture))
        return first..(first + competitionOf(state).days - 1)
    }

    /**
     * Why he cannot play this match, or null if he can: another match of his, in a competition that comes before this one ([priorityOf]), is on one of the same days. Between two
     * competitions of the same kind the one that comes earlier in the list wins. The match that loses is played without him.
     */
    fun clashReason(states: List<TournamentState>, index: Int, fixture: TournamentFixture): String? {
        val state = states.getOrNull(index) ?: return null
        val mine = daysOf(state, fixture)
        val myPriority = priorityOf(state)
        for ((i, other) in states.withIndex()) {
            if (i == index) continue
            val p = priorityOf(other)
            if (p < myPriority || (p == myPriority && i > index)) continue
            for (g in other.fixtures) {
                if (!CplSimulator.involves(g, other.userTeamId)) continue
                val theirs = daysOf(other, g)
                if (theirs.first <= mine.last && mine.first <= theirs.last) return "the ${competitionOf(other).label} has a match on ${dateText(dateMillis(other, g))}"
            }
        }
        return null
    }

    /** The selectors' decision for his next match in a competition: out if a match that comes first is on the same day, else the competition's own selectors. */
    fun selectionFor(career: CareerProfile, states: List<TournamentState>, index: Int, fixture: TournamentFixture): CareerSelection.Decision {
        val clash = clashReason(states, index, fixture)
        if (clash != null) {
            return CareerSelection.Decision(
                false, 1, 11, 15, 0,
                "You cannot play this match: $clash. International cricket comes first, then the better league, then state cricket, then club cricket."
            )
        }
        return CareerSelection.forState(career, states[index])
    }

    /** The first day of the match: a Saturday, or the Friday before it for a three-day match. */
    fun dateMillis(state: TournamentState, fixture: TournamentFixture): Long {
        val c = Calendar.getInstance()
        c.timeInMillis = state.createdAt
        if (isClub(state)) {
            c.add(Calendar.DAY_OF_YEAR, 7 * weekOf(state, fixture) - (if (competitionOf(state).days > 1) 1 else 0))
        } else {
            // A state tournament: the player's matches, one a week, from the week the tournament starts.
            val mine = state.fixtures.filter { CplSimulator.involves(it, state.userTeamId) }
            val index = mine.indexOfFirst { it.id == fixture.id }.let { if (it < 0) fixture.number else it }
            c.add(Calendar.DAY_OF_YEAR, stepDays(state) * index)
        }
        return c.timeInMillis
    }

    fun dateText(millis: Long): String = SimpleDateFormat("EEEE d MMMM yyyy", Locale.getDefault()).format(Date(millis))

    /** "Saturday 6 December 2026", or "Friday 5 December 2026 to Sunday 7 December 2026" for a three-day match. */
    /** What a non-league fixture is called when it is spoken (patch 157): "quarter-final", "semi-final", "final", or the stage as named ("Group A", "Super 8"); null for a league match. */
    fun stageText(fixture: TournamentFixture): String? = when {
        fixture.stage == CplData.LEAGUE -> null
        fixture.stage.startsWith("Quarter-final") -> "quarter-final"
        fixture.stage.startsWith("Semi-final") -> "semi-final"
        fixture.stage == "Final" -> "final"
        else -> fixture.stage
    }

    /**
     * Which competition and which fixture a half-played career match belongs to (patch 180): (index in the season's list, fixture id), or null if no match left matches it.
     * The match screen is given the competition's name with ", match N, stage" added for every stage but the league stage, and that longer name is what the save keeps, so the
     * competition cannot be found by comparing names alone (it was, and a mismatch quietly did nothing when "Resume my match" was tapped). Tried in order: the exact name the
     * match screen was given; the competition whose name the saved name starts with; any competition with an unplayed fixture between the two teams.
     */
    fun resumeTarget(seasons: List<TournamentState>, savedName: String?, userId: String, opponentId: String): Pair<Int, Int>? {
        fun unplayed(i: Int) = seasons[i].fixtures.filter {
            it.result == null && ((it.homeId == userId && it.awayId == opponentId) || (it.homeId == opponentId && it.awayId == userId))
        }
        if (savedName != null) {
            for (i in seasons.indices) {
                for (f in unplayed(i)) {
                    val expected = seasons[i].name + (if (f.stage == CplData.LEAGUE) "" else matchSuffix(f))
                    if (expected == savedName) return i to f.id
                }
            }
            for (i in seasons.indices) {
                if (savedName.startsWith(seasons[i].name)) unplayed(i).firstOrNull()?.let { return i to it.id }
            }
        }
        for (i in seasons.indices) {
            unplayed(i).firstOrNull()?.let { return i to it.id }
        }
        return null
    }

    /** Patch 182: the season in which his career ends by itself when it is over (he is old enough): his final season. */
    fun isFinalSeason(career: CareerProfile): Boolean = !career.retired && career.age >= CareerHealth.AUTO_RETIRE_AGE

    /**
     * Patch 182: whether this fixture is certainly the last match of his career: it is his final season, it is the only match of his team still to play in any competition, and no
     * play-off or knockout match is still waiting for its teams (such a match could still come to him). A match that might be the last, a knockout he could lose, is not
     * called the farewell match until it is certain.
     */
    fun isFarewellMatch(career: CareerProfile, seasons: List<TournamentState>, fixture: TournamentFixture): Boolean {
        if (!isFinalSeason(career) || fixture.result != null) return false
        val mineLeft = seasons.sumOf { s ->
            s.fixtures.count { f -> f.result == null && f.homeId != null && f.awayId != null && (f.homeId == s.userTeamId || f.awayId == s.userTeamId) }
        }
        if (mineLeft != 1) return false
        val undecided = seasons.any { s -> s.fixtures.any { f -> f.result == null && (f.homeId == null || f.awayId == null) } }
        return !undecided
    }

    /** ", match 41, semi-final" (or just ", match 12" in the league stage), for the next-match card and the match screen. */
    fun matchSuffix(fixture: TournamentFixture): String = ", match ${fixture.number}" + (stageText(fixture)?.let { ", $it" } ?: "")

    fun whenText(state: TournamentState, fixture: TournamentFixture): String {
        val start = dateMillis(state, fixture)
        val days = competitionOf(state).days
        if (days <= 1) return dateText(start)
        val end = Calendar.getInstance().apply { timeInMillis = start; add(Calendar.DAY_OF_YEAR, days - 1) }.timeInMillis
        return "${dateText(start)} to ${dateText(end)}"
    }

    /** No match that can be played is left (a knockout match whose teams are not known yet does not count: it comes when the table is settled). */
    fun isComplete(state: TournamentState): Boolean = state.fixtures.none { it.result == null && it.homeId != null && it.awayId != null }

    /**
     * Whether he is the captain in this competition (part eighteen): the club captain in a club league, the national captain in a series or an international tournament, the franchise captain
     * in the league he signed for this season, and the state captain in a state tournament (part twenty-seven). A national captain is no longer the captain of his franchise unless the franchise has made him its captain.
     */
    fun captainIn(career: CareerProfile, state: TournamentState): Boolean = when {
        isClub(state) -> career.leadership == "Captain" && !career.isState && !career.isInternational
        CareerInternational.isInternational(state) -> career.isInternational && career.nationalRole == "Captain"
        CareerLeagues.isLeague(state) -> career.isLeagueCaptain && (career.leagueCaptainTeamId == state.userTeamId || state.userTeamId in career.leagueCaptainTeamIds.orEmpty())
        else -> career.isState && career.stateRole == CareerLeadership.CAPTAIN
    }

    /** The champions once every match is played: the club top of the table, or the winner of a state tournament. */
    fun champion(state: TournamentState): Team? =
        if (!isComplete(state)) null
        else if (isClub(state)) CplData.standings(state).firstOrNull()?.team
        else if (CareerInternational.isSeries(state)) CareerInternational.seriesWinner(state)
        else CplSimulator.champion(state)

    /** The best-rated player of a team other than the career player: the one who becomes captain when he steps down. */
    fun nextCaptainName(state: TournamentState, career: CareerProfile, teamId: String): String? {
        val team = state.teams.find { it.id == teamId } ?: return null
        val pid = CareerDomestic.playerId(career.id)
        return team.players.filter { it.id != pid }.maxByOrNull { maxOf(it.battingRating, it.bowlingRating) + it.fieldingRating * 0.1 }?.name
    }

    /**
     * Names the captain and vice-captain of the player's XI for a career match (part twenty-nine). He is the captain only where he really is one (the club, the state
     * squad, the nation or that franchise); otherwise (a vice-captain, a player, or a captain who stepped down) the best-rated other player is captain, and the next best
     * vice-captain (the career player himself when he is the vice-captain here), so the side always has a captain and the scorecards and Match info name him.
     */
    fun withLeaders(xi: Team, career: CareerProfile, state: TournamentState): Team {
        val pid = playerIdIn(state, career)
        val me = xi.players.find { it.id == pid }
        val others = xi.players.filter { it.id != pid }.sortedByDescending { maxOf(it.battingRating, it.bowlingRating) + it.fieldingRating * 0.1 }
        val iLead = me != null && captainIn(career, state)
        val iVice = me != null && !iLead && when {
            isClub(state) -> career.leadership == CareerLeadership.VICE && !career.isState && !career.isInternational
            CareerInternational.isInternational(state) -> career.nationalRole == "Vice-captain"
            CareerLeagues.isLeague(state) -> false
            else -> career.stateRole == CareerLeadership.VICE
        }
        val captain = if (iLead) me else others.firstOrNull()
        // A captain who named his own vice-captain on the XI screen keeps that choice (patch 157).
        val chosenVice = if (iLead) others.firstOrNull { it.id == xi.viceCaptainId } else null
        val vice = if (iVice) me else chosenVice ?: others.firstOrNull { it.id != captain?.id }
        return xi.copy(captainId = captain?.id, viceCaptainId = vice?.id)
    }

    fun nameOf(state: TournamentState, teamId: String?): String = state.teams.find { it.id == teamId }?.name ?: "?"

    /** A saved result line with any team id in it replaced by the team's name (older saves hold ids; the longest id first, so c1 never eats c10). */
    fun readable(state: TournamentState, text: String): String {
        var out = text
        state.teams.sortedByDescending { it.id.length }.forEach { out = out.replace(it.id, it.name) }
        return out
    }

    /** The game-player id of the career's player in the season (null on a career without club teams). */
    fun userPlayerId(career: CareerProfile): String? {
        val clubIndex = career.clubs.indexOfFirst { it.name == career.club }
        if (clubIndex < 0) return null
        val i = career.clubs[clubIndex].players.indexOfFirst { it.isUser }
        return if (i < 0) null else "${clubId(career.id, clubIndex)}_p$i"
    }

    /** A competition's copy of the player gets his current ratings (they grow as he plays). */
    fun withUserPlayer(state: TournamentState, career: CareerProfile): TournamentState {
        val pid = playerIdIn(state, career) ?: return state
        return state.copy(teams = state.teams.map { t ->
            if (t.players.none { it.id == pid }) t
            else t.copy(players = t.players.map { p ->
                if (p.id == pid) p.copy(
                    // Edit career (patch 143): a new role or bowling style reaches a competition already under way.
                    role = roleOf(career.role),
                    bowlingStyle = styleOf(career.bowlingStyle),
                    battingRating = career.batting.coerceIn(1, 95),
                    bowlingRating = career.bowling.coerceIn(1, 95),
                    fieldingRating = career.fielding.coerceIn(1, 95)
                ) else p
            })
        })
    }

    /** Simulates the player's own fixture with the selectors' decision: he is in the club's XI or left out of it. Any competition's format. */
    fun simulateMine(
        state: TournamentState,
        fixture: TournamentFixture,
        career: CareerProfile,
        random: Random,
        blocked: Boolean = false,
        // Patch 609: the injury this match is played with, rolled once by the season before the first ball. Defaulted, so
        // every other caller plays the match exactly as it did.
        matchInjury: CareerHealth.Injury? = null,
        matchInjuryPlayerId: String? = null,
        matchInjuryOver: Int = -1
    ): TournamentState {
        val stadium = CplData.stadium(fixture.stadiumId) ?: return state
        val pid = playerIdIn(state, career) ?: return CplSimulator.simulateFixture(state, fixture, random)
        val selected = !blocked && CareerSelection.forState(career, state).selected
        val mine = state.teams.find { it.id == state.userTeamId } ?: return state
        val adjusted = CareerSelection.squadForMatch(mine, state.tags, stadium, pid, selected)
        val after = CplSimulator.simulateFixture(
            state.copy(teams = state.teams.map { if (it.id == state.userTeamId) adjusted else it }), fixture, random,
            matchInjury, matchInjuryPlayerId, matchInjuryOver
        )
        return after.copy(teams = state.teams)
    }

    /** The player's next unplayed match in any competition (the one that comes first in the calendar), with its competition's index. */
    fun nextMine(states: List<TournamentState>): Pair<Int, TournamentFixture>? {
        var best: Pair<Int, TournamentFixture>? = null
        var bestDate = Long.MAX_VALUE
        states.forEachIndexed { i, s ->
            val f = s.fixtures.firstOrNull { it.result == null && CplSimulator.involves(it, s.userTeamId) } ?: return@forEachIndexed
            val d = dateMillis(s, f)
            if (d < bestDate) {
                bestDate = d
                best = i to f
            }
        }
        return best
    }

    class Advance(val states: List<TournamentState>, val career: CareerProfile, val lines: List<String>)

    /**
     * Moves the season on, match by match in calendar order. The other clubs' matches before the player's next match (in its competition) are
     * always played. [includeMine] also simulates the player's match (with the selectors' decision, then his form and ratings); [whole] goes
     * on to the end of the season, all three competitions.
     */
    fun advance(states: List<TournamentState>, career: CareerProfile, random: Random, includeMine: Boolean, whole: Boolean): Advance {
        var list = states
        var c = career
        val lines = ArrayList<String>()
        // A league he has left has no team of his: it is played out without him as soon as the season moves (part twenty-eight).
        list = list.map { if (it.userTeamId.isEmpty() && !isComplete(it)) CplSimulator.run(it, SimMode.ALL, random) else it }
        var guard = 0
        while (guard < 300) {
            guard++
            var next = nextMine(list)
            if (next == null) {
                // Nothing left for the player yet: finish the other teams' matches, which may open a knockout match for his team (a quarter-final, semi-final, play-off or the Final).
                // They are played only UP TO his match (UNTIL_MINE), so he plays it himself; it used to be simulated for him (patch 145).
                list = list.map { CplSimulator.run(it, SimMode.UNTIL_MINE, random) }
                next = nextMine(list)
            }
            if (next == null) break
            val ci = next.first
            val ran = CplSimulator.run(list[ci], SimMode.UNTIL_MINE, random)
            list = list.mapIndexed { i, x -> if (i == ci) ran else x }
            if (!includeMine && !whole) break
            val mine = ran.fixtures.firstOrNull { it.result == null && CplSimulator.involves(it, ran.userTeamId) } ?: break
            val pid = playerIdIn(ran, c)
            val before = if (pid != null) ran.playerStats[pid] else null
            // A match of higher priority on the same day: he cannot play this one (part twenty-two).
            val blocked = clashReason(list, ci, mine) != null
            // Patch 609: the injury for this match, rolled ONCE here, before the first ball, with every factor the career
            // side already uses - format, his role, his age, his workload, his gear. The match is given it so he can pull
            // up in it, and the post-match step is handed the same injury instead of rolling a second one.
            val injuryFormat = CareerInternational.formatKeyOf(ran)
            // Drawn from this fixture's own generator, not the season's, so the same fixture always draws the same injury:
            // a match that is abandoned, or a season that is left and picked up again, cannot roll a second one for it.
            val injuryRandom = Random(("career:" + c.id + ":" + c.season + ":" + ran.tournamentId + ":" + mine.id).hashCode().toLong())
            // He only carries an injury into a match he is actually playing: a match he is not picked for rolls nothing.
            val pickedForThisMatch = pid != null && !blocked && CareerSelection.forState(c, ran).selected
            val injuryRoll = if (pickedForThisMatch) {
                CareerHealth.rollWithGear(c, injuryRandom, injuryFormat, CareerShop.matchLevel(c, CareerLeagues.isLeague(ran)))
            } else {
                CareerHealth.Roll(null, null)
            }
            val matchInjury = injuryRoll.injury
            // The over he pulls up at: somewhere in his innings, drawn from the same generator, so it is not always the
            // same point and not a new one on a second visit to the same fixture.
            val inningsOvers = when (injuryFormat) {
                "test" -> 90
                "odi" -> 50
                else -> 20
            }
            // Patch 611: the over he pulls up at is drawn from the front half of the innings, not the whole of it. A man
            // who is hurt late is usually already out, and then the injury is only an entry on his career page; drawn
            // from the front half it becomes the retired hurt the commentary can actually speak. Measured at three in a
            // hundred: it turns about three in five injuries into a visible retired hurt instead of about one in four,
            // without making injuries any more common.
            val injuryOver = if (matchInjury != null) 1 + injuryRandom.nextInt(maxOf(1, inningsOvers / 2)) else -1
            val played = simulateMine(ran, mine, c, random, blocked, matchInjury, pid, injuryOver)
            val result = CareerProgress.afterMatch(c, before, if (pid != null) played.playerStats[pid] else null, random, injuryFormat, CareerLeagues.isLeague(ran), matchInjury)
            // The full career record (part nineteen) reads the scorecard of the match he has just played.
            c = CareerStatistics.record(result.career, played, mine.id, before, if (pid != null) played.playerStats[pid] else null)
            // Patch 184: the match goes into the log of recent matches that the international captain's squad page shows.
            c = CareerSquad.withMatch(c, played, mine.id)
            // The news about the match (part twenty-four).
            c = CareerNews.afterMyMatch(c, played, mine.id, before, if (pid != null) played.playerStats[pid] else null, random)
            // A Player of the Match award calls a press conference (part twenty-four).
            c = CareerPress.afterMyMatch(c, played, mine.id, before, if (pid != null) played.playerStats[pid] else null, random)
            val updated = withUserPlayer(played, c)
            list = list.mapIndexed { i, x -> if (i == ci) updated else x }
            lines.add(
                "${competitionOf(updated).label}: ${nameOf(updated, mine.homeId)} v ${nameOf(updated, mine.awayId)}. " +
                    "${readable(updated, updated.fixtures.find { it.id == mine.id }?.result?.summary ?: "")} ${if (blocked) "You missed it: a match that comes first was on the same day." else result.text}"
            )
            if (!whole) break
        }
        if (whole) list = list.map { withUserPlayer(CplSimulator.run(it, SimMode.ALL, random), c) }
        // The other matches that were just played, and the world (part twenty-four).
        c = CareerNews.afterMatches(c, states, list, random)
        // A competition that has just ended may make him its Player of the Series: a press conference.
        c = CareerPress.afterSeries(c, states, list, random)
        return Advance(list, c, lines)
    }

    class NextSeason(val career: CareerProfile, val states: List<TournamentState>, val keys: List<String>, val text: String)

    /**
     * The next season. The player is a year older. The state selectors look at him (his ratings in the state squad, his form, the difficulty): called up, he plays
     * the state team's tournaments; kept, he plays them again; not called up (or dropped), he plays another club season.
     */
    fun nextSeason(career: CareerProfile): NextSeason {
        // A new season: a year older, a fresh workload, and the close season heals six matches of injury.
        val older = career.copy(age = career.age + 1, season = maxOf(1, career.season) + 1, workload = 0, injuredMatches = maxOf(0, career.injuredMatches - 6), seasonEarnings = 0L, leagueContract = 0)
        // A student stays at school or college until he is old enough, then moves on; the state selectors and the franchises do not look at him (part twenty-six).
        if (career.stage.isNotEmpty()) return CareerStudent.next(career, older)
        var text = "A new season begins. You are ${older.age}. " + yearSentence(older)
        // The national selectors look first (state and international players only): called up or kept, he plays a season of international series.
        if (career.atOrAboveState) {
            val call = CareerInternational.decision(career)
            if (call != null) {
                text += call.reason + " "
                if (call.selected) {
                    val captaincy = CareerInternational.captaincy(older.copy(level = CareerInternational.LEVEL))
                    val intlLevel = captaincy.career
                    val intl = CareerInternational.newSeason(intlLevel)
                    if (intl != null) {
                        val intlKeys = intl.map { keyOf(it) }
                        return NextSeason(intlLevel.copy(seasonKeys = intlKeys), intl, intlKeys, text + captaincy.text + "You play for ${career.nation} this season.")
                    }
                }
            }
        }
        val squad = CareerDomestic.stateSquad(career)
        if (squad != null) {
            val decision = CareerSelection.stateDecision(career, squad)
            text += decision.reason + " "
            if (decision.selected) {
                val withLevel = older.copy(level = "State")
                val domestic = CareerDomestic.newSeason(withLevel)
                if (domestic != null) {
                    val keys = domestic.map { keyOf(it) }
                    return NextSeason(withLevel.copy(seasonKeys = keys), domestic, keys, text + "You play for the ${squad.name} squad this season.")
                }
            }
        }
        // Back at district level he is no longer a state captain or vice-captain.
        val club = older.copy(level = "District", stateLeadership = null, stateLeadershipSince = 0)
        val states = newSeason(club) ?: emptyList()
        val keys = states.map { keyOf(it) }
        text += if (career.atOrAboveState) "You go back to district club cricket for ${career.club}." else "You stay with ${career.club} for another season of club cricket."
        return NextSeason(club.copy(seasonKeys = keys), states, keys, text)
    }
}
