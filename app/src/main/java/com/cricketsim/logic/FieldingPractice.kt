package com.cricketsim.logic

import kotlin.random.Random

/** What a fielding practice session drills: the three chances a fielder gets in a match. */
enum class FieldingDrill(val label: String) {
    CATCHES("Catches"),
    RUN_OUTS("Run outs"),
    STUMPINGS("Stumpings"),
    MIXED("All three")
}

/**
 * NET PRACTICE, part three (patch 668: Home > Net practice > Fielding practice). Catching, run-out fielding and stump fielding,
 * in the same place and the same shape as batting practice (patch 135) and bowling practice (patch 136).
 *
 * THE CHANCES ARE THE MATCH'S OWN. A practice chance is the [CatchChance] the manual fielding already uses, so the page, the
 * phone's voice, the buzzes, the swipe and the judgement are the ones a match plays: ui/match/ManualFieldingScreens.kt (the page
 * and the buzzes), logic/ManualFielding.kt (a catch) and logic/FullFielding.kt (a stumping, a run out, a stop). Nothing here
 * invents a second timing game, and a session teaches the timing a match asks for. What is new is only how the chance is made up.
 * In a match the ball decides what comes to you, and a run out or a stumping is rare; here the drill asks for the one you chose,
 * every time, so you can work on the chance you keep missing.
 *
 * WHO FIELDS. The fielder you pick takes every chance (for stumpings, the keeper you pick), so a session is about the timing
 * rather than about who the ball went to. A better fielder forgives more, exactly as in a match: the allowed distance from the
 * last buzz is 0.30 + 0.004 x his fielding rating of one gap ([windowOf]), which is ManualCatch's own window.
 *
 * WHAT THE COACH SAYS. After every chance, whether it was taken and what to do differently: the way it came, the swipe it wanted,
 * and whether the swipe was early, late, the wrong way or not there at all. [summaryLines] adds the habit across the session.
 */
object FieldingPractice {

    /** How many of the game's best fielders can be practised with. */
    const val FIELDER_COUNT = 12

    /** The speed range a practice ball comes at, in kilometres an hour: fast enough to be quick, slow enough to learn on. */
    private const val SLOWEST_KMH = 105
    private const val FASTEST_KMH = 150

    /** The shortest gap between buzzes, as in ManualCatch. */
    private const val SHORTEST_INTERVAL_MS = 150.0

    /** Where a practice ball goes, for the voice: the same kinds of place a match names. */
    private val POSITIONS = listOf(
        "at long-on", "at mid-off", "at cover", "at point", "at deep midwicket", "at slip", "at third man", "at long leg"
    )

    private val DIRECTIONS = CatchDirection.values().toList()

    /** Everyone in the game's squads, once each (by name), with the player's own edits applied: the same roster NetPractice uses. */
    private fun roster(): List<Player> {
        val seen = HashSet<String>()
        return CricketData.getAllTeams().flatMap { it.players }.filter { seen.add(it.name) }
    }

    /** The fielders to practise with: the game's best, by fielding rating. */
    fun fielders(): List<Player> =
        roster().sortedByDescending { it.fieldingRating }.take(FIELDER_COUNT)

    /** The keepers to practise with: the best wicketkeepers in the game, by fielding rating. */
    fun keepers(): List<Player> {
        val all = roster()
        val named = all.filter { it.role == PlayerRole.WICKETKEEPER }.sortedByDescending { it.fieldingRating }
        return if (named.size >= 3) named.take(FIELDER_COUNT) else all.sortedByDescending { it.fieldingRating }.take(FIELDER_COUNT)
    }

    /** The wicketkeeper of a fielder's own side: who keeps when a mixed drill deals a stumping. */
    fun keeperFor(fielder: Player): Player {
        val team = CricketData.getAllTeams().firstOrNull { t -> t.players.any { it.id == fielder.id } }
        val keeper = team?.players?.filter { it.role == PlayerRole.WICKETKEEPER }?.maxByOrNull { it.fieldingRating }
        return keeper ?: keepers().first()
    }

    /**
     * The chance a drill deals next. A single-chance drill always deals that one; All three deals all of them, catches more often
     * because they come more often in a match, and never the same one twice running when there is a choice.
     */
    fun kindFor(drill: FieldingDrill, previous: FieldingKind? = null, random: Random = Random.Default): FieldingKind {
        if (drill != FieldingDrill.MIXED) {
            return when (drill) {
                FieldingDrill.CATCHES -> FieldingKind.CATCH
                FieldingDrill.RUN_OUTS -> FieldingKind.RUN_OUT
                else -> FieldingKind.STUMPING
            }
        }
        // Catches come most often in a match, so they are dealt most often here (three in six, then two, then one); the
        // chance just played is left out of the roll altogether, so the drill never repeats itself straight away.
        val weights = listOf(FieldingKind.CATCH to 3, FieldingKind.RUN_OUT to 2, FieldingKind.STUMPING to 1)
        val allowed = weights.filter { it.first != previous }
        var roll = random.nextInt(allowed.sumOf { it.second })
        for ((kind, weight) in allowed) {
            if (roll < weight) return kind
            roll -= weight
        }
        return allowed.last().first
    }

    /** A better fielder forgives more: ManualCatch's own window, 0.30 + 0.004 x rating of one gap. */
    fun windowOf(fielder: Player): Double = (0.30 + 0.004 * fielder.fieldingRating).coerceIn(0.35, 0.72)

    /** The batter in trouble on a stumping or a run out: one of the game's best batsmen, for the voice. */
    private fun batterName(random: Random): String {
        val pool = NetPractice.batters()
        return if (pool.isEmpty()) "The batter" else pool[random.nextInt(pool.size)].name
    }

    /**
     * One chance for the drill: who fields, where he stands, which way it comes and the rhythm to swipe against. The gap between
     * the buzzes follows the speed of the ball, exactly as a match's does ([BattingSystem.computeTimingIntervalMs]); a catch comes
     * with 3, 4 or 5 buzzes, a stumping with 3, a run out with 4.
     */
    fun chance(
        drill: FieldingDrill,
        fielder: Player,
        keeper: Player,
        previous: FieldingKind? = null,
        random: Random = Random.Default
    ): CatchChance {
        val kind = kindFor(drill, previous, random)
        val speed = SLOWEST_KMH + random.nextInt(FASTEST_KMH - SLOWEST_KMH + 1)
        val interval = maxOf(SHORTEST_INTERVAL_MS, BattingSystem.computeTimingIntervalMs(speed))
        return when (kind) {
            FieldingKind.STUMPING -> CatchChance(
                keeper.id, keeper.name, keeper.fieldingRating, "behind the stumps", false, CatchDirection.STRAIGHT,
                3, interval, windowOf(keeper), FieldingKind.STUMPING, batterName(random)
            )
            FieldingKind.RUN_OUT -> CatchChance(
                fielder.id, fielder.name, fielder.fieldingRating, POSITIONS[random.nextInt(POSITIONS.size)], false,
                CatchDirection.STRAIGHT, 4, interval, windowOf(fielder), FieldingKind.RUN_OUT, batterName(random)
            )
            else -> CatchChance(
                fielder.id, fielder.name, fielder.fieldingRating, POSITIONS[random.nextInt(POSITIONS.size)], false,
                DIRECTIONS[random.nextInt(DIRECTIONS.size)], 3 + random.nextInt(3), interval, windowOf(fielder),
                FieldingKind.CATCH, ""
            )
        }
    }

    /** The swipe a chance wants, in words, for the coach. */
    fun wantedSwipe(c: CatchChance): String = when (c.kind) {
        FieldingKind.CATCH -> "This one came ${c.direction.spoken}, so it wanted a swipe ${c.direction.swipe}."
        FieldingKind.STUMPING -> "A stumping wants one swipe down."
        FieldingKind.RUN_OUT -> "A run out wants two swipes down, quickly, the first on the last buzz."
        FieldingKind.STOP -> "This one came ${c.direction.spoken}, so it wanted a swipe ${c.direction.swipe}."
    }

    /** The chance in words: what the ball was. */
    fun chanceWords(c: CatchChance): String = when (c.kind) {
        FieldingKind.CATCH -> "A catch coming ${c.direction.spoken}, ${c.position ?: "in the field"}."
        FieldingKind.STUMPING -> "A stumping: ${c.batterName} out of his crease, ${c.fielderName} keeping."
        FieldingKind.RUN_OUT -> "A run out: ${c.batterName} short of his ground, ${c.fielderName} with the ball ${c.position ?: "in the field"}."
        FieldingKind.STOP -> "A ball to stop, coming ${c.direction.spoken}."
    }

    /**
     * What the coach says after a chance, beyond whether it was taken: the way it came, the swipe it wanted, and the one thing
     * to do differently. [reason] is the judge's own wording ("Caught.", "Too early.", "Wrong way." and so on), so the coach
     * and the page never disagree about what happened.
     */
    fun feedback(c: CatchChance, taken: Boolean, reason: String): List<String> {
        val lines = ArrayList<String>()
        if (taken) {
            lines.add(
                when (c.kind) {
                    FieldingKind.CATCH -> "Taken. A good catch, on the last buzz."
                    FieldingKind.STUMPING -> "Stumped. You swiped down on the last buzz."
                    FieldingKind.RUN_OUT -> "Run out. Two quick swipes down, the first on the last buzz."
                    FieldingKind.STOP -> "Stopped. A run saved."
                }
            )
            lines.add("Coach: ${wantedSwipe(c)}")
            return lines
        }
        lines.add(
            when {
                reason.contains("Wrong way", ignoreCase = true) -> "Wrong way. The swipe went somewhere else."
                reason.contains("early", ignoreCase = true) ->
                    "Too early. You swiped before the last buzz: wait for the last, highest buzz."
                reason.contains("late", ignoreCase = true) -> "Too late. Swipe a touch sooner, right on the last buzz."
                reason.contains("two quick swipes", ignoreCase = true) ->
                    "Only one swipe. A run out needs two swipes down, the second within a second of the first."
                reason.contains("did not swipe", ignoreCase = true) ->
                    "You did not swipe. Swipe on the last buzz; you have two seconds after it."
                else -> "Not this time."
            }
        )
        lines.add("Coach: ${wantedSwipe(c)}")
        return lines
    }

    /** What one practice session has done, by chance and by habit. */
    data class Tally(
        val chances: Int = 0,
        val catches: Int = 0,
        val catchesTaken: Int = 0,
        val runOuts: Int = 0,
        val runOutsMade: Int = 0,
        val stumpings: Int = 0,
        val stumpingsMade: Int = 0,
        val early: Int = 0,
        val late: Int = 0,
        val wrongWay: Int = 0,
        val noSwipe: Int = 0,
        val skipped: Int = 0
    )

    /** The tally after one chance. A chance the user skipped is counted as skipped and in nothing else. */
    fun record(t: Tally, c: CatchChance, taken: Boolean, reason: String): Tally {
        val chances = t.chances + 1
        val base = when (c.kind) {
            FieldingKind.CATCH -> t.copy(chances = chances, catches = t.catches + 1, catchesTaken = t.catchesTaken + if (taken) 1 else 0)
            FieldingKind.RUN_OUT -> t.copy(chances = chances, runOuts = t.runOuts + 1, runOutsMade = t.runOutsMade + if (taken) 1 else 0)
            FieldingKind.STUMPING -> t.copy(chances = chances, stumpings = t.stumpings + 1, stumpingsMade = t.stumpingsMade + if (taken) 1 else 0)
            FieldingKind.STOP -> t.copy(chances = chances)
        }
        if (taken) return base
        return when {
            reason.contains("Wrong way", ignoreCase = true) -> base.copy(wrongWay = base.wrongWay + 1)
            reason.contains("early", ignoreCase = true) -> base.copy(early = base.early + 1)
            reason.contains("late", ignoreCase = true) -> base.copy(late = base.late + 1)
            reason.contains("did not swipe", ignoreCase = true) -> base.copy(noSwipe = base.noSwipe + 1)
            else -> base
        }
    }

    /** The tally after a chance the user left alone. */
    fun skip(t: Tally): Tally = t.copy(skipped = t.skipped + 1)

    /** The running line under the next-chance button: how the session is going so far. */
    fun tallyLine(t: Tally): String {
        if (t.chances == 0) return "No chances yet."
        val parts = ArrayList<String>()
        if (t.catches > 0) parts.add("${t.catchesTaken} of ${plural(t.catches, "catch", "catches")}")
        if (t.runOuts > 0) parts.add("${t.runOutsMade} of ${plural(t.runOuts, "run out", "run outs")}")
        if (t.stumpings > 0) parts.add("${t.stumpingsMade} of ${plural(t.stumpings, "stumping", "stumpings")}")
        return "So far: ${parts.joinToString(", ")}."
    }

    /** The end-of-practice summary, spoken and shown. */
    fun summaryLines(t: Tally, fielderName: String): List<String> {
        if (t.chances == 0) return listOf("You did not have a chance.")
        val lines = ArrayList<String>()
        lines.add("Practice finished. $fielderName had ${plural(t.chances, "chance", "chances")}.")
        val made = t.catchesTaken + t.runOutsMade + t.stumpingsMade
        lines.add(
            when {
                t.catches > 0 && t.runOuts > 0 && t.stumpings > 0 ->
                    "You took ${t.catchesTaken} of ${t.catches} catches, made ${t.runOutsMade} of ${t.runOuts} run outs and stumped ${t.stumpingsMade} of ${t.stumpings}."
                t.catches > 0 && t.runOuts > 0 ->
                    "You took ${t.catchesTaken} of ${t.catches} catches and made ${t.runOutsMade} of ${t.runOuts} run outs."
                t.catches > 0 && t.stumpings > 0 ->
                    "You took ${t.catchesTaken} of ${t.catches} catches and stumped ${t.stumpingsMade} of ${t.stumpings}."
                t.runOuts > 0 && t.stumpings > 0 ->
                    "You made ${t.runOutsMade} of ${t.runOuts} run outs and stumped ${t.stumpingsMade} of ${t.stumpings}."
                t.catches > 0 -> "You took ${t.catchesTaken} of ${t.catches} catches."
                t.runOuts > 0 -> "You made ${t.runOutsMade} of ${t.runOuts} run outs."
                else -> "You stumped ${t.stumpingsMade} of ${t.stumpings}."
            }
        )
        lines.add("That is $made of ${plural(t.chances, "chance", "chances")} taken.")
        if (t.early + t.late + t.wrongWay + t.noSwipe > 0) {
            lines.add(
                "What went wrong: ${t.early} swiped too early, ${t.late} too late, ${t.wrongWay} the wrong way and ${t.noSwipe} not at all."
            )
        }
        lines.add(
            when {
                t.early > t.late + 1 && t.early > 1 -> "Your habit is swiping early. Wait for the last, highest buzz."
                t.late > t.early + 1 && t.late > 1 -> "Your habit is swiping late. Swipe a touch sooner, on the last buzz."
                t.wrongWay > 1 -> "Your habit is the wrong way. Listen for where the ball is coming from before you swipe."
                t.noSwipe > 1 -> "Your habit is not swiping. Swipe on the last buzz, even if you are not sure: you have two seconds."
                made * 2 >= t.chances -> "Your timing was good. Try a faster ball or a harder drill."
                else -> "Keep going: the last buzz is the one to swipe on."
            }
        )
        if (t.skipped > 0) lines.add("You left ${plural(t.skipped, "chance", "chances")} alone.")
        return lines
    }

    private fun plural(n: Int, one: String, many: String): String = if (n == 1) "$n $one" else "$n $many"
}
