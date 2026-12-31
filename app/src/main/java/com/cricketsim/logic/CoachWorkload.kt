package com.cricketsim.logic

/**
 * Patch 710: the workload book - who has been asked to do how much, counted from the season's own figures.
 *
 * WHAT IT COUNTS. Every bowler's balls in the competition, and every man's matches, straight out of the season's stats. Nothing is estimated: if a man
 * has bowled, the book has his balls; if he has not, the book says so.
 *
 * WHAT IT IS FOR. A coach who cannot see the load picks the same three bowlers until one of them breaks down. The book names the heaviest load in the
 * side, the men carrying more than their share, and the men who have not been used at all - which is the other half of the same problem. It changes
 * nothing by itself: the eleven is his, and the book is there so the choice is his with his eyes open rather than his eyes shut.
 *
 * WHY NO AUTOMATIC PENALTY. A tired bowler is a real thing, and the honest way to show it in this game is to tell the coach the numbers and let him rest
 * the man, not to quietly knock a rating down where he cannot see it. If a penalty ever comes, it will come after the book says so in plain words.
 */
object CoachWorkload {

    /** One man's load in this competition. */
    data class Load(val playerId: String, val name: String, val matches: Int, val balls: Int) {
        /** One spoken line. */
        fun line(): String = when {
            matches == 0 -> "$name has not played in this competition yet."
            balls == 0 -> "$name has played $matches and has not bowled a ball."
            else -> "$name has played $matches and bowled $balls balls."
        }
    }

    /** Everyone in his side who has played, heaviest load first. */
    fun book(state: TournamentState): List<Load> {
        val mine = state.playerStats.values.filter { it.teamId == state.userTeamId && it.matches > 0 }
        return mine
            .map { Load(it.playerId, it.name, it.matches, it.ballsBowled) }
            .sortedWith(compareByDescending<Load> { it.balls }.thenByDescending { it.matches })
    }

    /** The sentences the book says: the heaviest load, anyone carrying more than their share, and who has not been used. */
    fun report(state: TournamentState): List<String> {
        val all = book(state)
        if (all.isEmpty()) return listOf("Nobody has played in this competition yet, so there is no load to count.")
        val out = ArrayList<String>()
        val bowlers = all.filter { it.balls > 0 }
        if (bowlers.isEmpty()) {
            out.add("Nobody in your side has bowled a ball in this competition yet.")
        } else {
            val heaviest = bowlers.first()
            out.add("The heaviest load is ${heaviest.name}: ${heaviest.balls} balls in ${heaviest.matches} matches.")
            // More than one and a half times the average of the men who bowl: carrying more than their share.
            val average = bowlers.sumOf { it.balls } / bowlers.size
            val carrying = bowlers.filter { it.balls * 2 > average * 3 && it.playerId != heaviest.playerId }
            if (carrying.isNotEmpty()) {
                out.add(carrying.joinToString(", ") { it.name } + (if (carrying.size == 1) " is also carrying more than his share." else " are also carrying more than their share."))
            }
            val rested = all.filter { it.balls == 0 }
            if (rested.isNotEmpty()) {
                out.add(rested.joinToString(", ") { it.name } + (if (rested.size == 1) " has not bowled at all this competition." else " have not bowled at all this competition."))
            }
        }
        return out
    }
}
