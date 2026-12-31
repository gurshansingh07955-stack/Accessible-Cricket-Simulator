package com.cricketsim.logic

/**
 * Patch 709: the field plan for one of their batters.
 *
 * WHAT IT IS, AND WHAT IT IS NOT. A coach picks one man in the opposition and says what his side is going to do about him: go at him, keep it tight to
 * him, or push him back and cut the boundaries. It is a real instruction to eleven men and it is written down for the match. What it is not is a rating:
 * this plan does not move a single point of any player's fielding, and it cannot. The game keeps one field per side and gives a fielder's own reach to
 * that fielder, not to the man facing him, so a plan aimed at a batter cannot honestly change a fielder's numbers. Pretending otherwise would be the
 * thing this mode must never do.
 *
 * WHAT IT DOES. It makes him accountable for a specific man, and it is judged on that man: after the match the game looks at what that batter actually
 * scored and says whether the plan held him. A plan that held him is written down as having worked; one that did not says so. Nothing is won or lost by it.
 */
object CoachFieldPlan {

    const val AT_HIM = "at_him"
    const val TIGHT = "tight"
    const val BACK = "back"

    data class Setting(val kind: String, val title: String, val line: String)

    val SETTINGS: List<Setting> = listOf(
        Setting(AT_HIM, "Go at him", "Catchers in, the field up, and your bowlers attacking his stumps. He will get chances, and so will you."),
        Setting(TIGHT, "Keep it tight to him", "No width, no easy singles, the field saving one. He has to work for every run."),
        Setting(BACK, "Push him back", "Men on the boundary for him and your bowlers keeping it full. He can have his singles; he cannot have the fence.")
    )

    fun title(kind: String): String = SETTINGS.firstOrNull { it.kind == kind }?.title ?: SETTINGS.last().title

    /** Their batters, the ones worth planning for first: by rating, best first. */
    fun targets(opponent: Team): List<Player> = opponent.players.sortedByDescending { it.battingRating }

    /** What the plan was worth after the match: whether it held him, and the line he hears. */
    data class Verdict(val held: Boolean, val line: String)

    /**
     * Judges one plan against what that batter actually did. [runs] is what he scored in the match and [average] what he has been averaging in this
     * competition (null when he has not batted yet, in which case the plan is judged on a plain thirty).
     */
    fun judge(kind: String, playerName: String, runs: Int, average: Int?): Verdict {
        val bar = average ?: 30
        val held = when (kind) {
            AT_HIM -> runs < bar
            TIGHT -> runs <= bar
            else -> runs <= bar + 15
        }
        val what = when (kind) {
            AT_HIM -> "You went at $playerName"
            TIGHT -> "You kept it tight to $playerName"
            else -> "You pushed $playerName back"
        }
        val against = average?.let { "he averages $it in this competition" } ?: "he had not batted in this competition yet"
        return Verdict(
            held,
            "$what and he made $runs, while $against. " +
                (if (held) "The plan held him." else "The plan did not hold him.")
        )
    }
}
