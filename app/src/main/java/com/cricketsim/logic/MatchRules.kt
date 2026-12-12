package com.cricketsim.logic

/**
 * The rules a custom tournament (or a game tournament given another format) plays its matches by. A match carries
 * them in [MatchState.rules]; a null means "the format's own rules".
 *
 * @param overs overs a side
 * @param restrictionBalls balls at the start of each innings with the fielding restriction (0 = none)
 * @param fieldersOutside the most fielders allowed outside the circle during that restriction
 * @param drsReviews reviews per innings: 0 = DRS off, 1 to 4, or [CustomTournamentDef.UNLIMITED_REVIEWS]
 * @param rainEnabled whether rain can interrupt a match
 * @param maxOversPerBowler the most overs one bowler may bowl
 */
data class MatchRules(
    val overs: Int,
    val restrictionBalls: Int,
    val fieldersOutside: Int,
    val drsReviews: Int,
    val rainEnabled: Boolean,
    val maxOversPerBowler: Int,
    /** True = a tied match is not settled by a Super Over (the result is a tie). */
    val noSuperOver: Boolean = false,
    /** 0 = not a Test; 4 or 5 = the days of a first-class match (logic/TestMatch.kt). */
    val testDays: Int = 0,
    /** Multi-day custom formats: overs bowled in a day (90 in a Test). Only read when a match starts. */
    val oversPerDay: Int = 90,
    /** 2 = one innings each, 4 = two each (a Test). */
    val testInnings: Int = 4,
    val declarations: Boolean = true,
    val followOn: Boolean = true,
    /** Runs of first-innings lead that allow the follow-on (0 = the Test's 200, or 150 in a four-day match). */
    val followOnLead: Int = 0,
    val newBall: Boolean = true,
    val newBallOvers: Int = 80
)

/**
 * Which rules a tournament plays by: looked up by tournament id, so the same answer is used when the player's
 * match is played, when the others are simulated, and for net run rate.
 *
 *  - A custom tournament (id "ctour_...") plays its chosen format with its own DRS and rain settings.
 *  - A game tournament the player gave another format in Edit Tournament plays that format.
 *  - Anything else has no rules object: the game's own format rules apply exactly as before.
 */
object TournamentRules {
    const val CUSTOM_PREFIX = "ctour_"

    fun isCustom(id: String?): Boolean = id != null && id.startsWith(CUSTOM_PREFIX)

    /** League and group matches may end tied; everything after them (semi-finals, qualifiers, the Final...) must be settled. */
    fun isLeagueStage(stage: String?): Boolean = stage == CplData.LEAGUE || (stage != null && stage.startsWith("Group "))

    private fun builtIn(key: String): MatchFormat? = when (key) {
        "T20" -> MatchFormat.T20
        "ODI" -> MatchFormat.ODI
        "T10" -> MatchFormat.T10
        "FIVE_OVERS" -> MatchFormat.FIVE_OVERS
        "ONE_OVER" -> MatchFormat.ONE_OVER
        else -> null
    }

    /** The game format whose built-in constants (powerplay timing, caught-and-bowled odds...) suit this many overs best. */
    fun baseFormatForOvers(overs: Int): MatchFormat = when {
        overs >= 40 -> MatchFormat.ODI
        overs >= 15 -> MatchFormat.T20
        overs >= 8 -> MatchFormat.T10
        overs >= 3 -> MatchFormat.FIVE_OVERS
        else -> MatchFormat.ONE_OVER
    }

    /** The rules of a format key ("T20", "ODI"... or "custom:<id>"), with DRS on at its usual number of reviews and rain on. */
    fun rulesForFormat(key: String): MatchRules? {
        // A Test of a series: five days (logic/TestMatch.kt), with the Test's three reviews, as a Test has them anywhere
        // else. Patch 324: this returned rulesForDays(5) as it stands, whose nought reviews switched DRS off for every
        // Test played in a series, so no appeal in one of them could be reviewed.
        if (key == SeriesRules.TEST_KEY) return TestMatch.rulesForDays(5).copy(drsReviews = DrsSystem.reviewsPerInnings(MatchFormat.TEST))
        val format = builtIn(key)
        if (format != null) {
            return MatchRules(
                overs = MatchEngine.getFormatOvers(format),
                restrictionBalls = FieldingSystem.powerplayBalls(format),
                fieldersOutside = FieldingSystem.MAX_DEEP_FIELDERS_POWERPLAY,
                drsReviews = DrsSystem.reviewsPerInnings(format),
                rainEnabled = true,
                maxOversPerBowler = MatchStateMachine.getMaxOversPerBowler(format)
            )
        }
        if (key.startsWith("custom:")) {
            val id = key.removePrefix("custom:")
            val cf = Customisation.customFormats().find { it.id == id } ?: return null
            // A format of two to five days plays like a Test (logic/TestMatch.kt) with the player's own days, overs, innings and rules.
            if (cf.isMultiDay) {
                return MatchRules(
                    overs = cf.days * cf.overs, restrictionBalls = if (cf.restrictionsEnabled) cf.restrictionOvers * 6 else 0,
                    fieldersOutside = if (cf.restrictionsEnabled) cf.fieldersOutside else 5,
                    drsReviews = DrsSystem.reviewsPerInnings(MatchFormat.TEST), rainEnabled = true, maxOversPerBowler = 999,
                    noSuperOver = true, testDays = cf.days, oversPerDay = cf.overs, testInnings = cf.testInnings,
                    declarations = cf.declarations, followOn = cf.followOnEnabled && cf.testInnings == 4,
                    followOnLead = if (cf.followOnEnabled) cf.followOnLead else 0, newBall = cf.newBallEnabled, newBallOvers = cf.newBallOvers
                )
            }
            return MatchRules(
                overs = cf.overs,
                restrictionBalls = if (cf.restrictionsEnabled) cf.restrictionOvers * 6 else 0,
                fieldersOutside = cf.fieldersOutside,
                drsReviews = DrsSystem.reviewsPerInnings(baseFormatForOvers(cf.overs)),
                rainEnabled = true,
                maxOversPerBowler = cf.maxOversPerBowler
            )
        }
        return null
    }

    fun rulesFor(tournamentId: String?, stage: String? = null): MatchRules? {
        if (tournamentId == null) return null
        // A career's competitions (My Player): the T20, 50-over and 3-day club leagues.
        if (tournamentId.startsWith("career_")) return CareerSeason.rulesFor(tournamentId)
        // A career's international series (My Player, part eight): T20, one-day and Test series.
        if (tournamentId.startsWith(CareerInternational.PREFIX) || tournamentId.startsWith(CareerInternational.WC_PREFIX)) return CareerInternational.rulesFor(tournamentId)
        // The Ranji Trophy: first-class matches (four days, five in the knockouts), no DRS, no rain.
        DomesticFc.rulesFor(tournamentId, stage)?.let { return it }
        // The Syed Mushtaq Ali Trophy (20 overs) and the Vijay Hazare Trophy (50 overs): no DRS, no rain.
        DomesticWhiteBall.rulesFor(tournamentId, stage)?.let { return it }
        // English county cricket: the One-Day Cup (50 overs) and the Vitality Blast (20 overs).
        CountyCricket.rulesFor(tournamentId, stage)?.let { return it }
        // Australia: the One-Day Cup (50 overs). The Sheffield Shield gets its four and five days from DomesticFc above.
        AusDomestic.rulesFor(tournamentId, stage)?.let { return it }
        // South Africa: the Pro50 Cup and the Pro20 Cup. The 4-Day Series gets its days from DomesticFc above.
        SaDomestic.rulesFor(tournamentId, stage)?.let { return it }
        // New Zealand: the Ford Trophy and the Super Smash. The Plunket Shield gets its four days from DomesticFc above.
        NzDomestic.rulesFor(tournamentId, stage)?.let { return it }
        // West Indies: the Super50 Cup. The Championship gets its four days from DomesticFc above.
        WiDomestic.rulesFor(tournamentId, stage)?.let { return it }
        if (isCustom(tournamentId)) {
            val def = Customisation.customTournaments().find { it.id == tournamentId } ?: return null
            // A series: the rules of the format of this stage (a series can play several formats).
            def.series?.let { return SeriesPlay.rulesFor(it, stage) }
            val base = rulesForFormat(def.formatKey) ?: return null
            return base.copy(
                drsReviews = if (def.drsEnabled) def.drsReviews else 0,
                rainEnabled = def.rainEnabled,
                noSuperOver = base.testDays > 0 || (def.noSuperOver && isLeagueStage(stage))
            )
        }
        val key = Customisation.tournamentEdit(tournamentId)?.formatKey ?: return null
        return rulesForFormat(key)
    }

    /** The game format to play the tournament as (null = the tournament's own format, unchanged). */
    fun baseFormatFor(tournamentId: String?, stage: String? = null): MatchFormat? = rulesFor(tournamentId, stage)?.let { if (it.testDays > 0) MatchFormat.TEST else baseFormatForOvers(it.overs) }

    /** Balls in a full innings, for net run rate (null = unchanged). */
    fun ballsFor(tournamentId: String?, stage: String? = null): Int? = rulesFor(tournamentId, stage)?.let { it.overs * 6 }
}
