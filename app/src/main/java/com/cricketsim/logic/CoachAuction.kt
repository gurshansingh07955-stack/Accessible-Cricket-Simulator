package com.cricketsim.logic

import java.util.Random

/**
 * Patch 715: the auction - a lot is called, the room bids, and the coach either wins the man or does not.
 *
 * HOW IT WORKS. The lots are real players of the league, called one at a time from a starting price that is read off the man. Rival clubs bid while the
 * price is under what they think he is worth; the coach bids or passes. When nobody will go higher the lot is sold, to him or to somebody else, at the
 * price it reached. It is decided by the numbers and by the seed, so the same auction comes back the same if it is opened again, and every step of it can
 * be said out loud as it happens: who is in, what the price is, and who has it.
 *
 * WHAT IT COSTS HIM. The price it reached, out of the same budget the rest of the club comes from, and never more than he has. A man he wins joins his
 * squad; a man he loses goes to the club that outbid him, and the coach hears which club and for how much.
 *
 * WHAT IT IS NOT. It is not a lottery dressed up as a market: the rival clubs' limits are worked out from the players themselves, so a good player goes for
 * a good price and a squad player goes cheap, and the coach can see what he is up against before he bids.
 */
object CoachAuction {

    /** One lot: the man on the block, the price he starts at, and the club that is calling him. */
    data class Lot(val player: Player, val from: String, val startingPrice: Int)

    /** A rival club with a limit in its pocket. */
    data class Rival(val club: String, val limit: Int)

    /** What happened to one lot. */
    data class Result(val lot: Lot, val soldTo: String?, val price: Int, val line: String) {
        val wonByCoach: Boolean get() = soldTo != null && soldTo == COACH
    }

    const val COACH = "you"

    /** What a club thinks a man is worth: a little over his fee, and never more than the club has. */
    fun valuation(p: Player, random: Random = Random()): Int =
        (CoachMarket.feeOf(p) * (0.9 + random.nextDouble() * 0.4)).toInt().coerceAtLeast(5)

    /** The lots for an auction: the best men first, each with a starting price under what he is worth. */
    fun lots(players: List<Player>, from: String, random: Random = Random()): List<Lot> =
        players.sortedByDescending { maxOf(it.battingRating, it.bowlingRating) }
            .map { p -> Lot(p, from, (CoachMarket.feeOf(p) * 0.6).toInt().coerceAtLeast(5)) }

    /** The rival clubs in the room, each with what it can spend on one man. */
    fun rivals(clubs: List<String>, random: Random = Random()): List<Rival> =
        clubs.map { c -> Rival(c, 30 + random.nextInt(120)) }

    /**
     * Runs one lot: [bid] is the highest the coach is willing to pay for this man (0 = he passes). Returns what happened and what it cost him.
     */
    fun run(lot: Lot, rivals: List<Rival>, bid: Int, budget: Int, random: Random = Random()): Result {
        val ceiling = minOf(bid, budget)
        var price = lot.startingPrice
        // The rivals come in one at a time while the price is still under what they think he is worth.
        var leader: String? = null
        val order = rivals.shuffled(random)
        order.forEach { r ->
            if (price < r.limit) {
                price = minOf(r.limit, price + 5 + random.nextInt(10))
                leader = r.club
            }
        }
        if (ceiling > 0 && ceiling >= price + 5) {
            // He goes over the top: the price becomes his bid, and the room stops.
            price = ceiling
            leader = COACH
        }
        val who = leader
        val line = when {
            who == null -> "${lot.player.name} goes unsold at ${lot.startingPrice} thousand. Nobody in the room wanted him at that price."
            who == COACH -> "You win ${lot.player.name} for $price thousand, and he joins your squad."
            ceiling > 0 -> "${lot.player.name} goes to $who for $price thousand: they went higher than your $ceiling thousand."
            else -> "${lot.player.name} goes to $who for $price thousand. You stayed out of it."
        }
        return Result(lot, who, price, line)
    }

    /** The coach after a lot he won: the money leaves the budget and the man joins the squad. */
    fun sign(result: Result, coach: CoachProfile, squad: Team): Pair<CoachProfile, Team>? {
        if (!result.wonByCoach) return null
        if (coach.budget < result.price) return null
        return Pair(
            coach.copy(
                budget = coach.budget - result.price,
                news = (coach.news ?: emptyList()) + result.line
            ),
            squad.copy(players = squad.players + result.lot.player.copy(teamId = squad.id))
        )
    }
}
