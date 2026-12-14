package com.cricketsim.persistence

import com.cricketsim.logic.CricketData
import com.cricketsim.logic.MatchFormat
import com.cricketsim.logic.MatchState
import com.cricketsim.logic.MatchStateMachine
import com.cricketsim.logic.Player
import com.cricketsim.logic.StadiumData
import com.cricketsim.logic.Team
import com.cricketsim.logic.TossDecision
import com.cricketsim.logic.TossResult
import com.cricketsim.logic.WeatherSystem
import com.google.gson.Gson
import com.google.gson.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Patch 416: the save migration, tested instead of reasoned.
 *
 * Patch 415 turned MatchState's two batsmen from one Pair into two plain fields, and moved an old save across at the JSON
 * level in SnapshotRepair. That was reasoned from the code and never run: it was the one claim in the build that rested on
 * reading rather than on evidence, and a saved match is an hour of somebody's evening.
 *
 * These tests take a real match, write it out in the OLD shape - "currentBatsmen": {"first": {...}, "second": {...}}, and no
 * striker or nonStriker, which is exactly what the release before 415 wrote - and put it back through the same two steps
 * load() takes: SnapshotRepair.fill, then Gson. Nothing here is a stub of the repair; it is the repair.
 *
 * WHAT WENT WRONG ON THE PHONE, exactly, because it decides what these tests can prove. The saved FILE was always correct:
 * proguard-rules.pro keeps com.cricketsim.logic and com.cricketsim.persistence by name, so a Player was written as a Player,
 * field names and all. What R8 broke was the reading of it. It renamed kotlin.Pair, and a field typed Pair<Player, Player>
 * lost its type arguments in the signature; Gson reads a field by its declared type, saw a raw Pair, read the two slots as
 * Object and built a LinkedTreeMap for each. So the maps were in memory at read time, not on disk. That is why the migration
 * copies the JSON across rather than trying to salvage maps: the JSON was never the problem.
 *
 * The map case is still tested below, because it is what the app SAW, and because a save whose halves are not player-shaped
 * is one line away in any future change. Its test asserts what this build does with it, so the answer is a fact rather than
 * a guess.
 *
 * Plain JVM, no phone and no emulator: this runs in gradle testDebugUnitTest, which every patch run starts.
 */
class SaveMigrationTest {

    private val gson = Gson()

    // ------------------------------------------------------------------ building a real match

    private fun squadOf(team: Team): Team {
        val xi = CricketData.autoSelectPlayingXI(team)
        return CricketData.buildMatchSquad(team, xi.players.map { it.id }, xi.captainId, xi.viceCaptainId, xi.wicketkeeperId)
    }

    /** A match as the game itself starts one, so the save below is a real save and not a hand-written fragment. */
    private fun freshSnapshot(): MatchSnapshot {
        val teams = CricketData.getAllTeams().filter { it.players.size >= 11 }
        val stadium = StadiumData.getAllStadiums().first()
        val a = squadOf(teams[0])
        val b = squadOf(teams[1])
        val weather = WeatherSystem.generateWeatherForStadium(stadium)
        val state = MatchStateMachine.createNewMatch(
            MatchFormat.T20, stadium.pitchType, a, b, a.id, TossDecision.BAT, stadium.id, weather
        )
        return MatchSnapshot(
            version = MatchSaveStore.CURRENT_VERSION,
            stadium = stadium,
            toss = TossResult(winnerId = a.id, decision = TossDecision.BAT),
            state = state,
            recentCommentary = emptyList(),
            showInningsBreak = false,
            breakLastBall = ""
        )
    }

    // ------------------------------------------------------------------ the old shape, and reading it back

    /**
     * The same snapshot as the release before 415 wrote it: the two batsmen under one "currentBatsmen" Pair, and no
     * "striker" or "nonStriker" keys at all. Gson writes a Pair as {"first": ..., "second": ...}, which is the shape the
     * repair looks for.
     */
    private fun inTheOldShape(snapshot: MatchSnapshot): JsonObject {
        val json = gson.toJsonTree(snapshot).asJsonObject
        val state = json.getAsJsonObject("state")
        val first = state.remove("striker")
        val second = state.remove("nonStriker")
        val pair = JsonObject()
        if (first != null) pair.add("first", first)
        if (second != null) pair.add("second", second)
        state.add("currentBatsmen", pair)
        return json
    }

    /** The two steps MatchSaveStore.load() takes, in its order: repair the JSON, then let Gson build the classes. */
    private fun readTheWayLoadDoes(json: JsonObject): MatchSnapshot {
        SnapshotRepair.fill(json, MatchSnapshot::class.java)
        return gson.fromJson(json, MatchSnapshot::class.java)
    }

    /**
     * The striker field as it actually is, read without Kotlin's non-null type in the way. Gson builds these classes without
     * running their constructors, so a field the JSON did not have is null even though its type says it cannot be.
     */
    private fun rawStriker(state: MatchState): Any? =
        MatchState::class.java.getDeclaredField("striker").apply { isAccessible = true }.get(state)

    private fun rawNonStriker(state: MatchState): Any? =
        MatchState::class.java.getDeclaredField("nonStriker").apply { isAccessible = true }.get(state)

    /** Renames every key, which is what a map of keys the Player class does not have looks like from the inside. */
    private fun scramble(player: JsonObject) {
        val keys = player.keySet().toList()
        keys.forEachIndexed { index, key ->
            val value = player.remove(key)
            player.add("q" + index, value)
        }
    }

    /**
     * MatchSaveStore.isUsable, mirrored: it is private, and a test that widened it would not be the additive change this
     * patch was allowed to be. If that function grows a check, this must grow with it.
     */
    private fun loadWouldAccept(snapshot: MatchSnapshot): Boolean {
        if (snapshot.version != MatchSaveStore.CURRENT_VERSION) return false
        // Read the pieces as Any?, exactly as isUsable does, so the compiler cannot reason that a non-null Kotlin type is
        // always non-null: Gson built these without running a constructor.
        val stadium: Any? = snapshot.stadium
        val toss: Any? = snapshot.toss
        val commentary: Any? = snapshot.recentCommentary
        if (stadium == null || toss == null || commentary == null) return false
        return snapshot.state.battingTeam.players.isNotEmpty() && snapshot.state.bowlingTeam.players.isNotEmpty()
    }

    // ------------------------------------------------------------------ the tests

    @Test
    fun anOldSaveComesBackWithTheSameTwoBatters() {
        val original = freshSnapshot()
        val json = inTheOldShape(original)

        // The old shape really is the old shape: no striker, no nonStriker, one currentBatsmen Pair.
        val state = json.getAsJsonObject("state")
        assertFalse("the old save must not carry striker", state.has("striker"))
        assertFalse("the old save must not carry nonStriker", state.has("nonStriker"))
        assertTrue("the old save must carry currentBatsmen", state.has("currentBatsmen"))

        val read = readTheWayLoadDoes(json)

        val striker = rawStriker(read.state)
        val nonStriker = rawNonStriker(read.state)
        assertNotNull("the repair must give the save a striker", striker)
        assertNotNull("the repair must give the save a non-striker", nonStriker)
        assertTrue("the striker must be a Player, not a map", striker is Player)
        assertTrue("the non-striker must be a Player, not a map", nonStriker is Player)

        assertEquals("the striker's id", original.state.striker.id, read.state.striker.id)
        assertEquals("the striker's name", original.state.striker.name, read.state.striker.name)
        assertEquals("the non-striker's id", original.state.nonStriker.id, read.state.nonStriker.id)
        assertEquals("the non-striker's name", original.state.nonStriker.name, read.state.nonStriker.name)

        // And the one thing the rest of the game actually asks for.
        assertEquals("currentBatsmen.first", original.state.striker.id, read.state.currentBatsmen.first.id)
        assertEquals("currentBatsmen.second", original.state.nonStriker.id, read.state.currentBatsmen.second.id)

        assertTrue("a repaired save is a save the game will resume", loadWouldAccept(read))
    }

    @Test
    fun withoutTheRepairAnOldSaveHasNoBattersAtAll() {
        // The control. This is the same old save with the repair step left out, which is exactly the state of the tree if
        // the migration is ever broken or removed. If this test ever starts failing because a striker appears here, the
        // migration has been done twice or Gson has changed; if the test above ever passes while this one fails, the test
        // above is not proving anything.
        val json = inTheOldShape(freshSnapshot())
        val read = gson.fromJson(json, MatchSnapshot::class.java)
        assertNull("an old save read without the repair has no striker", rawStriker(read.state))
        assertNull("an old save read without the repair has no non-striker", rawNonStriker(read.state))
    }

    @Test
    fun anOldSaveWhoseBattersAreMapsComesBackWithTwoNamelessBatters() {
        // What the app saw on the phone this morning, and what any future change that lets the pair's contents drift back
        // into maps would produce: the two halves are objects with keys the Player class does not have. The question this
        // test answers is what the player sees, and the answer is not "a clean refusal".
        val json = inTheOldShape(freshSnapshot())
        val pair = json.getAsJsonObject("state").getAsJsonObject("currentBatsmen")
        scramble(pair.getAsJsonObject("first"))
        scramble(pair.getAsJsonObject("second"))

        val read = readTheWayLoadDoes(json)

        val striker = rawStriker(read.state) as? Player
        assertNotNull("the repair copies the maps across, so a striker object exists", striker)
        assertNull("but nothing in it can name him", striker?.name)
        assertNull("and nothing in it can identify him", striker?.id)

        // The load checks do not look at a batter's name or id, so this save is still accepted: he would resume a match
        // with two batters the game cannot name. That is what this build does, and it is written down here rather than
        // guessed at. If a future build rejects it cleanly instead, this assertion is the one that changes.
        assertTrue("this build accepts the save, so the match resumes with two unnamed batters", loadWouldAccept(read))
    }
}
