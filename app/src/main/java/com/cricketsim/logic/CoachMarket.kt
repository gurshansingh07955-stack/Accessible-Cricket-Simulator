package com.cricketsim.logic

import java.util.Random

/**
 * Patch 713: the market - scouting, the shortlist, the trial, and the signing, inside a budget he can see.
 *
 * WHERE THE PLAYERS COME FROM. Not from a name generator of its own: a scout looks at the other clubs of his state and comes back with real players,
 * with the ratings the game already gave them. That means a man he signs is a man who exists in this world, and the ratings on the card are the ratings he
 * will coach.
 *
 * WHAT MONEY MEANS HERE. The budget is his, in thousands, and it goes down when he signs a man and up when he lets one go. A fee is read off the man
 * himself - what he is worth as a cricketer - so a good player costs a good part of the budget and a squad player costs little. He can never sign past
 * the budget, and the page says what he has left before he spends it.
 *
 * THE TRIAL. A week with a man before he buys him: the trial costs a small part of his budget and tells him the truth about the player's best and weakest
 * part of the game in plain words, which is information he did not have. It never changes the player.
 */
object CoachMarket {

    /** The budget a new coach starts with, in thousands. */
    const val START_BUDGET = 300

    /** What a trial costs, in thousands. */
    const val TRIAL_COST = 10

    /** The smallest squad he is allowed to leave himself with. */
    const val MIN_SQUAD = 11

    /** A man the scout has found: a real player of another club, with what he would cost. */
    data class Prospect(val player: Player, val club: String, val fee: Int) {
        fun line(): String =
            "${player.name}, ${player.role.name.lowercase().replace('_', ' ')} from $club. Batting ${player.battingRating}, bowling ${player.bowlingRating}, fielding ${player.fieldingRating}. He would cost $fee thousand."
    }

    /** The fee for a player, read off what he is worth as a cricketer. */
    fun feeOf(p: Player): Int {
        val best = maxOf(p.battingRating, p.bowlingRating)
        val all = (p.battingRating + p.bowlingRating + p.fieldingRating) / 3
        return ((best * 2 + all) / 2).coerceIn(10, 300)
    }

    /** What the scout brings back: men from the other clubs of his state, best first, that he does not already have. */
    fun scout(coach: CoachProfile, squad: Team, clubs: List<CareerClub>, count: Int = 5, random: Random = Random()): List<Prospect> {
        val mine = squad.players.map { it.id }.toSet()
        val found = ArrayList<Prospect>()
        clubs.filter { it.name != coach.club }.forEach { club ->
            val team = CoachSeason.clubTeam(coach.id, clubs.indexOf(club), club)
            team.players.filter { it.id !in mine }.forEach { p ->
                found.add(Prospect(p, club.name, feeOf(p)))
            }
        }
        if (found.isEmpty()) return emptyList()
        // A scout brings back a mixed bag rather than the five best in the state: the best man, then four others from the list.
        val sorted = found.sortedByDescending { maxOf(it.player.battingRating, it.player.bowlingRating) }
        val out = ArrayList<Prospect>()
        out.add(sorted.first())
        val rest = sorted.drop(1).shuffled(random)
        out.addAll(rest.take(count - 1))
        return out
    }

    /** Why he cannot sign this man, or null when he can. */
    fun problem(coach: CoachProfile, p: Prospect): String? = when {
        coach.budget < p.fee -> "You have ${coach.budget} left and he costs ${p.fee}, so you cannot sign him."
        else -> null
    }

    /** Why he cannot drop this man, or null when he can. */
    fun dropProblem(team: Team, playerId: String): String? = when {
        team.players.none { it.id == playerId } -> "He is not in your squad."
        team.players.size <= MIN_SQUAD -> "You cannot go below $MIN_SQUAD players: you would not be able to field a side."
        else -> null
    }

    /** Signs the man: the budget goes down by his fee and he joins the squad. Null when the signing is not allowed. */
    fun sign(coach: CoachProfile, squad: Team, p: Prospect): Pair<CoachProfile, Team>? {
        if (problem(coach, p) != null) return null
        return Pair(
            coach.copy(
                budget = coach.budget - p.fee,
                news = (coach.news ?: emptyList()) + "You signed ${p.player.name} from ${p.club} for ${p.fee} thousand."
            ),
            squad.copy(players = squad.players + p.player.copy(teamId = squad.id))
        )
    }

    /** Lets a man go: he leaves the squad and a little of the budget comes back. Null when it is not allowed. */
    fun drop(coach: CoachProfile, squad: Team, playerId: String): Pair<CoachProfile, Team>? {
        if (dropProblem(squad, playerId) != null) return null
        val man = squad.players.first { it.id == playerId }
        val back = feeOf(man) / 2
        return Pair(
            coach.copy(
                budget = coach.budget + back,
                news = (coach.news ?: emptyList()) + "You let ${man.name} go, and $back thousand came back to the budget."
            ),
            squad.copy(players = squad.players.filter { it.id != playerId })
        )
    }

    /** A week with a man before he buys him: costs the trial fee and says the truth about his game. */
    fun trial(coach: CoachProfile, p: Prospect): Pair<CoachProfile, String>? {
        if (coach.budget < TRIAL_COST) return null
        val best = when {
            p.player.battingRating >= p.player.bowlingRating -> "his batting is the strong part, at ${p.player.battingRating}"
            else -> "his bowling is the strong part, at ${p.player.bowlingRating}"
        }
        val weak = when {
            p.player.fieldingRating <= minOf(p.player.battingRating, p.player.bowlingRating) -> "his fielding is the weakest part, at ${p.player.fieldingRating}"
            p.player.battingRating <= p.player.bowlingRating -> "his batting is the weakest part, at ${p.player.battingRating}"
            else -> "his bowling is the weakest part, at ${p.player.bowlingRating}"
        }
        val line = "A week with ${p.player.name}: $best, and $weak. He is the same cricketer he was before the week; you just know him better now."
        return Pair(
            coach.copy(
                budget = coach.budget - TRIAL_COST,
                news = (coach.news ?: emptyList()) + line
            ),
            line
        )
    }
}
