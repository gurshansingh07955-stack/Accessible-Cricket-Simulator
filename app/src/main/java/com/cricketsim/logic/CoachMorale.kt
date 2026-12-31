package com.cricketsim.logic

/**
 * Patch 705: morale - the dressing room, counted from what actually happened, said out loud, and small on the field.
 *
 * WHERE IT COMES FROM. Nothing here is a mood the game invented. Morale moves by one point for a match his side won and one point for a match it lost,
 * and by the word he has with them before a match, and by nothing else. It sits between -10 and 10, and a coach who has won five in a row can feel it in
 * the number.
 *
 * WHAT IT CHANGES ON THE FIELD, with the number said: at 5 or above the side fields one point better than its ratings say; at -5 or below, one point
 * worse. That is the whole of it. One point of fielding across a side tilts a session; it cannot win or lose a match on its own, and the line he hears
 * says exactly what it is worth rather than hinting at more.
 *
 * HOW HE HEARS IT BEFORE IT BITES. The line is on his page, in his words, with the number in it, before any match: "The dressing room is up: morale is 6,
 * and it is worth one point of fielding." He never has to guess what the room is like or what it is doing to his side, and the word he has with them
 * before a match says, before he chooses it, what it will do to the number.
 */
object CoachMorale {

    const val LOW = -10
    const val HIGH = 10

    /** The band at which morale starts to be worth something on the field. */
    const val EDGE_AT = 5

    const val BACK = "back"
    const val HONEST = "honest"
    const val NOTHING = "nothing"

    /** One word he can have with the players before a match, and what it does. */
    data class Talk(val kind: String, val title: String, val line: String)

    val TALKS: List<Talk> = listOf(
        Talk(BACK, "Back them", "Tell them you believe in them. Morale goes up one point, whatever it is now."),
        Talk(HONEST, "Tell them the truth", "Say where the side really is. A room that is down comes up one point; a room that is up stays where it is."),
        Talk(NOTHING, "Say nothing", "Let the week do the talking. Morale does not move.")
    )

    fun title(kind: String): String = TALKS.firstOrNull { it.kind == kind }?.title ?: TALKS.last().title

    /** One match, one point: up for a win, down for a loss, and never past the ends. */
    fun afterMatch(morale: Int, won: Boolean): Int =
        (morale + if (won) 1 else -1).coerceIn(LOW, HIGH)

    /** What morale is worth on the field: one point of fielding at the extremes, and nothing in between. */
    fun effect(morale: Int): Int = when {
        morale >= EDGE_AT -> 1
        morale <= -EDGE_AT -> -1
        else -> 0
    }

    /** The side as it goes out with the room behind it: one point of fielding, or one point less. */
    fun apply(team: Team, morale: Int): Team {
        val e = effect(morale)
        if (e == 0) return team
        return team.copy(
            fieldingRating = (team.fieldingRating + e).coerceIn(10, 99),
            players = team.players.map { it.copy(fieldingRating = (it.fieldingRating + e).coerceIn(10, 99)) }
        )
    }

    /** The room, in one spoken line with the number in it and what it is worth. */
    fun line(morale: Int): String {
        val room = when {
            morale >= EDGE_AT -> "The dressing room is up"
            morale > 0 -> "The dressing room is in good heart"
            morale == 0 -> "The dressing room is steady"
            morale > -EDGE_AT -> "The dressing room is a little flat"
            else -> "The dressing room is down"
        }
        val worth = when (effect(morale)) {
            1 -> "and it is worth one point of fielding."
            -1 -> "and it is costing you one point of fielding."
            else -> "and it is worth nothing on the field yet: it counts from ${EDGE_AT} either way."
        }
        return "$room: morale is $morale, $worth"
    }

    /** The word he has with them: what it will do to the number, said before he chooses it. */
    fun talk(kind: String, morale: Int): Pair<Int, String> = when (kind) {
        BACK -> Pair(
            (morale + 1).coerceIn(LOW, HIGH),
            "You back them in front of the group. Morale goes from $morale to ${(morale + 1).coerceIn(LOW, HIGH)}. ${line((morale + 1).coerceIn(LOW, HIGH))}"
        )
        HONEST -> {
            val after = if (morale < 0) (morale + 1).coerceIn(LOW, HIGH) else morale
            Pair(
                after,
                if (morale < 0) "You tell them the truth about where the side is, and an honest room lifts. Morale goes from $morale to $after. ${line(after)}"
                else "You tell them the truth about where the side is. Morale stays at $after. ${line(after)}"
            )
        }
        else -> Pair(morale, "You say nothing to them this week. Morale stays at $morale. ${line(morale)}")
    }
}
