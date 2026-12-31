package com.cricketsim.logic

/**
 * Patch 680: the coach's aggression - four levels, one lever, and the per-player override.
 *
 * THE ONE LEVER. The AI's four decision points already take a situational bias from -1 (contain) to +1 (press): the batting decision, the
 * bowling decision, the field placements and the bowler change. Coach mode does not add a second system beside them; it lets the coach's own
 * call take the place the situation used to have. That is why one dial honestly covers batting, bowling and fielding at once.
 *
 * THE FOUR LEVELS, and what each does to the cricket:
 *  - Defensive (-0.8): defend, rotate, keep it along the ground; full lengths and yorkers; sweepers out and the singles conceded; the attack
 *    rotates and the strike bowler rests.
 *  - Normal (0): the engine's own reading, exactly as it is today.
 *  - Positive (+0.5): look for boundaries in the gaps; good length and back of length with more variations; catchers in; the strike bowler in
 *    shorter bursts.
 *  - All out (+1.0): swing at nearly everything, aerial; short and back of length, around the wicket, more slower balls; an attacking ring with
 *    gaps in the deep; the best bowler comes straight back.
 *
 * COMPOSITION, and why it is not his number alone: for his own side the bias becomes 0.75 x his level + 0.25 x the engine's own reading, so his
 * call dominates but the AI is never absurd at the extremes (last wicket, last ball). With no level set, or at Normal, the number the engine
 * gets is exactly the one it computed for itself, so a career match, a quick match, a tournament and an online match are untouched.
 *
 * THE PER-PLAYER OVERRIDE. The level is stored against a player id and read at the decision: the striker's own level replaces the team's for
 * his balls, the bowler's own for his overs, and a fielder's own for the chances that come to him. A batsman's override ends with his innings, a
 * bowler's with his spell, and the team level lasts until he changes it or the innings ends.
 *
 * FIELDING, HONESTLY. There is one field per side, so a player cannot have his own field shape; the team's level keeps that (the attacking,
 * balanced and containing templates and how many moves the AI makes). What a player CAN own is how hard he goes at the ball, which the engine
 * already understands: a placed fielder's own fieldingRating decides how many aerial chances in his part of the ground become wickets
 * (MatchEngine.applyFieldPlacementToProbabilities). So a player's fielding level moves that man's reach - up to eight rating points for All out,
 * four for Positive, four off for Defensive - and buys that reach with a small risk: a fielder told to go hard at it lets the odd grounded ball
 * past him, which is [groundRisk].
 */
object CoachTactics {

    const val DEFENSIVE = "Defensive"
    const val NORMAL = "Normal"
    const val POSITIVE = "Positive"
    const val ALL_OUT = "All out"

    /** One level: what it is called, the bias it stands for, and the line the coach hears when he picks it. */
    data class Level(val label: String, val bias: Double, val line: String)

    val LEVELS = listOf(
        Level(
            DEFENSIVE, -0.8,
            "Defensive: defend, keep it along the ground and give nothing away. Full lengths and yorkers, sweepers out, the strike bowler rested."
        ),
        Level(
            NORMAL, 0.0,
            "Normal: follow the match. Your players read the situation themselves, exactly as they do when you have said nothing."
        ),
        Level(
            POSITIVE, 0.5,
            "Positive: look for the boundary in the gaps, still mostly along the ground. Catchers in, more variations, the strike bowler in short bursts."
        ),
        Level(
            ALL_OUT, 1.0,
            "All out: go for everything. Aerial shots, short and back of length, an attacking ring with gaps in the deep, the best bowler straight back."
        )
    )

    /** The level with this name, or null for "no level" (and for a name this version does not know). */
    fun find(label: String?): Level? = LEVELS.find { it.label == label }

    /** The bias a level stands for, or null when the coach has set none. */
    fun biasOf(label: String?): Double? = find(label)?.bias

    /**
     * What the engine should be given for the coach's own side: 0.75 of his level and 0.25 of the engine's own reading. With no level set, or
     * at Normal, this is the engine's number untouched - which is what keeps every other kind of match exactly as it was.
     */
    fun compose(level: String?, engineBias: Double): Double {
        val bias = biasOf(level) ?: return engineBias
        // Normal is the level that means "follow the match", so it hands the engine its own number back rather than three quarters of it.
        if (bias == 0.0) return engineBias
        return (0.75 * bias + 0.25 * engineBias).coerceIn(-1.0, 1.0)
    }

    /** The team's level in this match, or null when he has not set one. */
    fun teamLevel(state: MatchState): String? = state.coachAggression

    /** The level the striker is batting at: his own if he has one, otherwise the team's. */
    fun battingLevel(state: MatchState): String? =
        state.coachBattingAggression?.get(state.currentBatsmen.first.id) ?: state.coachAggression

    /** The level the bowler is bowling at: his own if he has one, otherwise the team's. */
    fun bowlingLevel(state: MatchState): String? =
        state.coachBowlingAggression?.get(state.currentBowler.id) ?: state.coachAggression

    /** The level a fielder goes at the ball with: his own if he has one, otherwise the team's. */
    fun fieldingLevel(state: MatchState, playerId: String): String? =
        state.coachFieldAggression?.get(playerId) ?: state.coachAggression

    /** The bias for the batting decision: the coach's, only when it is his side batting in a coach's match. */
    fun battingBiasFor(state: MatchState, engineBias: Double): Double =
        if (state.coachMode && state.battingTeam.id == state.userTeam.id) compose(battingLevel(state), engineBias) else engineBias

    /** The bias for the bowling decision, the bowler change and the field: the coach's, only when it is his side bowling. */
    fun bowlingBiasFor(state: MatchState, engineBias: Double): Double =
        if (state.coachMode && state.bowlingTeam.id == state.userTeam.id) compose(bowlingLevel(state), engineBias) else engineBias

    /** How much a fielder's own level moves his reach, in rating points: All out +8, Positive +4, Defensive -4, anything else 0. */
    fun reachBonus(level: String?): Int = when (level) {
        ALL_OUT -> 8
        POSITIVE -> 4
        DEFENSIVE -> -4
        else -> 0
    }

    /** That fielder's effective rating for a chance that comes to him. Untouched unless this is the coach's side in a coach's match. */
    fun fieldingRatingFor(state: MatchState, playerId: String, base: Int): Int {
        if (!state.coachMode || state.bowlingTeam.id != state.userTeam.id) return base
        val bonus = reachBonus(fieldingLevel(state, playerId))
        return if (bonus == 0) base else (base + bonus).coerceIn(1, 99)
    }

    /**
     * The risk that comes with going hard at the ball, as a fraction added to a boundary and taken off a dot ball for a grounded shot at that
     * fielder: three per cent at Positive, six at All out, nothing otherwise. Small on purpose - it never decides a match on its own.
     */
    fun groundRisk(level: String?): Double = when (level) {
        ALL_OUT -> 0.06
        POSITIVE -> 0.03
        else -> 0.0
    }

    /** The risk for one fielder in this match, or 0 when it is not the coach's side. */
    fun groundRiskFor(state: MatchState, playerId: String): Double {
        if (!state.coachMode || state.bowlingTeam.id != state.userTeam.id) return 0.0
        return groundRisk(fieldingLevel(state, playerId))
    }

    /** One spoken line for the level in force, for the page that shows it. */
    fun describe(state: MatchState): String {
        val team = find(state.coachAggression) ?: find(NORMAL)!!
        val striker = state.currentBatsmen.first
        val bowler = state.currentBowler
        val strikerOwn = state.coachBattingAggression?.get(striker.id)
        val bowlerOwn = state.coachBowlingAggression?.get(bowler.id)
        val own = buildList {
            if (strikerOwn != null) add("${striker.name} is on ${strikerOwn.lowercase()}.")
            if (bowlerOwn != null) add("${bowler.name} is bowling ${bowlerOwn.lowercase()}.")
        }
        val base = if (state.coachAggression == null) "You have not set an aggression: your players follow the match." else "Your side is on ${team.label.lowercase()}."
        return (listOf(base) + own).joinToString(" ")
    }
}
