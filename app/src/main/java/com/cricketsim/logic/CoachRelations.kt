package com.cricketsim.logic

/**
 * Patch 716: relationships - what each of his players thinks of him, moved by what he actually does, and small on the field.
 *
 * HOW IT MOVES. Nothing here is a mood the game invented. A man's trust moves when the coach does something to him: a week of training spent on him
 * (+2), a place in the eleven for a match (+1), a signing (+3), being left out of the eleven (-1), being let go (nothing - he is gone). A match won lifts
 * the whole squad by one. Trust sits between 0 and 100 and starts at 50, which is a man who does not know him yet.
 *
 * WHAT IT CHANGES, with the number said. At 70 or above a man plays one point above his ratings: he is with the coach and it shows. At 30 or below he
 * plays one point under them. Nothing more than one point, in any direction, for any man - eleven men at their best cannot win a match on trust alone,
 * and the page says exactly what each man's trust is worth before the match rather than after it.
 *
 * HOW HE HEARS IT. The squad page says every man's trust and what it is doing to him, and the lines are written the way a coach would say them to himself:
 * "Harjot is with you: 74, and he plays a point above his ratings."
 */
object CoachRelations {

    const val START = 50
    const val HIGH = 70
    const val LOW = 30

    /** What a man is worth on the field: one point either way at the extremes. */
    fun effect(trust: Int): Int = when {
        trust >= HIGH -> 1
        trust <= LOW -> -1
        else -> 0
    }

    fun trustOf(coach: CoachProfile, playerId: String): Int = coach.trust?.get(playerId) ?: START

    /** One man's line: his number and what it is doing. */
    fun line(name: String, trust: Int): String {
        val feeling = when {
            trust >= HIGH -> "$name is with you"
            trust > START -> "$name is on your side"
            trust == START -> "$name does not know you yet"
            trust > LOW -> "$name is a little uneasy"
            else -> "$name has lost faith in you"
        }
        val worth = when (effect(trust)) {
            1 -> "and he plays a point above his ratings."
            -1 -> "and he plays a point under his ratings."
            else -> "and it is worth nothing on the field: that counts from $HIGH up or $LOW down."
        }
        return "$feeling: trust is $trust, $worth"
    }

    /** The squad as it goes out, with every man's trust in it: one point up or down for the men at the extremes. */
    fun apply(team: Team, coach: CoachProfile): Team = team.copy(
        players = team.players.map { p ->
            when (effect(trustOf(coach, p.id))) {
                1 -> p.copy(
                    battingRating = (p.battingRating + 1).coerceAtMost(99),
                    bowlingRating = (p.bowlingRating + 1).coerceAtMost(99),
                    fieldingRating = (p.fieldingRating + 1).coerceAtMost(99)
                )
                -1 -> p.copy(
                    battingRating = (p.battingRating - 1).coerceAtLeast(10),
                    bowlingRating = (p.bowlingRating - 1).coerceAtLeast(10),
                    fieldingRating = (p.fieldingRating - 1).coerceAtLeast(10)
                )
                else -> p
            }
        }
    )

    private fun moved(coach: CoachProfile, playerId: String, by: Int): CoachProfile {
        val now = trustOf(coach, playerId)
        val after = (now + by).coerceIn(0, 100)
        return coach.copy(trust = (coach.trust ?: emptyMap()) + (playerId to after))
    }

    /** A week of work spent on him. */
    fun trained(coach: CoachProfile, playerId: String): CoachProfile = moved(coach, playerId, 2)

    /** He was in the eleven for a match. */
    fun played(coach: CoachProfile, playerIds: List<String>): CoachProfile =
        playerIds.fold(coach) { c, id -> moved(c, id, 1) }

    /** He was left out of the eleven. */
    fun leftOut(coach: CoachProfile, playerIds: List<String>): CoachProfile =
        playerIds.fold(coach) { c, id -> moved(c, id, -1) }

    /** The coach signed him. */
    fun signed(coach: CoachProfile, playerId: String): CoachProfile = moved(coach, playerId, 3)

    /** A match won or lost: the whole squad feels it. */
    fun afterMatch(coach: CoachProfile, squad: Team, won: Boolean): CoachProfile =
        squad.players.fold(coach) { c, p -> moved(c, p.id, if (won) 1 else 0) }

    /** The squad as one spoken paragraph: only the men who are not neutral, because eleven neutral men are not worth saying. */
    fun summary(coach: CoachProfile, team: Team): String {
        val notable = team.players.filter { effect(trustOf(coach, it.id)) != 0 || trustOf(coach, it.id) != START }
        if (notable.isEmpty()) return "Nobody in the squad has a strong feeling about you yet."
        return notable.joinToString(" ") { line(it.name, trustOf(coach, it.id)) }
    }
}
