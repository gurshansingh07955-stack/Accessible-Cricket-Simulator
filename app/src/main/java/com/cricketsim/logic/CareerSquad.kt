package com.cricketsim.logic

import java.util.Locale

/**
 * One match of one player, kept for the squad page (patch 184). Only a national team's players are logged, for the last [CareerSquad.FORM_MATCHES] matches each.
 * Every field has a default so Gson can read a save that was made before it.
 */
data class SquadFormLine(
    val runs: Int = 0,
    val balls: Int = 0,
    val innings: Int = 0,
    val outs: Int = 0,
    val wickets: Int = 0,
    val conceded: Int = 0,
    val ballsBowled: Int = 0
)

/**
 * The international captain's squad (patch 184). Before each international series or tournament he names 15 to 18 players, from his country's squad, and the
 * Playing XI of every match of that competition is then picked from them. The squad page shows each player's last 15 matches, from the log that every
 * international match of his team adds to ([withMatch]); a match played before this patch is not in it, because the game kept nothing of other players then.
 */
object CareerSquad {
    const val MIN_SQUAD = 15
    const val MAX_SQUAD = 18
    const val FORM_MATCHES = 15

    /** True when he is the national captain of this series or tournament and has not named its squad yet. */
    fun needsSquad(career: CareerProfile, state: TournamentState): Boolean =
        CareerInternational.isInternational(state) &&
            CareerSeason.captainIn(career, state) &&
            career.intlSquads?.containsKey(state.tournamentId) != true

    /**
     * The players he can choose from. A series: his country's squad as the series has it. A tournament: its own squad, and also the rest of his country's
     * players in the game (a tournament squad is only about 15), by name so nobody is listed twice.
     */
    fun pool(career: CareerProfile, state: TournamentState): List<Player> {
        val mine = state.teams.find { it.id == state.userTeamId } ?: return emptyList()
        if (!CareerInternational.isTournament(state)) return mine.players.distinctBy { it.id }
        val have = mine.players.map { it.name }.toSet()
        val game = CareerInternational.nationalTeam(career.nation)
            ?.let { CareerInternational.evolved(it, maxOf(1, career.season), null) }
        val extra = game?.players.orEmpty().filter { it.name !in have }.map { it.copy(teamId = mine.id) }
        return (mine.players + extra).distinctBy { it.id }
    }

    private fun value(p: Player): Double = when (p.role) {
        PlayerRole.BATSMAN, PlayerRole.WICKETKEEPER -> p.battingRating * 0.8 + p.fieldingRating * 0.2
        PlayerRole.BOWLER -> p.bowlingRating * 0.8 + p.fieldingRating * 0.2
        PlayerRole.ALL_ROUNDER -> p.battingRating * 0.45 + p.bowlingRating * 0.45 + p.fieldingRating * 0.1
    }

    /** His ratings, moved a little (up to 6 points) by his recent form: runs plus 20 for each wicket, a match, against 20. */
    private fun score(p: Player, form: List<SquadFormLine>): Double {
        if (form.isEmpty()) return value(p)
        val points = form.map { it.runs + it.wickets * 20.0 }.average()
        return value(p) + ((points - 20.0) / 6.0).coerceIn(-6.0, 6.0)
    }

    /** Auto select: the best of each kind (two keepers, five batsmen, three all-rounders, five bowlers), him always in, then the best of the rest. */
    fun auto(pool: List<Player>, myId: String, log: Map<String, List<SquadFormLine>>, size: Int): List<String> {
        val want = size.coerceIn(minOf(MIN_SQUAD, pool.size), minOf(MAX_SQUAD, pool.size))
        val ranked = pool.sortedByDescending { score(it, log[it.name].orEmpty()) }
        val roleOf = pool.associate { it.id to it.role }
        val chosen = LinkedHashSet<String>()
        if (pool.any { it.id == myId }) chosen.add(myId)
        val quotas = listOf(PlayerRole.WICKETKEEPER to 2, PlayerRole.BATSMAN to 5, PlayerRole.ALL_ROUNDER to 3, PlayerRole.BOWLER to 5)
        for (quota in quotas) {
            for (p in ranked) {
                if (chosen.size >= want) break
                if (p.role != quota.first || p.id in chosen) continue
                if (chosen.count { roleOf[it] == quota.first } >= quota.second) break
                chosen.add(p.id)
            }
        }
        for (p in ranked) {
            if (chosen.size >= want) break
            chosen.add(p.id)
        }
        return pool.filter { it.id in chosen }.map { it.id }
    }

    /** The last squad he named, as far as those players are still there; topped up with auto picks if it is short. */
    fun fromLast(pool: List<Player>, names: List<String>, myId: String, log: Map<String, List<SquadFormLine>>): Set<String> {
        val base = LinkedHashSet<String>()
        pool.filter { it.name in names }.forEach { base.add(it.id) }
        base.add(myId)
        val want = minOf(MIN_SQUAD, pool.size)
        if (base.size < want) {
            for (id in auto(pool, myId, log, want)) {
                if (base.size >= want) break
                base.add(id)
            }
        }
        val most = minOf(MAX_SQUAD, pool.size)
        while (base.size > most) {
            val drop = base.last { it != myId }
            base.remove(drop)
        }
        return base
    }

    /** Why this squad cannot be confirmed, or null if it can. */
    fun problem(pool: List<Player>, ids: Set<String>): String? {
        val low = minOf(MIN_SQUAD, pool.size)
        val high = minOf(MAX_SQUAD, pool.size)
        val chosen = pool.filter { it.id in ids }
        val keepersAvailable = pool.any { it.role == PlayerRole.WICKETKEEPER }
        val bowlersNeeded = minOf(5, pool.count { it.role == PlayerRole.BOWLER || it.role == PlayerRole.ALL_ROUNDER })
        return when {
            chosen.size < low -> "Choose at least $low players. You have ${chosen.size}."
            chosen.size > high -> "Choose at most $high players. You have ${chosen.size}."
            keepersAvailable && chosen.none { it.role == PlayerRole.WICKETKEEPER } -> "Your squad needs a wicketkeeper."
            chosen.count { it.role == PlayerRole.BOWLER || it.role == PlayerRole.ALL_ROUNDER } < bowlersNeeded ->
                "Your squad needs at least $bowlersNeeded bowlers or all-rounders."
            else -> null
        }
    }

    /** The competition with his side cut down to the squad he named (the new players, if any, get the plain tag). */
    fun apply(state: TournamentState, pool: List<Player>, ids: Set<String>): TournamentState {
        val chosen = pool.filter { it.id in ids }
        val tags = LinkedHashMap<String, SquadTag>(state.tags)
        chosen.forEach { if (!tags.containsKey(it.id)) tags[it.id] = SquadTag.DOMESTIC }
        return state.copy(
            teams = state.teams.map { if (it.id == state.userTeamId) it.copy(players = chosen) else it },
            tags = tags
        )
    }

    // ------------------------------------------------------------ the log of recent matches

    /**
     * Adds fixture [fixtureId] of an international series or tournament to the log of every player of his team who was in the XI. Does nothing for another kind of
     * competition, for a match with no scorecard, or for a match already logged.
     */
    fun withMatch(career: CareerProfile, state: TournamentState, fixtureId: Int): CareerProfile {
        if (!CareerInternational.isInternational(state)) return career
        val key = "${state.tournamentId}:$fixtureId"
        if (career.intlLogged.orEmpty().contains(key)) return career
        val fixture = state.fixtures.find { it.id == fixtureId } ?: return career
        val card = fixture.scorecard ?: return career
        val mineIds = state.teams.find { it.id == state.userTeamId }?.players?.map { it.id }?.toSet().orEmpty()
        val sides = listOf(card.userTeam, card.opponentTeam)
        val team = sides.find { it.id == state.userTeamId } ?: sides.find { t -> t.players.any { it.id in mineIds } } ?: return career
        val innings: List<InningsData> = if (card.test != null) TestMatch.allInnings(card) else listOfNotNull(card.firstInningsData, card.currentInningsData)
        val log = HashMap<String, List<SquadFormLine>>(career.intlLog.orEmpty())
        for (p in team.players) {
            var runs = 0
            var balls = 0
            var inns = 0
            var outs = 0
            var wickets = 0
            var conceded = 0
            var bowled = 0
            for (inn in innings) {
                val bat = inn.batsmanStats.find { it.playerId == p.id }
                if (bat != null) {
                    runs += bat.runs
                    balls += bat.ballsFaced
                    inns += 1
                    if (bat.isOut) outs += 1
                }
                val bowl = inn.bowlerStats.find { it.playerId == p.id }
                if (bowl != null) {
                    wickets += bowl.wickets
                    conceded += bowl.runsConceded
                    bowled += bowl.overs * 6 + bowl.balls
                }
            }
            val line = SquadFormLine(runs, balls, inns, outs, wickets, conceded, bowled)
            log[p.name] = (log[p.name].orEmpty() + line).takeLast(FORM_MATCHES)
        }
        return career.copy(intlLog = log, intlLogged = (career.intlLogged.orEmpty() + key).takeLast(80))
    }

    private fun one(v: Double): String = String.format(Locale.US, "%.1f", v)

    /** "Last 6 matches. Batting: 142 runs in 6 innings, average 28.4, strike rate 118.2. Bowling: did not bowl." */
    fun summary(lines: List<SquadFormLine>): String {
        if (lines.isEmpty()) return "No international matches recorded yet."
        val inns = lines.sumOf { it.innings }
        val runs = lines.sumOf { it.runs }
        val outs = lines.sumOf { it.outs }
        val balls = lines.sumOf { it.balls }
        val bowled = lines.sumOf { it.ballsBowled }
        val wickets = lines.sumOf { it.wickets }
        val conceded = lines.sumOf { it.conceded }
        val bat = if (inns == 0) {
            "did not bat"
        } else {
            val average = if (outs > 0) ", average ${one(runs.toDouble() / outs)}" else ", not out every time"
            val rate = if (balls > 0) ", strike rate ${one(runs * 100.0 / balls)}" else ""
            "$runs runs in $inns innings$average$rate"
        }
        val bowl = if (bowled == 0) {
            "did not bowl"
        } else {
            "$wickets ${if (wickets == 1) "wicket" else "wickets"} in ${bowled / 6}.${bowled % 6} overs, economy ${one(conceded * 6.0 / bowled)}"
        }
        val n = lines.size
        return "Last $n ${if (n == 1) "match" else "matches"}. Batting: $bat. Bowling: $bowl."
    }
}
