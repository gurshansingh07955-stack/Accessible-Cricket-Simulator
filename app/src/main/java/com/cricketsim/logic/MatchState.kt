package com.cricketsim.logic

import java.util.UUID
import kotlin.random.Random

/**
 * Full port of helpers/matchState.tsx (the Floot/React web app remains
 * the source of truth for gameplay design). Pure Kotlin, no Android
 * dependencies. This REPLACES the earlier partial MatchState.kt (see
 * git history) that only carried the handful of fields MatchEngine.kt
 * needed ahead of this full port, exactly as that file's own warning
 * said it would be.
 *
 * NOT ported here, deliberately (see PORTING_NOTES.md's "Not ported"
 * section):
 * - `saveMatch` / `loadMatch` / `clearMatch` / `hasActiveMatch` — the
 *   web source backs these with browser `localStorage`. The Android
 *   equivalent is `DataStore` or a small `Room` database, which is a
 *   real platform-specific persistence layer to design, not a
 *   line-by-line translation — out of scope for this pass. Everything
 *   else here is a pure state-transition function with no I/O, so it's
 *   fully usable without persistence; a future session just needs to
 *   wire loading/saving around these.
 * - `loadMatch`'s defensive backfill logic for old saved matches
 *   missing newer fields (fieldPlacements, stadium/weather, etc.) is
 *   inherently about migrating persisted JSON and doesn't apply until
 *   persistence itself exists.
 *
 * MODELING NOTE — `nanoid()` (used for MatchState.id) has no Kotlin
 * equivalent in this project; `java.util.UUID.randomUUID().toString()`
 * is used instead (see generateId() below) — a longer string than
 * nanoid produces, but the same role: a unique, opaque match id. This
 * mirrors how CricketData.kt already generates player ids the same way.
 *
 * All state-transition logic (rain-interruption overs-limit math,
 * DLS target revision, field-placement carry-over on a bowler change,
 * bowler-rotation scoring) is an exact match to the web source.
 */

enum class MatchStatus { SETUP, IN_PROGRESS, COMPLETED }

data class MatchScore(val runs: Int, val wickets: Int, val overs: Int, val balls: Int)

/**
 * Details of a batsman who has just been dismissed and is awaiting a
 * user-selected replacement. Only ever set for the user's own batting
 * team — the AI batting team picks its next batsman automatically.
 */
data class PendingDismissal(
    val playerId: String,
    val playerName: String,
    val runs: Int,
    val ballsFaced: Int,
    val dismissalType: DismissalType,
    val dismissedBy: String,
    val caughtBy: String? = null,
    val caughtAt: String? = null
)

data class MatchState(
    val id: String,
    val format: MatchFormat,
    val pitchType: PitchType,
    val userTeam: Team,
    val opponentTeam: Team,
    val tossWinnerId: String,
    val tossDecision: TossDecision,
    val currentInnings: Int, // 1 or 2
    val battingTeam: Team,
    val bowlingTeam: Team,
    val score: MatchScore,
    val target: Int?,
    // Patch 415: the two batsmen are two plain fields, not a Pair.
    //
    // A Pair<Player, Player> is a generic, and a generic's type arguments do not survive R8: the field came back as a raw
    // Pair, Gson read its two halves as maps, and resuming a saved match died on the first .first. Two plain fields have no
    // type arguments to lose, and Gson reads a Player because the field says Player.
    val striker: Player,
    val nonStriker: Player,
    val currentBowler: Player,
    val matchStatus: MatchStatus,
    val winnerId: String?,
    val ballByBall: List<BallOutcome>, // History of current innings
    val firstInningsScore: MatchScore? = null, // Store first innings score when in second innings
    // New statistics tracking
    val firstInningsData: InningsData?,
    val secondInningsData: InningsData?,
    val currentInningsData: InningsData,
    val lastSixBalls: List<BallOutcome>,
    // True at the start of an innings when the user's team is batting and
    // hasn't yet chosen its two openers. Play is paused until resolved.
    val needsOpenerSelection: Boolean,
    // True at the start of an innings (opening bowler) or right after an
    // over completes, whenever the user's team is bowling and hasn't yet
    // chosen who bowls next. Play is paused until resolved.
    val needsBowlerSelection: Boolean,
    // Set when a batsman from the user's own team is out and a
    // replacement hasn't been chosen yet. Play is paused until resolved.
    val pendingDismissal: PendingDismissal?,
    // True when a wicket fell on the last ball of an over for the user's
    // own batting team: the end-of-over strike rotation (and any AI
    // bowling change) has to wait until the replacement batsman is
    // chosen, since who ends up on strike for the new over depends on it.
    val deferredOverEnd: Boolean,
    // The bowling side's current fielding arrangement (9 outfielders,
    // excluding the wicketkeeper and whoever is currently bowling).
    val fieldPlacements: List<FieldPlacement>,

    // --- Stadium & weather (see StadiumData.kt / WeatherSystem.kt) ---

    // Id into StadiumData's stadium list. Chosen at the pre-match setup
    // flow; pitchType above is DERIVED from the chosen stadium at
    // creation time rather than picked independently.
    val stadiumId: String,
    // Rolled once at the toss and fixed for the rest of the match.
    val weather: WeatherSnapshot,
    // The overs-per-innings cap currently in effect. Starts equal to
    // MatchEngine.getFormatOvers(format) and can be permanently reduced
    // by exactly one rain interruption (see rainInterruptionUsed below)
    // — from that point on, BOTH innings play to this reduced number
    // rather than the format's normal one.
    val oversLimit: Int,
    // This game allows at most one rain interruption per match (see the
    // file-level doc comment in WeatherSystem.kt for why) — once true,
    // no further interruption will ever be rolled for the rest of the
    // match.
    val rainInterruptionUsed: Boolean,
    // Set the moment a rain interruption fires; cleared when the user
    // dismisses the rain-delay screen. While set, ball-by-ball play
    // should pause and show a rain-delay dialog (eventual UI layer).
    val activeRainDelay: RainInterruption?,
    // Recorded interruption details, kept around so switchInnings() (if
    // the interruption happened in innings 1) or a chase-revision (if it
    // happened in innings 2) can compute the correct DLS resource
    // percentages later. At most one of these two will ever be set,
    // since rainInterruptionUsed caps the whole match to a single
    // interruption.
    val firstInningsInterruption: RainInterruption?,
    val secondInningsInterruption: RainInterruption?,
    // True once target reflects a DLS revision rather than a plain
    // "first innings score + 1" — surfaced in the UI so a revised target
    // is never presented as if it were the original one.
    val dlsRevised: Boolean,

    // --- Decision Review System (see DrsSystem.kt) ---

    // How many of the BATTING side's reviews have been LOST this innings.
    // Only a decision that stands outright costs one; an overturned
    // decision and an Umpire's Call are both kept (see DrsSystem). Reset to
    // 0 by switchInnings, so each innings starts with a full allowance
    // (DrsSystem.reviewsPerInnings). Counting what is USED rather than
    // what is LEFT is deliberate: a saved match written before DRS existed
    // is read back with this at 0 (Gson leaves a missing Int at 0), which
    // is exactly "nothing used yet" — so older saves stay valid and
    // MatchSaveStore.CURRENT_VERSION did not need to change.
    val drsReviewsUsed: Int = 0,
    // Patch 593: rain took the match below the overs a result needs, so it ends with no result rather than as a
    // farce. Separate from winnerId being null, which a tie also is: a tie was played, this was not finished.
    val abandoned: Boolean = false,
    // Patch 142: the reviews the FIELDING side has used this innings (of a not out decision); the same allowance as the batting side's, reset with it.
    val drsFieldingReviewsUsed: Int = 0,

    // True when the NEXT delivery is a free hit: the previous delivery was a no-ball. On a
    // free hit the batter cannot be dismissed. A wide leaves it standing (a wide is not a
    // legal delivery); the next legal delivery ends it; a further no-ball starts a new one.
    // Like drsReviewsUsed, an older saved match is read back with this false, which is
    // exactly right, so MatchSaveStore.CURRENT_VERSION did not need to change.
    val freeHit: Boolean = false,

    // The innings ball count (overs * 6 + balls) at which the AI captain last moved a
    // fielder, so he does not tinker again straight away (FieldingSystem.aiFieldMoveAllowance).
    // Reset for each innings. An older saved match reads back 0, which only means "changed
    // at the start", so no save needs migrating.
    val lastAiFieldChangeBall: Int = 0,
    // The over after which the last drinks break was taken (0 = none yet this innings), so a break
    // is never taken twice. Reset for each innings. Older saves read back 0, which is correct.
    val lastDrinksBreakOver: Int = 0,
    // Set while a drinks break is on (DrinksBreak.startIfDue); the match screen shows it until Resume.
    val drinksBreak: DrinksBreakInfo? = null,
    // --- Super Over (see SuperOver) ---
    // 0 = ordinary match. 1, 2... = which Super Over is being played. Older saves read 0.
    val superOverRound: Int = 0,
    // Players already used in an earlier Super Over (they cannot be used again).
    val superOverUsedIds: List<String> = emptyList(),
    val superOverResults: List<SuperOverResult> = emptyList(),
    // team id -> its nominated batters and bowler for the Super Over being played
    val superOverNominations: Map<String, SuperOverNomination> = emptyMap(),
    val superOverFirstBattingId: String? = null,
    // True while the user still has to name their three batters and bowler.
    val superOverNominating: Boolean = false,
    // The finished match (its two innings and scorecards), kept while Super Overs are played.
    val regulationState: MatchState? = null,
    // The IPL's Impact Player rule (logic/ImpactPlayer.kt); null = the match has no Impact Players.
    val impact: ImpactState? = null,
    // The Big Bash League's Power Surge (logic/PowerSurge.kt); null = the match has none.
    val surge: SurgeState? = null,
    // A custom tournament's rules (overs, fielding restriction, DRS, rain); null = the format's own rules.
    val rules: MatchRules? = null,
    /** Patch 164: no rain interrupts this match (a challenge: its target and overs must not change under the player). */
    val noRain: Boolean = false,
    // The match referee (patch 132, logic/MatchReferees.kt); null in a match saved before referees existed (it is given one when the match screen opens).
    val referee: String? = null,
    // A five-day Test's innings, sessions and rules (logic/TestMatch.kt); null = not a five-day Test.
    val test: TestState? = null,
    // The tournament (and stage, for example "Big Bash League 2026-27, Final") this match belongs to; null = a normal match.
    val tournamentName: String? = null,
    // Career mode (My Player): the id of the player who takes over his own batting and bowling. The rest of his team, openers, the
    // choice of the next batter and bowler, the field, is played by the game, as it is for the opposition. Null in every other match.
    val careerPlayerId: String? = null,
    /**
     * Patch 678: a coach's match. Nobody on the user's side is him - he never bats, bowls or fields - so the match screen plays every ball
     * itself and asks him only for the decisions. Defaulted false, so every existing match (a career, a quick match, a tournament, an
     * online match) is exactly what it was.
     */
    val coachMode: Boolean = false,
    /** Patch 680: the aggression he set for his side ("Defensive", "Normal", "Positive" or "All out"). Null = follow the match. */
    val coachAggression: String? = null,
    /** Patch 680: a level set for one batsman's own innings, by player id. Empty = the team's level decides. */
    val coachBattingAggression: Map<String, String>? = null,
    /** Patch 680: a level set for one bowler's own spell, by player id. Empty = the team's level decides. Kept apart from the batting
     *  one, so an all-rounder can be told to bat carefully and bowl flat out in the same match. */
    val coachBowlingAggression: Map<String, String>? = null,
    /** Patch 680: a level set for one fielder's own reach, by player id. Empty = the team's level decides. */
    val coachFieldAggression: Map<String, String>? = null,
    /** Career mode: the player is his club's captain, so he makes the team decisions (see userSelects). */
    val careerCaptain: Boolean = false,
    // Patch 603: the injury the career layer rolled for this match, carried on the state so the match can pull the man up.
    // matchInjury is the name the card and the spoken line use; matchInjuryMatches is how long he is out, kept for the
    // post-match step; matchInjuryOver is the over he pulls up at, -1 meaning not decided and -2 meaning decided and he
    // does not pull up. Nothing in the engine rolls any of these - the career side does, once, before the match.
    val matchInjury: String? = null,
    val matchInjuryMatches: Int = 0,
    val matchInjuryOver: Int = -1,
    // Patch 606: the man the injury belongs to. A career match played on screen leaves this null and the career player
    // himself is used; a simulated club match has no career player on the state, so it names him here instead and the
    // rest of the match - the selections, the fields, the difficulty - stays exactly as a simulated match has it.
    val matchInjuryPlayerId: String? = null,
    // Patch 141: the balls batters took to reach 50, 100, 150 and 200 in this match, as they were played (Milestones.fastestMarks); null = none yet.
    val fastestMarks: List<FastestMark>? = null,
    // Patch 141: the player handed part of this match to "Simulate", so it is not counted in Full statistics.
    val userSimulated: Boolean = false,
    /**
     * Patch 430: the teams whose PERSON makes the choices in this match - one in a practice match, two in a match between two people, none in an
     * ordinary match. The engine used to ask only "is this side the state's user team", which an online match between two people can never answer yes to,
     * because neither seat is "the" user: the answer was always no and the engine quietly did the computer's thing for a person. Empty in every offline
     * match, so [choosesFor] reduces to the old test and nothing offline moves.
     */
    val choosingTeamIds: Set<String> = emptySet()
) {
    /**
     * Patch 430: whether this side's person makes the choices - the next batsman, the next bowler, the declaration, the new ball.
     *
     * The ordinary match keeps its own test (the state's user team, and a career player who is not his captain does not choose), and an online match adds
     * the teams the server said have a person in them. One answer for every branch, so a branch added later is right by default instead of wrong by default.
     */
    fun choosesFor(teamId: String): Boolean =
        (teamId == userTeam.id && userSelects) || teamId in choosingTeamIds

    /**
     * Patch 415: the two batsmen as a pair, computed from the two fields. Not a stored field, so it is never written to a
     * saved match and has no type arguments for the shrinker to lose. Every existing call site keeps working.
     */
    val currentBatsmen: Pair<Player, Player> get() = Pair(striker, nonStriker)
}

object MatchStateMachine {

    private fun generateId(): String = UUID.randomUUID().toString()

    /**
     * Picks the starting field for whichever side is about to bowl. The
     * user's own bowling side always gets the neutral, always-legal
     * default — they'll set their own field via the eventual Field
     * screen. An AI-controlled bowling side instead gets a real
     * auto-generated arrangement (FieldingSystem.generateAiFieldPlacements),
     * reflecting the powerplay state at the point the bowler is starting
     * their spell. No specific delivery is known yet at this point (that
     * reactive, ball-by-ball refinement happens separately, right before
     * each ball the AI actually bowls), so this call only picks the
     * general powerplay/attacking/balanced/containing shape for the over.
     */
    private fun pickStartingFieldPlacements(
        bowlingTeam: Team,
        bowlerId: String,
        userTeamId: String,
        format: MatchFormat,
        oversSoFar: Int,
        rules: MatchRules? = null
    ): List<FieldPlacement> {
        val fieldingPlayers = FieldingSystem.getFieldingPlayers(bowlingTeam, bowlerId)
        if (bowlingTeam.id == userTeamId) {
            return FieldingSystem.createDefaultFieldPlacements(fieldingPlayers)
        }
        val restricted = if (rules != null) oversSoFar * 6 < rules.restrictionBalls else FieldingSystem.isPowerplayOver(format, oversSoFar)
        return FieldingSystem.generateAiFieldPlacements(fieldingPlayers, restricted)
    }

    /**
     * Creates a fresh match state. Openers and the opening bowler are
     * given sensible defaults (top order / best bowling rating), but if
     * the user's team controls that discipline, needsOpenerSelection /
     * needsBowlerSelection is set so the eventual match screen prompts
     * the user to confirm or change the pick before the first ball is
     * bowled.
     *
     * Patch 496: "the user's team controls that discipline" is now asked the same way [switchInnings] asks it, with [userSelects]. It used to be asked
     * only as "is this the user's team", so a career match made its non-captain player pick the openers and the bowler before the match screen cleared
     * the flags again, and a simulated match had to clear them by hand as well. [userSelects] is the caller's answer to the career question
     * (logic/CareerControl.kt, [userSelectsFor]): a match with no career player is the user's, a career match is his only when he is the captain.
     */
    fun createNewMatch(
        format: MatchFormat,
        pitchType: PitchType,
        userTeam: Team,
        opponentTeam: Team,
        tossWinnerId: String,
        tossDecision: TossDecision,
        stadiumId: String,
        weather: WeatherSnapshot,
        impact: ImpactState? = null,
        rules: MatchRules? = null,
        userSelects: Boolean = true
    ): MatchState {
        // Determine who bats first
        val battingTeam: Team
        val bowlingTeam: Team
        if (tossWinnerId == userTeam.id) {
            if (tossDecision == TossDecision.BAT) {
                battingTeam = userTeam
                bowlingTeam = opponentTeam
            } else {
                battingTeam = opponentTeam
                bowlingTeam = userTeam
            }
        } else {
            // Opponent won toss
            if (tossDecision == TossDecision.BAT) {
                battingTeam = opponentTeam
                bowlingTeam = userTeam
            } else {
                battingTeam = userTeam
                bowlingTeam = opponentTeam
            }
        }

        // Select initial players (defaults; may be overridden by the
        // user before the first ball if they control that discipline).
        val striker = battingTeam.players[0]
        val nonStriker = battingTeam.players[1]
        val bowler = Lineup.openingBowler(bowlingTeam)

        val currentInningsData = MatchStats.createEmptyInningsData(battingTeam, bowlingTeam, Pair(striker, nonStriker), bowler)

        FieldingSystem.applyRules(rules)
        val fieldPlacements = pickStartingFieldPlacements(bowlingTeam, bowler.id, userTeam.id, format, 0, rules)

        return MatchState(
            id = generateId(),
            format = format,
            pitchType = pitchType,
            userTeam = userTeam,
            opponentTeam = opponentTeam,
            tossWinnerId = tossWinnerId,
            tossDecision = tossDecision,
            currentInnings = 1,
            battingTeam = battingTeam,
            bowlingTeam = bowlingTeam,
            score = MatchScore(runs = 0, wickets = 0, overs = 0, balls = 0),
            target = null,
            striker = striker, nonStriker = nonStriker,
            currentBowler = bowler,
            matchStatus = MatchStatus.IN_PROGRESS,
            winnerId = null,
            ballByBall = emptyList(),
            firstInningsData = null,
            secondInningsData = null,
            currentInningsData = currentInningsData,
            lastSixBalls = emptyList(),
            needsOpenerSelection = battingTeam.id == userTeam.id && userSelects,
            needsBowlerSelection = bowlingTeam.id == userTeam.id && userSelects,
            pendingDismissal = null,
            deferredOverEnd = false,
            fieldPlacements = fieldPlacements,
            stadiumId = stadiumId,
            weather = weather,
            oversLimit = rules?.overs ?: if (TestMatch.applies(format, rules)) TestMatch.MATCH_OVERS else MatchEngine.getFormatOvers(format),
            rainInterruptionUsed = false,
            activeRainDelay = null,
            firstInningsInterruption = null,
            secondInningsInterruption = null,
            dlsRevised = false,
            impact = impact,
            rules = rules,
            test = if (TestMatch.applies(format, rules)) TestMatch.start(rules) else null
        )
        // Note: the web source calls saveMatch(newState) here — omitted,
        // persistence not ported yet (see file header).
    }

    /** Helper to rotate strike. */
    /**
     * Patch 603: the career player pulls up at the over the career layer chose for him, once, and retires hurt with that
     * injury's name. Nothing is rolled here: the rate is the career side's rate and not a second one, and a match with no
     * injury on the state is untouched.
     */
    fun applyMatchInjury(state: MatchState): MatchState {
        val id = state.matchInjuryPlayerId ?: state.careerPlayerId ?: return state
        val injury = state.matchInjury ?: return state
        if (state.matchInjuryOver < 0) return state
        if (state.score.overs < state.matchInjuryOver) return state
        if (state.currentBatsmen.first.id != id && state.currentBatsmen.second.id != id) return state
        val replacement = getAvailableBatsmen(state).firstOrNull() ?: return state
        return retireHurt(state, id, replacement, injury).copy(matchInjuryOver = -2)
    }

    fun rotateStrike(state: MatchState): MatchState {
        return state.copy(striker = state.nonStriker, nonStriker = state.striker)
    }

    /**
     * How many overs one bowler may bowl in this innings: a custom tournament's own limit, else the format's, and never more
     * than a fifth of the innings.
     *
     * Patch 487: the cap follows the innings, so rain that shortens the innings lowers it with it - a 50-over match cut to 20
     * gives a bowler four overs, not ten. A Test, and a multi-day custom format, has no cap at all and is returned untouched.
     */
    fun maxOversFor(state: MatchState): Int {
        val cap = state.rules?.maxOversPerBowler ?: getMaxOversPerBowler(state.format)
        if (TestMatch.applies(state.format, state.rules)) return cap
        return minOf(cap, (state.oversLimit + 4) / 5)
    }

    fun getMaxOversPerBowler(format: MatchFormat): Int = when (format) {
        MatchFormat.T20 -> 4
        MatchFormat.ODI -> 10
        MatchFormat.T10 -> 2
        MatchFormat.FIVE_OVERS -> 1
        MatchFormat.ONE_OVER -> 1
        MatchFormat.TEST -> Int.MAX_VALUE
    }

    private fun oversBowledBy(state: MatchState, playerId: String): Int =
        state.currentInningsData.bowlerStats.find { it.playerId == playerId }?.overs ?: 0

    /**
     * Patch 565: what a bowler's figures this innings are worth to his chance of bowling the next over. Six points a run
     * an over either side of eight, capped at fifteen, and nothing at all for a man who has not bowled yet - there is
     * nothing to judge him on. It reads the runs he has actually conceded, which is the one thing the rotation never
     * looked at.
     */
    /**
     * Patch 591: and how much he has left in the tank.
     *
     * The captain already weighed a bowler's overs, his figures, the phase and the pitch. He did not weigh whether the
     * man could still run in, so a bowler on his last legs was as attractive as a fresh one with the same figures. From
     * forty per cent down this takes up to fifteen points off him - the same size as the figures term's own cap, so a
     * tired bowler with a good spell behind him can still be preferred to a fresh one who has been going for eight an
     * over, but not by much. Above forty per cent it says nothing at all, which is the same line the player is shown.
     *
     * The workload is read the way a captain reads it - his balls in the last six overs - not the way the next ball
     * reads it. The delivery's spell starts again as soon as somebody else bowls, which is right for the man with the
     * ball in his hand and wrong for a captain choosing between men: a bowler who has sent down thirty of the last
     * thirty-six balls is tired even though the over before this one was somebody else's.
     */
    private fun staminaBonus(state: MatchState, bowler: Player): Double {
        val left = StaminaSystem.percent(StaminaSystem.captainStamina(state, bowler))
        // Patch 591: the captain's line is seventy per cent, not the forty the player is shown. A captain is choosing who
        // bowls the next over, and a man with two thirds of a tank left is one he starts to think about resting - the
        // delivery's own forty is where the bowler starts to look tired, which is a later and different question.
        if (left >= 70) return 0.0
        return -((70 - left) / 70.0) * 18.0
    }

    private fun economyBonus(state: MatchState, bowler: Player): Double {
        val stats = state.currentInningsData.bowlerStats.find { it.playerId == bowler.id } ?: return 0.0
        val balls = stats.overs * 6 + stats.balls
        if (balls < 6) return 0.0
        val economy = stats.runsConceded * 6.0 / balls
        return ((8.0 - economy) * 6.0).coerceIn(-15.0, 15.0)
    }

    /**
     * Batsmen from the batting team who haven't been to the crease yet
     * this innings — used to populate the next-batsman selection list.
     */
    fun getAvailableBatsmen(state: MatchState): List<Player> =
        state.battingTeam.players.filter { p -> state.currentInningsData.batsmanStats.none { it.playerId == p.id } }

    /**
     * Bowlers eligible to bowl the next over: bowler/all-rounder role
     * and under the format's per-bowler over cap. Excludes the current
     * bowler (no back-to-back overs) — except for the opening bowler
     * pick, where "current bowler" is just an unconfirmed placeholder
     * default and shouldn't be excluded from the choices.
     */
    fun getEligibleBowlers(state: MatchState): List<Player> {
        val maxOvers = maxOversFor(state)
        val noBallsBowledYet = state.currentInningsData.totalBalls == 0 && state.currentInningsData.totalOvers == 0

        val team = state.bowlingTeam
        val real = team.players.filter { it.role == PlayerRole.BOWLER || it.role == PlayerRole.ALL_ROUNDER }
        // Patch 130: every bowler is limited to maxOvers, so the side needs enough bowlers to share the innings (five in a T20). A side with fewer real bowlers
        // (some squads, such as the smaller Asian Games teams, have two or three) uses its best part-timers for the rest, instead of running out of bowlers and
        // sending the same one down over after over. Wicketkeepers are the last resort.
        val needed = if (maxOvers >= 999) 4 else (state.oversLimit + maxOvers - 1) / maxOvers
        val partTimers = if (real.size >= needed) emptyList() else
            team.players.filter { it !in real && it.role != PlayerRole.WICKETKEEPER }.sortedByDescending { it.bowlingRating }.take(needed - real.size)
        val underCap = (real + partTimers).filter { oversBowledBy(state, it.id) < maxOvers }

        if (noBallsBowledYet) return underCap.ifEmpty { team.players.filter { oversBowledBy(state, it.id) < maxOvers } }

        val excludingCurrent = underCap.filter { it.id != state.currentBowler.id }
        if (excludingCurrent.isNotEmpty()) return excludingCurrent
        // Nobody left among them: anyone else under the cap who did not bowl the last over (a wicketkeeper only if there is no one else); only if there is
        // truly nobody, the last bowler again.
        val anyoneElse = team.players.filter { oversBowledBy(state, it.id) < maxOvers && it.id != state.currentBowler.id }
        return anyoneElse.filter { it.role != PlayerRole.WICKETKEEPER }.ifEmpty { anyoneElse }.ifEmpty { underCap }
    }

    /**
     * Confirms the batting team's openers. Only valid before any ball
     * has been bowled this innings.
     */
    fun setOpeners(state: MatchState, striker: Player, nonStriker: Player): MatchState {
        val currentInningsData = MatchStats.createEmptyInningsData(
            state.battingTeam, state.bowlingTeam, Pair(striker, nonStriker), state.currentBowler
        )
        return state.copy(
            striker = striker, nonStriker = nonStriker,
            currentInningsData = currentInningsData,
            needsOpenerSelection = false
        )
    }

    /**
     * Carries a captain's existing field forward across a bowler
     * change, instead of resetting to a fresh default every single
     * over. The incoming bowler was previously fielding somewhere in
     * `previous` (they weren't bowling last over); the outgoing bowler
     * now steps off the bowling crease and into that exact vacated
     * slot, so the arrangement keeps its shape and only the two
     * bowlers' roles swap. Returns null if the incoming bowler can't be
     * found in the previous arrangement at all (e.g. a fresh/backfilled
     * roster) — the caller falls back to a default in that case.
     */
    private fun carryOverFieldPlacements(
        previous: List<FieldPlacement>,
        outgoingBowlerId: String,
        incomingBowlerId: String
    ): List<FieldPlacement>? {
        val incomingSlotExists = previous.any { it.playerId == incomingBowlerId }
        if (!incomingSlotExists) return null
        return previous.map { if (it.playerId == incomingBowlerId) it.copy(playerId = outgoingBowlerId) else it }
    }

    /**
     * How many deliveries of the current over have been bowled, wides and no-balls included
     * (so the over counts as started from the very first delivery, whatever it was).
     */
    fun deliveriesThisOver(state: MatchState): Int {
        val overStart = state.score.overs * 6
        var legalSoFar = 0
        var inThisOver = 0
        for (ball in state.ballByBall) {
            if (legalSoFar >= overStart) inThisOver++
            if (!ball.isWide && !ball.isNoBall) legalSoFar++
        }
        return inThisOver
    }

    /**
     * Who the user can swap in for the bowler just chosen for this over: any bowler with overs left,
     * except the one already chosen and the one who bowled the over before (no back-to-back overs).
     */
    fun getBowlerChangeOptions(state: MatchState): List<Player> {
        val maxOvers = maxOversFor(state)
        val previousOverBowlerId = state.ballByBall.lastOrNull()?.bowlerId
        return state.bowlingTeam.players
            .filter { it.role == PlayerRole.BOWLER || it.role == PlayerRole.ALL_ROUNDER }
            .filter { oversBowledBy(state, it.id) < maxOvers }
            .filter { it.id != state.currentBowler.id && it.id != previousOverBowlerId }
    }

    /**
     * The "Change bowler" option shows from the moment a bowler has been chosen for an over until
     * the first delivery of that over is bowled. Not in a Super Over, where the bowler is fixed.
     */
    fun canChangeBowler(state: MatchState): Boolean =
        state.superOverRound == 0 &&
            !state.needsBowlerSelection &&
            state.pendingDismissal == null &&
            deliveriesThisOver(state) == 0 &&
            getBowlerChangeOptions(state).isNotEmpty()

    /**
     * Swaps the bowler chosen for this over for another one, before a ball has been bowled. The field
     * the user may already have set is kept (the new bowler and the old one simply trade places), and
     * the bowler who was swapped out, having bowled nothing, is taken back out of the figures.
     */
    fun changeBowlerBeforeFirstBall(state: MatchState, bowler: Player): MatchState {
        val previous = state.currentBowler
        if (bowler.id == previous.id) return state
        val fieldPlacements = carryOverFieldPlacements(state.fieldPlacements, previous.id, bowler.id)
            ?: FieldingSystem.createDefaultFieldPlacements(FieldingSystem.getFieldingPlayers(state.bowlingTeam, bowler.id))
        val withNew = MatchStats.addBowlerIfNotExists(state.currentInningsData, bowler)
        val cleaned = withNew.copy(
            bowlerStats = withNew.bowlerStats.filterNot {
                it.playerId == previous.id && it.overs == 0 && it.balls == 0 && it.wides == 0 && it.noBalls == 0
            }
        )
        return state.copy(currentBowler = bowler, currentInningsData = cleaned, fieldPlacements = fieldPlacements)
    }

    /**
     * Confirms who bowls next. If no ball has been bowled yet this
     * innings, this is the opening bowler pick and resets the
     * (still-empty) innings data around the chosen bowler. Otherwise
     * it's a normal mid-innings bowling change.
     *
     * Field placements carry forward over to over (see
     * carryOverFieldPlacements), only resetting once the powerplay ends
     * (the legal deep-fielder cap changes then, so the old arrangement
     * may no longer fit) or for the very first bowler of the innings.
     * Carrying forward means the incoming bowler steps out of whatever
     * spot they were fielding, and the outgoing bowler — who can now
     * field, since they're done bowling this over — takes that exact
     * vacated slot. Same shape, just the two bowlers' roles swapped.
     */
    fun selectBowler(state: MatchState, bowler: Player): MatchState {
        val noBallsBowledYet = state.currentInningsData.totalBalls == 0 && state.currentInningsData.totalOvers == 0

        val previousOverWasPowerplay = state.score.overs > 0 && FieldingSystem.isRestrictedOver(state, state.score.overs - 1)
        val thisOverIsPowerplay = FieldingSystem.isRestrictedOver(state, state.score.overs)
        val powerplayJustEnded = previousOverWasPowerplay && !thisOverIsPowerplay

        val fieldPlacements = if (noBallsBowledYet || powerplayJustEnded) {
            FieldingSystem.createDefaultFieldPlacements(FieldingSystem.getFieldingPlayers(state.bowlingTeam, bowler.id))
        } else {
            carryOverFieldPlacements(state.fieldPlacements, state.currentBowler.id, bowler.id)
                ?: FieldingSystem.createDefaultFieldPlacements(FieldingSystem.getFieldingPlayers(state.bowlingTeam, bowler.id))
        }

        if (noBallsBowledYet) {
            val currentInningsData = MatchStats.createEmptyInningsData(state.battingTeam, state.bowlingTeam, state.currentBatsmen, bowler)
            return state.copy(
                currentBowler = bowler, currentInningsData = currentInningsData,
                needsBowlerSelection = false, fieldPlacements = fieldPlacements
            )
        }

        val currentInningsData = MatchStats.addBowlerIfNotExists(state.currentInningsData, bowler)
        return state.copy(
            currentBowler = bowler, currentInningsData = currentInningsData,
            needsBowlerSelection = false, fieldPlacements = fieldPlacements
        )
    }

    /**
     * Helper to change bowler automatically (used for the AI-controlled
     * bowling side, which doesn't get a selection prompt). Excludes the
     * outgoing bowler and anyone who has reached their format's
     * per-bowler over limit.
     *
     * situationalBias (-1..1, from the eventual computeBowlingSituationalBias
     * on the UI/match-loop side) drives WHICH eligible bowler gets
     * picked, not just whether one exists: a captain doesn't bowl their
     * strike bowler every over back to back just because the rules
     * allow it — they're used in bursts and brought back when the
     * situation actually calls for them. Each eligible bowler gets a
     * score of bowlingRating minus a penalty for overs they've already
     * bowled this innings; how steep that penalty is depends on urgency
     * (how positive situationalBias is right now). With no pressing
     * need for wickets, a bowler who's already sent down a few overs
     * scores much lower than an unused bowler of similar quality, so
     * the attack naturally rotates through the team. When the situation
     * IS urgent (an early collapse to press home, a cruising chase to
     * strangle, the death overs with the tail exposed), that penalty
     * nearly disappears and the single best eligible bowler comes back
     * into the attack regardless of recent workload — the "used the
     * strike bowler for one over, then brought them back when needed"
     * pattern.
     */
    fun changeBowler(state: MatchState, situationalBias: Double = 0.0, rng: Random = Random.Default): MatchState {
        val pool = getEligibleBowlers(state)
        if (pool.isEmpty()) return state

        val urgency = situationalBias.coerceIn(0.0, 1.0) // 0 (calm) .. 1 (must attack)
        val rotationPenaltyPerOver = (1 - urgency) * 8

        val scored = pool.map { p ->
            // A little random jitter so the rotation doesn't feel
            // robotically deterministic when two bowlers' scores are
            // close.
            // phaseBonus: pace with the new ball and at the death, spin through the middle
            // overs, and whatever the pitch favours (see Lineup.phaseBonus).
            //
            // Patch 565: and his FIGURES. Until now a man who went for fifteen in his last over was worth exactly
            // what a man who went for three was worth, because the score read overs bowled and nothing else. A spell
            // that is being hit is now less likely to be brought back, and an economical one more likely: six points
            // a run an over either side of eight, capped at fifteen, which is smaller than a whole phase's bonus and
            // larger than the jitter.
            p to (p.bowlingRating - oversBowledBy(state, p.id) * rotationPenaltyPerOver +
                Lineup.phaseBonus(state, p) + economyBonus(state, p) + staminaBonus(state, p) + (rng.nextDouble() * 6 - 3))
        }
        val nextBowler = scored.sortedByDescending { it.second }[0].first

        val currentInningsData = MatchStats.addBowlerIfNotExists(state.currentInningsData, nextBowler)

        // Carry the field forward over the bowling change -- the new bowler takes the old
        // bowler's place in the ring -- instead of rebuilding it every over. Any adjustment
        // the captain wants is made by MatchSimulation.prepareAiDelivery, a few fielders at
        // a time. A fresh field is only generated if there is nothing to carry over.
        val fieldPlacements = carryOverFieldPlacements(state.fieldPlacements, state.currentBowler.id, nextBowler.id)
            ?: FieldingSystem.generateAiFieldPlacements(
                FieldingSystem.getFieldingPlayers(state.bowlingTeam, nextBowler.id),
                FieldingSystem.isRestrictedOver(state, state.score.overs),
                situationalBias
            )

        return state.copy(currentBowler = nextBowler, currentInningsData = currentInningsData, fieldPlacements = fieldPlacements)
    }

    /**
     * Records a wicket falling: increments the score's wicket count and
     * marks the outgoing batsman's stats as out. Does NOT bring in a
     * new batsman — call bringInNewBatsman() (after a user pick, for
     * the user's own team) or handle the all-out case separately.
     *
     * outBatsmanId and dismissalType are passed in explicitly (captured
     * at the start of the ball, before any other mutation to the match
     * state) rather than read off state.currentBatsmen, so this is
     * correct even if an end-of-over strike rotation has already been
     * applied to `state`.
     */
    /**
     * Patch 594: a batsman leaves the field hurt, and the game says what the injury was.
     *
     * He is not out: the wicket count does not move and no fall of wicket is recorded, because he can bat again later
     * under the laws. What does move is his line on the card - "retired hurt", with the injury beside it when there is
     * one to name - and the man who replaces him at the crease. The injury is the name the career's health system
     * already rolls; when there is no injury system in the match, [injuryName] is null and the line says only that he
     * retired hurt rather than inventing a cause.
     */
    fun retireHurt(state: MatchState, batsmanId: String, replacement: Player, injuryName: String? = null): MatchState {
        val marked = state.copy(
            currentInningsData = state.currentInningsData.copy(
                batsmanStats = state.currentInningsData.batsmanStats.map { stats ->
                    if (stats.playerId == batsmanId) {
                        stats.copy(
                            isOut = false,
                            dismissalType = DismissalType.RETIRED_HURT,
                            dismissedBy = injuryName,
                            isCurrentlyBatting = false
                        )
                    } else {
                        stats
                    }
                }
            )
        )
        return bringInNewBatsman(marked, batsmanId, replacement)
    }

    fun recordWicketFall(
        state: MatchState,
        outBatsmanId: String,
        dismissalType: DismissalType = DismissalType.BOWLED,
        dismissedByName: String? = null,
        caughtByName: String? = null,
        caughtAtText: String? = null
    ): MatchState {
        val currentWickets = state.score.wickets + 1
        // The bowler is credited unless the caller names someone else (the fielder, for a run out).
        val dismissedBy = dismissedByName ?: state.currentBowler.name

        val currentInningsData = MatchStats.recordDismissal(state.currentInningsData, outBatsmanId, dismissalType, dismissedBy, caughtByName, caughtAtText)

        return state.copy(score = state.score.copy(wickets = currentWickets), currentInningsData = currentInningsData)
    }

    /**
     * Brings in a new batsman after a wicket (chosen by the user for
     * their own team, or auto-picked in batting order for the AI team).
     * The continuing (not-out) batsman stays; the new batsman takes the
     * spot of whichever tuple slot the given outBatsmanId occupies, so
     * this is safe to call regardless of whether an end-of-over
     * rotation has already happened.
     */
    fun bringInNewBatsman(state: MatchState, outBatsmanId: String, newBatsman: Player): MatchState {
        val outIsFirst = state.currentBatsmen.first.id == outBatsmanId
        val continuingBatsman = if (outIsFirst) state.currentBatsmen.second else state.currentBatsmen.first
        val newBatsmenPair = if (outIsFirst) Pair(newBatsman, continuingBatsman) else Pair(continuingBatsman, newBatsman) // kept for the innings data below

        val currentInningsData = MatchStats.endPartnership(state.currentInningsData, newBatsman, continuingBatsman)

        return state.copy(striker = newBatsmenPair.first, nonStriker = newBatsmenPair.second, currentInningsData = currentInningsData, pendingDismissal = null)
    }

    /** Applies a ball outcome to the match state, updating all statistics. */
    fun applyBallOutcome(state: MatchState, outcome: BallOutcome): MatchState {
        val isLegalDelivery = !outcome.isWide && !outcome.isNoBall

        // Update innings data with ball outcome
        val currentInningsData = MatchStats.updateInningsDataForBall(
            state.currentInningsData, outcome, state.currentBatsmen.first.id, isLegalDelivery
        )

        // Update ball by ball history
        val ballByBall = state.ballByBall + outcome

        // Update last six balls
        val lastSixBalls = MatchStats.getLastSixBalls(ballByBall)

        // Update score
        var newScore = state.score.copy(runs = state.score.runs + outcome.runs + outcome.extraRuns)
        if (isLegalDelivery) {
            var balls = newScore.balls + 1
            var overs = newScore.overs
            if (balls == 6) {
                overs += 1
                balls = 0
            }
            newScore = newScore.copy(overs = overs, balls = balls)
        }

        // Note: wicket count is incremented in recordWicketFall(), which
        // is called separately when outcome.isWicket is true.
        // Incrementing it here as well would double-count every wicket.

        // FREE HIT: a no-ball makes the NEXT delivery a free hit. A wide leaves it standing,
        // and the next legal delivery (or a further no-ball, which starts a new one) settles it.
        val nextFreeHit = when {
            // A Test has no free hits.
            outcome.isNoBall -> state.format != MatchFormat.TEST
            outcome.isWide -> state.freeHit
            else -> false
        }

        return state.copy(
            score = newScore,
            ballByBall = ballByBall,
            lastSixBalls = lastSixBalls,
            currentInningsData = currentInningsData,
            freeHit = nextFreeHit
        )
    }

    /**
     * Switches from first innings to second innings. As with
     * createNewMatch, sensible default openers/bowler are picked, but
     * needsOpenerSelection / needsBowlerSelection are set if the user's
     * team controls that discipline, so the eventual match screen
     * prompts for a pick before play resumes.
     */
    fun switchInnings(state: MatchState): MatchState {
        // In a Super Over the "second innings" is the chase of one over by the other nominated side.
        if (state.superOverRound > 0) return SuperOver.switchToChase(state)
        if (state.currentInnings != 1) {
            // Web source: console.error + return state unchanged.
            return state
        }

        // Archive first innings data
        val firstInningsData = state.currentInningsData
        val firstInningsScore = state.score

        // Swap teams
        val battingTeam = state.bowlingTeam
        val bowlingTeam = state.battingTeam

        // Set target — plain "+1" UNLESS the first innings itself was
        // cut short by rain, in which case the target is a DLS-revised
        // par score instead. R1 (team 1's resource) reflects however
        // much of their allocated overs they actually got to use; R2
        // (team 2's resource) is a FULL, uninterrupted innings at the
        // CURRENT oversLimit — under this game's one-interruption-per-
        // match rule, a first-innings interruption means the chase
        // itself can't ALSO be interrupted, so team 2 gets to use its
        // full (possibly already-reduced) oversLimit.
        val target: Int
        var dlsRevised = false
        if (state.firstInningsInterruption != null) {
            val r1 = WeatherSystem.computeInningsResourcePercent(
                state.firstInningsInterruption.originalOversAllocated, state.firstInningsInterruption
            )
            val r2 = WeatherSystem.computeInningsResourcePercent(state.oversLimit, null)
            val dls = WeatherSystem.computeDlsTarget(firstInningsScore.runs, r1, r2, state.format)
            target = dls.target
            dlsRevised = true
        } else {
            target = firstInningsScore.runs + 1
        }

        // Select initial players for second innings (defaults; may be
        // overridden by the user before the first ball if they control
        // that discipline).
        val striker = battingTeam.players[0]
        val nonStriker = battingTeam.players[1]
        val bowler = Lineup.openingBowler(bowlingTeam)

        val currentInningsData = MatchStats.createEmptyInningsData(battingTeam, bowlingTeam, Pair(striker, nonStriker), bowler)

        val fieldPlacements = pickStartingFieldPlacements(bowlingTeam, bowler.id, if (!state.userSelects) "" else state.userTeam.id, state.format, 0, state.rules)

        return state.copy(
            currentInnings = 2,
            battingTeam = battingTeam,
            bowlingTeam = bowlingTeam,
            score = MatchScore(runs = 0, wickets = 0, overs = 0, balls = 0),
            target = target,
            striker = striker, nonStriker = nonStriker,
            currentBowler = bowler,
            ballByBall = emptyList(),
            lastSixBalls = emptyList(),
            firstInningsScore = firstInningsScore,
            firstInningsData = firstInningsData,
            secondInningsData = null,
            currentInningsData = currentInningsData,
            needsOpenerSelection = battingTeam.id == state.userTeam.id && state.userSelects,
            needsBowlerSelection = bowlingTeam.id == state.userTeam.id && state.userSelects,
            pendingDismissal = null,
            deferredOverEnd = false,
            fieldPlacements = fieldPlacements,
            dlsRevised = dlsRevised,
            activeRainDelay = null,
            // A fresh innings, a fresh allowance of reviews for the new
            // batting side (see drsReviewsUsed above).
            drsReviewsUsed = 0,
            drsFieldingReviewsUsed = 0,
            // A free hit never carries into a new innings.
            freeHit = false,
            lastAiFieldChangeBall = 0,
            lastDrinksBreakOver = 0,
            drinksBreak = null
        )
    }

    /**
     * Pure updater for a captain's fielding changes made on the
     * eventual Field screen — swaps in the given placement list
     * unchanged.
     */
    fun setFieldPlacements(state: MatchState, placements: List<FieldPlacement>): MatchState =
        state.copy(fieldPlacements = placements)

    /**
     * Applies a rain interruption rolled by
     * WeatherSystem.shouldTriggerRainInterruption(). Reduces oversLimit
     * for the REST OF THE MATCH (both innings, if this happened in the
     * first), marks the one-shot rainInterruptionUsed flag so no
     * further interruption is ever rolled, and — if this is happening
     * during the SECOND innings (a live chase) — immediately recomputes
     * a DLS-revised target, since unlike a first-innings interruption
     * (handled later in switchInnings, once the first innings' final
     * score is known), the chase target is knowable and revisable right
     * away.
     *
     * Sets activeRainDelay, which should pause ball-by-ball play in the
     * eventual match UI until resumeFromRainDelay() clears it.
     */
    /**
     * Patch 593: the fewest overs a match can be cut to and still have a result - five a side in a twenty-over match,
     * twenty in a fifty-over one. A Test has no such number: rain there ends in a draw, which it already does.
     */
    fun minimumOversForResult(state: MatchState): Int = when (state.format) {
        MatchFormat.T20 -> 5
        MatchFormat.ODI -> 20
        else -> 0
    }

    fun applyRainInterruption(state: MatchState, interruption: RainInterruption): MatchState {
        val oversRemainingAtInterruption = maxOf(0, interruption.originalOversAllocated - interruption.oversBowledAtInterruption)
        val newOversLimit = interruption.oversBowledAtInterruption + maxOf(1, oversRemainingAtInterruption - interruption.oversLost)
        // Patch 593: below the minimum there is no match left to play. It ends now, with no winner, and the result line
        // says why - rather than a chase to a target nobody can reach in the overs that are left.
        val belowMinimum = newOversLimit < minimumOversForResult(state)

        if (state.currentInnings == 1) {
            return state.copy(
                oversLimit = newOversLimit,
                rainInterruptionUsed = true,
                firstInningsInterruption = interruption,
                activeRainDelay = interruption,
                abandoned = belowMinimum,
                matchStatus = if (belowMinimum) MatchStatus.COMPLETED else state.matchStatus,
                winnerId = if (belowMinimum) null else state.winnerId
            )
        }

        // Second innings (live chase): revise the target right now. R1
        // is a FULL, uninterrupted innings at the current oversLimit —
        // under this game's one-interruption-per-match rule, the first
        // innings was never itself interrupted if we're here, so team 1
        // used its full allocation.
        val r1 = WeatherSystem.computeInningsResourcePercent(state.oversLimit, null)
        val r2 = WeatherSystem.computeInningsResourcePercent(interruption.originalOversAllocated, interruption)
        val firstInningsRuns = state.firstInningsScore?.runs ?: 0
        val dls = WeatherSystem.computeDlsTarget(firstInningsRuns, r1, r2, state.format)

        return state.copy(
            oversLimit = newOversLimit,
            rainInterruptionUsed = true,
            secondInningsInterruption = interruption,
            target = dls.target,
            dlsRevised = true,
            activeRainDelay = interruption,
            abandoned = belowMinimum,
            matchStatus = if (belowMinimum) MatchStatus.COMPLETED else state.matchStatus,
            winnerId = if (belowMinimum) null else state.winnerId
        )
    }

    /**
     * Dismisses the active rain-delay screen once the user has read the
     * revised overs/target and is ready to resume play.
     */
    fun resumeFromRainDelay(state: MatchState): MatchState = state.copy(activeRainDelay = null)

    /**
     * The next innings of a five-day Test (logic/TestMatch.kt decides who bats and the target). Like switchInnings, but any
     * innings number, and nothing about overs limits or DLS.
     */
    fun startTestInnings(state: MatchState, inningsNumber: Int, battingTeam: Team, bowlingTeam: Team, target: Int?): MatchState {
        val striker = battingTeam.players[0]
        val nonStriker = battingTeam.players[1]
        val bowler = Lineup.openingBowler(bowlingTeam)
        val innings = MatchStats.createEmptyInningsData(battingTeam, bowlingTeam, Pair(striker, nonStriker), bowler)
        val fieldPlacements = pickStartingFieldPlacements(bowlingTeam, bowler.id, if (!state.userSelects) "" else state.userTeam.id, state.format, 0, state.rules)
        return state.copy(
            currentInnings = inningsNumber,
            battingTeam = battingTeam,
            bowlingTeam = bowlingTeam,
            score = MatchScore(runs = 0, wickets = 0, overs = 0, balls = 0),
            target = target,
            striker = striker, nonStriker = nonStriker,
            currentBowler = bowler,
            ballByBall = emptyList(),
            lastSixBalls = emptyList(),
            currentInningsData = innings,
            needsOpenerSelection = battingTeam.id == state.userTeam.id && state.userSelects,
            needsBowlerSelection = bowlingTeam.id == state.userTeam.id && state.userSelects,
            pendingDismissal = null,
            deferredOverEnd = false,
            fieldPlacements = fieldPlacements,
            drsReviewsUsed = 0,
            drsFieldingReviewsUsed = 0,
            freeHit = false,
            lastAiFieldChangeBall = 0,
            lastDrinksBreakOver = 0,
            drinksBreak = null
        )
    }
}
