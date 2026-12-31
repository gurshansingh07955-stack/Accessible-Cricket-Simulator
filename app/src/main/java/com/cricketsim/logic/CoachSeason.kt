package com.cricketsim.logic

import java.util.Calendar
import java.util.Random
import kotlin.math.abs

/**
 * Patch 674: a coach's season - the three club competitions he plays with the club he coaches.
 *
 * WHY THIS IS ITS OWN FILE AND NOT A CHANGE TO CareerSeason. Career mode's season is built from a CareerProfile: his club's made-up
 * squad with him in it, his state, his age, his school or college. A coach has none of that, and `CareerSeason` is the file the whole
 * of career mode's season depends on - refactoring it to serve two masters is how a career gets broken by a coach. So this is a small,
 * separate builder that calls the same pieces (CareerGenerator's clubs, the game's own grounds, the same round robin, the same
 * TournamentState, the same rules) and writes its own files. About sixty lines are duplicated on purpose; the alternative is worse.
 *
 * WHAT IT BUILDS, and nothing more: three competitions - the T20 league, the 50-over league and the 3-day league - each with every
 * club playing every other club once, in the coach's state, on grounds in his country, starting on the first Saturday at least a week
 * away. The season's squads are the same made-up district clubs career mode uses, without a player of the user's in any of them.
 *
 * THE NAMES IT WRITES: "coach_<coach id>_t20" and so on for a competition, and "coach_season_<coach id>_s<season>_<key>.json" for its
 * save. A coach's files can therefore never collide with a career's ("career_..."), and a bug here cannot touch a career's season.
 */
object CoachSeason {

    /** The first season of a coach made from this patch on is played in this year, like a career's. */
    const val FIRST_SEASON_YEAR = 2026

    /** The three competitions of a coach's season: the same keys, labels and lengths career mode's club season uses. */
    val COMPETITIONS: List<CareerSeason.Competition> get() = CareerSeason.COMPETITIONS

    fun tournamentId(coachId: String, key: String): String = "coach_${coachId}_$key"

    /** A coach's competition ("coach_<id>_t20"), as opposed to a career's or a standalone tournament. */
    fun isCoachSeason(state: TournamentState): Boolean = state.tournamentId.startsWith("coach_")

    /** A competition's own key: "t20", "odi" or "3day". */
    fun keyOf(state: TournamentState): String = state.tournamentId.substringAfterLast('_')

    /** The file one competition of one season is saved in. */
    fun seasonFile(coachId: String, season: Int, key: String): String =
        "coach_season_${coachId}_s${maxOf(season, 1)}_$key.json"

    /** The rules a competition is played by; the same ones career mode's club season uses, found by the key in the id. */
    fun rulesFor(tournamentId: String): MatchRules? = CareerSeason.rulesFor(tournamentId)

    /** The competition a state belongs to (its label and short label, for a page or a line). */
    fun competitionOf(state: TournamentState): CareerSeason.Competition {
        val key = keyOf(state)
        return COMPETITIONS.find { it.key == key } ?: COMPETITIONS.first()
    }

    /** The club id of the coach's own club in a season. */
    fun clubId(coachId: String, index: Int): String = "coach_${coachId}_c$index"

    private fun roleOf(label: String): PlayerRole = when (label) {
        "Batsman" -> PlayerRole.BATSMAN
        "Wicketkeeper-batsman" -> PlayerRole.WICKETKEEPER
        "Bowler" -> PlayerRole.BOWLER
        else -> PlayerRole.ALL_ROUNDER
    }

    private fun styleOf(label: String): BowlingStyle =
        if (label == "Off break" || label == "Leg break" || label == "Orthodox spin" || label == "Wrist spin") BowlingStyle.SPIN else BowlingStyle.PACE

    /** A club as the game's team: its made-up players become the game's players (ids "<club id>_p<number>"). */
    fun clubTeam(coachId: String, index: Int, club: CareerClub): Team {
        val teamId = clubId(coachId, index)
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

    /** Every pair once, round by round (the circle method) - the same fixtures career mode's club leagues are built from. */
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

    /** The clubs of the coach's state, with their made-up squads. No player of the user's is in any of them: he is the coach. */
    fun clubs(coach: CoachProfile, random: Random = Random()): List<CareerClub> =
        CareerGenerator.generateClubs(coach.country, coach.state, coach.club, null, random)

    /** The id of the coach's own club in a season: the club he coaches, by name, or the first one when it is not there. */
    fun coachClubIndex(coach: CoachProfile, clubs: List<CareerClub>): Int =
        clubs.indexOfFirst { it.name == coach.club }.let { if (it < 0) 0 else it }

    /**
     * The three competitions of the coach's season, or null when his state has fewer than two clubs (nothing to play).
     *
     * The grounds are in his country, spread across the clubs the same way career mode spreads them, so every club has a home
     * ground of its own. The season starts on the first Saturday at least a week away, at nine in the morning, exactly as a
     * career's does, so a coach and a player in the same state play the same calendar.
     */
    fun newSeason(coach: CoachProfile, clubs: List<CareerClub>): List<TournamentState>? {
        if (clubs.size < 2) return null
        val teams = clubs.mapIndexed { i, c -> clubTeam(coach.id, i, c) }
        val tags = LinkedHashMap<String, SquadTag>()
        teams.forEach { t -> t.players.forEach { tags[it.id] = SquadTag.DOMESTIC } }
        val all = AllStadiums.builtIn()
        val grounds = all.filter { it.country == coach.country }.ifEmpty { all }
        val offset = abs(coach.state.hashCode()) % grounds.size
        val groundOf = teams.indices.associate { teams[it].id to grounds[(offset + it * 3) % grounds.size].id }
        val start = CareerSeason.firstSaturday()
        val year = start.get(Calendar.YEAR)
        val myClub = teams[coachClubIndex(coach, clubs)].id
        return COMPETITIONS.map { comp ->
            val fixtures = ArrayList<TournamentFixture>()
            roundRobin(teams.map { it.id }).forEach { (a, b) ->
                fixtures.add(TournamentFixture(fixtures.size, fixtures.size + 1, CplData.LEAGUE, a, b, groundOf.getValue(a)))
            }
            TournamentState(
                version = CplData.SAVE_VERSION,
                tournamentId = tournamentId(coach.id, comp.key),
                name = "${coach.state} ${comp.label} $year",
                userTeamId = myClub,
                teams = teams,
                tags = tags,
                fixtures = fixtures,
                createdAt = start.timeInMillis
            )
        }
    }

    /** One spoken line about a competition of the season: what it is and how far it has got. */
    fun describe(state: TournamentState): String {
        val comp = competitionOf(state)
        val played = state.fixtures.count { it.result != null }
        return "${state.name}: ${comp.shortLabel}, ${state.fixtures.size} matches, $played played."
    }

    /** The coach's next fixture in this competition, or null when every match has a result. */
    fun nextFixture(state: TournamentState): TournamentFixture? =
        state.fixtures.firstOrNull { it.result == null && it.homeId != null && it.awayId != null }

    /** The name of a team in this season ("?" when it is not there). */
    fun nameOf(state: TournamentState, teamId: String?): String = state.teams.find { it.id == teamId }?.name ?: "?"
}
