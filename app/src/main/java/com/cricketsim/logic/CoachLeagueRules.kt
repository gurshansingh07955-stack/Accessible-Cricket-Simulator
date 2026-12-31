package com.cricketsim.logic

/**
 * Patch 717: the league's own rules - retentions before the auction, and the right to match a man you let go.
 *
 * RETENTIONS. Before the auction a club may keep up to three of its own players rather than lose them to the room. Keeping one costs his fee plus a fifth,
 * because a club that keeps a man pays for the privilege. He picks which three, if any, and the money leaves the budget when he does.
 *
 * THE RIGHT TO MATCH. If a man he has retained goes to the auction anyway - because he did not keep him, or because the league put him in - and another
 * club wins him, the club that had him first may match the winning price and take him back. Matching means matching: he pays exactly what the room paid,
 * out of the same budget, and the other club is told no. He is only offered it when he can actually afford it, and the page says the price before he
 * decides.
 *
 * WHAT IS NOT HERE. No hidden rule and no second currency: every price in this file is the same money as the market and the auction, and every limit is
 * said out loud before he spends it.
 */
object CoachLeagueRules {

    /** How many of his own men he may keep before an auction. */
    const val MAX_RETENTIONS = 3

    /** The premium a club pays to keep its own man, in per cent of his fee. */
    const val RETENTION_PREMIUM = 20

    /** What it costs to keep this man. */
    fun retentionPrice(p: Player): Int = CoachMarket.feeOf(p) + CoachMarket.feeOf(p) * RETENTION_PREMIUM / 100

    /** Why he cannot keep this man, or null when he can. */
    fun retainProblem(coach: CoachProfile, retained: List<String>, p: Player): String? = when {
        retained.size >= MAX_RETENTIONS -> "You can keep $MAX_RETENTIONS players before an auction, and you have kept $MAX_RETENTIONS."
        p.id in retained -> "You have already kept him."
        coach.budget < retentionPrice(p) -> "Keeping him costs ${retentionPrice(p)} and you have ${coach.budget}, so you cannot keep him."
        else -> null
    }

    /** Keeps him: the premium comes out of the budget and he is on the retained list. Null when it is not allowed. */
    fun retain(coach: CoachProfile, retained: List<String>, p: Player): Pair<CoachProfile, List<String>>? {
        if (retainProblem(coach, retained, p) != null) return null
        val price = retentionPrice(p)
        return Pair(
            coach.copy(
                budget = coach.budget - price,
                news = (coach.news ?: emptyList()) + "You kept ${p.name} for $price thousand, ${RETENTION_PREMIUM} per cent over his fee."
            ),
            retained + p.id
        )
    }

    /** Why he cannot match the winning price, or null when he can. */
    fun matchProblem(coach: CoachProfile, finalPrice: Int): String? = when {
        coach.budget < finalPrice -> "Matching means $finalPrice and you have ${coach.budget}, so you cannot match it."
        else -> null
    }

    /** The line he hears before he decides whether to match: the price, and what it would leave him. */
    fun matchLine(p: Player, finalPrice: Int, budget: Int): String =
        "${p.name} went for $finalPrice thousand. You had him first, so you may match it: that is $finalPrice thousand out of your $budget thousand, leaving ${budget - finalPrice} thousand. " +
            "If you do not match him, he goes."

    /** Matches the price: he pays exactly what the room paid and the man comes back. Null when it is not allowed. */
    fun match(coach: CoachProfile, squad: Team, p: Player, finalPrice: Int): Pair<CoachProfile, Team>? {
        if (matchProblem(coach, finalPrice) != null) return null
        return Pair(
            coach.copy(
                budget = coach.budget - finalPrice,
                news = (coach.news ?: emptyList()) + "You matched $finalPrice thousand and ${p.name} stays with you."
            ),
            squad.copy(players = squad.players + p.copy(teamId = squad.id))
        )
    }
}
