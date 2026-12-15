package com.cricketsim.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Patch 462: the match music, pinned to the rules that keep it working and keep it out of the levelling pass.
 *
 * Two things could go wrong quietly: a clip name the levelling globs in tools/fetch_audio.sh recognise, which would re-level his own mix and throw away the balance
 * he approved by ear; and a rotation that cannot actually alternate, either because there is only one track or because two tracks share a file name, in which case
 * "the same track never plays twice running" is not true however the counter is written.
 */
class MatchMusicTest {

    private val tracks = CommentaryLibrary.MUSIC_TRACKS

    @Test
    fun thereAreAtLeastTwoTracksToRotateBetween() {
        assertTrue("the rotation needs two tracks to alternate", tracks.size >= 2)
    }

    @Test
    fun everyTrackHasBothPieces() {
        for (track in tracks) {
            assertTrue("${track.name} has no entrance clip", track.entranceClip.isNotEmpty())
            assertTrue("${track.name} has no boundary clip", track.boundaryClip.isNotEmpty())
            assertEquals(".mp3", track.entranceClip.takeLast(4))
            assertEquals(".mp3", track.boundaryClip.takeLast(4))
        }
    }

    @Test
    fun noTwoPiecesShareAFileName() {
        val seen = HashSet<String>()
        for (track in tracks) {
            assertTrue("${track.entranceClip} is used twice", seen.add(track.entranceClip))
            assertTrue("${track.boundaryClip} is used twice", seen.add(track.boundaryClip))
        }
    }

    @Test
    fun theRotationIsInTheOrderHeApproved() {
        assertEquals(listOf("A", "D", "E"), tracks.map { it.name })
    }

    @Test
    fun noMusicClipIsCaughtByTheCommentaryLevellingGlobs() {
        for (track in tracks) {
            for (name in listOf(track.entranceClip, track.boundaryClip)) {
                assertFalse(
                    "$name ends in a suffix the levelling pass would re-level",
                    name.contains("_excited") || name.contains("_calm")
                )
            }
        }
    }

    @Test
    fun theRotationGoesRoundInThreesAndComesBackToTheStart() {
        val rotation = MusicRotation(tracks.size)
        assertEquals(listOf(0, 1, 2, 0, 1, 2), List(6) { rotation.take() })
    }

    @Test
    fun twoRotationsKeepTheirOwnPlace() {
        val entrance = MusicRotation(3)
        val boundary = MusicRotation(3)
        entrance.take()
        entrance.take()
        assertEquals("the boundary must not inherit the entrance's turn", 0, boundary.take())
    }

    @Test
    fun aRotationWithNoTracksIsHarmless() {
        assertEquals(0, MusicRotation(0).take())
    }

    @Test
    fun noMusicClipSharesANameWithAnotherPackedClip() {
        val music = tracks.flatMap { listOf(it.entranceClip, it.boundaryClip) }
        assertFalse(music.contains(CommentaryLibrary.MILESTONE_CELEBRATION_CLIP))
        for (chant in CommentaryLibrary.TITLE_CHANTS.values) assertFalse(music.contains(chant))
    }
}
