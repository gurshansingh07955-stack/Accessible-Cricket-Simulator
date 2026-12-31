package com.cricketsim.logic

/**
 * Patch 699: the nets - the session before a match, and the small edge it gives.
 *
 * WHAT A SESSION IS. Before a match the coach can take his side to the nets for one session, and the session is about one thing: the batting against the
 * new ball, the bowling at a target, or the fielding. Every man in the side he takes is one point sharper in that part of the game for that match, and
 * the point goes when the match is over. It is never written into the squad: the squad page keeps the ratings the season has, so a good week of nets
 * cannot quietly turn into a better squad.
 *
 * THE FOURTH SESSION IS NOT A DRILL. Studying the opposition gives no rating at all. It tells him the truth about the side he is about to play - who
 * their danger is with the bat, who their man is with the ball, and how good they actually are - which is worth having and costs nothing, and it says
 * plainly that nothing in his own side has changed.
 *
 * WHY ONE POINT. A match is decided by hundreds of balls and by the eleven players on each side. One point across a side is a real but small thing: it
 * tilts a session, it does not settle a match. That is the size it is on purpose, and the line he hears says so rather than promising more.
 */
object CoachNets {

    const val BATTING = "batting"
    const val BOWLING = "bowling"
    const val FIELDING = "fielding"
    const val STUDY = "study"

    /** How much a session is worth: one point, in one part of the game, for one match. */
    const val EDGE = 1

    /** What a session did: the side he takes to the match, and the line he hears before he takes it. */
    data class Session(val kind: String, val team: Team, val line: String) {
        /** True when the session changed nothing in his own side (studying the opposition). */
        val informationOnly: Boolean get() = kind == STUDY
    }

    fun label(kind: String): String = when (kind) {
        BATTING -> "Batting against the new ball"
        BOWLING -> "Bowling at a target"
        FIELDING -> "Fielding drills"
        else -> "Studying the opposition"
    }

    private fun raise(rating: Int): Int = (rating + EDGE).coerceAtMost(99)

    /** One session, with the side as it goes into the match. */
    fun session(kind: String, team: Team, opponent: Team): Session = when (kind) {
        BATTING -> Session(
            kind,
            team.copy(
                battingRating = raise(team.battingRating),
                players = team.players.map { it.copy(battingRating = raise(it.battingRating)) }
            ),
            "The nets: a session against the new ball. Every man in your side is one point better with the bat for this match, and the point goes when it is over."
        )
        BOWLING -> Session(
            kind,
            team.copy(
                bowlingRating = raise(team.bowlingRating),
                players = team.players.map { it.copy(bowlingRating = raise(it.bowlingRating)) }
            ),
            "The nets: a session at a target. Every man in your side is one point better with the ball for this match, and the point goes when it is over."
        )
        FIELDING -> Session(
            kind,
            team.copy(
                fieldingRating = raise(team.fieldingRating),
                players = team.players.map { it.copy(fieldingRating = raise(it.fieldingRating)) }
            ),
            "The nets: fielding drills. Every man in your side is one point better in the field for this match, and the point goes when it is over."
        )
        else -> Session(kind, team, study(opponent))
    }

    /** What the video shows: their danger with the bat, their man with the ball, and the plain truth that nothing in his own side has changed. */
    fun study(opponent: Team): String {
        val bat = opponent.players.maxByOrNull { it.battingRating }
        val ball = opponent.players.maxByOrNull { it.bowlingRating }
        val who = if (bat == null || ball == null) {
            "There is nothing on them to watch yet."
        } else if (bat.id == ball.id) {
            "${bat.name} is the man to plan for: he is their best with the bat, at ${bat.battingRating}, and their best with the ball, at ${ball.bowlingRating}."
        } else {
            "Their danger with the bat is ${bat.name}, at ${bat.battingRating}. Their man with the ball is ${ball.name}, at ${ball.bowlingRating}."
        }
        return "You study ${opponent.name} instead of training. $who Nothing in your own side has changed."
    }
}
