package com.cricketsim.logic

import kotlin.random.Random

/**
 * Cricbuzz-style text commentary for one ball (patch 158).
 *
 * The old lines ("FOUR! Beautiful cover drive by ...") ignored what had really happened, so a pull for four could be described as a cover
 * drive. These lines are built from the facts of the ball itself, which [MatchEngine.simulateBall] now stores on the [BallOutcome]:
 *
 *   "Bumrah to Warner, FOUR, 143 km/h, back of a length on off stump. Warner pulls, well timed, over mid-wicket and it races away to the boundary."
 *
 * The first sentence is the delivery (who bowled to whom, the result, the speed, the length and the line, a variation or swing when there is one).
 * The second says what the batter did: the shot he really played, how well it was timed, and where it went (the sector the game itself uses for
 * that shot, on the ground or in the air). Wickets say how the batter tried to play and who took the catch and where.
 *
 * A ball without the stored facts (an older save) gets the old lines back ([generate] returns null); [CRICBUZZ_STYLE] false does the same for all balls.
 */
object BallCommentary {

    const val CRICBUZZ_STYLE = true

    private fun <T> pick(items: List<T>): T = items[Random.nextInt(items.size)]

    // ---- Patch 623: the machinery that stops the log repeating itself ----
    //
    // A bag per pool, the same idea the recorded clips have used since patch 265: every wording is dealt once before any of
    // them comes round again, and a fresh bag never opens on the wording that just played. A second guard sits on top of it,
    // because a body is a combination of facts and the bag only sees one pool: the last eight bodies are remembered, and a
    // body still in that window is redrawn once, then the next shape is used instead.
    private val bags = HashMap<String, MutableList<Int>>()
    private val bagLast = HashMap<String, Int>()
    private val recent = ArrayDeque<String>()

    /** One wording from [pool], dealt from the bag for [key] so it cannot come round before the rest have. */
    private fun deal(key: String, pool: List<String>): String {
        if (pool.isEmpty()) return ""
        if (pool.size == 1) return pool[0]
        val bag = bags.getOrPut(key) { mutableListOf() }
        if (bag.isEmpty()) {
            bag.addAll(pool.indices)
            bag.shuffle()
            val last = bagLast[key]
            if (last != null && bag[0] == last) {
                val swap = 1 + Random.nextInt(bag.size - 1)
                val hold = bag[0]
                bag[0] = bag[swap]
                bag[swap] = hold
            }
        }
        val index = bag.removeAt(0)
        bagLast[key] = index
        return pool[index]
    }

    /**
     * The body for this ball: a wording from [pool] that is not one of the last eight bodies.
     *
     * A redraw costs nothing and only ever matters when a pool is small; when the redraw is still inside the window the
     * first wording is used, because a slightly early repeat is better than no line at all.
     */
    private fun say(key: String, pool: List<String>): String {
        if (pool.isEmpty()) return ""
        val first = deal(key, pool)
        if (pool.size > 1 && recent.contains(first)) {
            val second = deal(key, pool)
            remember(second)
            return second
        }
        remember(first)
        return first
    }

    private fun remember(body: String) {
        recent.addLast(body)
        while (recent.size > 8) recent.removeFirst()
    }

    /** A wording that depends on who did what, chosen from [pool] with [key] so the bags do not mix. */
    private fun <T> sayOf(key: String, pool: List<T>): T = pool[dealIndex(key, pool.size)]

    private fun dealIndex(key: String, size: Int): Int {
        if (size <= 1) return 0
        val bag = bags.getOrPut(key) { mutableListOf() }
        if (bag.isEmpty()) {
            bag.addAll(0 until size)
            bag.shuffle()
            val last = bagLast[key]
            if (last != null && bag[0] == last) {
                val swap = 1 + Random.nextInt(bag.size - 1)
                val hold = bag[0]
                bag[0] = bag[swap]
                bag[swap] = hold
            }
        }
        val index = bag.removeAt(0)
        bagLast[key] = index
        return index
    }

    private fun lengthPhrase(l: DeliveryLength): String = when (l) {
        BowlingLength.BOUNCER -> "a bouncer"
        BowlingLength.SHORT -> "short"
        BowlingLength.BACK_OF_LENGTH -> "back of a length"
        BowlingLength.GOOD_LENGTH -> "a good length"
        BowlingLength.FULL -> "full"
        BowlingLength.HALF_VOLLEY -> "a half-volley"
        BowlingLength.YORKER -> "a yorker"
        MisExecutedLength.FULL_TOSS -> "a full toss"
        MisExecutedLength.LOW_FULL_TOSS -> "a low full toss"
        MisExecutedLength.LONG_HOP -> "a long hop"
        else -> "a good length"
    }

    private fun linePhrase(l: BowlingLine): String = when (l) {
        BowlingLine.OUTSIDE_OFF -> "outside off"
        BowlingLine.OFF_STUMP -> "on off stump"
        BowlingLine.MIDDLE_STUMP -> "on middle stump"
        BowlingLine.LEG_STUMP -> "on leg stump"
        // Patch 610: "down the leg side" is four words wide_2_excited already says, so every ball on that line was
        // repeating a recorded clip. "down leg" is the same fact in two.
        BowlingLine.OUTSIDE_LEG -> "down leg"
    }

    private fun variationName(v: BowlingVariation?): String? = when (v) {
        BowlingVariation.OFF_CUTTER -> "an off-cutter"
        BowlingVariation.LEG_CUTTER -> "a leg-cutter"
        BowlingVariation.SLOWER_BALL -> "a slower ball"
        BowlingVariation.KNUCKLEBALL -> "a knuckleball"
        BowlingVariation.CROSS_SEAM -> "a cross-seam delivery"
        BowlingVariation.DOOSRA -> "a doosra"
        BowlingVariation.TEESRA -> "a teesra"
        BowlingVariation.GOOGLY -> "a googly"
        BowlingVariation.ARM_BALL -> "an arm ball"
        BowlingVariation.FLIPPER -> "a flipper"
        BowlingVariation.CARROM_BALL -> "a carrom ball"
        BowlingVariation.TOP_SPINNER -> "a top-spinner"
        BowlingVariation.SLIDER -> "a slider"
        else -> null
    }

    /** "a slower ball, full on middle stump, swinging in". */
    private fun deliveryText(length: DeliveryLength, line: BowlingLine, variation: BowlingVariation?, swing: SwingType?, spin: Boolean): String {
        val special = variationName(variation)
        // A fast bowler swings the ball; a spinner turns it (patch 163).
        val swingTail = if (spin) {
            when (swing) {
                SwingType.IN_SWING -> ", turning in"
                SwingType.OUT_SWING -> ", turning away"
                else -> ""
            }
        } else {
            when (swing) {
                SwingType.IN_SWING -> ", swinging in"
                SwingType.OUT_SWING -> ", swinging away"
                else -> ""
            }
        }
        return (if (special != null) "$special, " else "") + lengthPhrase(length) + " " + linePhrase(line) + swingTail
    }

    private fun resultWord(o: BallOutcome): String = when {
        o.isWicket -> "OUT"
        // Patch 610: a wide's worth is in extraRuns and nowhere else. The engine books every wide at extraRuns 1, with
        // runs and byes zero, because a ball that is a wide never reaches the byes branch in MatchEngine. Patch 596 read
        // byes and runs here, so every wide came out as plain WIDE and the five-wide Gurshan asked for could not be said.
        // Patch 601 is what makes a wide worth 2, 3 or 5; this is what reads it.
        o.isWide -> if (o.extraRuns > 1) "${o.extraRuns} wides" else "WIDE"
        o.byes > 0 -> if (o.byes == 1) "1 bye" else "${o.byes} byes"
        o.legByes > 0 -> if (o.legByes == 1) "1 leg bye" else "${o.legByes} leg byes"
        o.runs == 6 -> "SIX"
        o.runs == 4 -> "FOUR"
        o.runs == 0 -> "no run"
        o.runs == 1 -> "1 run"
        else -> "${o.runs} runs"
    }

    /** How the shot was timed; nothing is said of an ordinary one. */
    private fun timingWord(t: BowlingQualityTier?): String = when (t) {
        BowlingQualityTier.PERFECT -> "perfectly timed"
        BowlingQualityTier.IDEAL -> "well timed"
        BowlingQualityTier.BAD -> "a little mistimed"
        BowlingQualityTier.VERY_BAD -> "badly mistimed"
        else -> ""
    }

    private fun verbOf(shot: NamedShot): String = when (shot) {
        NamedShot.FORWARD_DEFENSE -> "defends off the front foot"
        NamedShot.BACKWARD_DEFENSE -> "defends off the back foot"
        NamedShot.STRAIGHT_DRIVE, NamedShot.OFF_DRIVE, NamedShot.ON_DRIVE -> "drives"
        NamedShot.COVER_DRIVE -> "cover drives"
        NamedShot.SQUARE_DRIVE -> "drives square"
        NamedShot.SHORT_PUNCH -> "punches"
        NamedShot.CUT_SHOT -> "cuts"
        NamedShot.LATE_CUT -> "late cuts"
        NamedShot.PULL_SHOT -> "pulls"
        NamedShot.HOOK_SHOT -> "hooks"
        NamedShot.LEG_GLANCE_FLICK -> "flicks"
        NamedShot.SWEEP_SHOT -> "sweeps"
        NamedShot.REVERSE_SWEEP -> "reverse sweeps"
        NamedShot.UPPER_CUT -> "upper cuts"
        NamedShot.SCOOP_SHOT -> "scoops"
        NamedShot.HELICOPTER_SHOT -> "plays the helicopter shot"
        NamedShot.SWITCH_HIT -> "switch hits"
        NamedShot.LEAVE -> "leaves"
    }

    /** The fielder's usual spot in a sector, for "the fielder at mid-wicket". */
    private fun spotName(s: FieldingSector): String = when (s) {
        FieldingSector.THIRD_MAN -> "third man"
        FieldingSector.POINT -> "point"
        FieldingSector.COVER -> "cover"
        FieldingSector.MID_OFF -> "mid-off"
        FieldingSector.MID_ON -> "mid-on"
        FieldingSector.MID_WICKET -> "mid-wicket"
        FieldingSector.COW_CORNER -> "cow corner"
        FieldingSector.SQUARE_LEG -> "square leg"
        FieldingSector.FINE_LEG -> "fine leg"
        FieldingSector.SLIP_GULLY -> "gully"
        FieldingSector.LEG_SLIP -> "leg slip"
        FieldingSector.LONG_STOP -> "the keeper"
    }

    /** Where the ball went, on the ground or in the air ("through the covers", "over mid-wicket"). */
    private fun placement(shot: NamedShot, sector: FieldingSector, aerial: Boolean): String {
        if (shot == NamedShot.STRAIGHT_DRIVE) {
            // Patch 628: a straight drive is a mid-on shot, and the part of the ground is what ties the line to this ball. It used
            // to say the bowler's head and nothing else, so the entry could have been written about any six.
            return if (aerial) pick(listOf("over mid-on", "straight back over the bowler's head, over mid-on"))
            else pick(listOf("straight down the ground", "back past the bowler"))
        }
        return if (aerial) {
            when (sector) {
                FieldingSector.THIRD_MAN -> "over third man"
                FieldingSector.POINT -> "over point"
                FieldingSector.COVER -> "over the covers"
                FieldingSector.MID_OFF -> "over mid-off"
                FieldingSector.MID_ON -> "over mid-on"
                FieldingSector.MID_WICKET -> "over mid-wicket"
                FieldingSector.COW_CORNER -> "over cow corner"
                FieldingSector.SQUARE_LEG -> "over square leg"
                FieldingSector.FINE_LEG -> "over fine leg"
                FieldingSector.SLIP_GULLY -> "over the slips"
                FieldingSector.LEG_SLIP -> "over leg slip"
                FieldingSector.LONG_STOP -> "over the keeper"
            }
        } else {
            when (sector) {
                FieldingSector.THIRD_MAN -> pick(listOf("down to third man", "past third man"))
                FieldingSector.POINT -> pick(listOf("past point", "square on the off side"))
                FieldingSector.COVER -> pick(listOf("through the covers", "past cover"))
                FieldingSector.MID_OFF -> pick(listOf("past mid-off", "wide of mid-off"))
                FieldingSector.MID_ON -> pick(listOf("past mid-on", "wide of mid-on"))
                FieldingSector.MID_WICKET -> pick(listOf("through mid-wicket", "wide of mid-wicket"))
                FieldingSector.COW_CORNER -> "towards cow corner"
                FieldingSector.SQUARE_LEG -> pick(listOf("past square leg", "square of the wicket"))
                FieldingSector.FINE_LEG -> pick(listOf("down to fine leg", "fine down leg"))
                FieldingSector.SLIP_GULLY -> "through the slips"
                FieldingSector.LEG_SLIP -> "past leg slip"
                FieldingSector.LONG_STOP -> "past the keeper"
            }
        }
    }

    private val LEG_SIDE = setOf(
        FieldingSector.LEG_SLIP, FieldingSector.SQUARE_LEG, FieldingSector.MID_WICKET,
        FieldingSector.COW_CORNER, FieldingSector.MID_ON, FieldingSector.FINE_LEG
    )

    /** Where an edge went: past the slips or down to third man for an off-side shot, fine or past the keeper for a leg-side one. */
    private fun edgePlace(sector: FieldingSector?, aerial: Boolean): String {
        val legSide = sector != null && sector in LEG_SIDE
        return if (legSide) {
            if (aerial) "over the keeper" else pick(listOf("down to fine leg", "past the keeper"))
        } else {
            if (aerial) "over the slips" else pick(listOf("past the slips", "down to third man", "wide of the slips"))
        }
    }

    private fun runWords(n: Int): String = when (n) {
        1 -> "a single"
        2 -> "two runs"
        3 -> "three runs"
        else -> "$n runs"
    }

    /**
     * The fielder going after the ball and where he stands ("at deep mid-wicket"), as a name and a position. He is picked from the field the bowling side
     * really set, the way manual running picks him ([RunDecisions.buildChance]: a deep fielder in the shot's sector for a ball in the air, an inner one for a ball
     * along the ground, else the nearest sector), so the commentary and the running announcement always name the same man. Keep the two in step.
     */
    /** Who went after the ball (patch 595): his name, where he stands ("at deep mid-wicket") and the part of the ground he is in. */
    class Chaser(val name: String, val position: String, val sector: FieldingSector)

    fun chaserFor(state: MatchState, decision: BattingDecision?): Chaser? {
        if (decision == null) return null
        val keeperId = state.bowlingTeam.wicketkeeperId ?: state.bowlingTeam.players.find { it.role == PlayerRole.WICKETKEEPER }?.id
        val placed = state.fieldPlacements.filter { it.playerId.isNotEmpty() && it.playerId != state.currentBowler.id && it.playerId != keeperId }
        if (placed.isEmpty()) return null
        val direction = BattingSystem.getShotDirection(decision.shot, decision.intent)
        val sector = direction?.sector
        val aerial = direction?.isAerial == true
        val pick = when {
            sector == null -> placed.firstOrNull { it.depth == FieldingDepth.CLOSE }
                ?: placed.minByOrNull { FieldingSystem.sectorGapDegrees(it.sector, FieldingSector.MID_ON) }
            else -> {
                val inSector = placed.filter { it.sector == sector }
                val here = if (aerial) inSector.firstOrNull { it.depth == FieldingDepth.DEEP } ?: inSector.firstOrNull()
                else inSector.firstOrNull { it.depth != FieldingDepth.DEEP } ?: inSector.firstOrNull()
                here ?: placed.minByOrNull { FieldingSystem.sectorGapDegrees(it.sector, sector) }
            }
        } ?: return null
        val name = state.bowlingTeam.players.find { it.id == pick.playerId }?.name ?: return null
        return Chaser(name, "at ${FieldingSystem.getPositionLabel(pick).lowercase()}", pick.sector)
    }

    /**
     * "12.3 " for an entry (patch 594): where the ball sits in the innings, the way Cricbuzz opens a line.
     *
     * Empty when the ball does not know: an older save, a ball built outside a match, or a replayed ball that was never
     * given a place. Nothing downstream has to test for it, so every caller writes exactly what it wrote before.
     */
    fun numberPrefix(o: BallOutcome): String =
        if (o.overNumber != null && o.ballInOver != null) "${o.overNumber}.${o.ballInOver} " else ""

    // ---- Patch 631: the number that makes the line this line (shape E) ----
    //
    // The body of an entry says what happened to one ball. What it could not say is where that ball left the match, which is
    // the thing a real feed has and this one did not: "India 88 for 3" after the ball, "Warner goes for 34 off 51" on the ball
    // that ended him. The facts are built once, where the ball is made, and carried on the ball (logic/BallContext.kt); this
    // only words them.
    //
    // The number is a guest in the line, not its subject. A wicket always says what the man made, because a dismissal's
    // figures are the thing the log was missing. Every other ball says one fact, and only about one ball in five. Nothing is
    // said on a ball whose over entry or milestone entry will carry the same number anyway (MomentEntries, patch 626).

    // The last score a line carried, so two entries in a row do not say the same one. A feed does not repeat it either, and
    // the moment it would land is right after a wicket, when the new batter's first ball is worded: the wicket's own line has
    // just given the score.
    private var lastScoreSaid: String? = null

    private fun contextSentence(o: BallOutcome): String {
        val c = o.ballContext ?: return ""
        if (o.isWicket) {
            val out = c.outName ?: return ""
            val made = if (c.outRuns == 0) "$out goes for a duck." else "$out goes for ${c.outRuns} off ${balls(c.outBalls)}."
            // The last ball of the over is followed by the over's own entry, which says the score: the figures of the man out
            // are the one thing it cannot say, and they are said here either way.
            val score = if (c.overEnds) "" else scoreSentence(c).takeIf { it != lastScoreSaid }.orEmpty()
            if (score.isNotEmpty()) lastScoreSaid = score
            return listOf(made, score).filter { it.isNotEmpty() }.joinToString(" ")
        }
        if (c.overEnds || teamMarkJustReached(c) || standMarkJustReached(c)) return ""
        if (dealIndex("ctx.when", 5) != 0) return ""
        val score = scoreSentence(c)
        val facts = ArrayList<String>(5)
        // Not the same score twice running, and not on the first ball of an over: the over entry above it has just said it.
        if (score != lastScoreSaid && o.ballInOver != 1) facts.add(score)
        if (c.strikerBalls > 0) facts.add("${c.strikerName} ${c.strikerRuns} off ${balls(c.strikerBalls)}.")
        if (c.standRuns >= 20) facts.add("The stand is ${c.standRuns} off ${balls(c.standBalls)}.")
        c.runsNeeded?.let { needed -> c.ballsLeft?.let { left -> facts.add("$needed needed off ${balls(left)}.") } }
        if (c.bowlerWickets >= 2) facts.add("${c.bowlerName} has ${words(c.bowlerWickets)} wickets.")
        if (facts.isEmpty()) return ""
        // Keyed by the size of the pool: this pool is a different size from ball to ball, and a bag of indices built for a
        // bigger one would deal an index this ball does not have.
        val said = facts[dealIndex("ctx.fact.${facts.size}", facts.size)]
        if (said == score) lastScoreSaid = score
        return said
    }

    private fun scoreSentence(c: BallContext): String = "${c.battingTeamName} ${c.scoreRuns} for ${c.scoreWickets}."

    /** The team's fifty or hundred, reached on this ball. MomentEntries' own marks (patch 626): said there, not here. */
    private fun teamMarkJustReached(c: BallContext): Boolean =
        (c.scoreBefore < 50 && c.scoreRuns >= 50) || (c.scoreBefore < 100 && c.scoreRuns >= 100)

    /** A stand's fifty, hundred, hundred and fifty or two hundred, reached on this ball. Also said by MomentEntries. */
    private fun standMarkJustReached(c: BallContext): Boolean =
        listOf(200, 150, 100, 50).any { c.standBefore < it && c.standRuns >= it }

    private fun balls(n: Int): String = if (n == 1) "1 ball" else "$n balls"

    /** A bowler's wickets in words: "has two wickets" reads aloud, where "2-14" does not. */
    private fun words(n: Int): String = when (n) {
        2 -> "two"
        3 -> "three"
        4 -> "four"
        5 -> "five"
        6 -> "six"
        7 -> "seven"
        8 -> "eight"
        9 -> "nine"
        10 -> "ten"
        else -> "$n"
    }

    /** The commentary for one ball, or null when the ball has no stored delivery facts (an older save) or the style is switched off. */
    fun generate(o: BallOutcome, batter: String, bowler: String): String? {
        if (!CRICBUZZ_STYLE) return null
        val length = o.bowlingActualLength ?: return null
        val line = o.bowlingLine ?: return null
        val speed = o.speedKmh?.let { ", $it km/h" } ?: ""
        val delivery = deliveryText(length, line, o.bowlingVariation, o.bowlingSwing, o.bowlerSpin)
        // The bowler bowled to the striker (the batter who is OUT can be the other one, in a run out).
        val header = "$bowler to ${o.strikerName ?: batter}, ${resultWord(o)}$speed, $delivery."
        val words = body(o, batter, bowler, line)
        // Patch 631: the number goes after the ball's own facts, and only when there are facts to put it after: a ball with
        // nothing true to say (an older save) keeps its header alone, as patch 599 left it. Patch 599: no trailing space.
        val context = if (words.isBlank()) "" else contextSentence(o)
        return (numberPrefix(o) + header + " " + words + (if (context.isEmpty()) "" else " $context")).trimEnd()
    }

    private fun body(o: BallOutcome, b: String, bowler: String, line: BowlingLine): String {
        // Patch 596: a wicket comes first, because a stumping can now happen off a wide. The wide used to be answered
        // before the wicket was even looked at, so the ball that took one would have been read out as a plain wide.
        if (o.isWicket) return wicketBody(o, b, bowler)
        if (o.isWide) {
            // Five wides first: it beat the bat, the keeper and everybody else, and went to the rope. The boundary is
            // the bigger fact of the two, so it is not read as "they run four more".
            if (o.extraRuns >= 5) {
                return if (line == BowlingLine.OUTSIDE_LEG) pick(listOf(
                    "Down leg and away, past the keeper and into the boundary. Five wides.",
                    "Down leg, and it reaches the fence. Five wides.",
                )) else pick(listOf(
                    "Well wide of the off stump, and nobody can get to it before the boundary. Five wides."
                ))
            }
            // A wide the keeper cannot get to, and they run. What is left after the penalty is what they ran.
            if (o.extraRuns > 1) {
                val ran = o.extraRuns - 1
                val more = when (ran) { 1 -> "one more"; 2 -> "two more"; else -> "$ran more" }
                return if (line == BowlingLine.OUTSIDE_LEG) pick(listOf(
                    "Down leg, past the keeper's dive, and they run $more.",
                    "Down leg, and it gets past the keeper. They run $more."
                )) else pick(listOf(
                    "Too wide for anyone to get a hand on it, and they run $more."
                ))
            }
            return if (line == BowlingLine.OUTSIDE_LEG) pick(listOf("Down leg, and it is called.", "Too far down leg, and that one is called."))
            else pick(listOf("Wide of the off stump, and the arm goes out.", "Well wide of the off stump, that is called wide."))
        }
        // Patch 598: the ball hit the pad. The entry used to describe the shot and nothing else, while the appeal
        // screen came up over it. It now says the pad and the appeal and stops there: the umpire can give it out even
        // when the game had it as not out (UmpireDecisions' own 6 percent), so no line here may announce a decision.
        // A wicket, a leg bye and a bye are all answered above or below and are not this.
        if (o.padHit && !o.isWicket && o.byes == 0 && o.legByes == 0) {
            return say("pad", listOf(
                "$b is hit on the pad. The fielding side goes up together.",
                "On the pad in front of the stumps, and a loud appeal.",
                "$b misses it and it hits the pad. Everybody goes up.",
                "$b is beaten and it strikes the pad. Up goes the appeal.",
                "Big appeal! $b is hit on the pad and the whole side is asking.",
                "That hits the pad, and the fielding side wants to know."
            ))
        }
        if (o.byes > 0) {
            val w = when (o.byes) { 1 -> "a bye"; 2 -> "two byes"; else -> "three byes" }
            return say("bye", listOf(
                "$b cannot lay a bat on it, and the keeper misses it. They run $w.",
                "Missed by $b and the keeper cannot gather it cleanly: $w.",
                "Through $b and through the keeper. $w.",
                "It goes past the bat and past the gloves, and they run $w."
            ))
        }
        if (o.legByes > 0) {
            val w = when (o.legByes) { 1 -> "a leg bye"; 2 -> "two leg byes"; else -> "three leg byes" }
            return say("legbye", listOf(
                "Off the pad and away, and they run $w.",
                "It strikes $b on the body and runs away: $w.",
                "Off the thigh, and it dribbles away. ${w.replaceFirstChar { it.uppercase() }}.",
                "No bat on that. It comes off the thigh and they take $w."
            ))
        }
        if (o.leftAlone) {
            return say("leave", listOf(
                "$b shoulders arms and lets it go through to the keeper.",
                "$b leaves it alone and the keeper gathers it cleanly.",
                "No shot offered by $b, the keeper takes it.",
                "$b watches it go past off stump and the keeper collects.",
                "Left alone. $b pulls the bat inside the line and the keeper has it.",
                "$b lets it pass, and there is no shot on offer."
            ))
        }
        val shot = o.shot ?: return genericBody(o, b)
        return shotBody(o, b, bowler, shot)
    }

    /** Without a stored shot (the batter's decision was not available): what happened, in the old plain way. */
    private fun genericBody(o: BallOutcome, b: String): String = when (o.runs) {
        6 -> "$b hits it all the way for six."
        4 -> "$b finds the boundary."
        // Patch 595: "No run." was true of every dot ever bowled. When the fielder is known he is named; the bare line is
        // left for a ball with no facts at all, which is the only case this is reached in.
        // Patch 599: a dot with no stored shot says nothing rather than "No run.", which was true of every dot ever
        // bowled. The header has already given the delivery, and a ball from an older save has no more than that.
        0 -> o.chaserName?.let { "$it ${o.chaserPosition ?: "in the field"} is onto it, no run." } ?: ""
        else -> "They run ${runWords(o.runs)}."
    }

    // Patch 595: the "A loose delivery from X" / "Excellent bowling from X" remark is gone. It was the one line in this
    // file that gave the ball a verdict instead of a fact, and it was the only colour in the pool, on a third of the
    // balls. The delivery it judged is already described in the header, by its length and its line.

    private fun stepOut(o: BallOutcome, shot: NamedShot): String =
        if (o.shotIntent == IntentDirection.RIGHT && !BattingSystem.isDefensiveShot(shot)) "steps out and " else ""

    private fun shotBody(o: BallOutcome, b: String, bowler: String, shot: NamedShot): String {
        val defensive = BattingSystem.isDefensiveShot(shot)
        val act = stepOut(o, shot) + verbOf(shot)
        val sector = o.shotSector
        val runs = o.runs
        val aerial = o.shotAerial || runs == 6
        val where = if (sector != null) placement(shot, sector, aerial) else null
        val timing = timingWord(o.shotTiming)
        val t = if (timing.isEmpty()) "" else ", $timing"
        val edge = o.isEdge == true
        // The fielder going after it: the same man manual running names for this ball ("Smith at deep mid-wicket").
        // Patch 595: only when he is standing in the part of the ground the ball went to. chaserFor falls back to the
        // nearest fielder when nobody is placed there, and the line used to have a man at point fielding a ball that
        // went over fine leg. When he is not there, the entry says where the ball went and nothing about who fielded it.
        val ch = o.chaserName?.let { n -> "$n ${o.chaserPosition ?: "in the field"}" }
            .takeIf { o.chaserSector == null || sector == null || o.chaserSector == sector }
        return when {
            // Patch 595: a defensive shot can still reach the boundary, about one ball in 1,700 (BattingSystem's own cap),
            // and it used to read "defends off the front foot and sneaks four runs". The boundary is said as a boundary.
            defensive -> when {
                runs >= 6 -> say("def.six", listOf(
                    "$b $act and it skews away for SIX!",
                    "$b $act and the ball flies off the face of the bat for six!",
                    "SIX! $b $act and it goes off the edge, over the keeper and away."
                ))
                runs == 4 -> say("def.four", listOf(
                    "$b $act and it squirts away to the boundary for FOUR.",
                    "$b $act and it beats the field and goes for four.",
                    "FOUR. $b $act and the ball runs off the face of the bat, past the diving fielder."
                ))
                runs == 0 -> say("def.dot", listOf(
                    "$b $act.",
                    "$b $act, no run.",
                    "Defended. $b $act and the ball drops at his feet.",
                    "$b $act, and the bowler is on it before they can think about a run.",
                    "No run. $b $act and it rolls back down the pitch.",
                    "$b $act. Nothing on offer there."
                ))
                else -> say("def.runs", listOf(
                    "$b $act and sneaks ${runWords(runs)}.",
                    "$b $act and they steal ${runWords(runs)}.",
                    "${runWords(runs).replaceFirstChar { it.uppercase() }}. $b $act and the ball goes into the gap."
                ))
            }
            runs == 6 ->
                if (edge) say("six.edge", listOf(
                    "$b $act and gets a top edge, it sails ${edgePlace(sector, true)} for SIX!",
                    "Top edge, and it keeps going. $b $act and it is six, ${edgePlace(sector, true)}.",
                    "SIX! $b $act, the ball comes off the top of the bat and ${edgePlace(sector, true)}."
                ))
                else say("six.clean", listOf(
                    "$b $act$t, ${where ?: "high and handsome"} and that is gone for SIX!",
                    "${where?.replaceFirstChar { it.uppercase() } ?: "High and handsome"}, and it is still climbing. SIX!",
                    "$b $act$t, ${where ?: "high and handsome"}. That is six, and it was never in doubt.",
                    "SIX. $b $act$t and the ball is ${where ?: "over the ropes"}.",
                    "$b $act$t, ${where ?: "high and handsome"}. No one is stopping that.",
                    "That is enormous! $b $act$t, ${where ?: "high and handsome"}, six all the way."
                ) + (if (ch != null) " $ch can only watch it go." else ""))
            runs == 4 ->
                if (edge) say("four.edge", listOf(
                    "$b $act but gets an edge, it runs away ${edgePlace(sector, false)} for FOUR.",
                    "FOUR. $b $act, and the edge goes ${edgePlace(sector, false)}.",
                    "$b $act and it comes off the edge, ${edgePlace(sector, false)}. Four.",
                    "Thick edge off $b, ${edgePlace(sector, false)}, and it beats the chase to the rope."
                ))
                else {
                    val chase = if (ch != null) " $ch gives chase but cannot stop it." else ""
                    say("four.clean", listOf(
                        "$b $act$t, ${where ?: "into the gap"} and it is away for four.$chase",
                        "$b $act$t, ${where ?: "into the gap"}, and that is FOUR.$chase",
                        "${where?.replaceFirstChar { it.uppercase() } ?: "Into the gap"}, and it beats the chase. FOUR.$chase",
                        "FOUR. $b $act$t and it is ${where ?: "into the gap"}.$chase",
                        "$b $act$t, ${where ?: "into the gap"}. The chase is beaten.$chase",
                        "$b $act$t, ${where ?: "into the gap"}, and there is no stopping it.$chase"
                    ))
                }
            runs in 1..3 ->
                if (ch != null) say("runs.fielded", listOf(
                    "$b $act$t, ${where ?: "into the gap"}. $ch fields it, and they come through for ${runWords(runs)}.",
                    "$b $act$t, ${where ?: "into the gap"}, and $ch is across. ${runWords(runs).replaceFirstChar { it.uppercase() }}.",
                    "${runWords(runs).replaceFirstChar { it.uppercase() }}. $b $act$t and $ch does the chasing.",
                    "$b $act$t. $ch gets to it, and they take ${runWords(runs)}."
                ))
                else say("runs.open", listOf(
                    "$b $act$t, ${where ?: "into the gap"}, for ${runWords(runs)}.",
                    "$b $act$t, ${where ?: "into the gap"}. They take ${runWords(runs)}.",
                    "${runWords(runs).replaceFirstChar { it.uppercase() }}, $b $act$t, ${where ?: "into the gap"}.",
                    "$b $act$t, ${where ?: "into the gap"}, and they take ${runWords(runs)}."
                ))
            runs >= 5 ->
                "$b $act$t, ${where ?: "into the gap"}, and they run $runs."
            else -> {
                val mistimed = o.shotTiming == BowlingQualityTier.BAD || o.shotTiming == BowlingQualityTier.VERY_BAD
                when {
                    mistimed -> say("dot.mistimed", listOf(
                        "$b $act but mistimes it, no run.",
                        "$b $act but does not middle it, no run.",
                        "No run. $b $act and it comes off the inside half of the bat.",
                        "$b $act and gets it all wrong, and the ball dribbles away. No run.",
                        "Mistimed. $b $act and it balloons off the top of the bat, no run."
                    ))
                    ch != null -> say("dot.fielded", listOf(
                        "$b $act, but $ch cuts it off, no run.",
                        "$b $act and $ch is on it quickly. No run.",
                        "No run. $b $act and $ch gets across to cut it off.",
                        "$b $act, and $ch saves the single.",
                        "$b $act. $ch picks it up, and there is nothing there."
                    ))
                    sector != null -> say("dot.sector", listOf(
                        "$b $act, but the fielder at ${spotName(sector)} cuts it off, no run.",
                        "$b $act, straight to ${spotName(sector)}. No run.",
                        "No run. $b $act and the man at ${spotName(sector)} is waiting for it.",
                        "$b $act, and ${spotName(sector)} is not going to let that through."
                    ))
                    // Patch 595: "finds the fielder" said nothing about this ball. A shot with no part of the ground and
                    // nobody near it is a dot, and the entry says that much.
                    else -> say("dot.plain", listOf(
                        "$b $act, and there is no run.",
                        "$b $act. No run.",
                        "No run. $b $act and it goes nowhere."
                    ))
                }
            }
        }
    }

    /** The end of the throw line of a run out in manual running (patch 163): the commentary strips it and says who is out itself. */
    const val RUN_OUT_TAG = " Run out!"

    /** How the batter played the ball, without the result ("Warner pushes it through the covers"). */
    private fun playedClause(o: BallOutcome, b: String): String {
        val shot = o.shot
        if (shot == null || shot == NamedShot.LEAVE) return "$b pushes it away"
        val act = stepOut(o, shot) + verbOf(shot)
        val sector = o.shotSector
        val where = if (sector != null && !BattingSystem.isDefensiveShot(shot)) placement(shot, sector, o.shotAerial) else null
        return if (where != null) "$b $act, $where" else "$b $act"
    }

    /**
     * A run out told properly (patch 163): how the striker played the ball, the run the batters set off for, the throw (who threw it and who broke the stumps, from
     * the throw line when there is one), who is out (the non-striker is named as such), and how many runs they had completed first.
     */
    fun runOutBody(o: BallOutcome, striker: String, out: String, bowler: String, throwSentence: String?, completed: Int): String {
        val play = playedClause(o, striker)
        val going = when {
            completed <= 0 -> "and they go for a quick single."
            completed == 1 -> "They take one and come back for a second."
            completed == 2 -> "They take two and push for a third."
            else -> "They run $completed and go for one more."
        }
        val first = if (completed <= 0) "$play $going" else "$play. $going"
        val fielder = o.fielderName
        val throwText = (throwSentence?.removeSuffix(RUN_OUT_TAG)?.trim()).orEmpty().ifEmpty {
            if (fielder != null) pick(listOf("$fielder gathers and hits the stumps with a direct throw!", "$fielder fires it in and breaks the stumps!"))
            else "A direct hit on the stumps!"
        }
        val who = if (out == striker) out else "$out, the non-striker,"
        val after = when {
            completed <= 0 -> "before a run is completed"
            completed == 1 -> "after 1 run"
            else -> "after $completed runs"
        }
        return "$first $throwText $who is run out $after."
    }

    /** The whole commentary for a run out in manual running; null when the ball has no stored delivery facts (then the caller keeps its own line). */
    fun runOutComment(o: BallOutcome, striker: String, out: String, bowler: String, throwSentence: String?, completed: Int): String? {
        if (!CRICBUZZ_STYLE) return null
        val length = o.bowlingActualLength ?: return null
        val line = o.bowlingLine ?: return null
        val speed = o.speedKmh?.let { ", $it km/h" } ?: ""
        val delivery = deliveryText(length, line, o.bowlingVariation, o.bowlingSwing, o.bowlerSpin)
        return numberPrefix(o) + "$bowler to $striker, OUT$speed, $delivery. " + runOutBody(o, striker, out, bowler, throwSentence, completed)
    }

    private fun wicketBody(o: BallOutcome, b: String, bowler: String): String {
        val shot = o.shot
        val attempt = if (shot != null && !o.leftAlone && shot != NamedShot.LEAVE) "$b ${stepOut(o, shot)}${verbOf(shot)}" else null
        val a = attempt ?: b
        return when (o.dismissalType) {
            DismissalType.RUN_OUT -> runOutBody(o, o.strikerName ?: b, b, bowler, null, o.runs)
            // Patch 595: the keeper is named. MatchEngine has put him on the outcome since patch 206 and the line said
            // "the keeper" anyway.
            DismissalType.STUMPED -> {
                val keeper = o.fielderName
                // Patch 596: a stumping off a wide. The wide is part of what happened, so the entry says it.
                if (o.isWide) {
                    // Where it was wide is a fact the ball carries, so it is not assumed: a wide outside off is not a
                    // ball down the leg side.
                    val wide = if (o.bowlingLine == BowlingLine.OUTSIDE_LEG) "Down leg" else "Wide outside off"
                    return if (keeper != null) pick(listOf(
                        "$wide and past the bat, $keeper is quick and it is all over. Stumped off a wide!",
                        "$wide, $b is out of his crease and $keeper does the rest. Stumped off a wide!"
                    )) else pick(listOf(
                        "$wide and past the bat, and it is all over. Stumped off a wide!",
                        "$wide, $b is out of his crease, and the keeper finishes it. Stumped off a wide!"
                    ))
                }
                if (keeper != null) {
                    // Patch 632: no stored shot means no attempt to name: the old line read "Warner but is beaten".
                    if (attempt == null) say("wkt.stumped.noshot", listOf(
                        "Beaten, and $keeper is quick to break the stumps! $b is stumped!",
                        "Out of his ground and beaten, and $keeper does the rest. Stumped!",
                        "No shot from $b, and $keeper does the rest. Stumped!"
                    )) else say("wkt.stumped", listOf(
                        "$a but is beaten, and $keeper is quick to break the stumps! Stumped!",
                        "Beaten in the flight, and $keeper does the rest. $b is stumped!",
                        "Stumped! $a is out of his ground and $keeper is not going to miss.",
                        "$a goes past it, and $keeper has the bails off in a flash. Stumped!",
                        "Down the track and beaten. $keeper finishes it. Stumped!"
                    ))
                } else say("wkt.stumped.nokeeper", listOf(
                    "$a but is beaten, and the keeper whips off the bails! Stumped!",
                    "Beaten in the flight, and $b is stumped!",
                    "Out of his ground and beaten. Stumped!"
                ))
            }
            DismissalType.CAUGHT_AND_BOWLED ->
                // Patch 632: with no shot stored (a ball whose decision was not available), the old line read "Warner, and it
                // comes straight back at Bumrah", which is not a sentence. The ball comes back at the bowler either way.
                if (attempt == null) say("wkt.cb.noshot", listOf(
                    "It comes straight back at $bowler, who holds on! Caught and bowled.",
                    "$bowler holds on to a return catch! Caught and bowled."
                )) else pick(listOf(
                    "$a, and it comes straight back at $bowler, who holds on! Caught and bowled.",
                    "$a, and $bowler takes a sharp catch off his own bowling!"
                ))
            DismissalType.BOWLED ->
                if (o.leftAlone) say("wkt.bowled.leave", listOf(
                    "$b leaves it alone and it crashes into the stumps! Bowled!",
                    "Shouldered arms, and the ball comes back and hits. Bowled!",
                    "Left alone, and that is the end of him. Bowled!"
                ))
                else say("wkt.bowled", listOf(
                    "$a but is beaten, and $bowler crashes into the stumps! Bowled!",
                    "$a and misses, and $bowler hits the top of off. Bowled!",
                    "Bowled him! $a and $bowler goes straight through the gate.",
                    "$a, and the ball takes the inside edge onto the stumps. Bowled!",
                    "Through the gate! $a and $bowler has the off stump."
                ))
            // Patch 632: an lbw names no shot. The game draws the dismissal from its own weighted mix, independent of what the
            // batter tried (MatchEngine's dismissalTypes: only the step-out intent and the line change it), so a line that says
            // "pulls and the ball is going on to hit middle" tells a story the ball never had, and the reader can hear that it
            // is wrong. The pad, the line and the umpire are the facts of an lbw; the shot is not one, so it is not said.
            // A man who offered no shot is the one case that needs saying, and it has its own words.
            DismissalType.LBW ->
                if (o.leftAlone) say("wkt.lbw.leave", listOf(
                    "$b offers no shot and is hit on the pad in front of middle. LBW!",
                    "No shot from $b, and the ball strikes the pad in front of the stumps. LBW!",
                    "$b shoulders arms and is hit on the pad. The finger goes up. LBW!"
                )) else say("wkt.lbw", listOf(
                    "$b is hit on the pad in front of middle. LBW!",
                    "$b is trapped in front, the finger goes up. LBW!",
                    "LBW! The ball is going on to hit middle, and $b is plumb.",
                    "$b is beaten and the ball comes back in. The umpire sends him on his way. LBW!",
                    "The finger is up. $b is plumb in front."
                ))
            else -> {
                val taker = o.fielderName
                val pos = o.fielderPosition?.let { " $it" } ?: ""
                val sector = o.shotSector
                // Patch 595: the place is not said twice. The catcher's position is nearly always the sector the ball
                // went to, so "high in the air towards cover and Rahul takes the catch at cover" said cover twice in one
                // sentence. The direction is only added when his own position does not already name it. And when nobody
                // is named, the line no longer invents "a fielder".
                val toward = if (sector != null && o.fielderPosition == null) " towards ${spotName(sector)}" else ""
                when {
                    // Patch 632: with no shot stored there is no attempt to put in front of the verb, so the ball is the subject.
                    // The man who took it is still named: he is a fact of the ball whatever the batter did.
                    attempt == null -> if (taker == null) say("wkt.caught.noshot.noname", listOf(
                        "Up in the air off $b$toward, and the catch is taken.",
                        "$b gets it high in the air$toward, and the catch is taken."
                    )) else say("wkt.caught.noshot", listOf(
                        "It goes high in the air$toward, and $taker takes the catch$pos.",
                        "It goes straight up$toward, and $taker gets under it$pos."
                    ))
                    taker == null -> pick(listOf(
                        "$a, but gets it high in the air$toward, and the catch is taken.",
                        "$a and it goes straight up$toward. The catch is taken."
                    ))
                    o.isEdge == true -> pick(listOf(
                        "$a, gets a thick edge and $taker takes a good catch$pos.",
                        "$a, and a thin edge flies to $taker$pos, who takes it safely."
                    ))
                    else -> pick(listOf(
                        "$a, but gets it high in the air$toward and $taker takes the catch$pos.",
                        "$a and finds $taker$pos, who holds on to a good catch."
                    ))
                }
            }
        }
    }
}
