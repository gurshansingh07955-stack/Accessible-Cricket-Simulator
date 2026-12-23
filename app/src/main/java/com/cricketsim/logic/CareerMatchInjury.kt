package com.cricketsim.logic

import kotlin.random.Random

/**
 * Patch 612: the injury a career fixture is played with, decided in one place.
 *
 * The season rolls it before a simulated match and the career hub rolls it before a match he plays on screen. Both go
 * through here, from a generator seeded by the fixture itself, so the same fixture gives the same injury however it is
 * played - watching a match and simulating it can never disagree about whether he was hurt in it.
 *
 * Nothing is rolled for a match he is not picked for, and nothing is rolled twice: the answer is a function of the
 * fixture, the season and his career, and nothing else.
 */
object CareerMatchInjury {

    /** The injury this fixture is played with, the man it belongs to and the over he pulls up at; null if none. */
    class Rolled(val injury: CareerHealth.Injury, val playerId: String, val over: Int)

    fun forFixture(career: CareerProfile, state: TournamentState, fixture: TournamentFixture): Rolled? {
        val playerId = CareerSeason.playerIdIn(state, career) ?: return null
        if (!CareerSelection.forState(career, state).selected) return null
        val format = CareerInternational.formatKeyOf(state)
        val random = Random(("career:" + career.id + ":" + career.season + ":" + state.tournamentId + ":" + fixture.id).hashCode().toLong())
        val injury = CareerHealth.rollWithGear(
            career, random, format, CareerShop.matchLevel(career, CareerLeagues.isLeague(state))
        ).injury ?: return null
        val inningsOvers = when (format) {
            "test" -> 90
            "odi" -> 50
            else -> 20
        }
        return Rolled(injury, playerId, 1 + random.nextInt(maxOf(1, inningsOvers / 2)))
    }
}

/**
 * Patch 613: carries the fixture's injury from the career hub to the match screen.
 *
 * The hub decides it once, with CareerMatchInjury.forFixture, and leaves it here; the match screen takes it when it builds
 * the state, the same way the weather for a match is handed over (MatchWeatherCache). Taking it clears it, so a second
 * match can never inherit the first one's injury, and a match he is not picked for leaves nothing behind.
 */
object CareerMatchInjuryCache {

    private var rolled: CareerMatchInjury.Rolled? = null

    /** Set by the career hub for the fixture it is opening; null when that fixture has no injury, so nothing stale survives. */
    fun put(value: CareerMatchInjury.Rolled?) {
        rolled = value
    }

    /** The state with this fixture's injury on it. Only a career match asks (careerPlayerId is set), and the hub puts a value for every one. */
    fun applyTo(state: MatchState): MatchState {
        // Patch 617: taking it clears it. That is what this object has said it does since patch 613, and now it does: a value
        // can be consumed once, so it cannot outlive the match it belongs to, and a match that never put one can never be
        // handed one - a challenge or a quick match opened after a career or series match included.
        // Patch 622: a screen that opens a match must write here inside the same remember that decides the value. Writing it
        // on every recomposition arms it again after the match has taken it, which is the bug patch 617 closed.
        val value = rolled ?: return state
        rolled = null
        return state.copy(
            matchInjury = value.injury.name,
            matchInjuryMatches = value.injury.matches,
            matchInjuryOver = value.over,
            matchInjuryPlayerId = value.playerId
        )
    }
}
