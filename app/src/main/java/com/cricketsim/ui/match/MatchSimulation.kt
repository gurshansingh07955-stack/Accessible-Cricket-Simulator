package com.cricketsim.ui.match

import com.cricketsim.logic.BattingDecision
import com.cricketsim.logic.BattingSystem
import com.cricketsim.logic.BallOutcome
import com.cricketsim.logic.BowlingSystem
import com.cricketsim.logic.Difficulty
import com.cricketsim.logic.DismissalType
import com.cricketsim.logic.DrinksBreak
import com.cricketsim.logic.FieldingSystem
import com.cricketsim.logic.MatchEngine
import com.cricketsim.logic.MatchState
import com.cricketsim.logic.MatchStateMachine
import com.cricketsim.logic.MatchStatus
import com.cricketsim.logic.userSelects
import com.cricketsim.logic.PendingDismissal
import com.cricketsim.logic.Player
import com.cricketsim.logic.PlayerRole
import com.cricketsim.logic.RainInterruption
import com.cricketsim.logic.ResolvedBowlingDecision
import com.cricketsim.logic.Stadium
import com.cricketsim.logic.StaminaSystem
import kotlin.random.Random
import com.cricketsim.logic.WeatherSystem

/**
 * One delivery, fully resolved: the new match state, what happened, and
 * the batting decision it was played against (the user's own, or the
 * AI's). The batting decision is returned because the last-ball line
 * reports the shot and timing for BOTH sides, as the web does. The
 * bowling decision (the delivery itself) is returned for the Decision
 * Review System, whose ball-tracking details describe the delivery, and
 * which needs it to replay the same ball as a not-out (see
 * MatchSimulation.overturnDismissal).
 */
data class BallResult(
    val state: MatchState,
    val outcome: BallOutcome,
    val battingDecision: BattingDecision,
    val bowlingDecision: ResolvedBowlingDecision
)

/**
 * The AI's next delivery, prepared for a user who is batting: the match
 * state with the AI captain's field for THIS delivery already in it, the
 * delivery itself, and a sentence per fielder who moved ("Kohli moved from
 * Mid-On to Long-On.").
 */
data class AiDelivery(val state: MatchState, val bowling: ResolvedBowlingDecision, val fieldChanges: List<String>)

/**
 * ⚠️ TEMPORARY, MOSTLY-AUTOMATED MATCH LOOP — not the real match
 * screen's mechanic, and not a port of anything in the web app (the
 * web app never has one side's decisions come from this file's AI
 * generators while the OTHER side is genuinely user-controlled in
 * quite this loop-driven way). This exists to verify the full
 * MatchEngine/MatchStateMachine wiring works correctly end-to-end
 * inside the actual Android UI, and hosts the bridge points for the
 * working gesture surfaces:
 *
 * - User BOWLING: MatchScreen.kt collects a real ResolvedBowlingDecision
 *   from PitchingScreen and passes it in as `presetBowlingDecision`.
 * - User BATTING: MatchScreen.kt calls `prepareAiDelivery` after
 *   BattingScreen's blind footwork commit, so the batter can be shown the
 *   ball AND the field the AI captain has set for it, then passes BOTH
 *   that delivery as `presetBowlingDecision` and the batter's choices as
 *   `presetBattingDecision`. The delivery is passed back in rather than
 *   regenerated so the ball the batter was shown is the ball that is
 *   actually bowled, and the field is already in the state, so the field
 *   the batter was told about is the field the ball is bowled to.
 * - User FIELDING: FieldingScreen edits `state.fieldPlacements` through
 *   MatchStateMachine.setFieldPlacements, and this loop then uses that
 *   field as it stands (including its legality) for every delivery.
 * - AI FIELDING (the user is batting): the AI captain sets a fresh
 *   field for every delivery once that delivery's actual length is
 *   known — a bouncer trap for short balls, a yorker field for full
 *   ones, the powerplay ring during the powerplay, otherwise an
 *   attacking / balanced / containing spread chosen by its situational
 *   bias — exactly as the web does. It does this in `prepareAiDelivery`,
 *   i.e. BEFORE the batter picks a shot, and the changes are reported so
 *   they can be announced. (An earlier version set it inside
 *   simulateOneBall, after the batter had already committed, so the
 *   batter was silently facing a field they had never been told about.)
 *
 * HOW THE AI THINKS. Every AI decision now reads the match through the
 * web's own situational-bias formulas, ported in AiSituation.kt: the AI
 * batting side attacks in the powerplay and the death overs, rebuilds
 * after an early collapse, chases its required run rate and targets weak
 * bowlers; the AI bowling side presses home a collapse, attacks a
 * cruising chase, contains in the death overs and picks its field and
 * its next bowler to match; and under real pressure the AI sends in its
 * best available batsman instead of following squad order. This replaces
 * a flat 0.0 bias that made the AI play the same situation-blind game
 * all match. It also makes the AI markedly stronger and more varied than
 * before, as it is on the web — game balance was tuned there, not here.
 *
 * WHO PICKS WHOM, matching the web's match.tsx:
 * - The user's own side is never auto-picked. A wicket in the user's
 *   innings sets `pendingDismissal` (and, if it fell on the last ball of
 *   an over, `deferredOverEnd` so the strike rotation and bowler change
 *   wait for the replacement); the end of an over while the user is
 *   bowling sets `needsBowlerSelection`. The opening pair / opening
 *   bowler flags come from MatchStateMachine itself. MatchScreen shows
 *   the matching selection screen and calls `completeWicketReplacement`
 *   or MatchStateMachine.setOpeners / selectBowler when the user picks.
 * - The AI's own side is auto-picked: its next batsman by
 *   AiSituation.selectNextBatsman, and its bowler by
 *   MatchStateMachine.changeBowler.
 * - Nobody is prompted when the innings (or the chase) ends on that
 *   very ball — there is no next batsman or over to pick for.
 *
 * RAIN, matching the web's once-per-completed-over roll: at the end of
 * every over that doesn't also end the innings, after the bowling
 * change, WeatherSystem.shouldTriggerRainInterruption is rolled. If it
 * fires, the interruption is built from the state at that moment and
 * applied with MatchStateMachine.applyRainInterruption (which cuts
 * `oversLimit`, marks the one-interruption-per-match flag, revises the
 * target by DLS if a chase is under way, and sets `activeRainDelay`).
 * MatchScreen then blocks play behind RainDelayScreen until Resume. One
 * small difference: the web only rolls when an over ends normally, so an
 * over whose last ball was a wicket for the user's side (deferred until
 * the replacement is picked) never rolled; here that over-end rolls too,
 * because it is the same over-end, just later.
 *
 * DECISION REVIEWS (see DrsSystem.kt). simulateOneBall always resolves a
 * ball exactly as it always did, wicket included. MatchScreen then holds
 * that result back, uncommitted, when the dismissal is reviewable and
 * plays the review. If the review OVERTURNS it, `overturnDismissal`
 * replays the SAME ball, with the SAME delivery and batting decision, as
 * a not-out by handing simulateOneBall the not-out outcome to use
 * (`outcomeOverride`), so everything downstream — the ball counted, strike
 * rotation, an over ending, the bowler change, rain — runs through the one
 * existing path instead of a second copy of it.
 */
object MatchSimulation {

    /**
     * The AI bowler's decision for the next delivery, shaped by the
     * bowling side's situational bias. Used by simulateOneBall when no
     * delivery was supplied; a user-controlled batting turn goes through
     * prepareAiDelivery instead, which also sets the AI's field.
     */
    fun generateBowlingDecision(state: MatchState, rng: Random = Random.Default): ResolvedBowlingDecision =
        BowlingSystem.generateAiBowlingDecision(
            // Patch 680: in a coach's match his own side bowls to his level; every other match gets the number the engine computed.
            state.currentBowler, com.cricketsim.logic.CoachTactics.bowlingBiasFor(state, AiSituation.bowlingBias(state)), rng = rng,
            plan = AiSituation.deliveryPlan(state)
        )

    /**
     * The AI captain's preparation for the next delivery: read the situation, decide the
     * delivery, and -- only at the moments a real captain would -- adjust the field, all
     * before the batter chooses a shot. Returns the state, the delivery, and one sentence
     * per fielder who moved (in the batter's own terms: who, from where, to where).
     *
     * The field is NOT rebuilt before every ball. It is adjusted between overs, after a
     * wicket, when the powerplay ends, and (once) late in an over, and each adjustment moves
     * only a few fielders; see FieldingSystem.aiFieldMoveAllowance and adjustAiField. The
     * bowler's length for this ball no longer drives the field: a captain sets a plan for
     * the over, not a new trap for every delivery.
     */
    fun prepareAiDelivery(state: MatchState, rng: Random = Random.Default, difficulty: Difficulty? = null): AiDelivery {
        // Patch 680: the coach's own side bowls, and sets its field, to his level.
        val bias = com.cricketsim.logic.CoachTactics.bowlingBiasFor(state, AiSituation.bowlingBias(state))
        val bowling = BowlingSystem.generateAiBowlingDecision(
            state.currentBowler, bias, rng = rng, plan = AiSituation.deliveryPlan(state),
            // Patch 567: what this man has left, read off the innings he is bowling in.
            stamina = StaminaSystem.bowlerStamina(state),
            // Patch 570: the level, for the pace a tired man loses.
            difficulty = difficulty
        )
        val ballsBowled = state.score.overs * 6 + state.score.balls
        val isPowerplay = FieldingSystem.isRestrictedBall(state, ballsBowled)
        val powerplayJustEnded = ballsBowled > 0 && !isPowerplay &&
            FieldingSystem.isRestrictedBall(state, ballsBowled - 1)

        val allowance = FieldingSystem.aiFieldMoveAllowance(
            ballsBowled = ballsBowled,
            ballsInOver = state.score.balls,
            ballsSinceLastChange = ballsBowled - state.lastAiFieldChangeBall,
            powerplayJustEnded = powerplayJustEnded,
            lastBallWasWicket = state.ballByBall.lastOrNull()?.isWicket == true
        )
        val placements = if (allowance <= 0) {
            state.fieldPlacements
        } else {
            FieldingSystem.adjustAiField(
                current = state.fieldPlacements,
                fieldingPlayers = FieldingSystem.getFieldingPlayers(state.bowlingTeam, state.currentBowler.id),
                isPowerplay = isPowerplay,
                situationalBias = bias,
                maxMoves = allowance,
                // Patch 550: the captain answers the batter in front of him. Where this man has actually scored this
                // innings comes first, once it is worth a fielder's while: eight runs or more in one part of the ground.
                hotSectors = FieldingSystem.scoringAreas(state.ballByBall, state.currentBatsmen.first.id)
                    .filter { it.second >= 8 }.take(2).map { it.first }
            )
        }
        // The opening field is set before the innings starts, so it is not narrated as moves.
        val changes = if (ballsBowled == 0) emptyList() else describeFieldChanges(state, placements)
        val withField = MatchStateMachine.setFieldPlacements(state, placements)
        return AiDelivery(
            state = if (changes.isNotEmpty()) withField.copy(lastAiFieldChangeBall = ballsBowled) else withField,
            bowling = bowling,
            fieldChanges = changes
        )
    }

    /**
     * One sentence per fielder whose position differs from the current
     * field. A fielder with no previous spot (a fresh roster after an
     * innings switch) is not a "change", as on the web.
     */
    private fun describeFieldChanges(state: MatchState, next: List<com.cricketsim.logic.FieldPlacement>): List<String> {
        val changes = mutableListOf<String>()
        for (nextSpot in next) {
            val prevSpot = state.fieldPlacements.firstOrNull { it.playerId == nextSpot.playerId } ?: continue
            val samePosition = prevSpot.sector == nextSpot.sector &&
                prevSpot.depth == nextSpot.depth &&
                prevSpot.variant == nextSpot.variant
            if (samePosition) continue
            val name = state.bowlingTeam.players.firstOrNull { it.id == nextSpot.playerId }?.name ?: "A fielder"
            changes.add(
                "$name moved from ${FieldingSystem.getPositionLabel(prevSpot)} to ${FieldingSystem.getPositionLabel(nextSpot)}."
            )
        }
        return changes
    }

    /**
     * Everyone who can be offered when the user picks a bowler. This is
     * MatchStateMachine.getEligibleBowlers (bowlers and all-rounders under
     * the format's per-bowler cap, never the bowler who just bowled),
     * with a safety net the web lacks: a squad with few genuine bowlers
     * can leave that list EMPTY once they've all bowled their quota, and
     * the web would then show an empty dialog with no way forward. In
     * that case this widens to anyone still under the cap, then to
     * anyone but the last bowler, so the match can never dead-end.
     */
    fun bowlerChoices(state: MatchState): List<Player> {
        val eligible = MatchStateMachine.getEligibleBowlers(state)
        if (eligible.isNotEmpty()) return eligible

        val maxOvers = MatchStateMachine.maxOversFor(state)
        val underCap = state.bowlingTeam.players.filter { player ->
            (state.currentInningsData.bowlerStats.firstOrNull { it.playerId == player.id }?.overs ?: 0) < maxOvers
        }
        val notLastBowler = underCap.filter { it.id != state.currentBowler.id }
        return notLastBowler
            .ifEmpty { underCap }
            .ifEmpty { state.bowlingTeam.players.filter { it.id != state.currentBowler.id } }
    }

    /**
     * Patch 428: why a bowler is not on the list.
     *
     * He reported that exactly one bowler was missing from the online list and he could not tell why. The list was right - it leaves out the man who bowled
     * the last over, and anyone who has used his overs - but the screen said nothing about it, so the man simply was not there. This is the reason, in the
     * game's own words, for every genuine bowler of the bowling side who cannot bowl this over. The ordinary match and the online match both read it, so
     * the two say the same thing.
     */
    fun bowlerNotes(state: MatchState): List<String> {
        val offered = bowlerChoices(state).map { it.id }.toSet()
        val maxOvers = MatchStateMachine.maxOversFor(state)
        val bowlers = state.bowlingTeam.players.filter { it.role == PlayerRole.BOWLER || it.role == PlayerRole.ALL_ROUNDER }
        return bowlers.filter { it.id !in offered }.map { p ->
            val overs = state.currentInningsData.bowlerStats.firstOrNull { it.playerId == p.id }?.overs ?: 0
            when {
                p.id == state.currentBowler.id -> "${p.name} cannot bowl this over: he bowled the last one."
                maxOvers != Int.MAX_VALUE && overs >= maxOvers -> "${p.name} cannot bowl again: his $maxOvers overs are done."
                else -> "${p.name} cannot bowl this over."
            }
        }
    }

    /**
     * Sends in the user's chosen replacement after a wicket, then
     * finishes the over if the wicket fell on its last ball (see
     * `deferredOverEnd`): strike rotation, the bowling change, and
     * the rain roll.
     *
     * Patch 497: the deferral happens whenever the batting side has a person making the choices, which since patch 430 includes an online seat, so the
     * bowling side here may be a person too; endOfOver asks the state who bowls.
     */
    fun completeWicketReplacement(
        state: MatchState,
        newBatsman: Player,
        stadium: Stadium,
        rng: Random = Random.Default
    ): MatchState {
        val pending = state.pendingDismissal ?: return state
        var updated = MatchStateMachine.bringInNewBatsman(state, pending.playerId, newBatsman)
        if (updated.deferredOverEnd) {
            updated = endOfOver(updated, stadium, rng).copy(deferredOverEnd = false)
        }
        return updated
    }

    /**
     * The end-of-over housekeeping: swap the batsmen's ends, then either
     * hand the choice of next bowler to the user (their side is bowling)
     * or let the AI rotate its attack (its choice shaped by the bowling
     * situational bias), then roll for rain. Skipped when the innings or
     * chase is over, since there is nobody left to bowl to.
     */
    private fun endOfOver(state: MatchState, stadium: Stadium, rng: Random = Random.Default): MatchState {
        // Patch 603: the career player's injury, if the career layer rolled one for this over. It runs before the strike
        // rotates, so it reads the pair that is actually at the crease at the end of the over.
        val rotated = MatchStateMachine.rotateStrike(MatchStateMachine.applyMatchInjury(state))
        if (isInningsOver(rotated) || isTargetReached(rotated)) return rotated
        // Patch 430: the same one question for the bowler. Patch 429 made this right with a parameter; the state answers it now.
        val withBowlerHandled = if (rotated.choosesFor(rotated.bowlingTeam.id)) {
            rotated.copy(needsBowlerSelection = true)
        } else {
            // Patch 680: a coach's own side changes its bowler to his level (urgency is the pressing half of the same number).
            MatchStateMachine.changeBowler(rotated, com.cricketsim.logic.CoachTactics.bowlingBiasFor(rotated, AiSituation.bowlingBias(rotated)), rng)
        }
        // A drinks break comes after the rain check, and never during a rain delay.
        return DrinksBreak.startIfDue(maybeInterruptForRain(withBowlerHandled, stadium, rng))
    }

    /**
     * Rolls once for rain. `shouldTriggerRainInterruption` itself rules
     * out Tests, the first over, the last two overs, and a second
     * interruption in the same match.
     */
    private fun maybeInterruptForRain(state: MatchState, stadium: Stadium, rng: Random = Random.Default): MatchState {
        if (state.rules?.rainEnabled == false || state.noRain) return state
        // A Test or first-class match has its own kind of rain: overs lost on the match clock, no DLS (TestMatch.rainStoppage).
        if (state.test != null) return com.cricketsim.logic.TestMatch.rainStoppage(state, stadium, rng) ?: state
        val triggers = WeatherSystem.shouldTriggerRainInterruption(
            stadium, state.format, state.score.overs, state.oversLimit, state.rainInterruptionUsed, rng
        )
        if (!triggers) return state

        val oversRemaining = state.oversLimit - state.score.overs
        val interruption = RainInterruption(
            originalOversAllocated = state.oversLimit,
            oversBowledAtInterruption = state.score.overs,
            wicketsLostAtInterruption = state.score.wickets,
            oversLost = WeatherSystem.pickOversLost(oversRemaining, state.format, rng)
        )
        return MatchStateMachine.applyRainInterruption(state, interruption)
    }

    /**
     * Simulates exactly one delivery (legal or not) and applies it to
     * the match state.
     *
     * `presetBowlingDecision`: a delivery the caller has already
     * resolved — either the user's own via PitchingScreen, or the AI's
     * from `prepareAiDelivery` when the user is batting and has already
     * been shown it (in which case the AI's field for it is already in
     * `state`). Null (the default) generates an AI decision here, with
     * the field as it stands.
     *
     * `presetBattingDecision`: the user's own batting decision from
     * BattingScreen. Null (the default) generates an AI decision here,
     * shaped by the batting side's situational bias.
     *
     * `outcomeOverride`: an already-decided ball outcome to apply INSTEAD
     * of simulating one. Used only by `overturnDismissal`, to replay a
     * ball as a not-out after a successful review; leave it null for a
     * normal ball.
     */
    fun simulateOneBall(
        state: MatchState,
        stadium: Stadium,
        difficulty: Difficulty,
        presetBowlingDecision: ResolvedBowlingDecision? = null,
        presetBattingDecision: BattingDecision? = null,
        outcomeOverride: BallOutcome? = null,
        // Patch 275: the striker's own level applies to this ball (see MatchEngine.simulateBall). Only the online match sets this.
        difficultyAppliesToBatter: Boolean = false,
        // Patch 319: the draws inside the ball come from the caller's generator, so a whole match can be replayed from
        // one seed. Every existing caller behaves exactly as before, because the default is the shared generator.
        rng: Random = Random.Default,
    ): BallResult {
        val striker = state.currentBatsmen.first

        // Patch 590: the person's own delivery is tired here, once, on its way into the engine. The computer's arrive
        // already tired, marked, so this leaves them exactly as they were.
        val bowlingDecision = BowlingSystem.tire(
            presetBowlingDecision ?: generateBowlingDecision(state, rng),
            StaminaSystem.bowlerStamina(state)
        )
        val battingDecision = presetBattingDecision ?: BattingSystem.generateAiBattingDecision(
            batsman = striker,
            actualLength = bowlingDecision.actualLength,
            bowlingStyle = bowlingDecision.bowlingStyle,
            bowlingQualityTier = bowlingDecision.qualityTier,
            // Patch 680: in a coach's match his side bats to his level (the striker's own, if he set one for that man).
            situationalAggressionBias = com.cricketsim.logic.CoachTactics.battingBiasFor(state, AiSituation.battingBias(state, AiSituation.recentOverRuns(state))),
            bowlingLine = bowlingDecision.line,
            allowLeave = state.format == com.cricketsim.logic.MatchFormat.TEST,
            // Patch 561: the batter sees the field he is batting against.
            fieldPlacements = state.fieldPlacements,
            // Patch 562: and if he is the tailender with a set partner, he farms the strike.
            farming = AiSituation.farming(state),
            // Patch 568: what this man has left, read off the innings he is batting in.
            stamina = StaminaSystem.batterStamina(state),
            rng = rng
        )

        val isPowerplay = FieldingSystem.isRestrictedBall(state, state.score.overs * 6 + state.score.balls)
        val illegalField = !FieldingSystem.isFieldLegal(state.fieldPlacements, isPowerplay)

        val isSecondInningsUnderLights = state.currentInnings == 2 && state.weather.isDayNight
        val stadiumEffects = WeatherSystem.getStadiumMatchEffects(stadium, isSecondInningsUnderLights)

        val outcome = outcomeOverride ?: MatchEngine.simulateBall(
            matchState = state,
            difficulty = difficulty,
            pitchType = state.pitchType,
            bowlingDecision = bowlingDecision,
            battingDecision = battingDecision,
            illegalField = illegalField,
            stadiumEffects = stadiumEffects,
            difficultyAppliesToBatter = difficultyAppliesToBatter,
            rng = rng
        )

        var newState = MatchStateMachine.applyBallOutcome(state, outcome)
        val isLegal = !outcome.isWide && !outcome.isNoBall
        val overJustCompleted = isLegal && newState.score.balls == 0 && newState.score.overs > state.score.overs
        var overEndDeferred = false

        if (outcome.isWicket) {
            val dismissalType = outcome.dismissalType ?: DismissalType.BOWLED
            // A run out can take either batter; every other dismissal is the striker's. Inside this
            // block "striker" means whoever was actually dismissed, so everything below follows them.
            val outBatter = listOf(state.currentBatsmen.first, state.currentBatsmen.second)
                .firstOrNull { it.id == outcome.outBatsmanId } ?: state.currentBatsmen.first
            val striker = outBatter
            newState = MatchStateMachine.recordWicketFall(
                newState, striker.id, dismissalType,
                // Patch 206: a run out names the fielder the ball recorded, and only falls back to another fielder when the ball recorded none (the bowler is the last resort,
                // inside recordWicketFall). A stumping names the keeper through caughtByName, because the bowler is still the man credited with the wicket.
                if (dismissalType == DismissalType.RUN_OUT) {
                    outcome.fielderName ?: newState.bowlingTeam.players.filter { it.id != outcome.bowlerId }.randomOrNull()?.name
                } else {
                    null
                },
                caughtByName = if (dismissalType == DismissalType.CAUGHT || dismissalType == DismissalType.STUMPED) outcome.fielderName else null,
                caughtAtText = if (dismissalType == DismissalType.CAUGHT) outcome.fielderPosition else null
            )
            if (dismissalType == DismissalType.RUN_OUT && outcome.runs % 2 == 1) {
                // They had crossed before the wicket went down, so the ends have changed.
                newState = MatchStateMachine.rotateStrike(newState)
            }

            // If the innings ends on this exact ball, nobody needs to be sent in.
            if (!isInningsOver(newState)) {
                // Patch 430: one question, answered by the state: does this side have a person making the choices? An online match between two people has no
                // user team, so this used to be false and the engine picked his next batsman for him. Patch 426 made that right with a parameter; this is the
                // same behaviour with the parameter gone.
                if (newState.choosesFor(newState.battingTeam.id)) {
                    // The user picks their own next batsman (in career mode the game does).
                    val outStats = newState.currentInningsData.batsmanStats.firstOrNull { it.playerId == striker.id }
                    newState = newState.copy(
                        pendingDismissal = PendingDismissal(
                            playerId = striker.id,
                            playerName = striker.name,
                            runs = outStats?.runs ?: 0,
                            ballsFaced = outStats?.ballsFaced ?: 0,
                            dismissalType = dismissalType,
                            dismissedBy = if (dismissalType == DismissalType.RUN_OUT) {
                                outcome.fielderName ?: newState.currentBowler.name
                            } else {
                                newState.currentBowler.name
                            },
                            caughtBy = if (dismissalType == DismissalType.CAUGHT) outcome.fielderName else null,
                            caughtAt = if (dismissalType == DismissalType.CAUGHT) outcome.fielderPosition else null
                        )
                    )
                    if (overJustCompleted) {
                        // Who is on strike for the new over depends on who
                        // comes in, so the end-of-over waits for the pick.
                        overEndDeferred = true
                        newState = newState.copy(deferredOverEnd = true)
                    }
                } else {
                    // The AI picks by the situation AFTER the wicket: the best
                    // available batsman under real pressure, else squad order.
                    val pickBias = AiSituation.battingBias(newState, AiSituation.recentOverRuns(newState))
                    val nextBatsman = AiSituation.selectNextBatsman(MatchStateMachine.getAvailableBatsmen(newState), pickBias)
                    if (nextBatsman != null) {
                        newState = MatchStateMachine.bringInNewBatsman(newState, striker.id, nextBatsman)
                    }
                }
            }
        } else if (changesEnds(outcome)) {
            // Patch 670: the ends change on the runs the batsmen RAN, and a wide's penalty is not one of them. Before this,
            // a wide never changed the ends at all, so a wide they ran one off (two to the score) left the man who had just
            // run at the striker's end and the other man facing the re-bowl.
            newState = MatchStateMachine.rotateStrike(newState)
        }

        if (overJustCompleted && !overEndDeferred) {
            newState = endOfOver(newState, stadium, rng)
        }

        return BallResult(newState, outcome, battingDecision, bowlingDecision)
    }

    /**
     * Patch 670: the runs the BATSMEN RAN on this ball, which is what changes the ends.
     *
     * A wide's penalty is not a run they ran. The engine puts everything a wide is worth into extraRuns (MatchEngine: one is
     * the keeper taking it, two or three is it getting past him and being run down, five is the boundary - the penalty and
     * four), so a wide of one is no run run and the ends stay, a wide of two is one run run and they change, a wide of three
     * is two run and they stay, and a wide of five is the boundary: four runs awarded rather than run, so the batsmen come
     * back to the ends they were on. Every other ball is the runs off the bat plus the byes and leg byes, as it always was.
     */
    fun runsRun(outcome: BallOutcome): Int =
        if (outcome.isWide) {
            (outcome.extraRuns - 1).coerceAtLeast(0) + outcome.runs + outcome.byes + outcome.legByes
        } else {
            outcome.runs + outcome.byes + outcome.legByes
        }

    /** Patch 670: do the batsmen end this ball at the other ends? Odd runs run, and only those. */
    fun changesEnds(outcome: BallOutcome): Boolean = runsRun(outcome) % 2 == 1

    /**
     * Replays a ball whose dismissal was OVERTURNED on review, as a
     * not-out, from the state BEFORE that ball. `original` is the result
     * that was held back while the review played: its outcome, with the
     * wicket taken off, is what gets applied, and its own delivery and
     * batting decision are passed back in so the replay is the same ball,
     * not a fresh roll.
     *
     * The ball still counts (as it does in real cricket: a reviewed-not-out
     * ball is a delivery faced), the batter stays, and any runs stay too —
     * which only matters once run outs can be reviewed, since an LBW
     * carries none. Runs, a strike change, the end of an over and the rain
     * roll are all handled by simulateOneBall exactly as for any other
     * not-out ball.
     *
     * `commentary` replaces the dismissal's commentary line, which
     * described the wicket.
     */
    fun overturnDismissal(
        before: MatchState,
        original: BallResult,
        stadium: Stadium,
        difficulty: Difficulty,
        commentary: String,
        // Patch 173: the review found a no ball: the same ball is replayed as a no ball (one run, not a legal ball, a free hit follows) with no wicket.
        noBall: Boolean = false
    ): BallResult {
        // An overturned run out gets back the run that was taken off when he was given out.
        val lost = original.outcome
        val restoredRuns = (if (lost.dismissalType == DismissalType.RUN_OUT) lost.runs + 1 else lost.runs) + lost.lostRuns
        val notOut = lost.copy(
            isWicket = false, dismissalType = null, commentary = commentary,
            runs = restoredRuns, outBatsmanId = null, fielderName = null,
            // The runs and leg byes an umpire's wrong "out" took away (forceLbw) come back with the overturned decision (patch 164).
            byes = lost.byes + lost.lostByes, legByes = lost.legByes + lost.lostLegByes,
            extraRuns = lost.extraRuns + lost.lostByes + lost.lostLegByes,
            lostRuns = 0, lostByes = 0, lostLegByes = 0
        )
        return simulateOneBall(
            state = before,
            stadium = stadium,
            difficulty = difficulty,
            presetBowlingDecision = original.bowlingDecision,
            presetBattingDecision = original.battingDecision,
            outcomeOverride = if (noBall) notOut.copy(isNoBall = true, extraRuns = notOut.extraRuns + 1, padHit = false) else notOut
        )
    }

    /**
     * The opposite of [overturnDismissal] (patch 142): the umpire gave OUT a pad hit that the game had as not out. The same ball is replayed as an LBW wicket
     * (any runs or leg byes it had are lost with it), so the wicket, the new batter and the over all follow as for any other dismissal.
     */
    fun forceLbw(
        before: MatchState,
        original: BallResult,
        stadium: Stadium,
        difficulty: Difficulty,
        batterName: String
    ): BallResult {
        val o = original.outcome
        val out = o.copy(
            isWicket = true, dismissalType = DismissalType.LBW, runs = 0,
            extraRuns = (o.extraRuns - o.byes - o.legByes).coerceAtLeast(0), byes = 0, legByes = 0,
            lostRuns = o.runs, lostByes = o.byes, lostLegByes = o.legByes,
            outBatsmanId = null, fielderName = null,
            commentary = "OUT! The umpire raises the finger: $batterName is given out LBW."
        )
        return simulateOneBall(
            state = before,
            stadium = stadium,
            difficulty = difficulty,
            presetBowlingDecision = original.bowlingDecision,
            presetBattingDecision = original.battingDecision,
            outcomeOverride = out
        )
    }

    /** True once the current innings should end: all out, or the overs limit is used up. */
    fun isInningsOver(state: MatchState): Boolean {
        // All out = every batter but one is out: 10 for a full XI, 2 for a Super Over's three batters.
        if (state.score.wickets >= state.battingTeam.players.size - 1) return true
        return state.score.overs >= state.oversLimit && state.score.balls == 0
    }

    /** True once the second innings has reached (or passed) the target — the chase is won. */
    fun isTargetReached(state: MatchState): Boolean {
        val target = state.target ?: return false
        return state.currentInnings == (if (state.test != null) com.cricketsim.logic.TestMatch.inningsCount(state) else 2) && state.score.runs >= target
    }

    /**
     * Marks the match completed and records who won, as the web does
     * (matchStatus = completed, winnerId). The winner is the chasing
     * side if the target was reached, nobody on a tie, otherwise the
     * side that was bowling.
     */
    fun finishMatch(state: MatchState): MatchState {
        com.cricketsim.logic.TestMatch.finish(state)?.let { return it }
        val target = state.target
        val winnerId = when {
            isTargetReached(state) -> state.battingTeam.id
            target != null && state.score.runs == target - 1 -> null
            else -> state.bowlingTeam.id
        }
        return state.copy(matchStatus = MatchStatus.COMPLETED, winnerId = winnerId)
    }

    /** A short plain-text result summary once the match is over. Null while the match is still in progress. */
    fun matchResultText(state: MatchState): String? {
        // Patch 593: a match the rain took below the overs a result needs says so, and says it before anything else.
        if (state.abandoned) return "No result. Rain left too few overs for a result."
        if (state.test != null) return com.cricketsim.logic.TestMatch.resultText(state)
        if (state.currentInnings != 2) return null
        if (!isTargetReached(state) && !isInningsOver(state)) return null

        val target = state.target ?: return null

        if (isTargetReached(state)) {
            val wicketsInHand = (state.battingTeam.players.size - 1) - state.score.wickets
            val plural = if (wicketsInHand == 1) "" else "s"
            return "${state.battingTeam.name} won by $wicketsInHand wicket$plural."
        }

        val runsShort = (target - 1) - state.score.runs
        return when {
            runsShort == 0 -> "Match tied."
            runsShort > 0 -> {
                val plural = if (runsShort == 1) "" else "s"
                "${state.bowlingTeam.name} won by $runsShort run$plural."
            }
            else -> null // Shouldn't happen: target already reached is handled above.
        }
    }
}
