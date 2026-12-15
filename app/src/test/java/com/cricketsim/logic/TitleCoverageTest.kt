package com.cricketsim.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Patch 457: the titles cover the stars, and every title is a two-line exchange with a clip behind each line.
 *
 * The star entrance plays a title for any player rated 90 or more, so a new 90-plus player added to the roster with no title would walk out to the horn and drum and
 * silence. That is what this pins: the day the roster gains a star, this test names him instead of the game going quiet. A player may be left out on purpose, but only
 * by being named in CommentaryLibrary.NO_TITLE with the reason, and the second test keeps that list honest.
 */
class TitleCoverageTest {

    private fun stars(): List<Player> = CricketData.getAllTeams().flatMap { it.players }
        .filter { it.battingRating >= 90 || it.bowlingRating >= 90 }

    @Test
    fun everyStarHasATitleOrIsNamedAsDeliberatelyHavingNone() {
        val missing = stars()
            .filter { CommentaryLibrary.titleFor(it.name) == null && !CommentaryLibrary.NO_TITLE.containsKey(it.name) }
            .map { it.name }
        assertEquals("players rated 90 or more with no title and no reason recorded", emptyList<String>(), missing)
    }

    @Test
    fun everyNameLeftOutIsStillAStar() {
        val names = stars().map { it.name }.toSet()
        val stale = CommentaryLibrary.NO_TITLE.keys.filter { it !in names }
        assertEquals("names left out of the titles that are no longer rated 90 or more", emptyList<String>(), stale)
    }

    @Test
    fun everyTitleIsAPairWithBothClipsAndWords() {
        for ((name, pair) in CommentaryLibrary.TITLES) {
            assertTrue("$name has no lead line id: ${pair.excited.id}", pair.excited.id.endsWith("_excited"))
            assertTrue("$name has no answer id: ${pair.calm.id}", pair.calm.id.endsWith("_calm"))
            assertEquals(
                "$name's two lines are not the same title",
                pair.excited.id.removeSuffix("_excited"),
                pair.calm.id.removeSuffix("_calm")
            )
            assertNotNull("$name's lead line has no clip", pair.excited.audioUrl)
            assertNotNull("$name's answer has no clip", pair.calm.audioUrl)
            assertTrue("$name's lead line has no words", pair.excited.text.isNotBlank())
            assertTrue("$name's answer has no words", pair.calm.text.isNotBlank())
        }
    }

    @Test
    fun theTitleListHasNoDuplicates() {
        val ids = CommentaryLibrary.TITLES.values.flatMap { listOf(it.excited.id, it.calm.id) }
        assertEquals("two players share one title clip", ids.size, ids.toSet().size)
        assertEquals("the titles are keyed by one name each", CommentaryLibrary.TITLES.size, CommentaryLibrary.TITLES.keys.size)
    }
}
