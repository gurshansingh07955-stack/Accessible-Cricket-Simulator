package com.cricketsim.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Patch 458: the crowd's chants, pinned to the titles they are chants of.
 *
 * A chant is only ever a crowd shouting a title, never a name. These tests hold the three things that could go wrong quietly: a chant keyed to a word no title uses,
 * so it can never be heard; a chant file named like a commentary clip, which the levelling globs in tools/fetch_audio.sh would re-level and take back the balance
 * Gurshan approved by ear; and a player who has a title but no chant being handed one anyway.
 */
class TitleChantTest {

    @Test
    fun everyChantIsTheChantOfATitleSomePlayerHas() {
        val titleWords = CommentaryLibrary.TITLES.values
            .map { it.excited.text.trim().trimEnd('!', '.', ',').trim().removePrefix("The ").trim() }
            .toSet()
        val orphans = CommentaryLibrary.TITLE_CHANTS.keys.filter { it !in titleWords }
        assertEquals("a chant keyed to a word no title uses can never be heard", emptyList<String>(), orphans)
    }

    @Test
    fun aChantFileIsNeverCaughtByTheCommentaryLevellingGlobs() {
        val caught = CommentaryLibrary.TITLE_CHANTS.values.filter { it.contains("_excited") || it.contains("_calm") }
        assertEquals("a chant named like a commentary clip would be re-levelled", emptyList<String>(), caught)
    }

    @Test
    fun aPlayerWithATitleThatHasNoChantGetsNothing() {
        // The Bullet is Nortje's title and there is no crowd chant of it, so he is announced and not chanted.
        assertNull(CommentaryLibrary.chantFor("Anrich Nortje"))
        // Hazlewood has no title at all (see NO_TITLE), so there is nothing to chant and nothing is invented.
        assertNull(CommentaryLibrary.chantFor("Josh Hazlewood"))
        // A name that is nobody gets nothing rather than a guess.
        assertNull(CommentaryLibrary.chantFor("Some Club Player"))
    }

    @Test
    fun theSixApprovedTitlesFindTheirChant() {
        assertEquals("chant_king.mp3", CommentaryLibrary.chantFor("Virat Kohli"))
        assertEquals("chant_hitman.mp3", CommentaryLibrary.chantFor("Rohit Sharma"))
        assertEquals("chant_prince.mp3", CommentaryLibrary.chantFor("Shubman Gill"))
        assertEquals("chant_boom.mp3", CommentaryLibrary.chantFor("Jasprit Bumrah"))
        assertEquals("chant_kg.mp3", CommentaryLibrary.chantFor("Kagiso Rabada"))
        assertEquals("chant_sky.mp3", CommentaryLibrary.chantFor("Suryakumar Yadav"))
    }

    @Test
    fun aNameFromAnotherScreenStillFindsItsChant() {
        // The online view sends the server's own string, so the same man can arrive with different case or spacing.
        assertEquals("chant_king.mp3", CommentaryLibrary.chantFor("  virat   kohli "))
    }
}
