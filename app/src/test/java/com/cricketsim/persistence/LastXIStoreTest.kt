package com.cricketsim.persistence

import com.cricketsim.logic.CricketData
import com.cricketsim.logic.LastXI
import com.cricketsim.logic.Team
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.UUID

/**
 * Patch 664: the saved Playing XI survives a restart.
 *
 * The bug this holds down: the eleven was written down as player ids, and a player's id is a fresh UUID made when a process builds the squads
 * (CricketData.createPlayer), so the eleven saved by one start of the app named players that did not exist on the next one and "Play with your last
 * match's Playing XI" was never offered again. Every test here reads the saved line against a squad whose ids are NEW - a copy of the same team with
 * every id replaced - which is exactly what the next start of the app holds. A read that still works there is a read that works after a restart.
 *
 * The rest is the other half of the rule: anything that cannot be read back exactly is null, so the option does not appear, rather than an eleven
 * nobody picked. That covers a player who has left the squad, a line an older build wrote (ids), a line with the wrong number of parts, and a squad
 * where two players share a name.
 */
class LastXIStoreTest {

    private val team: Team = CricketData.getAllTeams().first { it.players.size >= 12 }
    private val picked = team.players.drop(1).take(11)
    private val captain = picked[3].id
    private val vice = picked[5].id
    private val keeper = picked[7].id

    /** The same team as the next start of the app sees it: the same players, a new id for every one of them. */
    private fun nextStart(): Team =
        team.copy(players = team.players.map { it.copy(id = UUID.randomUUID().toString()) })

    @Test
    fun anElevenSavedBeforeARestartIsFoundAfterIt() {
        val line = LastXI.encode(team, picked.map { it.id }, captain, vice, keeper)
        assertNotNull("an ordinary eleven was not written down at all", line)
        val after = nextStart()
        val found = LastXI.decode(line, after)
        assertNotNull("the eleven saved before the restart was not found after it", found)
        assertEquals(
            "the eleven found after the restart is not the eleven that was saved",
            picked.map { it.name },
            found!!.playerIds.map { id -> after.players.first { it.id == id }.name }
        )
        assertEquals("the captain did not survive the restart", picked[3].name, after.players.first { it.id == found.captainId }.name)
        assertEquals("the vice-captain did not survive the restart", picked[5].name, after.players.first { it.id == found.viceCaptainId }.name)
        assertEquals("the wicketkeeper did not survive the restart", picked[7].name, after.players.first { it.id == found.wicketkeeperId }.name)
        assertEquals("the eleven is not eleven players", 11, found.playerIds.size)
    }

    @Test
    fun aLineAnOlderBuildWroteIsNotOffered() {
        val ids = (picked.map { it.id } + listOf(captain, vice, keeper)).joinToString(LastXI.SEP)
        assertNull("a line of player ids was read as an eleven", LastXI.decode(ids, team))
    }

    @Test
    fun anElevenWithAPlayerNoLongerInTheSquadIsNotOffered() {
        val line = LastXI.encode(team, picked.map { it.id }, captain, vice, keeper)!!
        val without = team.copy(players = team.players.filter { it.name != picked[0].name })
        assertNull("an eleven with a player who has left the squad was offered", LastXI.decode(line, without))
    }

    @Test
    fun aLineThatIsNotElevenNamesAndThreeJobsIsNotOffered() {
        assertNull("an empty line was read as an eleven", LastXI.decode(null, team))
        assertNull("a short line was read as an eleven", LastXI.decode("Rohit Sharma|Virat Kohli", team))
        val line = LastXI.encode(team, picked.map { it.id }, captain, vice, keeper)!!
        assertNull("a line with an extra part was read as an eleven", LastXI.decode(line + "|extra", team))
    }

    @Test
    fun aSquadWithTwoPlayersOfTheSameNameIsNotGuessedAt() {
        val line = LastXI.encode(team, picked.map { it.id }, captain, vice, keeper)!!
        val twin = team.players.first { it.name == picked[0].name }.copy(id = UUID.randomUUID().toString())
        assertNull("an eleven was offered for a squad where two players share a name", LastXI.decode(line, team.copy(players = team.players + twin)))
    }

    @Test
    fun anElevenWithAPlayerWhoIsNotInTheSquadIsNotWrittenDown() {
        assertNull("an eleven with a player who is not in the squad was written down", LastXI.encode(team, picked.map { it.id }, UUID.randomUUID().toString(), vice, keeper))
    }

    @Test
    fun anElevenWithTheSamePlayerInItTwiceIsNotOffered() {
        val line = LastXI.encode(team, picked.take(10).map { it.id } + picked[0].id, captain, vice, keeper)
        assertNull("an eleven with the same player in it twice was offered", LastXI.decode(line, team))
    }
}
