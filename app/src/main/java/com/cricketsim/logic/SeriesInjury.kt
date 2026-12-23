package com.cricketsim.logic

import kotlin.random.Random

/**
 * Patch 615: the one injury roll a series match gets.
 *
 * Same rule as a career match, narrowed to what a series has: one roll per match, three in a hundred, and a man taken from
 * the eleven that will actually walk out - the first half of the innings is when it happens, the same front-half draw the
 * career uses. Only his own side is rolled for; the opposition is left alone, because hurting them would need a selection
 * and a replacement rule for teams the player never sees.
 */
object SeriesInjury {

    /** Three in a hundred a match, the same base the career settled on in patch 610. */
    const val BASE_CHANCE = 0.03

    /** A first-class match is worth more overs of exposure, so the chance is scaled the way the career scales it. */
    private fun chanceFor(state: TournamentState, stage: String): Double {
        val long = DomesticFc.isFirstClass(state.tournamentId) ||
            (TournamentRules.rulesFor(state.tournamentId, stage)?.testDays ?: 0) > 0
        return BASE_CHANCE * (if (long) 1.8 else 1.0)
    }

    /**
     * Patch 616: the answer depends on the series and the fixture and on nothing else - not on the tournament's running
     * generator - so a fixture watched on screen and the same fixture simulated name the same man and the same injury. The
     * seed is the tournament's own creation stamp, which differs every time a competition starts, plus the fixture: the
     * fixture id alone would not do, because the first unplayed fixture of a competition is id zero in every competition and
     * would give one fixed draw for every series anyone ever plays.
     */
    fun rollFor(state: TournamentState, fixture: TournamentFixture): CareerMatchInjury.Rolled? {
        val squad = state.teams.find { it.id == state.userTeamId } ?: return null
        val fit = SeriesAvailability.available(squad, state).players
        if (fit.isEmpty()) return null
        val random = Random(("series:" + state.createdAt + ":" + state.tournamentId + ":" + fixture.id).hashCode().toLong())
        if (random.nextDouble() >= chanceFor(state, fixture.stage)) return null
        val man = fit[random.nextInt(fit.size)]
        val overs = if (DomesticFc.isFirstClass(state.tournamentId) ||
            (TournamentRules.rulesFor(state.tournamentId, fixture.stage)?.testDays ?: 0) > 0) 90 else 20
        return CareerMatchInjury.Rolled(CareerHealth.injuryFor(random), man.id, 1 + random.nextInt(maxOf(1, overs / 2)))
    }
}
