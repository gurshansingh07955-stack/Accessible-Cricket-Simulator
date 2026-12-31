package com.cricketsim.logic

/**
 * Patch 676: the coach's eleven, his batting order and his captain - the picking rules, with nothing in the engine changed.
 *
 * WHY THIS IS SO SMALL. The game already knows how to pick a side: [CricketData.autoSelectPlayingXI] takes a squad, puts the usual
 * eleven in batting order, and names a captain, a vice-captain and a wicketkeeper. Coach mode's job is not to invent a second picker,
 * it is to let a coach overrule this one and to say plainly what is wrong when his choice cannot be used. So the auto pick is that
 * function, unchanged, and everything here is either a rule about the eleven or a line about it.
 *
 * WHAT A RULE IS HERE, AND WHAT IT IS NOT. Two things make an eleven unusable, and only two: it is not eleven men, or one of the men
 * is not in the squad any more (a squad can be rebuilt, and a player id from an older squad then names nobody). Everything else is the
 * coach's call - no keeper, one bowler, five all-rounders - exactly as the game's own Playing XI screen allows a player to do, because
 * a coach who picks badly should lose matches, not be stopped by a rule the game never had.
 */
object CoachSelection {

    const val XI_SIZE = 11

    /** The side the game itself would pick from this squad: eleven players in batting order. */
    fun auto(team: Team): List<String> = CricketData.autoSelectPlayingXI(team).players.map { it.id }

    /** The captain the game would name for this squad. */
    fun autoCaptain(team: Team): String? = CricketData.autoSelectPlayingXI(team).captainId

    /** The chosen players, in the order they were chosen, skipping any id that is not in the squad any more. */
    fun players(team: Team, xi: List<String>): List<Player> = xi.mapNotNull { id -> team.players.find { it.id == id } }

    /**
     * Why this eleven cannot be used, or null when it can. Only the two things that make a side impossible, never a judgement about
     * the cricket: the count, and a player who is no longer in the squad.
     */
    fun problem(team: Team, xi: List<String>): String? {
        if (xi.distinct().size != xi.size) return "One player is in your eleven twice. Choose it again."
        if (xi.size != XI_SIZE) return "Choose exactly $XI_SIZE players. You have ${xi.size}."
        if (players(team, xi).size != xi.size) return "One of the chosen players is not in your squad any more. Choose your eleven again."
        return null
    }

    /**
     * The batting order for a chosen eleven: keeper and batsmen first, best first, then the all-rounders, then the bowlers - the
     * order the game's own auto pick uses. It is a starting point the coach can change, not a rule.
     */
    fun battingOrder(team: Team, xi: List<String>): List<String> {
        fun rank(p: Player): Int = when (p.role) {
            PlayerRole.WICKETKEEPER, PlayerRole.BATSMAN -> 0
            PlayerRole.ALL_ROUNDER -> 1
            else -> 2
        }
        return players(team, xi).sortedWith(compareBy({ rank(it) }, { -it.battingRating })).map { it.id }
    }

    /** [list] with the item at [from] moved to [to]; anything out of range comes back unchanged. */
    fun move(list: List<String>, from: Int, to: Int): List<String> {
        if (from == to || from !in list.indices || to !in list.indices) return list
        val out = list.toMutableList()
        val item = out.removeAt(from)
        out.add(to, item)
        return out
    }

    /** The men in this eleven a coach can name captain: all of them. */
    fun captainCandidates(team: Team, xi: List<String>): List<Player> = players(team, xi)

    /** One spoken line about the side he has picked, for the page that confirms it. */
    fun describe(team: Team, xi: List<String>, captainId: String?): String {
        val chosen = players(team, xi)
        if (chosen.isEmpty()) return "No eleven picked yet."
        val keeper = chosen.firstOrNull { it.role == PlayerRole.WICKETKEEPER }?.name
        val bowlers = chosen.count { it.role == PlayerRole.BOWLER || it.role == PlayerRole.ALL_ROUNDER }
        val captain = chosen.firstOrNull { it.id == captainId }?.name
        val keeperLine = if (keeper != null) "$keeper keeps wicket. " else "Nobody in this eleven is a wicketkeeper. "
        val captainLine = if (captain != null) "$captain captains the side." else "No captain named yet."
        return "${chosen.size} players: $bowlers bowl or all-round. $keeperLine$captainLine"
    }
}
