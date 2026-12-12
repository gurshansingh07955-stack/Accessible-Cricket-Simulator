package com.cricketsim.server

import com.cricketsim.logic.BowlingSystem
import com.cricketsim.logic.CatchOutcome
import com.cricketsim.logic.CoinSide
import com.cricketsim.logic.CricketData
import com.cricketsim.logic.Difficulty
import com.cricketsim.logic.FootworkType
import com.cricketsim.logic.MatchFormat
import com.cricketsim.logic.NamedShot
import com.cricketsim.logic.StadiumData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import kotlin.random.Random
import org.junit.Test

/**
 * The online phase machine, driven directly: no HTTP, no phones, no Android, no database.
 *
 * These are the invariants every stuck match of the last few days broke. A match that never leaves a phase, a hold that never hands the
 * match back, an innings that waits for a batsman who does not exist: all of them show up here as a phase that stops moving, and the
 * failure names the phase instead of costing a player his match and costing us a day of guessing.
 *
 * The computer is played against itself, which is the only way to run the machine without a phone: both seats are bots, so the server
 * makes every choice and the match can be driven from a clock alone, exactly as the server's own ticker drives it.
 */
class OnlinePhaseTest {

    /** Two computer seats, the first two teams in the game, the first ground: the server plays both sides itself. */
    private fun botMatch(): OnlineMatch {
        val teams = CricketData.getAllTeams()
        require(teams.size >= 2) { "the game needs at least two teams for this test" }
        val home = Seat(1L, "Home", teams[0], bot = true)
        val away = Seat(2L, "Away", teams[1], bot = true)
        val stadium = StadiumData.getAllStadiums().first()
        return OnlineMatch("test-match", "T20", MatchFormat.T20, home, away, false, stadium, Difficulty.MEDIUM)
    }

    /**
     * The longest any single phase can legitimately last. The longest clock in OnlineMatch is the pitch report at 240 seconds, so a
     * phase that holds for longer than this is a stuck match rather than a slow one.
     */
    private val longestPhaseSeconds = 250

    /**
     * Runs the match on a clock that moves a second at a time, the way the server's ticker does, and fails the moment a phase holds for
     * longer than any phase can, or the ball count goes backwards. Returns the number of ticks it took to finish.
     */
    private fun playOut(m: OnlineMatch, maxTicks: Int = 20000): Int {
        m.start()
        var lastPhase = m.phase.name
        var heldFor = 0
        var lastBall = m.ballNumber()
        for (i in 1..maxTicks) {
            m.tick(System.currentTimeMillis() + i * 1000L)
            val phase = m.phase.name
            if (phase == lastPhase) heldFor++ else { heldFor = 0; lastPhase = phase }
            assertTrue(
                "the match sat in phase " + phase + " for " + (heldFor + 1) + " seconds without moving",
                heldFor < longestPhaseSeconds
            )
            val ball = m.ballNumber()
            assertTrue("the ball count went backwards, " + lastBall + " to " + ball, ball >= lastBall)
            lastBall = ball
            if (phase == "FINISHED") return i
        }
        throw AssertionError("the match did not finish in " + maxTicks + " ticks; it is in phase " + m.phase.name)
    }

    @Test
    fun theComputerPlaysAMatchToTheEnd() {
        val m = botMatch()
        val ticks = playOut(m)
        assertTrue("the match finished without a single tick", ticks > 0)
        assertEquals("FINISHED", m.phase.name)
    }

    @Test
    fun aFinishedMatchStillHasItsScore() {
        val m = botMatch()
        playOut(m)
        val view = m.view(m.seatA)
        assertEquals("finished", view["phase"])
        assertTrue("the finished view carries no score", view["score"] != null)
    }

    // ---------------------------------------------------------------------------------------------------------------
    // A PERSON IN THE SEAT
    //
    // Every one of the four faults of 11 and 12 December lived in the handshake between the server and a person's
    // phone: a hold that ended with an action still owed, a shot asked for twice, a fielding stop with no screen to
    // draw it, a review answered after its clock had run out. The two tests above play two computers, so the server
    // makes every choice itself and none of that handshake is ever exercised.
    //
    // This test puts a person in the first seat and answers as the phone answers: it reads what is on screen (view)
    // and calls the same action the screen calls, one second of the clock at a time. It asserts three things, and each
    // one of them is one of those faults:
    //
    //  1. Every request the server puts to a person names something a phone can draw and answer: a pick of a known
    //     kind with somebody to choose, a bowler screen with a bowler on it, a fielding chance of one of the four
    //     kinds, a review carrying its verdict.
    //  2. An answer that produces or ends a ball moves the match on: the phase or the ball number changes. That is the
    //     double shot guard: the same ball cannot be asked for twice.
    //  3. The match finishes with a person in it, and no phase holds longer than the longest one can.
    // ---------------------------------------------------------------------------------------------------------------

    /** The four fielding chances a phone has a screen for (logic/FullFielding.kt FieldingKind, ui/match/ManualFieldingScreens.kt). */
    private val fieldingKindsAPhoneDraws = setOf("CATCH", "STUMPING", "RUN_OUT", "STOP")

    /** The answers that must move the match on. The playback phases (a review, an appeal, a stop, a run verdict) sit still while they play out. */
    private val answersThatMustMoveTheMatch = setOf("pick:openers", "pick:batsman", "bowler", "delivery", "shot", "tap")

    /** A T20 with the first seat a person and the second a computer: the shape of an online match against the computer. */
    private fun personMatch(): Pair<OnlineMatch, Seat> {
        val teams = CricketData.getAllTeams().filter { it.players.size >= 11 }
        require(teams.size >= 2) { "the game needs at least two teams for this test" }
        val person = Seat(1L, "Home", teams[0], bot = false)
        val computer = Seat(2L, "Away", teams[1], bot = true)
        val stadium = StadiumData.getAllStadiums().first()
        val match = OnlineMatch("test-person", "T20", MatchFormat.T20, person, computer, false, stadium, Difficulty.MEDIUM)
        return match to person
    }

    @Suppress("UNCHECKED_CAST")
    private fun objectAt(v: Map<String, Any?>, key: String): Map<String, Any?>? = v[key] as? Map<String, Any?>

    @Suppress("UNCHECKED_CAST")
    private fun objectsAt(v: Map<String, Any?>, key: String): List<Map<String, Any?>> =
        (v[key] as? List<Any?> ?: emptyList<Any?>()).mapNotNull { it as? Map<String, Any?> }

    /**
     * Answers whatever the server is asking this person, the way the phone does: what is on the screen decides which
     * action is called, and nothing is called that the screen does not offer. Returns the request it answered, or null
     * when the server is not waiting on this person.
     */
    private fun answerAsThePhone(m: OnlineMatch, seat: Seat): String? {
        val v = m.view(seat)
        if (v["yourTurn"] != true) return null

        // A stop is drawn as a hold: both sides read it, and both carry on.
        val hold = objectAt(v, "hold")
        if (hold != null) {
            val kind = hold["kind"] as? String
            assertTrue("a stop with no kind, which the phone cannot draw", !kind.isNullOrBlank())
            val answered = m.continueAfterHold(seat)
            assertTrue("carrying on from a $kind stop was refused: " + answered.error, answered.ok)
            return "hold:$kind"
        }

        val phase = (v["phase"] as? String) ?: return null
        when (phase) {
            "toss" -> {
                // Patch 317: a caller stays the caller while the winner chooses, so youCall is still true after the coin
                // has been called. Without the second test this harness called the coin again, the server refused it with
                // not_now, and the test failed in about one run in two. Five consecutive green runs before anything lands
                // in this suite is the rule this came from.
                if (v["youCall"] == true && v["tossCoin"] == null) {
                    val answered = m.callCoin(seat, CoinSide.HEADS)
                    assertTrue("the coin call was refused: " + answered.error, answered.ok)
                    return "toss-call"
                }
                if (v["youWonToss"] == true && v["tossChoice"] == null) {
                    val answered = m.chooseToss(seat, true)
                    assertTrue("the toss choice was refused: " + answered.error, answered.ok)
                    return "toss-choice"
                }
                return null
            }
            "pick" -> {
                val pick = objectAt(v, "pick")
                    ?: throw AssertionError("the server is waiting for a pick but the screen carries none: the phone draws nothing")
                val kind = pick["kind"] as? String
                assertTrue("a pick of a kind the phone does not know: $kind", kind == "openers" || kind == "batsman")
                val ids = objectsAt(pick, "players").mapNotNull { it["id"] as? String }
                // Openers need two; the batter in after a wicket is one, because the list is only the men still to come.
                val needed = if (kind == "openers") 2 else 1
                assertTrue("a $kind pick offering $needed needed and nobody to choose", ids.size >= needed)
                val answered = if (kind == "openers") m.pickOpeners(seat, ids[0], ids[1]) else m.pickBatsman(seat, ids[0])
                assertTrue("the $kind pick was refused: " + answered.error, answered.ok)
                return "pick:$kind"
            }
            "bowler" -> {
                val ids = objectsAt(v, "bowlerOptions").mapNotNull { it["id"] as? String }
                assertTrue("the bowler screen offers nobody to bowl", ids.isNotEmpty())
                val answered = m.chooseBowler(seat, ids.first())
                assertTrue("the bowler choice was refused: " + answered.error, answered.ok)
                return "bowler"
            }
            "delivery" -> {
                val variation = objectsAt(v, "variations").firstOrNull()?.get("value") as? String
                assertTrue("the delivery screen offers no variation for this bowler", variation != null)
                val answered = m.bowl(
                    seat,
                    MatchBody(
                        angle = BowlingSystem.ANGLE_OPTIONS.first().value.name,
                        line = BowlingSystem.LINE_OPTIONS.first().value.name,
                        variation = variation,
                        lengthFraction = 0.5,
                        maxLengthFraction = 0.5
                    )
                )
                assertTrue("the delivery was refused: " + answered.error, answered.ok)
                return "delivery"
            }
            "shot" -> {
                val answered = m.shot(seat, MatchBody(footwork = FootworkType.FRONT_FOOT.name, shot = NamedShot.STRAIGHT_DRIVE.name))
                assertTrue("the shot was refused: " + answered.error, answered.ok)
                return "shot"
            }
            "tap" -> {
                val answered = m.tap(seat, 0.0, false)
                assertTrue("the tap was refused: " + answered.error, answered.ok)
                return "tap"
            }
            "fielding" -> {
                val chance = objectAt(v, "fielding")
                    ?: throw AssertionError("a fielding phase with no chance on the screen: the phone draws nothing")
                val kind = chance["kind"] as? String
                assertTrue("a fielding chance of kind $kind, which is not one the phone draws", kind in fieldingKindsAPhoneDraws)
                val answered = m.fieldingAnswer(seat, CatchOutcome.TAKEN)
                assertTrue("the fielding answer was refused: " + answered.error, answered.ok)
                return "fielding:$kind"
            }
            "appeal" -> {
                val answered = m.appeal(seat, false)
                assertTrue("the appeal answer was refused: " + answered.error, answered.ok)
                return "appeal"
            }
            "review" -> {
                val review = objectAt(v, "review")
                    ?: throw AssertionError("a review with nothing on the screen: the phone draws nothing")
                assertTrue("a review with no verdict for the phone to play", review["verdict"] != null)
                val answered = m.review(seat, false)
                assertTrue("the review answer was refused: " + answered.error, answered.ok)
                return "review"
            }
            "field_review" -> {
                val answered = m.fieldReview(seat, false)
                assertTrue("the fielding review answer was refused: " + answered.error, answered.ok)
                return "field-review"
            }
            "run" -> {
                val answered = m.runVerdict(seat, MatchBody(runs = 0, overthrows = 0, runOut = false))
                assertTrue("the run verdict was refused: " + answered.error, answered.ok)
                return "run"
            }
            "super_over" -> {
                val superOver = objectAt(v, "superOver")
                    ?: throw AssertionError("a Super Over with nothing on the screen")
                val batters = objectsAt(superOver, "batters").mapNotNull { it["id"] as? String }
                val bowlers = objectsAt(superOver, "bowlers").mapNotNull { it["id"] as? String }
                assertTrue("a Super Over with fewer than three batters to name", batters.size >= 3)
                assertTrue("a Super Over with nobody to bowl it", bowlers.isNotEmpty())
                val answered = m.nominate(seat, MatchBody(batterIds = batters.take(3), bowlerId = bowlers.first()))
                assertTrue("the Super Over team was refused: " + answered.error, answered.ok)
                return "super-over"
            }
        }
        throw AssertionError("the server is waiting on a person in phase $phase, which this phone has no branch for")
    }

    /**
     * Plays the match with the person answering every request, one second of the clock at a time, exactly as the
     * server's own ticker runs it. Returns the number of ticks it took.
     */
    private fun playAsThePhone(m: OnlineMatch, seat: Seat, maxTicks: Int = 20000): Int {
        m.start()
        m.pitchReportRead(seat)
        var lastPhase = m.phase.name
        var heldFor = 0
        var lastBall = m.ballNumber()
        var answers = 0
        for (i in 1..maxTicks) {
            val before = m.phase to m.ballNumber()
            val answered = answerAsThePhone(m, seat)
            if (answered != null) {
                answers++
                if (answered in answersThatMustMoveTheMatch) {
                    val after = m.phase to m.ballNumber()
                    assertTrue(
                        "answering $answered left the match asking the same thing again: still " + after.first.name + " on ball " + after.second,
                        after != before
                    )
                }
            }
            m.tick(System.currentTimeMillis() + i * 1000L)
            val phase = m.phase.name
            if (phase == lastPhase) heldFor++ else { heldFor = 0; lastPhase = phase }
            assertTrue(
                "the match sat in phase " + phase + " for " + (heldFor + 1) + " seconds without moving",
                heldFor < longestPhaseSeconds
            )
            val ball = m.ballNumber()
            assertTrue("the ball count went backwards, " + lastBall + " to " + ball, ball >= lastBall)
            lastBall = ball
            if (phase == "FINISHED") {
                assertTrue("the match finished without ever asking the person to do anything", answers > 0)
                return i
            }
        }
        throw AssertionError(
            "the match did not finish in " + maxTicks + " ticks; it is in phase " + m.phase.name +
                " and the screen says: " + m.view(seat)["prompt"]
        )
    }

    @Test
    fun aPersonCanPlayAMatchToTheEnd() {
        val (m, seat) = personMatch()
        val ticks = playAsThePhone(m, seat)
        assertTrue("the match finished without a single tick", ticks > 0)
        assertEquals("FINISHED", m.phase.name)
    }

    // ---------------------------------------------------------------------------------------------------------------
    // THE SWEEP
    //
    // One match is one path through the machine, and the faults of 11 and 12 December were all on paths a single
    // played match never took. This plays many: two formats, four levels, three seeds and both seats, with a person's
    // API driving one side. It asserts only what must hold in every run, and when something breaks it names the run.
    //
    // What it cannot do yet, and the next step: the online machine takes its randomness from the global generator, so
    // a seed here labels a run but cannot replay it. The engine's ball simulation already takes its own rng (patch
    // 301); the match object does not. Until it does, a failure narrows to one run out of twenty four rather than
    // replaying bit for bit.
    // ---------------------------------------------------------------------------------------------------------------

    private val sweepLevels = listOf(Difficulty.EASY, Difficulty.MEDIUM, Difficulty.HARD, Difficulty.HARDEST)
    private val sweepSeeds = 1..3

    private fun sweepMatch(format: MatchFormat, key: String, level: Difficulty, personIsHome: Boolean, seed: Int): Pair<OnlineMatch, Seat> {
        val teams = CricketData.getAllTeams().filter { it.players.size >= 11 }
        val home = if (personIsHome) teams[0] else teams[1]
        val away = if (personIsHome) teams[1] else teams[0]
        val person = Seat(1L, "Home", home, bot = false)
        val computer = Seat(2L, "Away", away, bot = true)
        val stadium = StadiumData.getAllStadiums().first()
        val match = OnlineMatch("sweep-" + key + "-" + level + "-" + seed + "-" + personIsHome, key, format, person, computer, false, stadium, level)
        return match to person
    }

    /**
     * The sweep. A failure names the run: the format, the level, the seed, which side the person had, the phase, the
     * ball, the score and the prompt, which is everything needed to play that run again.
     */
    /** A T20 built from a seed: the same seed must play the same match, draw for draw. */
    private fun seededMatch(seed: Long): Pair<OnlineMatch, Seat> {
        val teams = CricketData.getAllTeams().filter { it.players.size >= 11 }
        val person = Seat(1L, "Home", teams[0], bot = false)
        val computer = Seat(2L, "Away", teams[1], bot = true)
        val stadium = StadiumData.getAllStadiums().first()
        val match = OnlineMatch("seeded-" + seed, "T20", MatchFormat.T20, person, computer, false, stadium, Difficulty.MEDIUM, Random(seed))
        return match to person
    }

    /** One line that says everything that matters about the match after this ball. */
    private fun ballLine(m: OnlineMatch, seat: Seat): String {
        val v = m.view(seat)
        return "ball " + v["ballNo"] + " phase=" + v["phase"] + " score=" + v["score"]
    }

    /**
     * Plays the match with the person answering, and keeps one line per ball. Two matches from the same seed must
     * produce the same list, ball for ball.
     */
    private fun ballByBall(m: OnlineMatch, seat: Seat, maxTicks: Int = 20000): List<String> {
        m.start()
        m.pitchReportRead(seat)
        val lines = mutableListOf<String>()
        var lastBall = m.ballNumber()
        for (i in 1..maxTicks) {
            answerAsThePhone(m, seat)
            m.tick(System.currentTimeMillis() + i * 1000L)
            val ball = m.ballNumber()
            if (ball != lastBall) {
                lines.add(ballLine(m, seat))
                lastBall = ball
            }
            if (m.phase.name == "FINISHED") return lines
        }
        throw AssertionError("the seeded match did not finish in " + maxTicks + " ticks; it is in phase " + m.phase.name + " on ball " + m.ballNumber())
    }

    /**
     * Patch 327: the seed seam, proved rather than assumed, and when it fails the message names the exact ball the two
     * matches part on instead of only the final score. The gate refuses this and tools/patch_refusals.txt keeps the
     * message, so the first divergent ball can be read without a machine that can run the tests.
     */
    @Test
    fun theSameSeedPlaysTheSameMatchTwice() {
        val (first, firstSeat) = seededMatch(424242L)
        val (second, secondSeat) = seededMatch(424242L)
        val a = ballByBall(first, firstSeat)
        val b = ballByBall(second, secondSeat)
        val shared = minOf(a.size, b.size)
        for (i in 0 until shared) {
            if (a[i] != b[i]) {
                throw AssertionError(
                    "THE TWO MATCHES PART AT BALL " + (i + 1) + " of " + a.size + " and " + b.size + " balls. " +
                        "The ball before it was the same in both: " + (if (i > 0) a[i - 1] else "there was no earlier ball") + ". " +
                        "First match at ball " + (i + 1) + ": " + a[i] + ". " +
                        "Second match at ball " + (i + 1) + ": " + b[i] + ". " +
                        "First match ended on " + a.last() + ". " +
                        "Second match ended on " + b.last() + "."
                )
            }
        }
        assertEquals("the same seed played a different number of balls", a.size, b.size)
        assertEquals("the same seed gave a different score", first.view(firstSeat)["score"].toString(), second.view(secondSeat)["score"].toString())
        assertEquals("the same seed gave a different result", first.view(firstSeat)["result"].toString(), second.view(secondSeat)["result"].toString())
    }

    @Test
    fun everyRunOfTheSweepFinishesAndNeverStalls() {
        var runs = 0
        for ((format, key) in listOf(MatchFormat.T20 to "T20", MatchFormat.ODI to "ODI")) {
            for (level in sweepLevels) {
                for (seed in sweepSeeds) {
                    for (personIsHome in listOf(true, false)) {
                        val where = "format " + key + ", level " + level + ", seed " + seed +
                            ", the person is " + (if (personIsHome) "the home side" else "the away side")
                        val (m, seat) = sweepMatch(format, key, level, personIsHome, seed)
                        try {
                            playAsThePhone(m, seat)
                        } catch (e: AssertionError) {
                            val screen = m.view(seat)
                            throw AssertionError(
                                "THE SWEEP FOUND A RUN THAT BROKE: " + where +
                                    ". Phase " + m.phase.name + ", ball " + m.ballNumber() +
                                    ", score " + screen["score"] + ", prompt: " + screen["prompt"] +
                                    ". It said: " + e.message
                            )
                        }
                        assertEquals("THE SWEEP: " + where + " did not finish", "FINISHED", m.phase.name)
                        runs++
                    }
                }
            }
        }
        assertTrue("THE SWEEP ran nothing", runs > 0)
        println("SWEEP: " + runs + " runs, all finished")
    }
}
