package com.cricketsim.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Patch 691: the coach's press conference - the questions fit the day, the mood moves, and nothing it says decides a match. */
class CoachPressTest {

    private fun coach() = CoachProfile(
        id = "c1", firstName = "A", lastName = "B", age = 40,
        country = "India", state = "Punjab", club = "Ludhiana Lions",
        boardConfidence = 50
    )

    @Test
    fun fourQuestionsOneFromEachTopic() {
        val t = CoachPress.afterMatch("the T20 league", won = true, big = false, random = Random(7))
        val qs = CoachPress.questionsFor(t)
        assertEquals(4, qs.size)
        assertEquals(listOf("open", "match", "team", "next"), qs.map { it.topic })
    }

    @Test
    fun aWinQuestionIsNeverAskedAfterADefeat() {
        val lost = CoachPress.afterMatch("the T20 league", won = false, big = false, random = Random(3))
        val qs = CoachPress.questionsFor(lost)
        assertEquals(4, qs.size)
        qs.forEach { q -> assertTrue("asked a win question after a defeat: ${q.id}", q.won != true) }
        val won = CoachPress.afterMatch("the T20 league", won = true, big = false, random = Random(3))
        val wonQs = CoachPress.questionsFor(won)
        wonQs.forEach { q -> assertTrue("asked a defeat question after a win: ${q.id}", q.won != false) }
    }

    @Test
    fun aSeasonAsksItsOwnQuestions() {
        val t = CoachPress.afterSeason("the 50-over league", won = true, random = Random(11))
        val qs = CoachPress.questionsFor(t)
        assertEquals(4, qs.size)
        assertTrue("the season should have a season question in it", qs.any { it.kind == CoachPress.SEASON })
        assertTrue("a match-only question must not be asked at the end of a season", qs.none { it.kind == CoachPress.MATCH })
    }

    @Test
    fun theSameSeedAsksTheSameQuestions() {
        val a = CoachPress.questionsFor(CoachPress.afterMatch("the league", true, false, Random(99)))
        val b = CoachPress.questionsFor(CoachPress.afterMatch("the league", true, false, Random(99)))
        assertEquals(a.map { it.id }, b.map { it.id })
    }

    @Test
    fun aWarmConferenceMovesTheMoodAndOnePointOfTheBoard() {
        val t = CoachPress.afterMatch("the T20 league", won = true, big = false, random = Random(1))
        val answers = listOf(
            PressAnswer("x", "Team first", 1, ""), PressAnswer("x", "Team first", 1, ""),
            PressAnswer("x", "Humble", 1, ""), PressAnswer("x", "Confident", 2, "")
        )
        val (after, line) = CoachPress.finish(coach(), t, answers)
        assertEquals(5, after.pressMood)
        assertEquals(51, after.boardConfidence)
        assertEquals(1, after.pressConferences)
        assertEquals(1, after.news?.size)
        assertTrue(line.startsWith("Press conference over."))
        assertTrue("the board move should be spoken: $line", line.contains("The board noticed."))
    }

    @Test
    fun aColdConferenceCostsOnePointOfTheBoardAndSaysSo() {
        val t = CoachPress.afterMatch("the T20 league", won = false, big = false, random = Random(2))
        val answers = List(4) { PressAnswer("x", "Bold", -2, "") }
        val (after, line) = CoachPress.finish(coach(), t, answers)
        assertEquals(-8, after.pressMood)
        assertEquals(49, after.boardConfidence)
        assertTrue(line.contains("did not go down well"))
        assertTrue(line.contains("The board noticed that too."))
    }

    @Test
    fun theBoardNeverMovesMoreThanOnePointForOneConference() {
        val t = CoachPress.afterMatch("the league", won = true, big = false, random = Random(5))
        val very = List(4) { PressAnswer("x", "Confident", 2, "") }
        val (after, _) = CoachPress.finish(coach(), t, very)
        assertTrue("a press conference must not swing the board: ${after.boardConfidence}", after.boardConfidence <= 51)
    }

    @Test
    fun sendingTheAssistantCostsAPointAndIsWrittenDown() {
        val t = CoachPress.afterMatch("the league", won = true, big = false, random = Random(4))
        val (after, line) = CoachPress.skip(coach(), t)
        assertEquals(-1, after.pressMood)
        assertEquals(50, after.boardConfidence)
        assertEquals(1, after.pressConferences)
        assertTrue(after.news?.first()?.contains("assistant") == true)
        assertTrue(line.startsWith("You sent your assistant"))
    }

    @Test
    fun questionTextHoldsNoNamesOrNumbersSoItCanBeSpokenOnce() {
        CoachPress.BANK.forEach { q ->
            assertFalse("a question holds a digit: ${q.id}", q.text.any { it.isDigit() })
            q.answers.forEach { a -> assertFalse("an answer holds a digit: ${a.id}", a.text.any { it.isDigit() }) }
        }
    }

    @Test
    fun aCoachWhoHasNeverFacedThePressIsToldSo() {
        assertEquals("You have not faced the press yet.", CoachPress.pressLine(coach()))
    }
}
