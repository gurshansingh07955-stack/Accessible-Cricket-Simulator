package com.cricketsim.server

import com.cricketsim.logic.BallOutcome
import com.cricketsim.logic.DismissalType
import com.cricketsim.logic.BowlingSystem
import com.cricketsim.logic.CatchOutcome
import com.cricketsim.logic.CoinSide
import com.cricketsim.logic.CricketData
import com.cricketsim.logic.Difficulty
import com.cricketsim.logic.InningsData
import com.cricketsim.logic.FootworkType
import com.cricketsim.logic.MatchFormat
import com.cricketsim.logic.MatchStateMachine
import com.cricketsim.logic.TossDecision
import com.cricketsim.logic.WeatherCondition
import com.cricketsim.logic.WeatherSnapshot
import com.cricketsim.logic.NamedShot
import com.cricketsim.logic.StadiumData
import com.cricketsim.logic.userSelects
import com.cricketsim.logic.SuperOver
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
     * Patch 344: how long a phase may last while the person has nothing on his screen to answer, in the two tests that
     * ask for the rule. Every clock that ends by itself is forty seconds or less (RUN_PAGE_MS is the longest); every
     * clock that needs a person is two minutes or more. Forty five sits between them.
     *
     * It is asked for by the two new tests and by nothing else on purpose. The matches the rest of this suite plays have
     * their own timing, and a new rule that judges them would fail work that has nothing to do with manual running or
     * manual fielding. Once the rule has real timing behind it, it can be turned on everywhere.
     */
    private val waitsNobodyCanEndSeconds = 45

    /**
     * Patch 344: the shots a varied innings is played with. The first attempt at these tests played every ball as the
     * same front-foot straight drive with the tap at zero, and a whole innings of that produced fours, sixes, dots and
     * edges - not one ball worth the one, two or three runs that a run page or a fielding stop exists for. Defence and
     * the flick are the shots that turn into singles, so they are in the rotation.
     */
    /**
     * Patch 346: the lengths a varied spell is bowled at. The bowling is rotated through the line, the variation and the
     * length the screen offers, because the first attempt bowled the same first-option ball every time and the opponent's
     * innings was dots, boundaries and wickets with nothing worth stopping in it.
     */
    private val variedLengths = listOf(0.2, 0.35, 0.5, 0.65, 0.8)

    private val variedShots = listOf(
        FootworkType.FRONT_FOOT to NamedShot.FORWARD_DEFENSE,
        FootworkType.FRONT_FOOT to NamedShot.ON_DRIVE,
        FootworkType.BACK_FOOT to NamedShot.BACKWARD_DEFENSE,
        FootworkType.FRONT_FOOT to NamedShot.LEG_GLANCE_FLICK,
        FootworkType.BACK_FOOT to NamedShot.PULL_SHOT,
        FootworkType.FRONT_FOOT to NamedShot.COVER_DRIVE,
        FootworkType.FRONT_FOOT to NamedShot.STRAIGHT_DRIVE,
        FootworkType.BACK_FOOT to NamedShot.CUT_SHOT
    )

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

    /**
     * A T20 with the first seat a person and the second a computer: the shape of an online match against the computer.
     *
     * Patch 344: the person's two settings are named here and set on his seat. Until that patch every match in this
     * suite left them at AUTO and AUTOMATIC, which made the run page, the fielding chance, the appeal and both reviews
     * branches of answerAsThePhone unreachable: a green gate had never once played a manual fielding ball or a manual
     * running ball, so a stall in either of them could not have failed it.
     *
     * Patch 346: the format is a parameter, because a fielding chance needs an opponent innings long enough to contain
     * one. A T20 chase that ends in five overs has no such ball in it; fifty overs has room.
     */
    private fun personMatch(format: MatchFormat = MatchFormat.T20, runningMode: String = "AUTO", fieldingMode: String = "AUTOMATIC"): Pair<OnlineMatch, Seat> {
        val teams = CricketData.getAllTeams().filter { it.players.size >= 11 }
        require(teams.size >= 2) { "the game needs at least two teams for this test" }
        val person = Seat(1L, "Home", teams[0], bot = false)
        val computer = Seat(2L, "Away", teams[1], bot = true)
        person.runningMode = runningMode
        person.fieldingMode = fieldingMode
        val stadium = StadiumData.getAllStadiums().first()
        val match = OnlineMatch("test-person", format.name, format, person, computer, false, stadium, Difficulty.MEDIUM)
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
    private fun answerAsThePhone(m: OnlineMatch, seat: Seat, vary: Int = -1, batFirst: Boolean = true, skipRun: Boolean = false, by: Long = seat.userId): String? {
        // Patch 538: the view and every action are the person's, so a side of several people can be driven phone by phone.
        val v = m.view(seat, seat.member(by) ?: seat.captain)
        // Patch 357: both phones play a review out, and the one that is only watching says so as well. The real phone posts review-played and
        // field-review-played when its screen finishes (patches 352 and 355), and this harness never did, so a review whose deciding side was the
        // computer sat on its sixty second backstop until the idle rule below caught it. The harness has to do what the phone does, or it is
        // testing a phone nobody has.
        val showing = v["phase"] as? String
        if (v["yourTurn"] != true && showing == "review" && objectAt(v, "review") != null) {
            val played = m.reviewPlayed(seat, by)
            assertTrue("the watching phone saying it had played the review was refused: " + played.error, played.ok)
            return "review:watched"
        }
        if (v["yourTurn"] != true && showing == "field_review" && objectAt(v, "fieldReview") != null) {
            val played = m.fieldReviewPlayed(seat, by)
            assertTrue("the watching phone saying it had played the fielding review was refused: " + played.error, played.ok)
            return "field-review:watched"
        }
        if (v["yourTurn"] != true) return null

        // A stop is drawn as a hold: both sides read it, and both carry on.
        val hold = objectAt(v, "hold")
        if (hold != null) {
            val kind = hold["kind"] as? String
            assertTrue("a stop with no kind, which the phone cannot draw", !kind.isNullOrBlank())
            val answered = m.continueAfterHold(seat, by)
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
                    val answered = m.callCoin(seat, CoinSide.HEADS, by)
                    assertTrue("the coin call was refused: " + answered.error, answered.ok)
                    return "toss-call"
                }
                // Patch 418: the other captain flips the coin (patch 354). Every match this harness had ever played put the computer in the
                // other seat, and the computer flips its own coin, so a match between two people sat in the toss for ever and no test could
                // watch a review from the side that is not deciding it. The early return above means this is only reached by the captain who
                // did not call.
                if (v["tossCoin"] == null) {
                    val flipped = m.flipCoin(seat, by)
                    assertTrue("the coin flip was refused: " + flipped.error, flipped.ok)
                    return "toss-flip"
                }
                if (v["youWonToss"] == true && v["tossChoice"] == null) {
                    // Patch 346: batFirst false makes the person field first. A computer that wins the toss bats, so this
                    // settles it either way: he bowls first, and the innings he fields is the computer's own first innings
                    // from its first ball, rather than a chase that can be over in five overs with nothing worth stopping.
                    val answered = m.chooseToss(seat, batFirst, by)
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
                val answered = if (kind == "openers") m.pickOpeners(seat, ids[0], ids[1], by) else m.pickBatsman(seat, ids[0], by)
                assertTrue("the $kind pick was refused: " + answered.error, answered.ok)
                return "pick:$kind"
            }
            "bowler" -> {
                val ids = objectsAt(v, "bowlerOptions").mapNotNull { it["id"] as? String }
                assertTrue("the bowler screen offers nobody to bowl", ids.isNotEmpty())
                val answered = m.chooseBowler(seat, ids.first(), by)
                assertTrue("the bowler choice was refused: " + answered.error, answered.ok)
                return "bowler"
            }
            "delivery" -> {
                val offered = objectsAt(v, "variations").mapNotNull { it["value"] as? String }
                assertTrue("the delivery screen offers no variation for this bowler", offered.isNotEmpty())
                // Patch 346: a varied spell when the caller asks for one, so the opponent plays a range of balls rather
                // than one repeated delivery, and its innings lasts long enough to contain a ball worth stopping.
                val pick = if (vary < 0) 0 else vary
                val variation = offered[pick % offered.size]
                val lines = BowlingSystem.LINE_OPTIONS
                val line = lines[(pick / offered.size) % lines.size].value.name
                val length = if (vary < 0) 0.5 else variedLengths[pick % variedLengths.size]
                val answered = m.bowl(
                    seat,
                    MatchBody(
                        angle = BowlingSystem.ANGLE_OPTIONS.first().value.name,
                        line = line,
                        variation = variation,
                        lengthFraction = length,
                        maxLengthFraction = length
                    ),
                    by = by
                )
                assertTrue("the delivery was refused: " + answered.error, answered.ok)
                return "delivery"
            }
            "shot" -> {
                // Patch 344: when the caller asks for a varied innings, the shot rotates through the list above, so the
                // match contains the balls worth one, two or three runs that the run page and the fielding stop need.
                val chosen = if (vary < 0) null else variedShots[vary % variedShots.size]
                val foot = chosen?.first ?: FootworkType.FRONT_FOOT
                val shot = chosen?.second ?: NamedShot.STRAIGHT_DRIVE
                val answered = m.shot(seat, MatchBody(footwork = foot.name, shot = shot.name), by)
                assertTrue("the shot was refused: " + answered.error, answered.ok)
                return "shot"
            }
            "tap" -> {
                val answered = m.tap(seat, 0.0, false, by)
                assertTrue("the tap was refused: " + answered.error, answered.ok)
                return "tap"
            }
            "fielding" -> {
                val chance = objectAt(v, "fielding")
                    ?: throw AssertionError("a fielding phase with no chance on the screen: the phone draws nothing")
                val kind = chance["kind"] as? String
                assertTrue("a fielding chance of kind $kind, which is not one the phone draws", kind in fieldingKindsAPhoneDraws)
                val answered = m.fieldingAnswer(seat, CatchOutcome.TAKEN, by)
                assertTrue("the fielding answer was refused: " + answered.error, answered.ok)
                return "fielding:$kind"
            }
            "appeal" -> {
                // Patch 494: the umpire's answer is withheld from the side that has to decide until it has decided.
                val appeal = objectAt(v, "appeal")
                    ?: throw AssertionError("an appeal with nothing on the screen: the phone draws nothing")
                assertTrue("the umpire's answer was on the deciding phone before it had answered", appeal["umpireOut"] == null)
                val answered = m.appeal(seat, false, by)
                assertTrue("the appeal answer was refused: " + answered.error, answered.ok)
                return "appeal"
            }
            "review" -> {
                val review = objectAt(v, "review")
                    ?: throw AssertionError("a review with nothing on the screen: the phone draws nothing")
                // Patch 494: the third umpire's verdict is withheld from the phone that has to decide until it has decided. It used to arrive with the
                // question, so a phone could read the answer before choosing whether to review. The phone that is only watching still gets it at once.
                assertTrue("the third umpire's verdict was on the deciding phone before it had answered", review["verdict"] == null)
                val answered = m.review(seat, false, by)
                assertTrue("the review answer was refused: " + answered.error, answered.ok)
                // Patch 534: a review nobody asked for has nothing to play, so the answer alone ends it. The screen must have moved on at once, because the
                // minute the match used to sit here is exactly the stall he reported after a wicket.
                assertTrue(
                    "the review he turned down was still on the screen after he had turned it down: " + m.view(seat, seat.member(by) ?: seat.captain)["prompt"],
                    (m.view(seat, seat.member(by) ?: seat.captain)["phase"] as? String) != "review"
                )
                // Patch 534: and the phone's own report of having played it, which the real phone sends in the same breath as the answer, is still accepted
                // rather than answered with "There is no review to answer.".
                val played = m.reviewPlayed(seat, by)
                assertTrue("the phone saying it had played a review it had just turned down was refused: " + played.error, played.ok)
                return "review"
            }
            "field_review" -> {
                val answered = m.fieldReview(seat, false, by)
                assertTrue("the fielding review answer was refused: " + answered.error, answered.ok)
                // Patch 357: the same as the batting side's review: the phone plays the report out and says so.
                val played = m.fieldReviewPlayed(seat, by)
                assertTrue("the phone saying it had played the fielding review was refused: " + played.error, played.ok)
                return "field-review"
            }
            "run" -> {
                // Patch 350: the clock test drives the match to a run page and then leaves it alone.
                if (skipRun) return null
                val run = objectAt(v, "run")
                    ?: throw AssertionError("the server is waiting on a run page but the screen carries no chance: the phone draws nothing")
                val potential = (run["potential"] as? Number)?.toInt() ?: 0
                assertTrue("a run page worth $potential runs, which the phone cannot offer", potential in 1..3)
                // Patch 493: the server makes the throw now, so the phone says only what he decided. The page is played the way he plays it: he goes
                // for a run, the server says what the throw did, and he keeps going until the page says it is over and then says he has played it.
                val step = objectAt(v, "runStep")
                    ?: throw AssertionError("a run page with no step on the screen: the phone has nothing to say and nothing to answer")
                if (step["over"] == true) {
                    val played = m.runPlayed(seat, by)
                    assertTrue("the phone saying it had played the run page was refused: " + played.error, played.ok)
                    return "run:played"
                }
                // He goes for the next run, except on every other page, where he stays: both answers have to be playable.
                val attempt = !(vary >= 0 && vary % 2 == 0)
                val answered = m.runAttempt(seat, attempt, byButtons = true, by = by)
                assertTrue("the run answer was refused: " + answered.error, answered.ok)
                return if (attempt) "run:attempt" else "run:stay"
            }
            "super_over" -> {
                val superOver = objectAt(v, "superOver")
                    ?: throw AssertionError("a Super Over with nothing on the screen")
                val batters = objectsAt(superOver, "batters").mapNotNull { it["id"] as? String }
                val bowlers = objectsAt(superOver, "bowlers").mapNotNull { it["id"] as? String }
                assertTrue("a Super Over with fewer than three batters to name", batters.size >= 3)
                assertTrue("a Super Over with nobody to bowl it", bowlers.isNotEmpty())
                val answered = m.nominate(seat, MatchBody(batterIds = batters.take(3), bowlerId = bowlers.first()), by)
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
    private fun playAsThePhone(m: OnlineMatch, seat: Seat, maxTicks: Int = 20000): Int =
        playAsThePhoneCounting(m, seat, maxTicks).first

    /**
     * Patch 344: the same match, and it hands back every answer the person gave, in order, so a test can say what the
     * server actually asked him for rather than trusting that it asked.
     *
     * `idleRule` is off unless a test asks for it, and only the two manual-mode tests do. When it is on, a phase in
     * which the person has nothing on his screen, which then lasts past forty five seconds, fails: every phase that ends
     * without him ends in forty seconds or less, and every phase that needs him needs two minutes or more, so such a
     * phase is waiting on somebody who was never asked. That is the shape of the stall he reported.
     */
    private fun playAsThePhoneCounting(m: OnlineMatch, seat: Seat, maxTicks: Int = 20000, vary: Boolean = false, idleRule: Boolean = false, batFirst: Boolean = true): Pair<Int, List<String>> {
        m.start()
        m.pitchReportRead(seat)
        var lastPhase = m.phase.name
        var heldFor = 0
        var lastBall = m.ballNumber()
        var answers = 0
        val seen = ArrayList<String>()
        var idleFor = 0
        for (i in 1..maxTicks) {
            val before = m.phase to m.ballNumber()
            val answered = answerAsThePhone(m, seat, if (vary) i else -1, batFirst)
            if (answered != null) {
                answers++
                seen.add(answered)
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
            val moved = phase != lastPhase
            if (moved) { heldFor = 0; lastPhase = phase } else heldFor++
            assertTrue(
                "the match sat in phase " + phase + " for " + (heldFor + 1) + " seconds without moving",
                heldFor < longestPhaseSeconds
            )
            if (idleRule) {
                if (moved || answered != null) idleFor = 0 else idleFor++
                assertTrue(
                    "the match sat in phase " + phase + " for " + (idleFor + 1) + " seconds with nothing on the person's screen to answer. " +
                        "Every phase that ends without him ends in forty seconds or less, so this one is waiting on somebody who was never asked. " +
                        "Ball " + m.ballNumber() + ", the screen says: " + m.view(seat)["prompt"],
                    idleFor < waitsNobodyCanEndSeconds
                )
            }
            val ball = m.ballNumber()
            assertTrue("the ball count went backwards, " + lastBall + " to " + ball, ball >= lastBall)
            lastBall = ball
            if (phase == "FINISHED") {
                assertTrue("the match finished without ever asking the person to do anything", answers > 0)
                return i to seen
            }
        }
        throw AssertionError(
            "the match did not finish in " + maxTicks + " ticks; it is in phase " + m.phase.name +
                " and the screen says: " + m.view(seat)["prompt"]
        )
    }

    /**
     * Patch 354: the toss is two steps with two people, as an ordinary match has it. One captain calls heads or tails and the other flips the coin; the coin
     * does not land on the call, and the captain who called it cannot flip it himself. He reported that online only one person ever did anything at the toss.
     */
    @Test
    fun theCoinIsCalledByOneCaptainAndFlippedByTheOther() {
        val teams = CricketData.getAllTeams().filter { it.players.size >= 11 }
        require(teams.size >= 2) { "the game needs at least two teams for this test" }
        val stadium = StadiumData.getAllStadiums().first()
        val home = Seat(1L, "Home", teams[0], bot = false)
        val away = Seat(2L, "Away", teams[1], bot = false)
        val m = OnlineMatch("test-toss", "T20", MatchFormat.T20, home, away, false, stadium, Difficulty.MEDIUM)
        m.start()
        m.pitchReportRead(home)
        m.pitchReportRead(away)
        assertEquals("the match left the toss before anybody called the coin", "TOSS", m.phase.name)
        val caller = m.tossCallerSeat
        val flipper = if (caller === home) away else home
        val called = m.callCoin(caller, CoinSide.HEADS)
        assertTrue("the coin call was refused: " + called.error, called.ok)
        assertTrue("the coin landed without the other captain flipping it", m.view(flipper)["tossCoin"] == null)
        assertTrue(
            "the other captain was not the one being waited on after the call: " + m.view(flipper)["prompt"],
            m.view(flipper)["yourTurn"] == true
        )
        val himself = m.flipCoin(caller)
        assertTrue("the captain who called the coin was allowed to flip it himself", !himself.ok)
        val flipped = m.flipCoin(flipper)
        assertTrue("the other captain's flip was refused: " + flipped.error, flipped.ok)
        assertTrue("the coin did not land when the other captain flipped it", m.view(flipper)["tossCoin"] != null)
    }

    @Test
    fun aPersonCanPlayAMatchToTheEnd() {
        val (m, seat) = personMatch()
        val ticks = playAsThePhone(m, seat)
        assertTrue("the match finished without a single tick", ticks > 0)
        assertEquals("FINISHED", m.phase.name)
    }

    /**
     * Patch 344: the run page, actually played. His own manual running is on, so every ball worth one, two or three runs
     * stops for him to take it, and the innings is played with a varied bat so those balls exist. The assertions before
     * the main one split a failure in two: the flag reaching the seat, and the page reaching the phone.
     */
    @Test
    fun aPersonTakingHisOwnRunsGetsTheRunPageAndFinishes() {
        val (m, seat) = personMatch(runningMode = "MANUAL")
        assertEquals("the test set his running to MANUAL but the seat the server holds says otherwise", "MANUAL", m.seatA.runningMode)
        val (ticks, seen) = playAsThePhoneCounting(m, seat, vary = true, idleRule = true)
        assertTrue("the match finished without a single tick", ticks > 0)
        assertTrue("he never faced a ball, so no run page could be offered: " + seen, seen.contains("shot"))
        assertTrue(
            "his manual running was on for the whole match and the server never put a run page in front of him. What it did ask for: " + seen,
            seen.any { it.startsWith("run") }
        )
        assertEquals("FINISHED", m.phase.name)
    }

    /**
     * Patch 350: the clock running out on the run page, and what it costs him. The page carries one verdict for the whole ball, so a page
     * nobody answers counts the ball as it was played, with no runs at all: every run he had already taken on it is gone. That is the server
     * half of what he reported - "when 30 second got finished I taken to runs but nothing was added into my runs" - and it is why raising
     * this clock (a separate change) matters as much as the refusal did.
     *
     * The test drives a whole innings with his manual running on, stops at the first run page and leaves it alone, then runs the clock past
     * the page's own forty seconds. What it pins down is that the ball behind the page is counted exactly once and that the page adds nothing.
     */
    @Test
    fun anUnansweredRunPageCountsTheBallAndLosesTheRuns() {
        // Patch 427: seeded, because this test was dice. It ran unseeded and failed one run in a handful with "an unanswered run page added runs
        // of its own", then passed the next run with nothing changed: whether the ball behind the page is worth a run at all depended on the
        // shared random sequence, which every unseeded test in this class draws from. A test that gates every patch cannot be a coin toss. The
        // seed list is a search that has already been done: the first seed that puts a run page in front of him is the one that is used, every run.
        for (seed in 1L..40L) {
            val (m, seat) = seededPersonMatch(seed, MatchFormat.ODI, runningMode = "MANUAL")
            m.start()
            m.pitchReportRead(seat)
            var now = System.currentTimeMillis()
            var ballAtThePage = -1
            var runsAtThePage = -1
            for (i in 1..20000) {
                val v = m.view(seat)
                if (v["yourTurn"] == true && v["phase"] == "run") {
                    assertTrue("a run page with no chance on the screen: the phone draws nothing", objectAt(v, "run") != null)
                    ballAtThePage = m.ballNumber()
                    runsAtThePage = runsOnScreen(v)
                    break
                }
                answerAsThePhone(m, seat, if (i % 2 == 0) i else -1, skipRun = true)
                now += 1000L
                m.tick(now)
                // This seed played the whole innings without a run page, so it is not the seed this test needs.
                if (m.phase.name == "FINISHED") break
            }
            if (ballAtThePage < 0) continue
            assertTrue("the run page was reached with no score on the screen to compare against", runsAtThePage >= 0)
            // Nobody answers. The page's own clock runs out.
            m.tick(System.currentTimeMillis() + OnlineMatch.RUN_PAGE_MS + 1_000L)
            assertTrue(
                "the run page was still up after its clock had run out: " + m.view(seat)["prompt"],
                m.view(seat)["phase"] != "run"
            )
            assertEquals("the ball behind the unanswered run page was not counted exactly once", ballAtThePage + 1, m.ballNumber())
            assertEquals("an unanswered run page added runs of its own", runsAtThePage, runsOnScreen(m.view(seat)))
            return
        }
        throw AssertionError("forty seeded innings of his own manual running and not one run page in front of him, so the clock was never tested")
    }

    /** Patch 350: the batting side's runs as the phone is shown them, for the run page's clock test. */
    private fun runsOnScreen(v: Map<String, Any?>): Int {
        val score = objectAt(v, "score") ?: return -1
        return (score["runs"] as? Number)?.toInt() ?: -1
    }

    /**
     * Patch 352: the review ends when the phone playing it says it has finished, not when a clock decides it has had long enough. He reported a review that
     * would not play; the report was on his screen and the server was moving the match on while the third umpire's voice was still going.
     *
     * The test also pins the refusal: a phone saying it has played a review that is not on its screen, with none just ended, is not accepted, so the action
     * cannot be used to skip a review.
     *
     * Patch 534: a review nobody asked for is not played at all, so it ends on the answer rather than on that report. The report itself is still accepted, which
     * is the second half of this test: it is the phone doing the right thing, a moment after the match had already moved on.
     */
    @Test
    fun aReviewEndsWhenThePhoneSaysItHasPlayedIt() {
        // Patch 423: seeded, so a dice roll cannot decide whether this test runs. The refusal is checked once, on a match with no review in it.
        val (fresh, freshSeat) = seededPersonMatch(1L)
        fresh.start()
        fresh.pitchReportRead(freshSeat)
        val outside = fresh.reviewPlayed(freshSeat)
        assertTrue("saying the review was played with no review on the screen was accepted: " + outside.error, !outside.ok)

        for (seed in 1L..60L) {
            val (m, seat) = seededPersonMatch(seed)
            m.start()
            m.pitchReportRead(seat)
            var now = System.currentTimeMillis()
            for (i in 1..20000) {
                val v = m.view(seat)
                if (v["yourTurn"] == true && v["phase"] == "review") {
                    val answered = m.review(seat, false)
                    assertTrue("the review answer was refused: " + answered.error, answered.ok)
                    // Patch 534: the answer alone ends a review nobody asked for. It used to wait for the phone's own report that it had played the report out,
                    // and that report - sent in the same breath as the answer - was the one the phone dropped, so the match sat on its sixty-second backstop.
                    assertTrue(
                        "a review he turned down was still on the screen after he had turned it down: " + m.view(seat)["prompt"],
                        m.view(seat)["phase"] != "review"
                    )
                    val played = m.reviewPlayed(seat)
                    assertTrue("the phone saying it had played a review it had just turned down was refused: " + played.error, played.ok)
                    return
                }
                answerAsThePhone(m, seat, if (i % 2 == 0) i else -1)
                now += 1000L
                m.tick(now)
                if (m.phase.name == "FINISHED") break
            }
        }
        throw AssertionError("sixty seeds and no review was offered, so the way a review ends could not be tested")
    }

    /**
     * Patch 418: a review carries its answer, so the phone that is only watching it has nothing to guess.
     *
     * He reported on 13 December that a full review was still not playing. Patches 352 and 355 made a review end when the phones say they have played
     * it, which was necessary and not enough: the watching phone was never told whether the review had been asked for. Its screen rolled its own answer
     * instead - a coin flip for a batting review, and always "no" for a fielding one, because the online call passes an aiChance of zero - so it
     * announced "No review." and reported itself played over a review it was supposed to be watching. That is the "full review is not playing" he heard.
     *
     * The contract the phone reads now is "waiting" while the side that is deciding still has its window open, then "yes" or "no", on both review
     * payloads. This test pins the three states in order on the phone that is deciding, which is the same value the watching phone is given, and the
     * rule patch 352 built with it: the report stays up until the phone playing it says it has finished.
     */
    @Test
    fun aReviewCarriesItsAnswerAndWaitsForThePhoneThatPlaysIt() {
        // Patch 423: seeded for the same reason as the test above.
        for (seed in 1L..60L) {
            val (m, seat) = seededPersonMatch(seed)
            m.start()
            m.pitchReportRead(seat)
            var now = System.currentTimeMillis()
            for (i in 1..20000) {
                val v = m.view(seat)
                if (v["yourTurn"] == true && v["phase"] == "review") {
                    val before = objectAt(v, "review")
                        ?: throw AssertionError("a review was on and the phone was given nothing to draw")
                    assertEquals("a review that has not been answered yet must say so", "waiting", before["answered"])
                    val asked = m.review(seat, true)
                    assertTrue("the review was refused: " + asked.error, asked.ok)
                    val after = objectAt(m.view(seat), "review")
                        ?: throw AssertionError("the review left the screen the moment it was answered, so it could not be played out")
                    assertEquals("the review was asked for and the phone was not told", "yes", after["answered"])
                    assertEquals("the review did not stay on the screen after the answer", "review", m.view(seat)["phase"])
                    val played = m.reviewPlayed(seat)
                    assertTrue("the phone saying it had played the review was refused: " + played.error, played.ok)
                    assertTrue("the review was still on the screen after the phone had played it", m.view(seat)["phase"] != "review")
                    return
                }
                answerAsThePhone(m, seat, if (i % 2 == 0) i else -1)
                now += 1000L
                m.tick(now)
                if (m.phase.name == "FINISHED") break
            }
        }
        throw AssertionError("sixty seeds and no review was offered, so the answer it carries could not be tested")
    }

    /**
     * Patch 420: the fielding side's review, actually played.
     *
     * He reported on 12 December that a review starts and is skipped before he can act on it. Patches 350 to 356 fixed what the suite could see, and what the suite
     * could see was not this: answerAsThePhone turns every appeal down, so the umpire is never asked, never says not out, and askFieldReview is never reached. The
     * fielding review has therefore never been played by this suite at all, in either of its two shapes - the side that is asked and the side that only watches.
     *
     * This test takes the appeal, so the umpire has a chance to say not out, and then plays the offer out: the answer the payload carries before and after it is
     * given, and the rule patch 355 built, that the review stays on the screen until the phone playing it says it has finished.
     */
    /**
     * Patch 426: a wicket asks the batting side who comes in, checked at the moment the wicket is committed.
     *
     * He reported that an online wicket brings no batsman picker. Offline asks (ui/match/SelectionScreens.kt NewBatsmanScreen) and the server has a PICK phase for it,
     * so the question is why the phase is never reached. The engine sets a pending dismissal only when the batting side is the state's own user team, and start() gives
     * a match between two people an observer id because neither seat is "the" user (OnlineMatch.kt:599), so in the match he actually plays the pick branch in settle()
     * never saw a wicket at all. A match against the computer does set one, which is why a suite that had only ever played that shape never saw this.
     *
     * This test does not search a match for a pick. It reads the score before and after every single call a phone makes, and the moment a wicket is committed it looks
     * at the batting side's screen. Nothing can be bowled in between and no pick can be answered unseen, so a pass is the branch itself rather than a hope that some
     * ball happened to meet it. Both shapes are played: the two-person match is the one that was broken, and the match against the computer is the one that has to keep
     * working.
     */
    /**
     * Patch 428: the bowler list says why a man is not on it.
     *
     * He reported that exactly one bowler was missing from the online list and nothing said why. The list is right: it leaves out the man who bowled the
     * last over, and anyone who has used his overs. What was missing was the reason. This test stands on the screen the bowling side is given at an over
     * and asks two things of the words the server sends with it: the man who cannot bowl is named, and no man who can bowl is.
     */
    /**
     * Patch 429: the person bowling chooses the next bowler, and the list only ever leaves out the man who bowled the last over.
     *
     * He reported that one bowler was missing from the online bowler list from the second pick onward, that the man was always a high-rated one, that
     * he was never the bowler of the last over, and that he never came back. The cause is the engine's end-of-over step (MatchSimulation.endOfOver,
     * the branch at line 263): it asks whether the bowling side is the state's user team, and in a match between two people it never is, because
     * start() gave the state an observer id (OnlineMatch.kt:601). So the AI quietly changed the bowler at every over, and the picker then left out
     * "the current bowler" - the AI's man, who had not bowled a ball. When the person picked someone else, the AI's man never bowled and the AI picked
     * him again next over, so he was missing at every pick and never came back. Offline the bowling side is the user team, so it asks; that is why this
     * only ever happened online.
     *
     * Two people, and a different man each over, so the overs cap is exercised instead of one man being handed the ball again and again.
     */
    /**
     * Patch 430: one answer to "who is choosing", and the proof that nothing offline moves.
     *
     * The engine used to ask every branch the same question - is this side the state's user team - which a match between two people can never answer yes to.
     * The answer now comes from the state: the user team as before, or a team the server said has a person in it. In an ordinary match that second set is empty,
     * so the answer is the old expression exactly, and this test pins that on both sides rather than assuming it.
     */
    @Test
    fun theStateAnswersWhoIsChoosing() {
        val teams = CricketData.getAllTeams().filter { it.players.size >= 11 }
        require(teams.size >= 2) { "the game needs at least two teams for this test" }
        val stadium = StadiumData.getAllStadiums().first()
        val weather = WeatherSnapshot(WeatherCondition.CLEAR, 25, 50, 10, 0, false)
        val a = teams[0]
        val b = teams[1]
        val offline = MatchStateMachine.createNewMatch(
            MatchFormat.T20, stadium.pitchType, a, b, a.id, TossDecision.BAT, stadium.id, weather
        )
        assertEquals("the ordinary match's own side stopped choosing", true, offline.choosesFor(a.id))
        assertEquals("the ordinary match's other side started choosing", false, offline.choosesFor(b.id))
        assertEquals(
            "the answer is not the old expression for the user's side",
            a.id == offline.userTeam.id && offline.userSelects, offline.choosesFor(a.id)
        )
        assertEquals(
            "the answer is not the old expression for the other side",
            b.id == offline.userTeam.id && offline.userSelects, offline.choosesFor(b.id)
        )
        // A match between two people: neither seat is the user team, and both have a person in them.
        val online = offline.copy(userTeam = offline.userTeam.copy(id = "observer"), choosingTeamIds = setOf(a.id, b.id))
        assertEquals("the person batting was not given his own choice", true, online.choosesFor(a.id))
        assertEquals("the person bowling was not given his own choice", true, online.choosesFor(b.id))
        // A copy carries the answer, which is how a new innings and a Super Over are built. If this ever fails, a person's side silently goes back to the
        // computer choosing, which is the bug patches 426 and 429 were.
        val nextInnings = online.copy(currentInnings = 2)
        assertEquals("the answer was lost when the state was copied", true, nextInnings.choosesFor(a.id))
        assertEquals("the answer was lost when the state was copied", true, nextInnings.choosesFor(b.id))
    }

    /**
     * Patch 430: a Super Over is still a person choosing, and it is built by the real code that builds one.
     *
     * This is the place the refactor could go quietly wrong. A Super Over is not a new match: it is the same state, copied, and if the copy dropped the set of
     * teams whose person chooses, both sides would silently go back to the computer choosing for them - the exact bug patches 426 and 429 were, in the one
     * part of a match that is easy to forget. So this builds the Super Over through SuperOver.nominateBoth, which is what the server calls, rather than
     * asserting on a bare copy.
     */
    @Test
    fun aSuperOverIsStillAPersonChoosing() {
        val teams = CricketData.getAllTeams().filter { it.players.size >= 11 }
        require(teams.size >= 2) { "the game needs at least two teams for this test" }
        val stadium = StadiumData.getAllStadiums().first()
        val weather = WeatherSnapshot(WeatherCondition.CLEAR, 25, 50, 10, 0, false)
        val a = teams[0]
        val b = teams[1]
        val started = MatchStateMachine.createNewMatch(
            MatchFormat.T20, stadium.pitchType, a, b, a.id, TossDecision.BAT, stadium.id, weather
        )
        // A match between two people, as the server builds it: no user team, both sides in the choosing set.
        val online = started.copy(userTeam = started.userTeam.copy(id = "observer"), choosingTeamIds = setOf(a.id, b.id))
        val first = SuperOver.aiNomination(a, emptyList())
        val second = SuperOver.aiNomination(b, emptyList())
        val superOver = SuperOver.nominateBoth(online, a, b, first, second)
        assertEquals(
            "the Super Over lost the person on the side that was choosing, so the computer would pick for him",
            true, superOver.choosesFor(a.id)
        )
        assertEquals(
            "the Super Over lost the person on the other side",
            true, superOver.choosesFor(b.id)
        )
        assertEquals(
            "a team that is not in this match was treated as having a person in it",
            false, superOver.choosesFor("a-team-that-is-not-in-this-match")
        )
    }

    /**
     * Patch 431: a wicket in a Super Over still asks the person it belongs to.
     *
     * The Super Over is the one part of a match that is built by copying the state, and its batting side is a copy holding only the three nominated batters. That
     * makes it the one place a person's side could quietly go back to the computer choosing for him, which is the fault patches 426 and 429 were. The copy test
     * above pins the state itself through the code the server calls; this plays a Super Over to its first wicket, because only a played one catches a wrapper that
     * drops the answer on the way in.
     *
     * A one-over match, so a tie and a Super Over are ordinary rather than a rarity, and every appeal is taken, because the harness's own phone declines them and a
     * Super Over with no wicket in it proves nothing. The seed is searched for once and used from then on: the first match that ties, then loses a wicket in its
     * Super Over, is the one this test plays every run.
     */
    @Test
    fun aWicketInASuperOverStillAsksThePersonWhoComesIn() {
        val teams = CricketData.getAllTeams().filter { it.players.size >= 11 }
        require(teams.size >= 2) { "the game needs at least two teams for this test" }
        val stadium = StadiumData.getAllStadiums().first()
        for (seed in 1L..120L) {
            val home = Seat(1L, "Home", teams[0], bot = false)
            val away = Seat(2L, "Away", teams[1], bot = false)
            val m = OnlineMatch("super-pick-" + seed, "ONE_OVER", MatchFormat.ONE_OVER, home, away, false, stadium, Difficulty.MEDIUM, Random(seed))
            m.start()
            m.pitchReportRead(home)
            m.pitchReportRead(away)
            var now = System.currentTimeMillis()
            var inSuperOver = false
            var askedInSuperOver = false
            for (i in 1..20000) {
                if (m.phase.name == "SUPER_OVER") inSuperOver = true
                if (inSuperOver) {
                    for (seat in listOf(home, away)) {
                        val v = m.view(seat)
                        if (v["yourTurn"] != true || v["phase"] != "pick") continue
                        val pick = objectAt(v, "pick")
                            ?: throw AssertionError("a Super Over pick with nothing on the screen, so the phone draws nothing")
                        // Only the man coming in after the wicket is the thing being proved; anything else the phone answers itself.
                        if ((pick["kind"] as? String) != "batsman") continue
                        val ids = objectsAt(pick, "players").mapNotNull { it["id"] as? String }
                        assertTrue("a Super Over wicket and nobody offered to come in", ids.isNotEmpty())
                        val answered = m.pickBatsman(seat, ids[0])
                        assertTrue("the Super Over pick was refused: " + answered.error, answered.ok)
                        askedInSuperOver = true
                    }
                }
                for (seat in listOf(home, away)) {
                    val v = m.view(seat)
                    if (v["yourTurn"] == true && v["phase"] == "appeal") {
                        val appealed = m.appeal(seat, true)
                        assertTrue("the appeal was refused: " + appealed.error, appealed.ok)
                    } else {
                        answerAsThePhone(m, seat, if (i % 2 == 0) i else -1, batFirst = false)
                    }
                }
                now += 1000L
                m.tick(now)
                if (m.phase.name == "FINISHED") break
            }
            if (askedInSuperOver) return
        }
        throw AssertionError("a hundred and twenty one-over matches and not one Super Over wicket that asked the person, so nothing was tested")
    }

    /**
     * Patch 538: a side of two people. The captain keeps the bowlers and a partner takes everyone else, which is the shape a side of two has: the partner
     * bats every ball his side faces, the captain bowls every ball it sends down, and each of them must be asked only for his own. The assertions are the two
     * that would catch a side where everybody is asked for everything: no phone is ever given a ball it does not control, and both jobs are actually played.
     */
    @Test
    fun aSideOfTwoPeopleSplitsTheBattingFromTheBowling() {
        val teams = CricketData.getAllTeams().filter { it.players.size >= 11 }
        require(teams.size >= 2) { "the game needs at least two teams for this test" }
        val stadium = StadiumData.getAllStadiums().first()
        var partnerBatted = 0
        var captainBowled = 0
        var finished = 0
        for (seed in 1L..6L) {
            val home = Seat(1L, "Home", teams[0], bot = false)
            val away = Seat(2L, "Away", teams[1], bot = false)
            val m = OnlineMatch("two-people-" + seed, "T20", MatchFormat.T20, home, away, false, stadium, Difficulty.MEDIUM, Random(seed))
            // The second person joins before the first ball, and the two of them divide the eleven by role.
            val partner = Member(3L, "Partner")
            home.members.add(partner)
            val captain = home.captain
            val xi = home.matchTeam.players
            partner.owns.addAll(xi.filter { it.role.name != "BOWLER" }.map { it.id })
            captain.owns.clear()
            captain.owns.addAll(xi.filter { it.role.name == "BOWLER" }.map { it.id })
            assertTrue("the split left one of the two with nobody to control", captain.owns.isNotEmpty() && partner.owns.isNotEmpty())
            m.start()
            m.pitchReportRead(home, 1L)
            m.pitchReportRead(home, 3L)
            m.pitchReportRead(away, 2L)
            var now = System.currentTimeMillis()
            for (i in 1..20000) {
                for (person in listOf(captain, partner, away.captain)) {
                    val seat = if (person.userId == away.captain.userId) away else home
                    val v = m.view(seat, person)
                    val showing = v["phase"] as? String
                    if (v["yourTurn"] == true) {
                        if (showing == "shot" || showing == "tap") {
                            val striker = v["strikerId"] as? String
                            assertTrue(
                                person.username + " was asked to play a ball he does not control: the striker is " + striker,
                                person.ownsPlayer(striker)
                            )
                            if (person.userId == partner.userId) partnerBatted++
                        }
                        if (showing == "delivery") {
                            val bowler = (objectAt(v, "bowler")?.get("id") as? String)
                            assertTrue(
                                person.username + " was asked to bowl a ball he does not control: the bowler is " + bowler,
                                person.ownsPlayer(bowler)
                            )
                            if (person.userId == captain.userId) captainBowled++
                        }
                    }
                    answerAsThePhone(m, seat, if (i % 2 == 0) i else -1, batFirst = false, by = person.userId)
                }
                now += 1000L
                m.tick(now)
                if (m.phase.name == "FINISHED") { finished++; break }
            }
            assertEquals("the match with two people on one side did not finish", "FINISHED", m.phase.name)
        }
        assertTrue("six matches and the partner never faced a ball", partnerBatted > 0)
        assertTrue("six matches and the captain never bowled a ball", captainBowled > 0)
        assertEquals("six matches, not all of them finished", 6, finished)
    }

    /**
     * Patch 539: the lobby. A match between friends opens there, a captain asks his friends, they join, he gives out the parts, and the match starts only
     * when both captains say so. The two things worth proving are the two that would be quiet faults: that a stranger cannot join a side he was not asked
     * to, and that every player of the eleven belongs to somebody once the parts are given out.
     */
    @Test
    fun theLobbyBringsASideTogetherAndStartsTheMatch() {
        val teams = CricketData.getAllTeams().filter { it.players.size >= 11 }
        require(teams.size >= 2) { "the game needs at least two teams for this test" }
        val stadium = StadiumData.getAllStadiums().first()
        val home = Seat(1L, "Home", teams[0], bot = false)
        val away = Seat(2L, "Away", teams[1], bot = false)
        val m = OnlineMatch("lobby-1", "T20", MatchFormat.T20, home, away, false, stadium, Difficulty.MEDIUM, Random(3), teamLobby = true)
        assertEquals("a match between friends does not open in the lobby", "LOBBY", m.phase.name)
        assertEquals("somebody nobody asked was let into a side", "not_invited", m.joinLobby(9L, "Stranger").error)
        assertTrue("the captain could not ask a friend", m.invite(home, 1L, 3L, "Ravi").ok)
        assertTrue("the captain could not ask a second friend", m.invite(home, 1L, 4L, "Asha").ok)
        assertTrue("the other captain could not ask his friend", m.invite(away, 2L, 5L, "Sam").ok)
        assertTrue("a friend who was asked could not join", m.joinLobby(3L, "Ravi").ok)
        assertTrue("a second friend who was asked could not join", m.joinLobby(4L, "Asha").ok)
        assertTrue("the other side's friend could not join", m.joinLobby(5L, "Sam").ok)
        assertEquals("the home side does not hold three people", 3, home.members.size)
        assertEquals("the away side does not hold two people", 2, away.members.size)
        assertEquals("the match does not count five phones", 5, m.phoneCount())
        // Only the captain gives out the parts, and a part is a set of his own eleven.
        assertTrue("an ordinary member gave out a part", !m.setPart(home, 3L, "Ravi", listOf(home.matchTeam.players[0].id), null).ok)
        val batters = home.matchTeam.players.filter { it.role.name != "BOWLER" }.map { it.id }.toSet()
        assertTrue("the captain could not give the batting to a friend", m.setPart(home, 1L, "Ravi", null, "batting").ok)
        assertEquals("the batting is not the friend's", batters, home.member(3L)!!.owns.toSet())
        assertTrue("the captain could not give the bowling to another friend", m.setPart(home, 1L, "Asha", null, "bowling").ok)
        // The match does not start until both captains have said so.
        assertTrue("the captain's start was refused", m.startLobby(home, 1L).ok)
        assertEquals("one captain's start was enough", "LOBBY", m.phase.name)
        assertTrue("the other captain's start was refused", m.startLobby(away, 2L).ok)
        assertEquals("both captains started and the match did not begin", "TOSS", m.phase.name)
        val all = home.members.flatMap { it.owns }.toSet()
        assertEquals("a player of the eleven was left with nobody", home.matchTeam.players.map { it.id }.toSet(), all)
    }

    @Test
    fun thePersonBowlingChoosesEachOverAndOnlyTheLastBowlerIsLeftOut() {
        val teams = CricketData.getAllTeams().filter { it.players.size >= 11 }
        require(teams.size >= 2) { "the game needs at least two teams for this test" }
        val stadium = StadiumData.getAllStadiums().first()
        for (seed in 1L..20L) {
            val home = Seat(1L, "Home", teams[0], bot = false)
            val away = Seat(2L, "Away", teams[1], bot = false)
            val m = OnlineMatch("bowler-choice-" + seed, "T20", MatchFormat.T20, home, away, false, stadium, Difficulty.MEDIUM, Random(seed))
            m.start()
            m.pitchReportRead(home)
            m.pitchReportRead(away)
            var now = System.currentTimeMillis()
            var picks = 0
            // The man who actually bowled the last ball, taken from the ball itself. Not the man this test chose and not the state's "current
            // bowler": in a two-person match that field can hold the AI's pick of a man who has not bowled, which is the fault being tested.
            var lastBowled: String? = null
            var lastOverSeen = -1
            val lastOvers = HashMap<String, Int>()
            for (i in 1..20000) {
                var asked = false
                for (seat in listOf(home, away)) {
                    val v = m.view(seat)
                    val showing = v["phase"] as? String
                    if (showing == "delivery" || showing == "shot" || showing == "appeal" || showing == "fielding" || showing == "run" || showing == "tap") {
                        (objectAt(v, "bowler")?.get("id") as? String)?.let { lastBowled = it }
                    }
                    val sc = objectAt(v, "score")
                    val ov = (sc?.get("overs") as? Number)?.toInt() ?: -1
                    if (ov != lastOverSeen) {
                        lastOverSeen = ov
                    }
                    val options = objectsAt(v, "bowlerOptions")
                    for (o in options) {
                        val id = o["id"] as? String ?: continue
                        lastOvers[id] = (o["overs"] as? Number)?.toInt() ?: 0
                    }
                    if (v["yourTurn"] == true && v["phase"] == "bowler" && options.isNotEmpty()) {
                        val offered = options.mapNotNull { it["id"] as? String }
                        val bowlers = seat.matchTeam.players.filter { it.role.name == "BOWLER" || it.role.name == "ALL_ROUNDER" }
                        for (man in bowlers.filter { it.id !in offered }) {
                            assertTrue(
                                "a bowler who did not bowl the last over was left off the list: " + man.name +
                                    ", overs " + (lastOvers[man.id] ?: -1) + ", last over bowled by " + lastBowled +
                                    ", innings " + v["innings"] + ", over " + objectAt(v, "score")?.get("overs") +
                                    ", balls " + objectAt(v, "score")?.get("balls") + ", current " + objectAt(v, "bowler")?.get("name") +
                                    ", picks " + picks,
                                man.id == lastBowled || (lastOvers[man.id] ?: 0) >= 4
                            )
                        }
                        val chosen = offered[picks % offered.size]
                        val answered = m.chooseBowler(seat, chosen)
                        assertTrue("the bowler choice was refused: " + answered.error, answered.ok)
                        picks++
                        asked = true
                        break
                    }
                }
                if (!asked) {
                    for (seat in listOf(home, away)) answerAsThePhone(m, seat, if (i % 2 == 0) i else -1, batFirst = false)
                }
                now += 1000L
                m.tick(now)
                if (m.phase.name == "FINISHED") break
            }
            if (picks >= 3) return
        }
        throw AssertionError("twenty seeded matches and not one played three overs with a bowler picked each time, so nothing was tested")
    }

    @Test
    fun theBowlerScreenSaysWhyAManCannotBowl() {
        for (seed in 1L..40L) {
            val (m, seat) = seededPersonMatch(seed, MatchFormat.T20)
            m.start()
            m.pitchReportRead(seat)
            var now = System.currentTimeMillis()
            var checked = false
            for (i in 1..20000) {
                val v = m.view(seat)
                val options = objectsAt(v, "bowlerOptions")
                if (v["yourTurn"] == true && v["phase"] == "bowler" && options.isNotEmpty()) {
                    val notes = (v["bowlerNotes"] as? List<*>)?.mapNotNull { it as? String }.orEmpty()
                    if (notes.isNotEmpty()) {
                        val offered = options.mapNotNull { it["name"] as? String }
                        val lastBowler = objectAt(v, "bowler")?.get("name") as? String
                        assertTrue(
                            "no reason names the bowler who cannot bowl, who is the man who just bowled (" + lastBowler + "): " + notes,
                            lastBowler != null && notes.any { it.startsWith(lastBowler + " ") }
                        )
                        for (name in offered) {
                            assertTrue(
                                "a reason is given for a bowler who is on the list (" + name + "): " + notes,
                                notes.none { it.startsWith(name + " ") }
                            )
                        }
                        assertTrue("a reason that does not say he cannot bowl: " + notes, notes.all { it.contains("cannot bowl") })
                        checked = true
                        break
                    }
                }
                answerAsThePhone(m, seat, if (i % 2 == 0) i else -1, batFirst = false)
                now += 1000L
                m.tick(now)
                if (m.phase.name == "FINISHED") break
            }
            if (checked) return
        }
        throw AssertionError("forty seeded matches and no bowler screen with a man left off it, so nothing was tested")
    }

    @Test
    fun aWicketAsksTheBattingSideWhoComesIn() {
        val teams = CricketData.getAllTeams().filter { it.players.size >= 11 }
        require(teams.size >= 2) { "the game needs at least two teams for this test" }
        val stadium = StadiumData.getAllStadiums().first()
        var alone = 0
        var together = 0
        for (seed in 1L..8L) {
            val person = Seat(1L, "Home", teams[0], bot = false)
            val computer = Seat(2L, "Away", teams[1], bot = true)
            val one = OnlineMatch("pick-alone-" + seed, "ODI", MatchFormat.ODI, person, computer, false, stadium, Difficulty.MEDIUM, Random(seed))
            alone += picksAfterWickets(one, person, computer)
            val home = Seat(1L, "Home", teams[0], bot = false)
            val away = Seat(2L, "Away", teams[1], bot = false)
            val two = OnlineMatch("pick-together-" + seed, "ODI", MatchFormat.ODI, home, away, false, stadium, Difficulty.MEDIUM, Random(seed))
            together += picksAfterWickets(two, home, away)
        }
        assertTrue("not one wicket fell against the computer, so the shape that always worked was never tested", alone > 0)
        assertTrue("not one wicket fell between two people, so the shape he plays was never tested", together > 0)
    }

    /**
     * Plays one match to its end, and looks at the batting side's screen at the moment every wicket is committed. Returns how many picks it saw asked for.
     */
    private fun picksAfterWickets(m: OnlineMatch, home: Seat, away: Seat): Int {
        m.start()
        m.pitchReportRead(home)
        m.pitchReportRead(away)
        var now = System.currentTimeMillis()
        var asked = 0
        // The man a pick sent in is checked at the next look at the crease, because the screen that carries the two batsmen is not the pick screen.
        var expected: String? = null
        for (i in 1..20000) {
            // A tied match goes to a Super Over, which is its own innings with its own picks and its own two batsmen. That is not the shape this test is
            // about, so it stops here rather than reading the Super Over's wickets as the innings'.
            if (m.phase.name == "SUPER_OVER") break
            if (expected != null) {
                for (s in listOf(home, away)) {
                    val seen = m.view(s)
                    val striker = seen["strikerId"] as? String ?: continue
                    assertTrue(
                        "the batsman he picked did not walk in. picked " + expected + ", at the crease " + striker + " and " + seen["nonStrikerId"],
                        striker == expected || seen["nonStrikerId"] == expected
                    )
                    expected = null
                    break
                }
            }
            for (seat in listOf(home, away)) {
                val v = m.view(seat)
                val inningsBefore = (v["innings"] as? Number)?.toInt() ?: 1
                val before = wicketsOn(m, seat)
                // The harness turns every appeal down, and with a person fielding that means the umpire is never asked and the wicket is never given, so a match driven
                // that way has almost no wickets in it to look at. This one takes them.
                val acted = if (v["yourTurn"] == true && v["phase"] == "appeal") {
                    val appealed = m.appeal(seat, true)
                    assertTrue("the appeal was refused: " + appealed.error, appealed.ok)
                    "appeal"
                } else {
                    answerAsThePhone(m, seat, if (i % 2 == 0) i else -1)
                }
                if (acted == null) continue
                val after = m.view(seat)
                val inningsAfter = (after["innings"] as? Number)?.toInt() ?: 1
                if (wicketsOn(m, seat) <= before || inningsAfter != inningsBefore) continue
                if (m.phase.name == "FINISHED") continue
                // A wicket the computer loses needs no screen: it has no phone to draw a picker on. Only a person's wicket is the question this test asks.
                val homeView = m.view(home)
                if ((if (homeView["battingTeam"] == homeView["yourTeam"]) home else away).bot) continue
                val picked = pickIsAsked(m, home, away, "ball " + after["ballNo"] + " (" + after["lastBall"] + ")")
                if (picked != null) {
                    asked++
                    expected = picked
                }
            }
            now += 1000L
            m.tick(now)
            if (m.phase.name == "FINISHED") break
        }
        return asked
    }

    private fun wicketsOn(m: OnlineMatch, seat: Seat): Int =
        (objectAt(m.view(seat), "score")?.get("wickets") as? Number)?.toInt() ?: 0

    /**
     * The batting side's phone must be showing the pick for the batsman the wicket just took. False when the wicket owed no pick at all, which is only the wicket that
     * ended the innings: there is nobody left to bring in.
     */
    private fun pickIsAsked(m: OnlineMatch, home: Seat, away: Seat, where: String): String? {
        val homeView = m.view(home)
        val batSeat = if (homeView["battingTeam"] == homeView["yourTeam"]) home else away
        var v = m.view(batSeat)
        var guard = 0
        // A ball that raises a pop-up (a fifty, a hat-trick) is read first, exactly as an ordinary match shows it, and the pick comes after it.
        while (v["phase"] == "hold" && guard++ < 4) {
            val kind = objectAt(v, "hold")?.get("kind") as? String
            if (kind == "innings") return null
            for (s in listOf(home, away)) if (m.view(s)["phase"] == "hold") m.continueAfterHold(s)
            v = m.view(batSeat)
        }
        val wickets = (objectAt(v, "score")?.get("wickets") as? Number)?.toInt() ?: 0
        if (wickets >= 10) return null
        if (v["phase"] != "pick") {
            throw AssertionError(
                where + ": a wicket fell and the batting side was never asked who comes in. phase now: " + v["phase"] +
                    ", wickets " + wickets + ", ball " + v["ballNo"] + ", last ball: " + v["lastBall"]
            )
        }
        assertTrue(where + ": the pick after a wicket went to the phone that is not batting", v["yourTurn"] == true)
        val pick = objectAt(v, "pick")
            ?: throw AssertionError(where + ": a pick with nothing on the screen, so the phone draws nothing")
        assertEquals(where + ": a pick of the wrong kind after a wicket", "batsman", pick["kind"] as? String)
        val ids = objectsAt(pick, "players").mapNotNull { it["id"] as? String }
        assertTrue(where + ": the pick offers nobody to bring in", ids.isNotEmpty())
        // The man he chooses has to be the man who walks in. The middle of the list, not the first, so a list that happens to be sorted the way the computer
        // would have chosen cannot make this pass by luck.
        val chosen = ids[ids.size / 2]
        val answered = m.pickBatsman(batSeat, chosen)
        assertTrue(where + ": the pick was refused: " + answered.error, answered.ok)
        return chosen
    }

    @Test
    fun aFieldingReviewIsOfferedAnsweredAndPlayedOut() {
        // Seeded, because a fielding review needs the umpire to give a wicket not out and that is a dice roll (UmpireDecisions.umpireGivesOut: 0.82 on a good
        // LBW). An unseeded match is a coin toss on whether the state this test needs even happens, and a suite that fails one run in ten teaches nobody
        // anything. A seeded match plays the same match every run, so the seed list below is a search that has already been done: the first seed that reaches
        // a fielding review is the one this test uses, and it reaches it every time.
        val teams = CricketData.getAllTeams().filter { it.players.size >= 11 }
        val stadium = StadiumData.getAllStadiums().first()
        var seenAppeals = 0
        for (seed in 1L..60L) {
            val person = Seat(1L, "Home", teams[0], bot = false)
            val computer = Seat(2L, "Away", teams[1], bot = true)
            person.fieldingMode = "MANUAL"
            val m = OnlineMatch("fielding-review-" + seed, "ODI", MatchFormat.ODI, person, computer, false, stadium, Difficulty.MEDIUM, Random(seed))
            m.start()
            m.pitchReportRead(person)
            var now = System.currentTimeMillis()
            for (i in 1..20000) {
                val v = m.view(person)
                if (v["yourTurn"] == true && v["phase"] == "appeal") {
                    seenAppeals++
                    // The one thing the harness never does: appeal, so the umpire has to answer and can say not out.
                    val appealed = m.appeal(person, true)
                    assertTrue("the appeal was refused: " + appealed.error, appealed.ok)
                } else if (v["yourTurn"] == true && v["phase"] == "field_review") {
                    val fr = objectAt(v, "fieldReview")
                        ?: throw AssertionError("a fielding review was on and the phone was given nothing to draw")
                    assertEquals("a fielding review that has not been answered yet must say so", "waiting", fr["answered"])
                    val answered = m.fieldReview(person, true)
                    assertTrue("the fielding review was refused: " + answered.error, answered.ok)
                    val after = objectAt(m.view(person), "fieldReview")
                        ?: throw AssertionError("the fielding review left the screen the moment it was answered, so it could not be played out")
                    assertEquals("the fielding review was asked for and the phone was not told", "yes", after["answered"])
                    assertEquals("the fielding review did not stay on the screen after the answer", "field_review", m.view(person)["phase"])
                    val played = m.fieldReviewPlayed(person)
                    assertTrue("the phone saying it had played the fielding review was refused: " + played.error, played.ok)
                    assertTrue(
                        "the fielding review was still on the screen after the phone had played it",
                        m.view(person)["phase"] != "field_review"
                    )
                    return
                } else {
                    answerAsThePhone(m, person, if (i % 2 == 0) i else -1, batFirst = false)
                }
                now += 1000L
                m.tick(now)
                if (m.phase.name == "FINISHED") break
            }
        }
        throw AssertionError("none of the sixty seeds offered a fielding review (appeals seen: " + seenAppeals + "), so the offer could not be tested")
    }

    /**
     * Patch 346: the fielding side's own hands, actually played. Full manual fielding, so a ball the batter scores one,
     * two or three off goes to his hands for a stop, and a catch, stumping or run out goes to them too.
     *
     * He fields first. A computer that wins the toss bats, and when the person wins it he chooses to bowl, so the innings
     * he fields is the computer's own first innings from its first ball. That matters: the chase this suite used to play
     * was over in five overs of dots, boundaries and wickets, and a fielding chance needs a ball worth one to three.
     */
    @Test
    fun aPersonFieldingForHimselfGetsTheChanceAndFinishes() {
        val (m, seat) = personMatch(format = MatchFormat.ODI, fieldingMode = "FULL_MANUAL")
        assertEquals("the test set his fielding to FULL_MANUAL but the seat the server holds says otherwise", "FULL_MANUAL", m.seatA.fieldingMode)
        val (ticks, seen) = playAsThePhoneCounting(m, seat, vary = true, idleRule = true, batFirst = false)
        assertTrue("the match finished without a single tick", ticks > 0)
        assertTrue("he never bowled, so no fielding chance could be offered: " + seen, seen.contains("delivery"))
        assertTrue(
            "his full manual fielding was on for the whole match and the server never put a fielding chance in front of him. What it did ask for: " + seen,
            seen.any { it.startsWith("fielding:") }
        )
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

    /**
     * Patch 423: a seeded match with a person in the first seat and the computer in the second.
     *
     * Patch 420 showed what an unseeded review test costs. Every unseeded test in this class draws from one shared random sequence, so adding a method
     * changes how much of it each test consumes, and a review test that passed yesterday can fail today with nothing wrong in the code - which teaches
     * whoever reads a red run to ignore it. A review is a dice roll (the umpire's answer, the ball, the batter's timing), so the tests that need one
     * search seeds instead: the same seed plays the same match every run, and the search is paid for once, here, not on every run.
     */
    private fun seededPersonMatch(
        seed: Long,
        format: MatchFormat = MatchFormat.ODI,
        fieldingMode: String = "AUTOMATIC",
        runningMode: String = "AUTO"
    ): Pair<OnlineMatch, Seat> {
        val teams = CricketData.getAllTeams().filter { it.players.size >= 11 }
        require(teams.size >= 2) { "the game needs at least two teams for this test" }
        val person = Seat(1L, "Home", teams[0], bot = false)
        val computer = Seat(2L, "Away", teams[1], bot = true)
        person.runningMode = runningMode
        person.fieldingMode = fieldingMode
        val stadium = StadiumData.getAllStadiums().first()
        val match = OnlineMatch("seeded-person-" + seed, format.name, format, person, computer, false, stadium, Difficulty.MEDIUM, Random(seed))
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

    // ---------------------------------------------------------------------------------------------------------------
    // THE SCORECARD INVARIANTS
    //
    // A phase that stops moving is one way this machine goes wrong. The other is a scorecard no cricket match could
    // produce: runs that do not add up, extras that do not match their parts, a wicket nobody lost, an innings that
    // carries on after the tenth wicket. These are the whole-card checks: every figure on the card is compared with the
    // other figures on the same card, after every reading of a real match. The second test proves each one can fail by
    // feeding it a card that is deliberately wrong - a check that has never failed proves nothing.
    //
    // The per-ball checks are deliberately NOT here. The machine can bowl more than one delivery between two readings of
    // the card, so anything that assumes one ball per reading has to be designed against that first; that is separate
    // work.
    // ---------------------------------------------------------------------------------------------------------------

    /** Everything that must be true of an innings card, in plain words. Empty means nothing is wrong. */
    private fun inningsProblems(card: InningsData, wicketsAllowed: Int = 10): List<String> {
        val problems = mutableListOf<String>()
        val batRuns = card.batsmanStats.sumOf { it.runs }
        if (card.totalRuns != batRuns + card.extras.total) {
            problems.add("the innings has " + card.totalRuns + " runs, the batters made " + batRuns + " and the extras are " + card.extras.total)
        }
        val e = card.extras
        if (e.total != e.wides + e.noBalls + e.byes + e.legByes) {
            problems.add("the extras add up to " + e.total + " but the parts are " + e.wides + " wides, " + e.noBalls + " no-balls, " + e.byes + " byes and " + e.legByes + " leg byes")
        }
        if (card.totalWickets > wicketsAllowed) {
            problems.add("the innings has " + card.totalWickets + " wickets, more than the " + wicketsAllowed + " allowed")
        }
        val outBatters = card.batsmanStats.count { it.isOut }
        if (outBatters != card.totalWickets) {
            problems.add("the card says " + card.totalWickets + " wickets but " + outBatters + " batters are marked out")
        }
        if (card.fallOfWickets.size != card.totalWickets) {
            problems.add("the card says " + card.totalWickets + " wickets but it has " + card.fallOfWickets.size + " falls of wicket")
        }
        val bowlerWickets = card.bowlerStats.sumOf { it.wickets }
        if (bowlerWickets > card.totalWickets) {
            problems.add("the bowlers have " + bowlerWickets + " wickets between them but the innings has " + card.totalWickets)
        }
        val bowlerBalls = card.bowlerStats.sumOf { it.overs * 6 + it.balls }
        val inningsBalls = card.totalOvers * 6 + card.totalBalls
        if (bowlerBalls != inningsBalls) {
            problems.add("the bowlers bowled " + bowlerBalls + " balls but the innings is " + inningsBalls + " balls old")
        }
        // A batter faces a no-ball but never a wide, and the legal-ball count leaves both out, so the identity is
        // legal balls plus no-balls: two no-balls mean two more balls faced than the innings is legal balls old.
        val faced = card.batsmanStats.sumOf { it.ballsFaced }
        if (faced != inningsBalls + e.noBalls) {
            problems.add("the batters faced " + faced + " balls but the innings is " + inningsBalls + " legal balls and " + e.noBalls + " no-balls old")
        }
        val conceded = card.bowlerStats.sumOf { it.runsConceded }
        if (conceded != card.totalRuns - e.byes - e.legByes) {
            problems.add("the bowlers conceded " + conceded + " but the innings scored " + card.totalRuns + ", of which " + (e.byes + e.legByes) + " did not come off the bowler")
        }
        val wideParts = card.bowlerStats.sumOf { it.wides }
        val noBallParts = card.bowlerStats.sumOf { it.noBalls }
        if (wideParts != e.wides || noBallParts != e.noBalls) {
            problems.add("the card has " + e.wides + " wides and " + e.noBalls + " no-balls but the bowlers are charged with " + wideParts + " and " + noBallParts)
        }
        val boundaryRuns = card.batsmanStats.sumOf { it.fours * 4 + it.sixes * 6 }
        if (boundaryRuns > batRuns) {
            problems.add("the batters' boundaries come to " + boundaryRuns + " runs but they only made " + batRuns)
        }
        return problems
    }

    /** Plays a whole match, checking the scorecard after every ball. */
    private fun checkTheCardEveryBall(seed: Long) {
        val (m, seat) = seededMatch(seed)
        m.start()
        m.pitchReportRead(seat)
        val label = "seed " + seed
        // There is no scorecard until the toss is over and the innings has begun, so the baseline is the first card
        // that appears rather than one demanded before the first ball.
        var before: InningsData? = null
        var ticks = 0
        while (m.phase.name != "FINISHED" && ticks < 20000) {
            ticks++
            answerAsThePhone(m, seat)
            m.tick(System.currentTimeMillis() + ticks * 1000L)
            val after = m.inningsCard() ?: continue
            val was = before
            if (was == null) {
                before = after
                continue
            }
            if (after.battingTeamId == was.battingTeamId) {
                for (p in inningsProblems(after)) throw AssertionError(label + ", at " + after.totalOvers + "." + after.totalBalls + ": " + p)
            } else {
                for (p in inningsProblems(was)) throw AssertionError(label + ": the innings that just ended was wrong: " + p)
            }
            before = after
        }
        assertEquals(label + ": the match did not finish", "FINISHED", m.phase.name)
        val last = before ?: throw AssertionError(label + ": the match finished without ever showing a scorecard")
        for (p in inningsProblems(last)) throw AssertionError(label + ": the last innings was wrong at the end: " + p)
    }

    @Test
    fun theScorecardAlwaysAddsUp() {
        for (seed in listOf(11L, 424242L, 99L)) {
            checkTheCardEveryBall(seed)
        }
    }

    /**
     * Proves each check above can fail. Every card here is a real one with one thing deliberately broken, and every
     * break must be reported. If one of these passes silently, that check is too weak and has to be rewritten.
     */
    @Test
    fun theChecksWouldCatchABrokenScorecard() {
        val (m, seat) = seededMatch(7L)
        playAsThePhone(m, seat)
        val real = m.inningsCard() ?: throw AssertionError("there was no card to test the checks with")
        assertTrue("a real card failed the checks: " + inningsProblems(real), inningsProblems(real).isEmpty())
        val broken = listOf(
            "a run in the total that no batter made" to real.copy(totalRuns = real.totalRuns + 1),
            "extras that do not add up" to real.copy(extras = real.extras.copy(total = real.extras.total + 1)),
            "a wicket in the total that no batter lost" to real.copy(totalWickets = real.totalWickets + 1),
            "runs on a batter's card that are not in the total" to real.copy(batsmanStats = real.batsmanStats.mapIndexed { i, b -> if (i == 0) b.copy(runs = b.runs + 1) else b }),
            "more wickets than an innings allows" to real.copy(totalWickets = 11)
        )
        for ((what, card) in broken) {
            assertTrue("the checks missed " + what, inningsProblems(card).isNotEmpty())
        }
        assertTrue("the wickets limit is not checked at all", inningsProblems(real, wicketsAllowed = 0).isNotEmpty())
    }

    // ---------------------------------------------------------------------------------------------------------------
    // THE CARD AGAINST THE BALL-BY-BALL RECORD
    //
    // The checks above compare the card with itself. These compare it with the deliveries that produced it: the engine
    // already keeps every ball of the innings, so the card can be checked against the record ball by ball instead of
    // against a second reading of itself. That matters because the machine can bowl more than one delivery between two
    // readings, which is what made an earlier attempt at per-ball checks wrong about correct cricket.
    // ---------------------------------------------------------------------------------------------------------------

    /** Every way the innings card must agree with the deliveries that produced it. Empty means they agree. */
    private fun recordProblems(card: InningsData, balls: List<BallOutcome>): List<String> {
        val problems = mutableListOf<String>()
        val legal = balls.count { !it.isWide && !it.isNoBall }
        val inningsBalls = card.totalOvers * 6 + card.totalBalls
        if (legal != inningsBalls) {
            problems.add("the record has " + legal + " legal deliveries but the innings is " + inningsBalls + " balls old")
        }
        // Patch 655: card.extras.wides is RUNS, not a count of wide balls. Patch 601 made a wide worth one, two, three or five,
        // and MatchStats adds what the ball was worth to the column ("the column takes what the ball was worth, not one"),
        // because a scorecard's extras are runs and a bowler's wides column is what he conceded. This check compared a count of
        // wide balls with that sum, so it passed only while every wide happened to be worth exactly one. It found a two-run wide
        // at seed 424242 on 24 December and refused a patch that had nothing to do with it. What the record's wide balls are worth
        // is what the card must say.
        val wideRuns = balls.filter { it.isWide }.sumOf { it.extraRuns }
        if (wideRuns != card.extras.wides) {
            problems.add("the record's wide balls are worth " + wideRuns + " runs but the card says " + card.extras.wides)
        }
        val noBalls = balls.count { it.isNoBall }
        if (noBalls != card.extras.noBalls) problems.add("the record has " + noBalls + " no-balls but the card says " + card.extras.noBalls)
        val byes = balls.sumOf { it.byes }
        if (byes != card.extras.byes) problems.add("the record has " + byes + " byes but the card says " + card.extras.byes)
        val legByes = balls.sumOf { it.legByes }
        if (legByes != card.extras.legByes) problems.add("the record has " + legByes + " leg byes but the card says " + card.extras.legByes)

        val offTheBat = balls.sumOf { it.runs }
        val onTheCards = card.batsmanStats.sumOf { it.runs }
        if (offTheBat != onTheCards) {
            problems.add("the record has " + offTheBat + " runs off the bat but the batters' cards add up to " + onTheCards)
        }
        val byBatter = balls.groupBy { it.batsmanId }
        for (b in card.batsmanStats) {
            val his = byBatter[b.playerId] ?: emptyList()
            val runs = his.sumOf { it.runs }
            if (runs != b.runs) {
                problems.add(b.playerName + " scored " + runs + " in the record but the card says " + b.runs)
            }
            val faced = his.count { !it.isWide }
            if (faced != b.ballsFaced) {
                problems.add(b.playerName + " faced " + faced + " balls in the record but the card says " + b.ballsFaced)
            }
            val fours = his.count { it.runs == 4 && !it.isWide }
            if (fours != b.fours) problems.add(b.playerName + " hit " + fours + " fours in the record but the card says " + b.fours)
            val sixes = his.count { it.runs == 6 }
            if (sixes != b.sixes) problems.add(b.playerName + " hit " + sixes + " sixes in the record but the card says " + b.sixes)
        }
        for ((id, his) in byBatter) {
            if (card.batsmanStats.none { it.playerId == id } && his.any { it.runs != 0 || !it.isWide }) {
                problems.add("the record has balls faced by " + id + ", who has no card")
            }
        }

        val wickets = balls.count { it.isWicket }
        if (wickets != card.totalWickets) {
            problems.add("the record has " + wickets + " wickets but the card says " + card.totalWickets)
        }
        val bowlerWickets = balls.count { it.isWicket && it.dismissalType != DismissalType.RUN_OUT }
        val cardBowlerWickets = card.bowlerStats.sumOf { it.wickets }
        if (bowlerWickets != cardBowlerWickets) {
            problems.add("the bowlers have " + bowlerWickets + " wickets in the record but the card says " + cardBowlerWickets)
        }
        for (bs in card.bowlerStats) {
            val his = balls.filter { it.bowlerId == bs.playerId }
            val bowled = his.count { !it.isWide && !it.isNoBall }
            if (bowled != bs.overs * 6 + bs.balls) {
                problems.add(bs.playerName + " bowled " + bowled + " balls in the record but the card says " + (bs.overs * 6 + bs.balls))
            }
            val conceded = his.sumOf { it.runs + it.extraRuns - it.byes - it.legByes }
            if (conceded != bs.runsConceded) {
                problems.add(bs.playerName + " conceded " + conceded + " in the record but the card says " + bs.runsConceded)
            }
        }
        return problems
    }

    /** Plays a whole match, checking the card against the ball-by-ball record after every ball. */
    private fun checkTheRecordEveryBall(seed: Long) {
        val (m, seat) = seededMatch(seed)
        m.start()
        m.pitchReportRead(seat)
        val label = "seed " + seed
        var ticks = 0
        while (m.phase.name != "FINISHED" && ticks < 20000) {
            ticks++
            answerAsThePhone(m, seat)
            m.tick(System.currentTimeMillis() + ticks * 1000L)
            val record = m.inningsRecord() ?: continue
            val card = record.first
            val balls = record.second
            if (balls.isEmpty()) continue
            for (p in recordProblems(card, balls)) {
                throw AssertionError(label + ", in the innings at " + card.totalOvers + "." + card.totalBalls + ": " + p)
            }
            for (p in rotationProblems(balls)) {
                throw AssertionError(label + ", in the innings at " + card.totalOvers + "." + card.totalBalls + ": " + p)
            }
        }
        assertEquals(label + ": the match did not finish", "FINISHED", m.phase.name)
    }

    @Test
    fun theCardAgreesWithTheBallByBallRecord() {
        for (seed in listOf(11L, 424242L)) {
            checkTheRecordEveryBall(seed)
        }
    }

    /**
     * Proves the record checks can fail. Each case takes a real innings and breaks one thing, in the record or on the
     * card, and requires it to be reported. The third case is the one that matters most: a ball credited to the batter
     * who was not on strike is exactly what a wrong-batter fault looks like, and it must be caught.
     */
    @Test
    fun theRecordChecksWouldCatchABrokenRecord() {
        val (m, seat) = seededMatch(7L)
        playAsThePhone(m, seat)
        val record = m.inningsRecord() ?: throw AssertionError("there was no record to test the checks with")
        val card = record.first
        val balls = record.second
        assertTrue("the innings had no balls to test with", balls.isNotEmpty())
        assertTrue("a real record failed the checks: " + recordProblems(card, balls), recordProblems(card, balls).isEmpty())

        val dropped = balls.dropLast(1)
        assertTrue("a delivery missing from the record is not caught", recordProblems(card, dropped).isNotEmpty())

        val anotherBatter = card.batsmanStats.map { it.playerId }.firstOrNull { it != balls.first().batsmanId }
        if (anotherBatter != null) {
            val stolen = balls.mapIndexed { i, b -> if (i == 0) b.copy(batsmanId = anotherBatter) else b }
            assertTrue("a ball credited to the wrong batter is not caught", recordProblems(card, stolen).isNotEmpty())
        }

        val moreRuns = balls.mapIndexed { i, b -> if (i == 0) b.copy(runs = b.runs + 1) else b }
        assertTrue("an extra run on a delivery is not caught", recordProblems(card, moreRuns).isNotEmpty())

        val wide = balls.mapIndexed { i, b -> if (i == 0) b.copy(isWide = true, runs = 0) else b }
        assertTrue("a delivery turned into a wide is not caught", recordProblems(card, wide).isNotEmpty())
    }

    // ---------------------------------------------------------------------------------------------------------------
    // THE STRIKE
    //
    // The card can be perfectly consistent with the record and still be wrong about who was batting: if the machine kept
    // the same batter on strike through an odd single, or through the end of an over, every figure would still add up.
    // So the strike itself is checked, ball to ball, against the law: the batters change ends on an odd number of runs,
    // and again at the end of an over. An even number and an over end together cancel out.
    //
    // Deliberately left alone: a wicket (the pair changes in ways only the match knows), a wide or a no-ball (the
    // batters can run on those and the record does not say how many), and any ball with byes or leg byes for the same
    // reason. The check says less, but it never says something false.
    // ---------------------------------------------------------------------------------------------------------------

    private fun rotationProblems(balls: List<BallOutcome>): List<String> {
        val problems = mutableListOf<String>()
        var legalSoFar = 0
        for (i in 0 until balls.size - 1) {
            val ball = balls[i]
            val next = balls[i + 1]
            val legal = !ball.isWide && !ball.isNoBall
            if (legal) legalSoFar++
            if (!legal || ball.isWicket || ball.extraRuns != 0) continue
            val overEnded = legalSoFar % 6 == 0
            val oddRuns = ball.runs % 2 != 0
            val shouldSwap = oddRuns != overEnded
            val sameBatter = ball.batsmanId == next.batsmanId
            val who = ball.strikerName ?: ball.batsmanId
            if (shouldSwap && sameBatter) {
                problems.add("after ball " + (i + 1) + " (" + ball.runs + " run(s), over ended: " + overEnded + ") " + who + " faced the next ball too, but the strike should have changed")
            }
            if (!shouldSwap && !sameBatter) {
                problems.add("after ball " + (i + 1) + " (" + ball.runs + " run(s), over ended: " + overEnded + ") the strike changed from " + who + " to " + (next.strikerName ?: next.batsmanId) + ", but it should not have")
            }
        }
        return problems
    }

    /**
     * Proves the strike check can fail. It takes a real innings, finds the first delivery after which the strike must
     * change, and leaves the same batter on strike; that must be reported. It then finds the first delivery after which
     * the strike must not change and swaps it; that must be reported too.
     */
    @Test
    fun theStrikeCheckWouldCatchAWrongStriker() {
        val (m, seat) = seededMatch(7L)
        playAsThePhone(m, seat)
        val record = m.inningsRecord() ?: throw AssertionError("there was no record to test the strike check with")
        val balls = record.second
        assertTrue("the innings had no balls to test with", balls.size > 2)
        assertTrue("a real record failed the strike check: " + rotationProblems(balls), rotationProblems(balls).isEmpty())

        var legalSoFar = 0
        var swappedWhenItShouldNot: List<BallOutcome>? = null
        var keptWhenItShouldSwap: List<BallOutcome>? = null
        for (i in 0 until balls.size - 1) {
            val ball = balls[i]
            val legal = !ball.isWide && !ball.isNoBall
            if (legal) legalSoFar++
            if (!legal || ball.isWicket || ball.extraRuns != 0) continue
            val shouldSwap = (ball.runs % 2 != 0) != (legalSoFar % 6 == 0)
            if (shouldSwap && keptWhenItShouldSwap == null) {
                keptWhenItShouldSwap = balls.mapIndexed { j, b -> if (j == i + 1) b.copy(batsmanId = ball.batsmanId) else b }
            }
            if (!shouldSwap && swappedWhenItShouldNot == null) {
                val other = balls.map { it.batsmanId }.firstOrNull { it != ball.batsmanId }
                if (other != null) {
                    swappedWhenItShouldNot = balls.mapIndexed { j, b -> if (j == i + 1) b.copy(batsmanId = other) else b }
                }
            }
            if (keptWhenItShouldSwap != null && swappedWhenItShouldNot != null) break
        }
        val kept = keptWhenItShouldSwap ?: throw AssertionError("no delivery in that innings should have changed the strike, so the check could not be proved")
        assertTrue("leaving the same batter on strike when it should have changed is not caught", rotationProblems(kept).isNotEmpty())
        val swapped = swappedWhenItShouldNot
        if (swapped != null) {
            assertTrue("changing the strike when it should not have is not caught", rotationProblems(swapped).isNotEmpty())
        }
    }
    /** Patch 548: the words in a view's chat, oldest first, for the side room's own test. */
    private fun chatTextsIn(v: Map<String, Any?>): List<String> =
        (v["chat"] as? List<*>)?.mapNotNull { line -> (line as? Map<*, *>)?.get("text") as? String } ?: emptyList()

    /**
     * Patch 548: the side room, proved from both ends. A line said to your own side is in your side's view and is not in the other side's view at all -
     * the other side's view is the proof that the server never sent it, rather than a phone choosing not to show it. A person alone on his side is refused
     * in words instead of having his line go to the other side, which would be the opposite of what he asked for.
     */
    @Test
    fun aLineSaidToYourSideNeverReachesTheOtherSide() {
        val teams = CricketData.getAllTeams().filter { it.players.size >= 11 }
        require(teams.size >= 2) { "the game needs at least two teams for this test" }
        val stadium = StadiumData.getAllStadiums().first()
        val home = Seat(1L, "Home", teams[0], bot = false)
        val away = Seat(2L, "Away", teams[1], bot = false)
        val m = OnlineMatch("side-room", "T20", MatchFormat.T20, home, away, false, stadium, Difficulty.MEDIUM, Random(1))
        val partner = Member(3L, "Partner")
        home.members.add(partner)
        m.start()

        val side = m.say(home, MatchBody(text = "Go for the yorker", room = "side"), 1L)
        assertTrue("a line to your own side was refused: " + side.error, side.ok)
        // Said by the other person on the side, because one person may not send two messages inside the gap the server keeps between them.
        val open = m.say(home, MatchBody(text = "Well played", room = "all"), 3L)
        assertTrue("a line to the whole match was refused: " + open.error, open.ok)

        val captainLines = chatTextsIn(m.view(home, home.captain))
        val partnerLines = chatTextsIn(m.view(home, partner))
        val otherLines = chatTextsIn(m.view(away, away.captain))

        assertTrue("the captain could not hear his own side's line: " + captainLines, captainLines.contains("Go for the yorker"))
        assertTrue("the other person on the side could not hear the side's line: " + partnerLines, partnerLines.contains("Go for the yorker"))
        assertTrue("the captain could not hear the line said to everybody: " + captainLines, captainLines.contains("Well played"))
        assertTrue("the other side heard a line said to one side only: " + otherLines, !otherLines.contains("Go for the yorker"))
        assertTrue("the other side could not hear the line said to everybody: " + otherLines, otherLines.contains("Well played"))

        val alone = m.say(away, MatchBody(text = "Just to my side", room = "side"), 2L)
        assertTrue("a line to a side of one person was accepted", !alone.ok)
        assertEquals("nobody_on_side", alone.error)
        val afterAlone = chatTextsIn(m.view(home, home.captain))
        assertTrue("a line refused as having nobody on its side still reached the other side: " + afterAlone, !afterAlone.contains("Just to my side"))
    }


    /**
     * Patch 662: a side plays the eleven its player picked, not the automatic one.
     *
     * The eleven here deliberately leaves out the first player in the roster, so a match that quietly fell back to the automatic eleven fails this test instead of
     * passing it. The captain, vice-captain and wicketkeeper he named are the side's too, because those are the three jobs the ordinary Playing XI screen asks for
     * and the scorecard tags names with. The computer's side picks nothing, so it must still play its automatic eleven exactly as it did before this patch.
     */
    @Test
    fun aSidePlaysTheElevenItsPlayerPicked() {
        val teams = CricketData.getAllTeams().filter { it.players.size >= 12 }
        require(teams.isNotEmpty()) { "the game needs a team with a reserve for this test" }
        val team = teams[0]
        val picked = team.players.drop(1).take(11)
        val captain = picked[3].id
        val vice = picked[5].id
        val keeper = picked[7].id
        val chosen = CricketData.AutoXIResult(picked, captain, vice, keeper)
        val stadium = StadiumData.getAllStadiums().first()
        val home = Seat(1L, "Home", team, bot = false, chosenXI = chosen, chosenStadium = stadium)
        val away = Seat(2L, "Away", teams.getOrElse(1) { team }, bot = true)
        // The ground and its owner are what Matches.createMatch hands over after its coin (tested on its own below), so the match is given them here.
        val m = OnlineMatch(
            "chosen-eleven", "T20", MatchFormat.T20, home, away, false, stadium, Difficulty.MEDIUM, stadiumHostName = "Home"
        )

        assertEquals("the side did not play the eleven its player picked", picked.map { it.id }.toSet(), home.matchTeam.players.map { it.id }.toSet())
        assertEquals("the side is not eleven players", 11, home.matchTeam.players.size)
        assertEquals("the captain the player picked is not the side's captain", captain, home.matchTeam.captainId)
        assertEquals("the vice-captain the player picked is not the side's vice-captain", vice, home.matchTeam.viceCaptainId)
        assertEquals("the wicketkeeper the player picked is not the side's keeper", keeper, home.matchTeam.wicketkeeperId)
        assertEquals(
            "the computer's side no longer plays its automatic eleven",
            CricketData.autoSelectPlayingXI(away.team).players.map { it.id }.toSet(),
            away.matchTeam.players.map { it.id }.toSet()
        )
        // Both phones are told the same ground, and whose it is.
        assertEquals("the match was not played on the ground the player picked", stadium.id, m.stadium.id)
        assertEquals("the match does not say whose ground it is", "Home", m.stadiumHostName)
        assertEquals("this phone was not told the ground's id", stadium.id, m.view(home, home.captain)["stadiumId"])
        assertEquals("this phone was not told whose ground it is", "Home", m.view(home, home.captain)["stadiumHost"])
        assertEquals("the two phones were told different grounds", m.view(home, home.captain)["stadiumId"], m.view(away, away.captain)["stadiumId"])
    }

    /**
     * Patch 662: when both players pick a ground, one of the two is chosen and both phones are told the same one.
     *
     * The coin is tossed on the server, once, when the match is made, so this asks the coin directly rather than inferring it from a finished match: over four
     * hundred tosses both grounds have to come up, and nothing but those two may ever come up. A coin that always took the first player's ground would pass every
     * other test in this suite, because the match would still be played and both phones would still agree about where.
     */
    @Test
    fun theGroundIsOneOfTheTwoPickedAndBothPhonesHearIt() {
        val grounds = StadiumData.getAllStadiums()
        require(grounds.size >= 2) { "the game needs two grounds for this test" }
        val mine = grounds[0]
        val theirs = grounds[1]
        val team = CricketData.getAllTeams().first { it.players.size >= 11 }
        val me = Seat(1L, "Home", team, bot = false, chosenStadium = mine)
        val them = Seat(2L, "Away", team, bot = false, chosenStadium = theirs)

        val seen = HashSet<String>()
        val hosts = HashSet<String>()
        repeat(400) {
            val (ground, host) = Matches.groundFor(me, them)
            seen.add(ground.id)
            hosts.add(host ?: "")
        }
        assertEquals("a ground neither player picked was chosen: " + seen, setOf(mine.id, theirs.id), seen)
        assertEquals("only one player's ground ever came up, so the coin is not even: " + hosts, setOf("Home", "Away"), hosts)

        // One player picked and the other did not: the ground that was picked hosts, and there is no coin to toss.
        val (only, host) = Matches.groundFor(me, Seat(2L, "Away", team, bot = false))
        assertEquals("the one ground picked did not host", mine.id, only.id)
        assertEquals("the ground's owner was not named", "Home", host)

        // Both picked the same ground: no coin, and nobody named, because the ground is both of theirs.
        val (same, sameHost) = Matches.groundFor(me, Seat(2L, "Away", team, bot = false, chosenStadium = mine))
        assertEquals("the same ground picked by both was not that ground", mine.id, same.id)
        assertEquals("one player was named as the owner of a ground both picked", null, sameHost)

        // Neither picked: the server draws a ground itself, as every match did before this patch, and names nobody.
        val (drawn, nobody) = Matches.groundFor(Seat(1L, "Home", team, bot = false), Seat(2L, "Away", team, bot = false))
        assertTrue("a ground nobody picked was not one of the game's grounds", grounds.any { it.id == drawn.id })
        assertEquals("a ground nobody picked was given an owner", null, nobody)
    }

    /**
     * Patch 663: an eleven is read by its players' names, and refused only when a player in it cannot be played online.
     *
     * This is the bug of 27 December 2026. The eleven used to travel as player ids, and a player's id is a fresh UUID made when a process builds the squads
     * (CricketData.createPlayer), so the ids a phone sent had never been seen by the server: every ordinary eleven was refused as not being eleven different
     * players of India, and there was no way to pick one that would be accepted. The eleven is named here the way a phone names it, and the side that comes back
     * is the server's own eleven for that team - so a match plays the eleven its player picked, not a different one.
     *
     * What must still be refused is a side that cannot be played at all: a player the person added to his own squad, who the game's squad does not have, and the
     * same player twice. Each refusal has to name the player it is about, because "pick your eleven again" tells him to do what he has just done.
     */
    @Test
    fun anElevenIsReadByItsPlayersNamesAndRefusedOnlyWhenAPlayerCannotBePlayed() {
        val team = CricketData.getAllTeams().first { it.players.size >= 12 }
        val picked = team.players.drop(1).take(11)
        val read = MatchApi.readXI(team, picked.map { it.name }, picked[3].name, picked[5].name, picked[7].name)
        assertEquals("an ordinary eleven was refused: " + read.refusal, null, read.refusal)
        val xi = read.xi
        assertTrue("an ordinary eleven came back as no eleven at all", xi != null)
        assertEquals("the side is not the eleven that was named", picked.map { it.id }.toSet(), xi!!.players.map { it.id }.toSet())
        assertEquals("the eleven is not eleven players", 11, xi.players.size)
        assertEquals("the captain that was named is not the captain", picked[3].id, xi.captainId)
        assertEquals("the vice-captain that was named is not the vice-captain", picked[5].id, xi.viceCaptainId)
        assertEquals("the wicketkeeper that was named is not the wicketkeeper", picked[7].id, xi.wicketkeeperId)

        // A player the game's squad does not have, which is what a player added on the phone is: refused, and named.
        val added = picked.take(10).map { it.name } + "A Player He Added Himself"
        val refused = MatchApi.readXI(team, added, null, null, null)
        assertEquals("an eleven with a player the game does not have was accepted", null, refused.xi)
        assertTrue(
            "the refusal does not name the player who cannot be played: " + refused.refusal,
            refused.refusal?.contains("A Player He Added Himself") == true
        )
        assertTrue("the refusal does not say which squad it means: " + refused.refusal, refused.refusal?.contains(team.name) == true)

        // The same player twice: eleven names, but only ten players on the field.
        val twice = picked.take(10).map { it.name } + picked[0].name
        val doubled = MatchApi.readXI(team, twice, null, null, null)
        assertEquals("an eleven with the same player in it twice was accepted", null, doubled.xi)
        assertTrue("the refusal does not name the player who is in it twice: " + doubled.refusal, doubled.refusal?.contains(picked[0].name) == true)

        // A phone that sends no eleven at all is not refused: the server picks the side itself, as it did before patch 662.
        val none = MatchApi.readXI(team, emptyList(), null, null, null)
        assertEquals("a phone that sends no eleven is refused", null, none.refusal)
        assertEquals("a phone that sends no eleven is given an eleven it did not pick", null, none.xi)
    }

}
