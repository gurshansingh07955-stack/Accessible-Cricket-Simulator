package com.cricketsim.logic

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * Patch 599: the three rules the ball-by-ball text is written under, as a build gate.
 *
 * He set them in one sentence: a line has to be true of that ball, it may never say why something happened, and it may
 * never repeat a recorded clip that plays over the same ball. Written down in a design they are a promise; here they are
 * a failing test, which is what stops the next pool of phrases quietly undoing the work.
 *
 * Every test draws from the real generator over a spread of real balls, not from a list typed into the test.
 */
class TextCommentaryRulesTest {

    private fun ball(
        runs: Int = 0, wicket: Boolean = false, dismissal: DismissalType? = null, edge: Boolean? = null,
        shot: NamedShot? = null, sector: FieldingSector? = null, aerial: Boolean = false,
        timing: BowlingQualityTier = BowlingQualityTier.GOOD,
        length: DeliveryLength = BowlingLength.GOOD_LENGTH, line: BowlingLine = BowlingLine.OFF_STUMP,
        chaser: String? = null, chaserAt: String? = null, chaserSector: FieldingSector? = null,
        fielder: String? = null, fielderAt: String? = null, padHit: Boolean = false,
        wide: Boolean = false, extra: Int = 1, byes: Int = 0, legByes: Int = 0, leftAlone: Boolean = false,
        context: BallContext? = null
    ) = BallOutcome(
        runs = runs, isWicket = wicket, isWide = wide, isNoBall = false, extraRuns = if (wide) extra else 0,
        batsmanId = "s", bowlerId = "b", commentary = "",
        dismissalType = dismissal, isEdge = edge,
        bowlingQualityTier = BowlingQualityTier.IDEAL, bowlingActualLength = length,
        speedKmh = 141, bowlingLine = line,
        shot = shot, shotIntent = IntentDirection.DOWN, shotTiming = timing,
        shotSector = sector, shotAerial = aerial,
        chaserName = chaser, chaserPosition = chaserAt, chaserSector = chaserSector,
        fielderName = fielder, fielderPosition = fielderAt,
        strikerName = "Warner", overNumber = 12, ballInOver = 3,
        leftAlone = leftAlone, padHit = padHit, byes = byes, legByes = legByes,
        ballContext = context
    )

    /**
     * Patch 631: where a ball left the match (shape E). The score before the ball is four short of the score after it, and the
     * stand before is one short of the stand after, so neither the team's fifty nor a stand's fifty is reached on the ball: the
     * rules are being applied to the number, not to a milestone entry that would say the same thing.
     */
    private fun context(
        score: Int = 45, wickets: Int = 1, before: Int = score - 4,
        strikerRuns: Int = 12, strikerBalls: Int = 9,
        out: String? = null, outRuns: Int = 0, outBalls: Int = 0,
        standRuns: Int = 12, standBalls: Int = 9, needed: Int? = null, left: Int? = null,
        overEnds: Boolean = false
    ) = BallContext(
        battingTeamName = "India", scoreRuns = score, scoreWickets = wickets, scoreBefore = before,
        strikerName = "Warner", strikerRuns = strikerRuns, strikerBalls = strikerBalls,
        outName = out, outRuns = outRuns, outBalls = outBalls,
        bowlerName = "Bumrah", bowlerWickets = 2, bowlerRuns = 19,
        standRuns = standRuns, standBalls = standBalls, standBefore = standRuns - 1,
        runsNeeded = needed, ballsLeft = left, overEnds = overEnds
    )

    /** A spread of balls that between them reach every branch of the generator. */
    private fun balls(): List<BallOutcome> = listOf(
        ball(),
        ball(shot = NamedShot.FORWARD_DEFENSE),
        ball(shot = NamedShot.BACKWARD_DEFENSE),
        ball(shot = NamedShot.COVER_DRIVE, sector = FieldingSector.COVER, timing = BowlingQualityTier.VERY_BAD),
        ball(runs = 1, shot = NamedShot.COVER_DRIVE, sector = FieldingSector.COVER, timing = BowlingQualityTier.IDEAL),
        ball(runs = 2, shot = NamedShot.LEG_GLANCE_FLICK, sector = FieldingSector.SQUARE_LEG, timing = BowlingQualityTier.IDEAL),
        ball(runs = 3, shot = NamedShot.CUT_SHOT, sector = FieldingSector.POINT, timing = BowlingQualityTier.IDEAL),
        ball(runs = 4, shot = NamedShot.COVER_DRIVE, sector = FieldingSector.COVER, timing = BowlingQualityTier.IDEAL),
        ball(runs = 4, shot = NamedShot.CUT_SHOT, sector = FieldingSector.POINT, edge = true),
        ball(runs = 6, shot = NamedShot.PULL_SHOT, sector = FieldingSector.MID_WICKET, aerial = true, timing = BowlingQualityTier.PERFECT),
        ball(runs = 6, shot = NamedShot.STRAIGHT_DRIVE, sector = FieldingSector.MID_ON, aerial = true),
        ball(runs = 1, shot = NamedShot.COVER_DRIVE, sector = FieldingSector.COVER, chaser = "Khan", chaserAt = "at cover", chaserSector = FieldingSector.COVER),
        ball(shot = NamedShot.COVER_DRIVE, sector = FieldingSector.COVER, chaser = "Khan", chaserAt = "at cover", chaserSector = FieldingSector.COVER),
        ball(leftAlone = true),
        ball(padHit = true, shot = NamedShot.FORWARD_DEFENSE),
        ball(wide = true, line = BowlingLine.OUTSIDE_LEG),
        ball(wide = true, line = BowlingLine.OUTSIDE_OFF),
        ball(wide = true, extra = 3, line = BowlingLine.OUTSIDE_LEG),
        ball(wide = true, extra = 5, line = BowlingLine.OUTSIDE_LEG),
        ball(wide = true, extra = 5, line = BowlingLine.OUTSIDE_OFF),
        ball(byes = 1),
        ball(legByes = 1),
        ball(wicket = true, dismissal = DismissalType.BOWLED, shot = NamedShot.COVER_DRIVE, sector = FieldingSector.COVER),
        ball(wicket = true, dismissal = DismissalType.LBW, shot = NamedShot.FORWARD_DEFENSE),
        ball(wicket = true, dismissal = DismissalType.STUMPED, shot = NamedShot.COVER_DRIVE, fielder = "Pant", fielderAt = "behind the stumps"),
        ball(wicket = true, dismissal = DismissalType.STUMPED, wide = true, extra = 1, line = BowlingLine.OUTSIDE_LEG, shot = NamedShot.COVER_DRIVE, fielder = "Pant", fielderAt = "behind the stumps"),
        ball(wicket = true, dismissal = DismissalType.CAUGHT, shot = NamedShot.PULL_SHOT, sector = FieldingSector.MID_WICKET, aerial = true, fielder = "Iyer", fielderAt = "at deep mid-wicket"),
        ball(wicket = true, dismissal = DismissalType.CAUGHT, shot = NamedShot.COVER_DRIVE, sector = FieldingSector.COVER, edge = true, fielder = "Rahul", fielderAt = "behind the stumps"),
        ball(wicket = true, dismissal = DismissalType.CAUGHT_AND_BOWLED, shot = NamedShot.STRAIGHT_DRIVE, sector = FieldingSector.MID_ON, fielder = "Bumrah"),
        ball(wicket = true, dismissal = DismissalType.RUN_OUT, runs = 1, shot = NamedShot.COVER_DRIVE, sector = FieldingSector.COVER, fielder = "Khan"),
        // Patch 632: the dismissals the old wording could get wrong. An lbw off a pull, because the game draws the dismissal from
        // its own mix whatever the batter tried; an lbw with no shot offered; and the branches with no shot stored at all, which
        // used to read "Warner, and it comes straight back at Bumrah".
        ball(wicket = true, dismissal = DismissalType.LBW, shot = NamedShot.PULL_SHOT, sector = FieldingSector.MID_WICKET, aerial = true),
        ball(wicket = true, dismissal = DismissalType.LBW, leftAlone = true),
        ball(wicket = true, dismissal = DismissalType.STUMPED, fielder = "Pant", fielderAt = "behind the stumps"),
        ball(wicket = true, dismissal = DismissalType.CAUGHT, fielder = "Iyer", fielderAt = "at deep mid-wicket"),
        ball(wicket = true, dismissal = DismissalType.CAUGHT),
        ball(wicket = true, dismissal = DismissalType.CAUGHT_AND_BOWLED),
        // Patch 631: the balls that carry where they left the match, so the four rules are applied to the number as well as
        // to the words: a boundary, a defended dot, a wicket with the man's figures, and a ball in a chase.
        ball(runs = 4, shot = NamedShot.COVER_DRIVE, sector = FieldingSector.COVER, timing = BowlingQualityTier.IDEAL, context = context(score = 88, wickets = 2, standRuns = 47, standBalls = 39)),
        ball(shot = NamedShot.FORWARD_DEFENSE, context = context(score = 45, wickets = 1, strikerRuns = 31, strikerBalls = 24)),
        ball(wicket = true, dismissal = DismissalType.BOWLED, shot = NamedShot.COVER_DRIVE, sector = FieldingSector.COVER, context = context(score = 88, wickets = 3, out = "Warner", outRuns = 34, outBalls = 51)),
        ball(runs = 1, shot = NamedShot.COVER_DRIVE, sector = FieldingSector.COVER, context = context(score = 133, wickets = 3, needed = 34, left = 18))
    )

    /** Words that can only be true of this ball: who was playing, where it went, and how it was bowled. */
    private fun factWords(o: BallOutcome): Set<String> {
        val words = mutableSetOf("Warner", "Bumrah")
        o.chaserName?.let { words.add(it) }
        o.fielderName?.let { words.add(it) }
        // The part of the ground, in the words the placement pools use for it.
        when (o.shotSector) {
            FieldingSector.THIRD_MAN -> words.addAll(listOf("third man", "third"))
            FieldingSector.POINT -> words.addAll(listOf("point", "off side"))
            FieldingSector.COVER -> words.addAll(listOf("cover", "covers"))
            FieldingSector.MID_OFF -> words.add("mid-off")
            FieldingSector.MID_ON -> words.add("mid-on")
            FieldingSector.MID_WICKET -> words.add("mid-wicket")
            FieldingSector.COW_CORNER -> words.add("cow corner")
            FieldingSector.SQUARE_LEG -> words.addAll(listOf("square leg", "leg side"))
            FieldingSector.FINE_LEG -> words.addAll(listOf("fine leg", "leg side"))
            FieldingSector.SLIP_GULLY -> words.addAll(listOf("slip", "gully"))
            FieldingSector.LEG_SLIP -> words.add("leg slip")
            FieldingSector.LONG_STOP -> words.add("keeper")
            null -> Unit
        }
        // How it was bowled, in the words the delivery pools use.
        when (o.bowlingActualLength) {
            BowlingLength.BOUNCER -> words.add("bouncer")
            BowlingLength.SHORT -> words.add("short")
            BowlingLength.BACK_OF_LENGTH -> words.add("back of a length")
            BowlingLength.GOOD_LENGTH -> words.add("good length")
            BowlingLength.FULL -> words.add("full")
            BowlingLength.HALF_VOLLEY -> words.add("half-volley")
            BowlingLength.YORKER -> words.add("yorker")
            else -> Unit
        }
        when (o.bowlingLine) {
            BowlingLine.OUTSIDE_OFF -> words.add("outside off")
            BowlingLine.OFF_STUMP -> words.add("off stump")
            BowlingLine.MIDDLE_STUMP -> words.add("middle stump")
            BowlingLine.LEG_STUMP -> words.add("leg stump")
            BowlingLine.OUTSIDE_LEG -> words.addAll(listOf("leg side", "leg"))
            null -> Unit
        }
        if (o.isWide) words.add("wide")
        if (o.padHit) words.add("pad")
        if (o.byes > 0) words.add("bye")
        if (o.legByes > 0) words.add("leg bye")
        return words
    }

    @Test
    fun everyLineIsTrueOfTheBallItWasBowledOn() {
        for (o in balls()) {
            val entry = BallCommentary.generate(o, "Warner", "Bumrah") ?: continue
            // The body is what comes after the header's full stop.
            val body = entry.substringAfter(". ").lowercase()
            // A ball with no stored facts (an older save) may say nothing at all. It may not say something untrue.
            if (body.isBlank()) continue
            val facts = factWords(o).map { it.lowercase() }
            assertTrue(
                "a line that could have been written about any ball: $entry",
                facts.any { body.contains(it) }
            )
        }
    }

    @Test
    fun noLineEverExplainsWhy() {
        val forbidden = listOf(
            "because", "so that", "which is why", "that is why", "since ", "in order to",
            "to make up for", "as a result", "due to", "thanks to"
        )
        for (o in balls()) {
            val entry = BallCommentary.generate(o, "Warner", "Bumrah") ?: continue
            val lower = entry.lowercase()
            for (phrase in forbidden) {
                assertTrue("a line that explains why: $entry", !lower.contains(phrase))
            }
        }
    }

    @Test
    fun noLineEverRepeatsAClip() {
        fun words(s: String): List<String> =
            s.lowercase().replace(Regex("[^a-z0-9 ]"), " ").split(" ").filter { it.isNotEmpty() }

        fun runs(s: String, n: Int): Set<List<String>> {
            val w = words(s)
            return if (w.size < n) emptySet() else (0..w.size - n).map { w.subList(it, it + n).toList() }.toSet()
        }

        // Patch 599: a run of four words is only an echo when it carries something a person would notice, which means at
        // least two words that are not grammar. "and they take a" is not an echo of anything; "races away to the boundary"
        // is. Without this the rule pushes the prose around to satisfy a coincidence, which is the opposite of the point.
        val grammar = setOf(
            "the", "a", "an", "and", "but", "of", "to", "in", "on", "at", "for", "is", "it", "its", "he", "him", "his",
            "she", "her", "they", "them", "their", "with", "that", "this", "there", "then", "when", "who", "which", "as",
            "from", "by", "or", "so", "not", "no", "was", "were", "has", "have", "had", "be", "been", "up", "out", "off",
            "into", "over", "past", "one", "two", "three", "all", "any", "some", "will", "would", "can", "could"
        )

        val clips = HashMap<List<String>, String>()
        for (line in CommentaryLibrary.getAllCommentaryLines()) {
            for (gram in runs(line.text, 4)) clips.putIfAbsent(gram, line.id)
        }
        val found = LinkedHashSet<String>()
        repeat(2000) {
            for (o in balls()) {
                val entry = BallCommentary.generate(o, "Warner", "Bumrah") ?: continue
                for (gram in runs(entry, 4)) {
                    val hit = clips[gram] ?: continue
                    if (gram.count { it !in grammar } < 2) continue
                    found.add("${gram.joinToString(" ")}  (${hit})  in: $entry")
                }
            }
        }
        assertTrue("the entry echoes a clip:\n" + found.take(25).joinToString("\n"), found.isEmpty())
    }

    /**
     * Patch 629: the first test's rule, applied to the whole pool instead of to the one phrasing a run happens to draw.
     *
     * A single green run of the first test proves only that the phrasings it drew were true of their balls. A line that is
     * wrong for one ball in its pool can sit there for weeks and fail the build on the day the pool happens to draw it, which
     * is what happened with a six that said "straight back over the bowler" and named no part of the ground: three runs green,
     * then a red one. The bags in the generator deal every wording of a pool before any of them comes round again, so a few
     * hundred draws per ball reach every wording several times over. 400 draws of each of the gate's 30 balls is 12,000
     * entries and well under a second; the echo test above already draws 60,000 and runs in about a second.
     */
    @Test
    fun everyWordingIsTrueOfEveryBallItCanBeDrawnFor() {
        val drawsPerBall = 400
        val wrong = LinkedHashMap<String, String>()
        for (o in balls()) {
            val facts = factWords(o).map { it.lowercase() }
            repeat(drawsPerBall) {
                val entry = BallCommentary.generate(o, "Warner", "Bumrah") ?: return@repeat
                val body = entry.substringAfter(". ").lowercase()
                if (body.isBlank()) return@repeat
                if (facts.none { body.contains(it) }) wrong.putIfAbsent(body, entry)
            }
        }
        assertTrue(
            "wording that could have been written about any ball:\n" + wrong.values.joinToString("\n"),
            wrong.isEmpty()
        )
    }
}
