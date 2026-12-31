package com.cricketsim.logic

import kotlin.math.abs

/**
 * Patch 703: the plan for a match, and the verdict on it afterwards.
 *
 * WHAT A PLAN IS. Before a match the coach picks one thing his side is going to try to do: go after the opposition's weakest bowler, dry up their danger
 * man, or keep it simple and hold their shape. The dossier tells him which of the three is worth trying; the plan is his decision and nobody else's.
 *
 * WHAT IT DOES TO THE MATCH: nothing. A plan is not a rating and it is not a bonus - the match is played by the eleven men and the balls they bowl. What
 * the plan does is make him accountable: after the match the game judges the plan against what actually happened, using the competition's own numbers
 * rather than a guess, and says plainly whether it came off.
 *
 * WHAT IT IS WORTH. A plan that comes off is worth one point of the board's confidence and one point of his reputation, both said out loud, because a
 * coach who plans well and is right should be seen to be right. A plan that does not come off costs nothing: it is written down, he hears why, and he
 * goes again next week. It can never decide a match and it can never save a coach the board has decided about.
 */
object CoachPlan {

    const val ATTACK = "attack"
    const val DRY = "dry"
    const val SIMPLE = "simple"

    data class Plan(val kind: String, val title: String, val line: String)

    /** The three plans, each said as what it is rather than as a tactic's name. */
    val PLANS: List<Plan> = listOf(
        Plan(
            ATTACK, "Go after their weakest bowler",
            "Your batsmen take the game to the end the dossier calls their weakest, and look to score off it from the first over."
        ),
        Plan(
            DRY, "Dry up their danger man",
            "Your bowlers and fielders give their danger man nothing: no width, no easy singles, and the field stays up for him."
        ),
        Plan(
            SIMPLE, "Keep it simple and hold your shape",
            "No gambles. Your side plays the percentages, keeps its shape, and makes them beat it."
        )
    )

    fun title(kind: String): String = PLANS.firstOrNull { it.kind == kind }?.title ?: PLANS.last().title

    /** The competition's average innings, from the matches that have actually been played. Null when there are none to count. */
    fun baseline(state: TournamentState): Int? {
        val totals = ArrayList<Int>()
        state.fixtures.forEach { f ->
            val r = f.result ?: return@forEach
            totals.add(r.firstRuns)
            totals.add(r.secondRuns)
        }
        if (totals.isEmpty()) return null
        return totals.sum() / totals.size
    }

    /** What the plan was worth after the match: whether it came off, what it is worth, and the line he hears. */
    data class Verdict(val worked: Boolean, val board: Int, val reputation: Int, val line: String)

    /**
     * Judges one plan against one result. [mine] and [theirs] are the two innings his side and the opposition made, [won] whether his side won, and
     * [baseline] the competition's average innings (null when nothing else has been played).
     */
    fun judge(kind: String, mine: Int, theirs: Int, won: Boolean, baseline: Int?): Verdict {
        val against = baseline?.let { "the competition's average innings is $it" } ?: "nothing else has been played in this competition yet"
        return when (kind) {
            ATTACK -> {
                val worked = mine >= (baseline ?: theirs)
                verdict(
                    worked,
                    "Your plan was to go after their weakest bowler. Your side made $mine, and $against, so " +
                        (if (worked) "the plan came off: the runs came from the end you picked." else "the plan did not come off: the runs did not come.")
                )
            }
            DRY -> {
                val worked = theirs <= (baseline ?: mine)
                verdict(
                    worked,
                    "Your plan was to dry up their danger man. They made $theirs, and $against, so " +
                        (if (worked) "the plan came off: their innings never got away." else "the plan did not come off: their innings got away from you.")
                )
            }
            else -> {
                val margin = abs(mine - theirs)
                val worked = won || margin <= 15
                verdict(
                    worked,
                    "Your plan was to keep it simple and hold your shape. You " + (if (won) "won" else "lost") + " by $margin runs" +
                        (if (worked) ", which is the shape you asked for." else ", and the side came apart: that is not the shape you asked for.")
                )
            }
        }
    }

    private fun verdict(worked: Boolean, line: String): Verdict = if (worked) {
        Verdict(true, 1, 1, "$line The board noticed, and your name is a little stronger for it.")
    } else {
        Verdict(false, 0, 0, "$line Nothing is taken from you for it; the plan is written down and you go again next week.")
    }
}
