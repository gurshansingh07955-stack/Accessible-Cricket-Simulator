package com.cricketsim.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Patch 460: the moment families that had clips and no line, pinned.
 *
 * The match beginning, the reply beginning, the team's fifty and hundred, a wicket maiden, a change of bowler, the batting side's last review, and the Player of the
 * Match. Every one of them is a moment the engine already knew about; the clips shipped with patch 459 and nothing could ask for them. These cases are what would
 * have caught a line wired to a category with no pairs (getAllCommentaryLines throws on one) and the copy-paste that gives two lines the same id, which the voice
 * check cannot catch because the manifest follows the bytes.
 */
class MomentFamiliesTest {

    private val families = listOf(
        CommentaryCategory.INNINGS_START,
        CommentaryCategory.CHASE_ON,
        CommentaryCategory.TEAM_50,
        CommentaryCategory.TEAM_100,
        CommentaryCategory.WICKET_MAIDEN,
        CommentaryCategory.NEW_BOWLER,
        CommentaryCategory.NO_REVIEWS,
        CommentaryCategory.PLAYER_OF_MATCH
    )

    @Test
    fun everyMomentFamilyHasLines() {
        for (category in families) {
            assertTrue("$category has no lines", CommentaryLibrary.LIBRARY.getValue(category).isNotEmpty())
        }
    }

    @Test
    fun everyMomentLineHasItsOwnIdAndItsOwnClip() {
        val seen = HashSet<String>()
        for (category in families) {
            for (pair in CommentaryLibrary.LIBRARY.getValue(category)) {
                for (line in listOf(pair.excited, pair.calm)) {
                    assertTrue("${line.id} is used twice", seen.add(line.id))
                    assertEquals("/_cdn/commentary/${line.id}.mp3", line.audioUrl)
                }
            }
        }
    }

    @Test
    fun aWicketMaidenReplacesThePlainMaiden() {
        assertEquals(CommentaryCategory.WICKET_MAIDEN, OnlineMoments().overSummary(0, 1))
        assertEquals(CommentaryCategory.MAIDEN_OVER, OnlineMoments().overSummary(0, 0))
    }

    @Test
    fun anOverThatCostRunsIsNeitherMaiden() {
        assertNotEquals(CommentaryCategory.WICKET_MAIDEN, OnlineMoments().overSummary(1, 1))
        assertNotEquals(CommentaryCategory.MAIDEN_OVER, OnlineMoments().overSummary(1, 1))
    }
}
