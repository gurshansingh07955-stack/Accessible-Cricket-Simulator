package com.cricketsim.logic

import java.util.Random

/**
 * Patch 689: the jobs that come to him - a step up, a sideways move to a bigger club, or the door.
 *
 * WHY OFFERS AND NOT A MENU. A coach does not apply for a job in this game: the game's cricket comes to him, and what comes depends on what
 * the board made of his season and what the game's cricket thinks of him. So this is a small, closed list built from three things he can
 * already see - the board's verdict, his reputation, and the level he works at - and nothing else.
 *
 * THE THREE KINDS, and when each is offered:
 *  - A step up: the level above his own (a club coach is offered a state side, a state coach a national one), when the board was delighted
 *    with the season. There is no step above the national side, so a national coach who wins everything is offered a new contract instead.
 *  - A sideways move: another club of the same level, when his reputation is forty or more. A bigger name, the same cricket.
 *  - A way back: when he was sacked, one club at the level below, which is what [CoachProgress.levelAfterSack] already decided. The offer is
 *    a real job rather than a punishment: taking it keeps his record and his reputation.
 *
 * WHAT HE HEARS. Every offer carries one line, in the same words the hub shows, so the choice is made by ear: the level, the side, and why
 * they came for him.
 */
object CoachOffers {

    /** One job on the table: the level, the side, and the line he hears. */
    data class Offer(val level: String, val club: String, val state: String, val line: String)

    /**
     * The offers on the table after a season. At most two, and none when nothing happened: a first season with nothing played, or a season
     * the board simply accepted, brings nobody to the door.
     */
    fun offers(coach: CoachProfile, outcome: CoachProgress.Outcome, random: Random = Random()): List<Offer> {
        val out = ArrayList<Offer>()
        if (outcome.sacked) {
            val level = CoachProgress.levelAfterSack(coach.level)
            val club = otherClub(coach, level, random)
            out.add(Offer(level, club, coach.state, "A way back: $club in ${coach.state} want a coach at ${level.lowercase()} level. They know what happened and they do not care."))
            return out
        }
        if (outcome.promoted) {
            val next = CoachWorld.next(coach.level)
            if (next != null) {
                val side = if (next == CoachWorld.INTERNATIONAL) "${coach.country} national side" else CoachWorld.stateSideName(coach.country, coach.state)
                out.add(Offer(next, side, coach.state, "A step up: $side want you at ${next.lowercase()} level after that season."))
            } else {
                out.add(Offer(coach.level, coach.club, coach.state, "The national board want you to stay on: a new contract, on your terms."))
            }
        }
        // His reputation as the season left it, which is the number the board and the clubs are reacting to.
        if (outcome.reputation >= 40 && out.size < 2) {
            val club = otherClub(coach, coach.level, random)
            out.add(Offer(coach.level, club, coach.state, "A sideways move: $club in ${coach.state} would take you at ${coach.level.lowercase()} level. A bigger name, the same cricket."))
        }
        return out
    }

    /** A club of his state that is not the one he already coaches. */
    fun otherClub(coach: CoachProfile, level: String, random: Random = Random()): String {
        val clubs = CoachWorld.clubs(coach.country, coach.state).filter { it != coach.club }
        if (clubs.isEmpty()) return coach.club
        return clubs[random.nextInt(clubs.size)]
    }

    /** The coach after he takes an offer: the new level and side, the same record, and a season to start again. */
    fun accept(coach: CoachProfile, offer: Offer): CoachProfile = coach.copy(
        level = offer.level,
        club = offer.club,
        state = offer.state,
        season = coach.seasonNumber + 1,
        honours = (coach.honours ?: emptyList()) + "Took the job at ${offer.club} (${offer.level.lowercase()} level).",
        xi = null,
        captainId = null
    )

    /** The coach after he turns every offer down: he stays where he is, and the season still turns over. */
    fun decline(coach: CoachProfile): CoachProfile = coach.copy(
        season = coach.seasonNumber + 1,
        honours = (coach.honours ?: emptyList()) + "Turned every offer down and stayed at ${coach.club}."
    )
}
