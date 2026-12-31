package com.cricketsim.ui.match

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import com.cricketsim.ui.accessibility.QuickAction
import com.cricketsim.ui.accessibility.quickActions
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.cricketsim.ui.accessibility.Button
import com.cricketsim.ui.coach.CoachMatchPanel
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.cricketsim.ui.theme.Space
import com.cricketsim.audio.GameSettings
import com.cricketsim.audio.GameServices
import com.cricketsim.audio.LocalGameServices
import com.cricketsim.audio.MatchAudioDirector
import com.cricketsim.logic.BattingDecision
import com.cricketsim.logic.DismissalType
import com.cricketsim.logic.DrsCase
import com.cricketsim.logic.DrsSystem
import com.cricketsim.logic.DrinksBreak
import com.cricketsim.logic.PowerSurge
import com.cricketsim.logic.SuperOver
import com.cricketsim.logic.SurgeState
import com.cricketsim.logic.DrsVerdict
import com.cricketsim.logic.FieldingSystem
import com.cricketsim.logic.FootworkType
import com.cricketsim.logic.ImpactPlayer
import com.cricketsim.logic.ImpactSetup
import com.cricketsim.logic.ImpactState
import com.cricketsim.logic.MatchFormat
import com.cricketsim.logic.MatchRules
import com.cricketsim.logic.TestMatch
import com.cricketsim.logic.MatchState
import com.cricketsim.logic.MatchStateMachine
import com.cricketsim.logic.StaminaSystem
import com.cricketsim.logic.MatchStatus
import com.cricketsim.logic.userSelects
import com.cricketsim.logic.ResolvedBowlingDecision
import com.cricketsim.logic.Stadium
import com.cricketsim.logic.Team
import com.cricketsim.logic.TossResult
import com.cricketsim.logic.WeatherSystem
import com.cricketsim.persistence.MatchSaveStore
import com.cricketsim.persistence.MatchSnapshot
import com.cricketsim.ui.settings.SettingsScreen

/**
 * ⚠️ FIRST SLICE of the match screen — NOT the real design. This screen
 * routes to the three working gesture surfaces: PitchingScreen when the
 * user's own team is bowling, BattingScreen when it is batting, and
 * FieldingScreen from a Set field button (editable while the user is
 * bowling) or a Hear the field button (read-only while the user is
 * batting). It also owns everything around them: the scorecard, the
 * three selection screens (openers, next batsman, next bowler), the
 * "play has stopped" screens (rain delay, innings break, match result,
 * leave confirmation — see MatchFlowScreens.kt), a settings overlay, all of
 * the match's SOUND (through MatchAudioDirector — the crowd bed, the ball
 * and outcome effects, the AI voice commentary, rain), and the
 * AUTOSAVE that lets the match be resumed. It is still
 * MatchSimulation.kt's temporary path underneath: everything the
 * opposing side does is AI-driven.
 *
 * SAVING AND RESUMING. The whole match — MatchState plus what this screen
 * keeps (stadium, toss, recent commentary, whether the innings break is
 * still to be shown) — is written as a MatchSnapshot after every change,
 * off the main thread, and deleted when the match ends. `resume` puts a
 * saved one back: it just seeds the state this screen would otherwise
 * create fresh, so everything downstream (pending picks, a rain delay, the
 * field, the innings break) comes back for free. Two rules keep it from
 * ever doing damage:
 *  - A NEW match does not save until its first ball has been bowled (or
 *    it has reached the second innings), so opening a new match by
 *    mistake cannot overwrite a saved one.
 *  - Which sub-screen was open (a delivery in progress, the field screen)
 *    is not saved: a resumed match opens on its ordinary screen, at the
 *    state after the last completed action.
 *
 * WHICH SCREEN WINS when several apply, in order:
 *   0. the leave-match confirmation,
 *   1. the settings overlay (opened from the ordinary screen; it is an
 *      overlay, not a route, because leaving this composable would take
 *      the live match with it),
 *   2. the scorecard (only ever opened from a screen that can go back
 *      to where it came from),
 *   2b. a Decision Review in progress (a reviewable dismissal held back
 *      from the match until the review settles it — see below),
 *   3. the match result,
 *   4. a rain delay,
 *   5. the innings break,
 *   6. a pick the user's own side owes (openers, next batsman, bowler),
 *   7. the gesture surfaces and the field screen,
 *   8. the ordinary match screen.
 * Rain outranks a pending pick because play has stopped; the pick simply
 * appears the moment play resumes.
 *
 * Reading order on the ordinary screen (tuned against real on-device
 * TalkBack testing, which is why this no longer matches the web's own
 * order): heading, then Leave match, Settings and Scorecard — the three
 * navigation actions — reachable immediately without swiping through the
 * live match state first. Then, while BOWLING: Set field (a pre-delivery
 * decision, so it comes before the delivery itself), the striker/
 * non-striker/bowler lines, then Bowl. While BATTING: Face next ball
 * (also where footwork is chosen — see FaceNextBallControl below), the
 * same three player lines, then Hear the field (read-only field info —
 * secondary to the actual action). Everything else — status messages,
 * the last ball, the score, the chase figures, the run rates, the win
 * probability and the earlier-innings list — comes after that primary
 * action button. The whole screen scrolls (a plain scrolling Column) so
 * nothing can be pushed off a small screen.
 *
 * SYSTEM BACK BUTTON. Every sub-view below (a gesture surface, the field
 * screen, the scorecard, the settings overlay, the leave confirmation)
 * carries its own BackHandler that does exactly what that sub-view's own
 * on-screen back affordance already does — so system back is never a
 * different behavior from the button, and it can never fall through to
 * the default "close the app" behavior. On the ordinary match screen
 * itself, with no sub-view open, back opens the leave confirmation, same
 * as tapping the Leave match button — a live match is never discarded by
 * an unconfirmed back press, even though it would be safe to (it's
 * autosaved) — for the same reason the button itself asks first. Note
 * that BattingScreen itself no longer takes an onBack — see
 * FaceNextBallControl's doc comment for why leaving a ball in progress
 * is entirely this screen's own job now, via the BackHandler wrapping
 * showBattingScreen below, same as every other sub-view.
 *
 * `onBack` leaves the match (MainActivity sends you to the first screen,
 * where the autosave is offered as Resume) and is only reachable through
 * the leave confirmation; `onMatchFinished` is the finished match's Return
 * to home.
 *
 * DECISION REVIEWS (DRS — see DrsSystem.kt and DRS_NOTES.md). A ball is
 * always SIMULATED first, wicket and all, but when its dismissal is
 * reviewable and the batting side has a review left, advanceOneBall
 * holds the result in `pendingReview` instead of applying it, and
 * DrsReviewScreen plays the review. When it finishes, the held ball is
 * committed one of three ways: as simulated (no review asked for, or the
 * decision stood), with `drsReviewsUsed` raised by one (it stood
 * outright: the review is lost), or REPLAYED from the state before the
 * ball as a not-out (overturned; MatchSimulation.overturnDismissal).
 * Holding the ball back, rather than applying it and undoing it, is what
 * keeps an overturn from having to unpick a wicket, a replacement
 * batsman and an over change. Nothing about a review in progress is
 * saved: a resumed match replays the ball from before it.
 *
 * BOWLING SETUP MEMORY. `bowlingSetupMemory` remembers the last
 * PitchingScreen setup (angle/line/variation/speed) actually bowled with
 * — see PitchingScreen.kt's own "WHY THE BOWLING SETUP CARRIES BETWEEN
 * BALLS" doc comment for the full reasoning. It's cleared the moment
 * matchState.score.overs changes, so it only ever carries across balls
 * WITHIN the same over, never into the next one.
 *
 * SWING NOTE. When the user bats, BattingScreen hands back an early/late
 * note for their swing ("You swung early.") along with the ball. It is
 * kept in `pendingSwingNote` until the ball is committed — which can be
 * later than the swing if the ball is held for a Decision Review — and
 * then folded into the last-ball summary by commitBall. There is no
 * separate result screen after the swing any more.
 *
 * A future session builds the real match screen. See UI_NOTES.md's "Not
 * started" section for the full list — treat this file as scaffolding
 * to build on top of, not a screen to extend piecemeal into the real
 * thing.
 */
@Composable
fun MatchScreen(
    format: MatchFormat,
    stadium: Stadium,
    userTeam: Team,
    opponentTeam: Team,
    toss: TossResult,
    onBack: () -> Unit,
    onMatchFinished: () -> Unit,
    resume: MatchSnapshot? = null,
    // A tournament match turns the normal autosave off (it must not touch the Resume match slot).
    autosave: Boolean = true,
    // Called once with the finished match (after any Super Over); the tournament records the result.
    onMatchComplete: ((MatchState) -> Unit)? = null,
    // Where this match saves itself; null means the normal Resume match slot. The tournament passes its own.
    saveStore: MatchSaveStore? = null,
    /** The IPL's Impact Player rule: each side's five named substitutes. Null = no Impact Players in this match. */
    impact: ImpactSetup? = null,
    /** The Big Bash League's Power Surge is part of this match. */
    powerSurge: Boolean = false,
    /** A custom tournament's rules (overs, restriction, DRS, rain); null = the format's own. */
    rules: MatchRules? = null,
    /** The tournament (and stage) this match belongs to: shown on the match screens and in the shared scorecard. Null = a normal match. */
    tournamentName: String? = null,
    /** Career mode: the player who takes over only his own batting and bowling (everything else is played for him). Null = the user plays the whole team. */
    careerPlayerId: String? = null,
    /** Career mode: the player is the captain, so he also makes the team decisions (XI, toss, bowlers, field, batting order). */
    careerCaptain: Boolean = false,
    /**
     * Patch 678: a coach's match (Coach mode). The user is the coach: the match plays every ball itself, the batting and bowling gesture
     * screens never open, and the ordinary screen is replaced by the coach's panel with its own pace controls. Defaulted false, so every
     * other match is untouched.
     */
    coachMode: Boolean = false,
    /** School cricket on a new career: no pace ball faster than this (km/h), for the user's bowling and the computer's. Null = no limit. */
    maxPaceKmh: Int? = null,
    /** The match referee (a career match always passes the same one for the same fixture); null = one is picked at random. Shown on Match info. */
    referee: String? = null,
    /**
     * Patch 698: the weather this match is played in, when it has already been rolled for the fixture (Coach mode rolls it when the fixture is
     * made, so the card and the match are the same weather). Null means it is rolled now, exactly as every other match does it.
     */
    weatherOverride: com.cricketsim.logic.WeatherSnapshot? = null
) {
    // Set for this match and cleared when the screen goes (BowlingSystem.paceCapKmh).
    remember(maxPaceKmh) { com.cricketsim.logic.BowlingSystem.paceCapKmh = maxPaceKmh }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { com.cricketsim.logic.BowlingSystem.paceCapKmh = null } }
    val services = LocalGameServices.current
    val matchContext = LocalContext.current
    val settings = services?.settings ?: GameSettings()
    val director = remember(services) { services?.let { MatchAudioDirector(it) } }

    // A resumed match marks itself while its screen is open. If the game crashes while it is open, the next start discards that saved match instead of resuming it again and crashing again (CrashGuard).
    if (resume != null) {
        val markStore = saveStore ?: services?.saves
        DisposableEffect(markStore) {
            markStore?.markResume()
            onDispose { markStore?.clearResumeMarker() }
        }
    }

    var matchState by remember {
        mutableStateOf(
            (resume?.state ?: MatchStateMachine.createNewMatch(
                format = format,
                pitchType = stadium.pitchType,
                userTeam = userTeam,
                opponentTeam = opponentTeam,
                tossWinnerId = toss.winnerId,
                tossDecision = toss.decision,
                stadiumId = stadium.id,
                // The weather the pitch report before the toss spoke about (a new roll if there was no report), or the weather the fixture
                // already carries (patch 698: a coach's fixture is rolled when the season is made).
                weather = weatherOverride ?: com.cricketsim.logic.MatchWeatherCache.take(stadium),
                impact = impact?.let { ImpactState(userSubs = it.userSubs, opponentSubs = it.opponentSubs, overseasIds = it.overseasIds) },
                rules = rules,
                userSelects = com.cricketsim.logic.userSelectsFor(careerPlayerId, careerCaptain)
            )).let { if (powerSurge && it.surge == null) it.copy(surge = SurgeState()) else it }
                .let { if (!tournamentName.isNullOrBlank() && it.tournamentName == null) it.copy(tournamentName = tournamentName) else it }
                .let { if (coachMode && !it.coachMode) it.copy(coachMode = true) else it }
                // Every match has a match referee (a match saved before referees existed gets one now).
                .let { if (it.referee == null) it.copy(referee = referee ?: com.cricketsim.logic.MatchReferees.pick()) else it }.let { com.cricketsim.logic.CareerMatchInjuryCache.applyTo(it) }
                .let { s ->
                    if (careerPlayerId == null || s.careerPlayerId != null) {
                        s
                    } else {
                        // Career mode: the captain picks the openers, the bowlers and the field; the player only takes his own batting and bowling,
                        // unless he IS the captain, who makes those decisions himself.
                        // Patch 496: the flags are no longer cleared here. createNewMatch asks the same question with the same rule, so a non-captain's
                        // match arrives with them already off and nothing has to be put right behind the engine's back.
                        val c = s.copy(careerPlayerId = careerPlayerId, careerCaptain = careerCaptain)
                        if (!careerCaptain && c.bowlingTeam.id == c.userTeam.id) {
                            MatchStateMachine.setFieldPlacements(
                                c,
                                FieldingSystem.generateAiFieldPlacements(
                                    FieldingSystem.getFieldingPlayers(c.bowlingTeam, c.currentBowler.id),
                                    FieldingSystem.isRestrictedBall(c, 0)
                                )
                            )
                        } else c
                    }
                }
                .also { FieldingSystem.applyRules(it.rules) }
        )
    }
    // Patch 627: twelve entries, not six. The log carries the over and the milestones as well as the balls now (patch 626), and six
    // lines of it was three or four balls of history. Twelve is an innings read back, a whole over and the balls either side of it.
    var recentCommentary by remember { mutableStateOf<List<String>>(resume?.recentCommentary ?: emptyList()) }
    // Patch 622: the retired-hurt clip names nobody, and he is listening rather than watching, so the moment it says
    // "retired hurt" he has no idea which of his eleven went. The sentence is the one his card carries, so what he hears and
    // what he can read afterwards are the same thing, said once. It is seeded with whoever is already off, so a resumed
    // match - or a match restored mid-innings with a man already retired hurt - does not say it again on the first ball
    // after the load.
    val retiredHurtIds = matchState.currentInningsData.batsmanStats.filter { it.dismissalType == DismissalType.RETIRED_HURT }.map { it.playerId }
    var retiredHurtSaid by remember { mutableStateOf(retiredHurtIds.toSet()) }
    LaunchedEffect(retiredHurtIds) {
        val fresh = retiredHurtIds.filter { it !in retiredHurtSaid }
        if (fresh.isEmpty()) return@LaunchedEffect
        retiredHurtSaid = retiredHurtSaid + fresh
        val line = ScorecardLines.retiredHurtLine(matchState, fresh.first()) ?: return@LaunchedEffect
        val d = director
        if (d != null) d.speakWhenQuiet(line) { services?.announceSpoken(it) } else services?.announceSpoken(line)
    }
    var matchOver by remember { mutableStateOf(false) }
    var resultText by remember { mutableStateOf<String?>(null) }
    var showPitchingScreen by remember { mutableStateOf(false) }
    var showBattingScreen by remember { mutableStateOf(false) }
    // Set the instant "Face next ball" is tapped/held — see
    // FaceNextBallControl. Read once, when BattingScreen mounts.
    var pendingFootwork by remember { mutableStateOf(FootworkType.FRONT_FOOT) }
    // The "Change bowler" window, offered only before the first ball of an over is bowled.
    var showChangeBowler by remember { mutableStateOf(false) }
    // The early/late note on the user's own swing, waiting to be folded
    // into the last-ball summary when the ball is committed — see the
    // class doc comment's "SWING NOTE". Null when there is nothing to add.
    var pendingSwingNote by remember { mutableStateOf<String?>(null) }
    // A reviewable dismissal that has been simulated but NOT yet applied to
    // the match, while the Decision Review System decides what happens to
    // it — see the class doc comment's "DECISION REVIEWS". Deliberately not
    // saved: a resumed match replays the ball from the state before it.
    var pendingReview by remember { mutableStateOf<PendingReview?>(null) }
    var showFieldScreen by remember { mutableStateOf(false) }
    var showScorecard by remember { mutableStateOf(false) }
    var showMatchInfo by remember { mutableStateOf(false) }
    // Patch 463: the visual match view (MatchViewScreen.kt). Its own page, opened from the match screen's own button, so the batting
    // screen keeps every swipe and every focus stop it had.
    var showMatchView by remember { mutableStateOf(false) }
    var confirmingDeclare by remember { mutableStateOf(false) }
    var showInningsBreak by remember { mutableStateOf(resume?.showInningsBreak ?: false) }
    var showSettings by remember { mutableStateOf(false) }
    var confirmingLeave by remember { mutableStateOf(false) }
    // The final ball of the first innings, kept for the innings-break
    // screen because the commentary list is cleared for the new innings.
    var breakLastBall by remember { mutableStateOf(resume?.breakLastBall ?: "") }
    // Outcome of the last Set field, announced on this screen (the
    // fielding screen is gone by then). Cleared as soon as a ball is played.
    var fieldMessage by remember { mutableStateOf("") }
    // "Play resumes." / the revised target, announced after a rain delay.
    var playNotice by remember { mutableStateOf("") }
    // See the class doc comment's "BOWLING SETUP MEMORY".
    var bowlingSetupMemory by remember { mutableStateOf<BowlingSetupMemory?>(null) }

    // --- The IPL's Impact Player rule (logic/ImpactPlayer.kt) ---
    // An LBW waiting for the appeal and the umpire's decision (AppealScreens.kt).
    var pendingAppeal by remember { mutableStateOf<PendingAppeal?>(null) }
    // The fielding side's review of a not out decision, and the umpire's decision to show on the last-ball summary (patch 142).
    var pendingFieldReview by remember { mutableStateOf<PendingFieldReview?>(null) }
    var ballNote by remember { mutableStateOf("") }
    // A catch on its way to one of the user's fielders, waiting for his swipe (ManualFieldingScreens.kt, manual fielding).
    var pendingCatch by remember { mutableStateOf<PendingCatch?>(null) }
    // A ball the user is batting that is worth runs, waiting for his decision to run or stay (RunScreens.kt, running between the wickets).
    var pendingRun by remember { mutableStateOf<PendingRun?>(null) }
    // Milestones waiting to be shown (a 50, a hat-trick...), one pop-up at a time, each ended by OK (MilestoneScreens.kt).
    var milestoneQueue by remember { mutableStateOf<List<com.cricketsim.logic.Milestones.Milestone>>(emptyList()) }
    // Career mode (patch 511): the opposition's sledge he is answering right now, or null when nobody is talking to him (logic/CareerSledge.kt).
    var sledgeNow by remember { mutableStateOf<com.cricketsim.logic.CareerSledge.Sledge?>(null) }
    // Full statistics (patch 141): when the match is over it is added to Home > Full statistics (a Career match or a simulated one is left out there; a match is added once).
    val statsContext = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(matchOver) {
        if (matchOver) com.cricketsim.persistence.GameStatsStore(statsContext).record(matchState)
    }
    // The Simulate page (Match info > Simulate match) is open.
    var showSimulate by remember { mutableStateOf(false) }
    // Career mode: "Skip to my turn" is on (the game plays the balls that are not the player's by itself). It is declared here, before the ball logic that reads it.
    var skipping by remember { mutableStateOf(false) }
    // Patch 678: "Next over" plays to the end of the over and then stops, so the coach hears one over at a time.
    var stopAtOverEnd by remember { mutableStateOf(false) }
    var showImpactUse by remember { mutableStateOf(false) }
    // The computer's Power Surge (or one that started by itself), shown as a pop-up until the user continues.
    var surgeNotice by remember { mutableStateOf<String?>(null) }
    // The wicket (innings x 100 + wickets) for which the user said "not now", so he is asked once per wicket.
    var impactPromptSkippedAt by remember { mutableStateOf(-1) }
    // The computer side looks at every moment the rule allows. A short pause first, so the ball's own announcement is said first.
    LaunchedEffect(matchState.score, matchState.currentInnings, matchState.pendingDismissal, matchState.needsBowlerSelection, matchState.needsOpenerSelection) {
        if (matchOver || matchState.impact == null) return@LaunchedEffect
        kotlinx.coroutines.delay(1200)
        val now = matchState
        val aiId = now.opponentTeam.id
        val choice = ImpactPlayer.aiChoose(now, aiId) ?: return@LaunchedEffect
        val next = ImpactPlayer.apply(now, aiId, choice.first.id, choice.second.id) ?: return@LaunchedEffect
        val swap = next.impact?.swaps?.lastOrNull { it.teamId == aiId } ?: return@LaunchedEffect
        matchState = next
        val line = ImpactPlayer.announcement(swap)
        recentCommentary = (recentCommentary + line).takeLast(12)
        services?.announceSpoken(line)
    }

    // --- The Big Bash League's Power Surge (logic/PowerSurge.kt) ---
    // The computer batting side chooses its moment at the start of each over from the 11th; one nobody called starts by
    // itself at the 19th over. The user's own Power Surge is taken from Match info.
    LaunchedEffect(matchState.score, matchState.currentInnings, matchState.pendingDismissal, matchState.needsBowlerSelection, matchState.needsOpenerSelection, showPitchingScreen, showBattingScreen) {
        if (matchOver || matchState.surge == null || showPitchingScreen || showBattingScreen) return@LaunchedEffect
        kotlinx.coroutines.delay(500)
        val now = matchState
        val userBatting = now.battingTeam.id == now.userTeam.id
        val automatic = PowerSurge.mustTakeNow(now)
        if (!automatic && (userBatting || !PowerSurge.aiShouldTake(now))) return@LaunchedEffect
        val next = PowerSurge.take(now)
        matchState = next
        val line = PowerSurge.announcement(next, userBatting, automatic)
        recentCommentary = (recentCommentary + line).takeLast(12)
        services?.announceSpoken(line)
        // A pop-up the user must read when it is the computer's: it changes how he has to bowl.
        if (!userBatting || automatic) surgeNotice = line
    }

    // The crowd bed runs while the match is live and sound effects are on;
    // it stops when the match ends, sound is turned off, or this screen is
    // left (the director then also silences rain and commentary).
    DisposableEffect(director) {
        onDispose { director?.onMatchScreenLeft() }
    }
    LaunchedEffect(director, settings.soundEffects, matchOver) {
        if (director != null) {
            // Patch 660: a finished match no longer takes the ground away with it. The crowd carries on while he reads the result and the
            // scorecard, and leaves with the screen (the DisposableEffect above stops it, rain, commentary and the music). Sound effects
            // switched off still stop it at once, and a live match starts and keeps it exactly as before.
            when {
                !settings.soundEffects -> director.stopAmbience()
                matchOver -> Unit
                else -> director.startAmbience(matchState)
            }
        }
    }

    // A new over always starts with a fresh bowling plan — see the class
    // doc comment's "BOWLING SETUP MEMORY" and PitchingScreen.kt's "WHY
    // THE BOWLING SETUP CARRIES BETWEEN BALLS".
    LaunchedEffect(matchState.score.overs) {
        bowlingSetupMemory = null
    }

    // Autosave. Re-runs (cancelling any earlier run) whenever anything that
    // goes into a snapshot changes. A finished match deletes its save;
    // a brand-new one waits for its first ball so it cannot overwrite an
    // older saved match just by being opened.
    val saves = saveStore ?: services?.saves
    LaunchedEffect(saves, matchState, recentCommentary, showInningsBreak, breakLastBall, matchOver) {
        if (saves == null || !autosave) return@LaunchedEffect
        if (matchOver) {
            saves.clear()
        } else if (matchState.ballByBall.isNotEmpty() || matchState.currentInnings >= 2) {
            saves.save(
                MatchSnapshot(
                    version = MatchSaveStore.CURRENT_VERSION,
                    stadium = stadium,
                    toss = toss,
                    state = matchState,
                    recentCommentary = recentCommentary,
                    showInningsBreak = showInningsBreak,
                    breakLastBall = breakLastBall
                )
            )
        }
    }

    // Everything that happens once a ball's FINAL result is known: put it
    // in the match, record and announce it, and handle an innings or the
    // match ending. Split out of advanceOneBall so a ball held back for a
    // Decision Review can be committed later, either as it was simulated
    // or replayed as a not-out. `before` is the state the ball started from.
    // The match (or a Super Over) has ended: either it is level, so the next Super Over begins, or it is decided.
    fun concludeMatchOrSuperOver(rawState: MatchState) {
        // A five-day Test records its last innings first, so the result and the scorecards see all of them.
        val nextState = TestMatch.recordIfTest(rawState)
        if (SuperOver.isTieAtEnd(nextState)) {
            val started = SuperOver.begin(nextState)
            matchState = started
            recentCommentary = emptyList()
            director?.onSuperOverAnnounced()
            services?.announceSpoken(SuperOver.tieAnnouncement(started))
            return
        }
        val decided = SuperOver.finalise(nextState)
        if (decided != null) {
            matchState = decided
            resultText = SuperOver.resultText(decided)
        } else {
            matchState = MatchSimulation.finishMatch(nextState)
            resultText = MatchSimulation.matchResultText(nextState)
        }
        matchOver = true
        // Patch 460: the state goes with it, so the Player of the Match line plays behind the result. The award itself is read by the director, from the same
        // PlayerAwards the announcement below uses, so the voice and the spoken line can never name different men.
        director?.onMatchEnded(drawn = resultText?.startsWith("Match drawn") == true, state = matchState)
        // The result, then the Player of the Match, in one announcement so one cannot cut the other off.
        val award = com.cricketsim.logic.PlayerAwards.playerOfTheMatch(matchState)
        val spoken = listOfNotNull(
            resultText,
            award?.let { "Player of the match: ${it.name}, ${it.summary}." }
        ).joinToString(" ")
        if (spoken.isNotEmpty()) services?.announceSpoken(spoken)
        onMatchComplete?.invoke(matchState)
    }

    // ---- Five-day Test (logic/TestMatch.kt) ----

    // Next innings: new batting side, new target, and the innings-break pop-up.
    fun moveToNextTestInnings(recorded: MatchState, lastLine: String) {
        val switched = TestMatch.startNextInnings(recorded)
        matchState = switched
        recentCommentary = emptyList()
        breakLastBall = lastLine
        showInningsBreak = true
        director?.onInningsBreak(switched)
        director?.speakWhenQuiet(TestMatch.inningsBreakSpoken(switched)) { services?.announceSpoken(it) }
    }

    // An innings of a Test has ended (all out, a declaration, or the overs running out): a result, a draw, the follow-on question, or the next innings.
    fun finishTestInnings(ended: MatchState, declared: Boolean, lastLine: String) {
        val recorded = TestMatch.recordCurrent(ended, declared)
        if (TestMatch.outcome(recorded) != null || TestMatch.timeUp(recorded)) {
            concludeMatchOrSuperOver(recorded)
            return
        }
        breakLastBall = lastLine
        if (declared) director?.onTestDeclaration() else director?.onTestInningsEnded()
        if (TestMatch.followOnAvailable(recorded)) {
            if (TestMatch.followOnEnforcerId(recorded) == recorded.userTeam.id && recorded.userSelects) {
                matchState = recorded.copy(test = recorded.test?.copy(followOnPending = true))
                recentCommentary = emptyList()
                services?.announceSpoken(TestMatch.followOnSpoken(recorded))
                return
            }
            moveToNextTestInnings(TestMatch.setFollowOn(recorded, TestMatch.aiEnforcesFollowOn(recorded)), lastLine)
            return
        }
        moveToNextTestInnings(recorded, lastLine)
    }

    // SIMULATE (Match info > Simulate match, logic/MatchFastForward.kt): the computer plays both sides from here without the screens, for the overs (and balls) or the
    // sessions asked for. It stops early when the innings ends, a team declares, or the match is over, and what follows is exactly what follows a ball that ends them.
    fun runFastForward(request: com.cricketsim.logic.FastForwardRequest) {
        val result = com.cricketsim.logic.MatchFastForward.run(matchState, stadium, request)
        // A match the player handed to Simulate is not one he played: it is not counted in Full statistics (patch 141).
        val now = result.state.copy(userSimulated = true)
        val line = com.cricketsim.logic.MatchFastForward.summary(request, result)
        matchState = now
        recentCommentary = (recentCommentary + line).takeLast(12)
        services?.announceSpoken(line)
        when {
            MatchSimulation.isTargetReached(now) -> concludeMatchOrSuperOver(now)
            result.stop == "declared" -> finishTestInnings(now, declared = true, lastLine = line)
            now.test != null && (MatchSimulation.isInningsOver(now) || TestMatch.timeUp(now)) ->
                finishTestInnings(now, declared = false, lastLine = line)
            MatchSimulation.isInningsOver(now) -> {
                if (now.currentInnings == 1) {
                    breakLastBall = line
                    val switched = MatchStateMachine.switchInnings(now)
                    matchState = switched
                    recentCommentary = emptyList()
                    showInningsBreak = true
                    director?.onInningsBreak(switched)
                    val targetWord = if (switched.dlsRevised) "DLS-revised target" else "Target"
                    services?.announceSpoken("Innings break. $targetWord is ${switched.target}.")
                } else {
                    concludeMatchOrSuperOver(now)
                }
            }
            else -> Unit
        }
    }

    // Lunch, tea and stumps come by themselves when a session's 30 overs are done and nobody is being replaced.
    LaunchedEffect(matchState.score, matchState.currentInnings, matchState.pendingDismissal, matchState.drinksBreak, showInningsBreak, matchOver, matchState.test?.followOnPending) {
        if (matchOver || showInningsBreak || !TestMatch.breakDue(matchState)) return@LaunchedEffect
        val started = TestMatch.beginBreak(matchState)
        matchState = started
        director?.onTestBreakStarted(TestMatch.isStumps(started))
        director?.speakWhenQuiet(TestMatch.breakSpoken(started)) { services?.announceSpoken(it) }
    }

    // The computer declares at the start of an over when its lead is safe for the time left.
    LaunchedEffect(matchState.score.overs, matchState.currentInnings, matchState.test?.breakPhase, matchOver, showInningsBreak) {
        if (matchOver || showInningsBreak || matchState.test == null) return@LaunchedEffect
        kotlinx.coroutines.delay(700)
        val now = matchState
        if (!TestMatch.aiShouldDeclare(now)) return@LaunchedEffect
        val line = TestMatch.declarationLine(now)
        recentCommentary = (recentCommentary + line).takeLast(12)
        finishTestInnings(now, declared = true, lastLine = line)
    }

    // Play is about to resume after lunch, tea or stumps: the commentators welcome the new session or day, then the score is read out.
    LaunchedEffect(matchState.test?.breakPhase, matchState.test?.breaksDone) {
        val t = matchState.test ?: return@LaunchedEffect
        if (t.breakPhase != 2) return@LaunchedEffect
        director?.onTestPlayResumes(newDay = TestMatch.isStumps(matchState))
        director?.speakWhenQuiet(TestMatch.breakSpoken(matchState)) { services?.announceSpoken(it) }
    }

    // Rain has stopped play in a Test or first-class match: the rain sound and commentary, then the lost overs are read out.
    LaunchedEffect(matchState.test?.breakPhase, matchState.test?.rainStops) {
        val t = matchState.test ?: return@LaunchedEffect
        if (t.breakPhase != 3) return@LaunchedEffect
        director?.onRainStarted()
        director?.speakWhenQuiet(TestMatch.breakSpoken(matchState)) { services?.announceSpoken(it) }
    }

    // The new ball: the computer takes it once it is available; you are told once, and take it from Match info.
    LaunchedEffect(matchState.score.overs, matchState.currentInnings, matchState.test?.breakPhase, matchOver, showInningsBreak) {
        if (matchOver || showInningsBreak || matchState.test == null) return@LaunchedEffect
        kotlinx.coroutines.delay(900)
        if (showInningsBreak) return@LaunchedEffect
        val now = matchState
        if (TestMatch.aiShouldTakeNewBall(now)) {
            val line = TestMatch.newBallLine(now)
            matchState = TestMatch.takeNewBall(now)
            director?.onTestNewBall()
            recentCommentary = (recentCommentary + line).takeLast(12)
            services?.announceSpoken(line)
        } else if (TestMatch.shouldRemindNewBall(now)) {
            matchState = TestMatch.markNewBallNotified(now)
            services?.announceSpoken(TestMatch.newBallReminder())
        }
    }

    fun commitBall(before: MatchState, result: BallResult) {
        // The fastest 50, 100, 150 and 200 (patch 141): the balls a batter took to reach each, kept with the match as it is played.
        val fastestNow = com.cricketsim.logic.Milestones.fastestMarks(before, result.state)
        val nextState = if (fastestNow.isEmpty()) result.state else result.state.copy(fastestMarks = result.state.fastestMarks.orEmpty() + fastestNow)
        // The user's early/late swing note (if any) belongs to exactly this
        // ball, so it is taken here and cleared — it can never leak onto a
        // later ball, including one the AI bats.
        val swingNote = pendingSwingNote
        pendingSwingNote = null
        // The length of a six: the ball, the speed, the timing and the ground decide it, nothing is random.
        val sixMetres = com.cricketsim.logic.SixDistance.metres(
            result.outcome, result.battingDecision, result.bowlingDecision.speedKmh,
            com.cricketsim.logic.StadiumData.getStadiumById(before.stadiumId) ?: com.cricketsim.logic.CplData.stadium(before.stadiumId),
            before.currentBatsmen.first.battingRating
        )
        val baseSummary = MatchLines.ballSummary(result.outcome, result.battingDecision, swingNote, sixMetres, freeHitNext = before.format != com.cricketsim.logic.MatchFormat.TEST)
        // The umpire's decision on an appeal or a review, so the last-ball summary says whether it was out or not out (patch 142).
        val summary = if (ballNote.isEmpty()) baseSummary else "$baseSummary $ballNote"
        ballNote = ""
        matchState = nextState
        // Patch 626: the entries that are not balls (logic/MomentEntries.kt). A change of bowler is named above the ball, the
        // over that has just finished and the milestones below it, so the log reads in the order the match happened.
        val moments = com.cricketsim.logic.MomentEntries.forBall(before, nextState, result.outcome)
        recentCommentary = (recentCommentary + moments.before + summary + moments.after).takeLast(12)
        // Milestones (patch 139): a 50, a 100, three wickets, a hat-trick... a pop-up after this ball, in every match (Settings > Milestone pop-ups turns it off).
        if (settings.milestonePopups) {
            val milestones = com.cricketsim.logic.Milestones.detect(before, nextState)
            if (milestones.isNotEmpty()) milestoneQueue = milestoneQueue + milestones
        }

        // Career mode (patch 511): the opposition has a word, and he chooses his answer. Decided here, before the ball's own audio, so the
        // over's chatter line stands aside for the page instead of talking under it.
        if (sledgeNow == null) {
            val sledge = com.cricketsim.logic.CareerSledge.due(before, nextState)
            if (sledge != null) {
                com.cricketsim.audio.ChatterDirector.holdNextLine()
                sledgeNow = sledge
            }
        }
        director?.onBallResolved(before, nextState, result.outcome)
        // A wicket for the user's side is announced by the new-batsman
        // screen instead, exactly as the web skips its own announcement.
        if (nextState.pendingDismissal == null) services?.announceSpoken(summary)
        if (nextState.activeRainDelay != null && before.activeRainDelay == null) {
            director?.onRainStarted()
            services?.announceSpoken("Rain has stopped play.")
        }

        // MatchSimulation only leaves a pick pending when the innings is
        // NOT ending on this ball, so these checks never fight a prompt.
        when {
            MatchSimulation.isTargetReached(nextState) -> concludeMatchOrSuperOver(nextState)
            nextState.test != null && (MatchSimulation.isInningsOver(nextState) || TestMatch.timeUp(nextState)) ->
                finishTestInnings(nextState, declared = false, lastLine = summary)
            MatchSimulation.isInningsOver(nextState) -> {
                if (nextState.currentInnings == 1) {
                    breakLastBall = summary
                    val switched = MatchStateMachine.switchInnings(nextState)
                    matchState = switched
                    recentCommentary = emptyList()
                    showInningsBreak = true
                    director?.onInningsBreak(switched)
                    val targetWord = if (switched.dlsRevised) "DLS-revised target" else "Target"
                    services?.announceSpoken("Innings break. $targetWord is ${switched.target}.")
                } else {
                    concludeMatchOrSuperOver(nextState)
                }
            }
            else -> director?.updateTension(nextState)
        }
    }

    // MANUAL FIELDING: is this catch for the user to take? Only when his team is fielding and Settings > Manual fielding is on. In career mode he takes
    // the catches while he is watching; "Skip to my turn" hands them to the computer, except a wicketkeeper's own catches.
    fun manualCatchFor(before: MatchState, simulated: BallResult): com.cricketsim.logic.CatchChance? {
        if (settings.fieldingMode == com.cricketsim.audio.FieldingMode.AUTOMATIC) return null
        if (before.bowlingTeam.id != before.userTeam.id) return null
        // A catch in Half and Full manual; in Full manual also a stumping, a run out and a ball to stop.
        val chance = com.cricketsim.logic.ManualCatch.build(before, simulated)
            ?: (if (settings.fieldingMode == com.cricketsim.audio.FieldingMode.FULL_MANUAL) com.cricketsim.logic.FullFielding.build(before, simulated) else null)
            ?: return null
        val careerPid = before.careerPlayerId
        if (careerPid != null) {
            // Career mode: only the chances that come to OUR player (a catch he takes, a stumping if he keeps wicket, a ball he stops),
            // never his team-mates' or the computer's.
            if (chance.fielderId != careerPid) return null
            // And only while he is watching: "Skip to my turn" hands the fielding to the computer, except for the wicketkeeper.
            if (skipping) {
                val keeperId = before.bowlingTeam.wicketkeeperId
                    ?: before.bowlingTeam.players.find { it.role == com.cricketsim.logic.PlayerRole.WICKETKEEPER }?.id
                if (careerPid != keeperId) return null
            }
        }
        return chance
    }

    // RUNNING BETWEEN THE WICKETS: is this ball for the user to run on? Only when his team is batting and Settings > Running between the wickets is on. In career mode
    // only when his player is at the crease: on strike he decides the runs himself, as the non-striker he accepts or refuses his partner's call. "Skip to my turn" does not ask.
    fun runChanceFor(before: MatchState, simulated: BallResult): com.cricketsim.logic.RunChance? {
        if (!settings.manualRunning) return null
        if (before.battingTeam.id != before.userTeam.id) return null
        var partnerCall = false
        val careerPid = before.careerPlayerId
        if (careerPid != null) {
            if (skipping) return null
            if (before.currentBatsmen.first.id == careerPid) partnerCall = false
            else if (before.currentBatsmen.second.id == careerPid) partnerCall = true
            else return null
        }
        return com.cricketsim.logic.RunDecisions.build(before, simulated, partnerCall)
    }

    // AUTOMATIC FIELDING: the fielder (the computer's, or the user's when he fields automatically) may put the catch down: the same ball, no wicket.
    fun autoDropped(before: MatchState, simulated: BallResult): BallResult {
        val dropped = com.cricketsim.logic.CatchDrops.autoDrop(before, simulated) ?: return simulated
        return MatchSimulation.simulateOneBall(
            before, stadium, settings.difficulty, simulated.bowlingDecision, simulated.battingDecision, outcomeOverride = dropped
        )
    }

    // CAREER MODE, the computer sets the field of the user's side (he is not the captain): it must never be an illegal one. A powerplay or a Power Surge that has
    // just started makes the old field illegal, and he cannot move a fielder himself, so every ball would be a no-ball (illegal field). A new legal field is made.
    fun ensureLegalField(s: MatchState): MatchState {
        if (s.careerPlayerId == null || s.careerCaptain || s.bowlingTeam.id != s.userTeam.id) return s
        val restricted = FieldingSystem.isRestrictedBall(s, s.score.overs * 6 + s.score.balls)
        if (FieldingSystem.isFieldLegal(s.fieldPlacements, restricted)) return s
        return MatchStateMachine.setFieldPlacements(
            s,
            FieldingSystem.generateAiFieldPlacements(FieldingSystem.getFieldingPlayers(s.bowlingTeam, s.currentBowler.id), restricted)
        )
    }

    fun advanceOneBall(
        presetBowlingDecision: ResolvedBowlingDecision? = null,
        presetBattingDecision: BattingDecision? = null,
        /** The ball of an LBW appeal that has just been decided: carry on with that ball. */
        resumed: PendingAppeal? = null,
        /** A ball already simulated and settled by the catching step (a catch taken, or one put down): carry on with it. */
        preResult: BallResult? = null
    ) {
        if (matchOver) return
        fieldMessage = ""
        playNotice = ""
        // After an LBW appeal the ball has already been bowled and simulated: carry on with that ball.
        val before = resumed?.before ?: ensureLegalField(matchState).also { matchState = it }
        if (resumed == null && preResult == null) director?.onDelivery(before)
        val simulated = preResult ?: resumed?.result ?: MatchSimulation.simulateOneBall(
            before,
            stadium,
            settings.difficulty,
            presetBowlingDecision,
            presetBattingDecision
        )
        if (resumed == null && preResult == null) {
            // A catch for the user to take: stop here, and come back with the ball once he has swiped.
            val chance = manualCatchFor(before, simulated)
            if (chance != null) {
                // Patch 504: a catch going up is a chatter moment. Fully qualified because this file does not import the
                // chatter types and one import is one more thing to be wrong.
                director?.chatter(com.cricketsim.audio.ChatterMoment.CATCH)
                pendingCatch = PendingCatch(before, simulated, chance)
                return
            }
            // A ball the user can run on: stop here, and come back with the ball once he has decided.
            val run = runChanceFor(before, simulated)
            if (run != null) {
                director?.chatter(com.cricketsim.audio.ChatterMoment.RUN)
                pendingRun = PendingRun(before, simulated, run)
                return
            }
        }
        val result = if (resumed == null && preResult == null) autoDropped(before, simulated) else simulated
        // A catch the computer's fielder has just put down: the user, batting with Running between the wickets on, may run on it (patch 149).
        if (resumed == null && preResult == null && result.outcome.droppedCatch && !simulated.outcome.droppedCatch) {
            val dropRun = runChanceFor(before, result)
            if (dropRun != null) {
                director?.chatter(com.cricketsim.audio.ChatterMoment.RUN)
                pendingRun = PendingRun(before, result, dropRun)
                return
            }
        }
        // Every dismissal: the fielding side appeals and the umpire decides before anything else (AppealScreens.kt).
        // In career mode only the player's own dismissal, or a wicket he takes, goes through the appeal: a team-mate's or an opponent's is just given.
        val careerPid = before.careerPlayerId
        // Patch 326: his own dismissal goes through the appeal page like anyone else's. outBatsmanId is set for a run
        // out ONLY (MatchEngine), so the old test was false for his own LBW, caught, stumped or bowled and he never
        // heard the appeal for it. On every dismissal but a run out the striker is the man out, which is the same
        // fallback the review decision further down already uses.
        val careerInvolved = careerPid == null ||
            (before.bowlingTeam.id == before.userTeam.id && before.currentBowler.id == careerPid) ||
            (result.outcome.outBatsmanId ?: before.currentBatsmen.first.id) == careerPid
        if (resumed == null && careerInvolved && result.outcome.isWicket && result.outcome.dismissalType != null) {
            // The umpire may now say not out as well as out (patch 142; UmpireDecisions).
            director?.chatter(com.cricketsim.audio.ChatterMoment.APPEAL)
            pendingAppeal = PendingAppeal(
                before, result, userBowling = before.bowlingTeam.id == before.userTeam.id,
                umpireOut = com.cricketsim.logic.UmpireDecisions.umpireGivesOut(result.outcome)
            )
            return
        }
        // A ball that hit the batter's pad or body and was not a wicket (patch 142): the fielding side may still appeal, and the umpire decides. The user, bowling, is always
        // asked; the computer side appeals now and then. Not on a wide or a no ball. In career mode only when the career player is the batter or the bowler.
        val padOutcome = result.outcome
        val userIsBowlingNow = before.bowlingTeam.id == before.userTeam.id
        if (resumed == null && padOutcome.padHit && !padOutcome.isWicket && !padOutcome.isWide && !padOutcome.isNoBall &&
            (careerPid == null || padOutcome.batsmanId == careerPid || (userIsBowlingNow && before.currentBowler.id == careerPid)) &&
            (userIsBowlingNow || com.cricketsim.logic.UmpireDecisions.aiAppealsPadHit())
        ) {
            director?.chatter(com.cricketsim.audio.ChatterMoment.APPEAL)
            pendingAppeal = PendingAppeal(before, result, userIsBowlingNow, com.cricketsim.logic.UmpireDecisions.umpireGivesOut(padOutcome))
            return
        }

        // A dismissal that can be reviewed (LBW today; run out and stumped
        // as soon as the game has them) is HELD BACK rather than applied:
        // the Decision Review System decides whether it stands. Nothing is
        // committed until it does, so an overturned ball never has to be
        // undone. With no reviews left the dismissal simply goes ahead.
        val dismissal = result.outcome.dismissalType
        if (result.outcome.isWicket && dismissal != null &&
            (DrsSystem.isReviewable(dismissal) || com.cricketsim.logic.UmpireDecisions.isCaughtBehind(result.outcome))
        ) {
            val reviewsLeft = DrsSystem.reviewsRemaining(before)
            val userBatting = before.battingTeam.id == before.userTeam.id
            if (reviewsLeft > 0) {
                pendingReview = PendingReview(
                    before = before,
                    result = result,
                    drsCase = DrsCase(
                        reviewingTeamName = before.battingTeam.name,
                        // A run out may be the non-striker, so name whoever was actually given out.
                        batterName = listOf(before.currentBatsmen.first, before.currentBatsmen.second)
                            .firstOrNull { it.id == result.outcome.outBatsmanId }?.name ?: before.currentBatsmen.first.name,
                        bowlerName = before.currentBowler.name,
                        dismissalType = dismissal,
                        delivery = result.bowlingDecision,
                        // The BATTER's timing on the shot — the only thing
                        // that decides the odds (see DrsSystem.survivalChance).
                        timingTier = result.battingDecision.timingTier,
                        // The batter's score, his rating and the state of the match decide how keen the computer is to review (patch 142).
                        batterRuns = before.currentInningsData.batsmanStats.firstOrNull { it.playerId == before.currentBatsmen.first.id }?.runs ?: 0,
                        batterRating = before.currentBatsmen.first.battingRating,
                        situation = com.cricketsim.logic.UmpireDecisions.situationPressure(before),
                        caughtBehind = com.cricketsim.logic.UmpireDecisions.isCaughtBehind(result.outcome)
                    ),
                    userReviewing = userBatting,
                    // The career player is responsible only for his own review; when he is not the captain, his team decides for a team-mate.
                    // Patch 186: outBatsmanId is set for run outs ONLY (MatchEngine); for LBW, caught behind, stumped and every other dismissal it is null and the STRIKER is out.
                    // The old test (outBatsmanId != careerPid) was therefore true for every non-run-out dismissal of the career player, so his team took his review for him.
                    autoDecide = userBatting && careerPid != null && !before.careerCaptain &&
                        (result.outcome.outBatsmanId ?: before.currentBatsmen.first.id) != careerPid,
                    reviewsRemaining = reviewsLeft,
                    nextBatsmanNeeded = !MatchSimulation.isInningsOver(result.state)
                )
                return
            }
            if (userBatting && careerInvolved) services?.announceSpoken("You have no reviews left.")
        }
        commitBall(before, result)
    }

    // CAREER MODE: when it is not the player's turn to bat (he is not on strike) or to bowl (he is not the bowler), the game plays the ball
    // for his team by itself, a pause between balls so each one can be heard; "Skip to my turn" shortens the pause until his turn comes.
    LaunchedEffect(
        milestoneQueue, sledgeNow, matchState, matchOver, pendingAppeal, pendingFieldReview, pendingCatch, pendingRun, pendingReview, showInningsBreak, showSettings, showMatchInfo, showMatchView, showScorecard, confirmingLeave,
        confirmingDeclare, showImpactUse, showSimulate, surgeNotice, showPitchingScreen, showBattingScreen, showFieldScreen, showChangeBowler, skipping,
        stopAtOverEnd
    ) {
        // Patch 678: a coach's match has no player of his own; the loop IS the match, playing every ball until a decision is owed.
        val pid = matchState.careerPlayerId
        val coachMatch = matchState.coachMode
        if (pid == null && !coachMatch) return@LaunchedEffect
        val s = matchState
        if (matchOver || milestoneQueue.isNotEmpty() || sledgeNow != null || pendingAppeal != null || pendingFieldReview != null || pendingCatch != null || pendingRun != null || pendingReview != null || showInningsBreak || showSettings || showMatchInfo || showMatchView || showScorecard ||
            confirmingLeave || confirmingDeclare || showImpactUse || showSimulate || surgeNotice != null || showPitchingScreen || showBattingScreen ||
            showFieldScreen || showChangeBowler
        ) return@LaunchedEffect
        if (s.matchStatus != MatchStatus.IN_PROGRESS || s.needsBowlerSelection || s.needsOpenerSelection || s.pendingDismissal != null ||
            s.activeRainDelay != null || s.drinksBreak != null || s.superOverNominating ||
            (s.test?.breakPhase ?: 0) != 0 || s.test?.followOnPending == true
        ) return@LaunchedEffect
        val myBowl = s.bowlingTeam.id == userTeam.id && s.currentBowler.id == pid
        val myBat = s.battingTeam.id == userTeam.id && s.currentBatsmen.first.id == pid
        // A coach is never on strike and never bowling, so his match never waits for him in the middle of a ball.
        if (!coachMatch && (myBowl || myBat)) {
            skipping = false
            return@LaunchedEffect
        }
        // A pause of five and a half seconds between the balls that are not the player's, so each can be heard and understood.
        // A coach listens to every ball rather than waiting his turn, so his own pace is shorter than a player's; skipping is faster still.
        val overBefore = s.score.overs
        kotlinx.coroutines.delay(if (skipping) 300L else if (coachMatch) 3000L else 5500L)
        advanceOneBall()
        if (coachMatch && stopAtOverEnd && matchState.score.overs != overBefore) {
            stopAtOverEnd = false
            skipping = false
        }
    }

    // undefined. These gates used to be written inline here; they are MatchTopPanels
    // below now. Same pages, same words, same arguments, same order, same BackHandler wiring;
    // the run moved as it stood and only the values it borrows are passed in.
    if (MatchTopPanels(
            confirmingLeave = confirmingLeave,
            milestoneQueue = milestoneQueue,
            sledgeNow = sledgeNow,
            showSettings = showSettings,
            surgeNotice = surgeNotice,
            showSimulate = showSimulate,
            showMatchInfo = showMatchInfo,
            showMatchView = showMatchView,
            confirmingDeclare = confirmingDeclare,
            showScorecard = showScorecard,
            showImpactUse = showImpactUse,
            showInningsBreak = showInningsBreak,
            matchOver = matchOver,
            matchState = matchState,
            stadium = stadium,
            autosave = autosave,
            services = services,
            director = director,
            recentCommentary = recentCommentary,
            inTournament = saveStore != null,
            onBack = onBack,
            runFastForward = { runFastForward(it) },
            finishTestInnings = { state, declared, line -> finishTestInnings(state, declared, line) },
            onConfirmingLeave = { confirmingLeave = it },
            onMilestoneQueue = { milestoneQueue = it },
            onSledgeDone = { sledgeNow = null },
            onShowSettings = { showSettings = it },
            onSurgeNotice = { surgeNotice = it },
            onShowSimulate = { showSimulate = it },
            onShowMatchInfo = { showMatchInfo = it },
            onShowMatchView = { showMatchView = it },
            onConfirmingDeclare = { confirmingDeclare = it },
            onShowScorecard = { showScorecard = it },
            onShowImpactUse = { showImpactUse = it },
            onMatchState = { matchState = it },
            onRecentCommentary = { recentCommentary = it }
        )
    ) {
        return
    }

    // Patch 251: the fielding and review gates - a catch to take, a run to take, the appeal, the
    // fielding side's review and a batter's review - are their own composables now (CatchGate,
    // RunGate, AppealGate, FieldingReviewGate and DrsReviewGate, below). Same reason as patch 249:
    // the verifier rejected this method at the size it had reached. Every screen, its words, its
    // arguments, its order and its BackHandler wiring are unchanged; only the place the code is
    // written has moved. A gate still ends this frame's composition, exactly as the `return` did.
    if (pendingCatch != null) {
        CatchGate(
            pendingCatch = pendingCatch,
            stadium = stadium,
            settings = settings,
            onClear = { pendingCatch = null },
            onAdvance = { advanceOneBall(preResult = it) },
            onAutoDrop = { before, original -> autoDropped(before, original) }
        )
        return
    }

    if (pendingRun != null) {
        RunGate(
            pendingRun = pendingRun,
            stadium = stadium,
            settings = settings,
            onClear = { pendingRun = null },
            onAdvance = { advanceOneBall(preResult = it) }
        )
        return
    }

    if (pendingAppeal != null) {
        AppealGate(
            pendingAppeal = pendingAppeal,
            stadium = stadium,
            settings = settings,
            onClear = { pendingAppeal = null },
            onFieldReview = { pendingFieldReview = it },
            onBallNote = { ballNote = it },
            onCommit = { state, result -> commitBall(state, result) },
            onAdvance = { advanceOneBall(preResult = it) },
            onAdvanceResumed = { advanceOneBall(resumed = it) }
        )
        return
    }

    if (pendingFieldReview != null) {
        FieldingReviewGate(
            pendingFieldReview = pendingFieldReview,
            onClear = { pendingFieldReview = null },
            onBallNote = { ballNote = it },
            onCommit = { state, result -> commitBall(state, result) }
        )
        return
    }

    if (pendingReview != null) {
        DrsReviewGate(
            pendingReview = pendingReview,
            stadium = stadium,
            settings = settings,
            onClear = { pendingReview = null },
            onCommit = { state, result -> commitBall(state, result) }
        )
        return
    }

    // undefined. These gates used to be written inline here; they are MatchEndPanels
    // below now. Same pages, same words, same arguments, same order, same BackHandler wiring;
    // the run moved as it stood and only the values it borrows are passed in.
    if (MatchEndPanels(
            matchOver = matchOver,
            matchState = matchState,
            resultText = resultText,
            recentCommentary = recentCommentary,
            showScorecard = showScorecard,
            matchContext = matchContext,
            userTeam = userTeam,
            opponentTeam = opponentTeam,
            stadium = stadium,
            playNotice = playNotice,
            services = services,
            director = director,
            onMatchFinished = onMatchFinished,
            onShowScorecard = { showScorecard = it },
            onPlayNotice = { playNotice = it },
            onMatchState = { matchState = it }
        )
    ) {
        return
    }
    // composable of about sixteen hundred lines. Every page, its words, its order and its TalkBack behaviour are unchanged; only the place they are written has moved.
    if (BetweenPlayGates(
            matchState = matchState,
            matchOver = matchOver,
            showInningsBreak = showInningsBreak,
            breakLastBall = breakLastBall,
            director = director,
            services = services,
            onConfirmLeave = { confirmingLeave = true },
            onState = { matchState = it },
            onSuperOverStarted = { started ->
                recentCommentary = emptyList()
                director?.onSuperOverStarted()
                services?.announceSpoken(SuperOver.startAnnouncement(started))
            },
            onNextTestInnings = { recorded, lastLine -> moveToNextTestInnings(recorded, lastLine) },
            onScorecard = { showScorecard = true }
        )
    ) {
        return
    }

    // undefined. These gates used to be written inline here; they are MatchInningsPanels
    // below now. Same pages, same words, same arguments, same order, same BackHandler wiring;
    // the run moved as it stood and only the values it borrows are passed in.
    if (MatchInningsPanels(
            showInningsBreak = showInningsBreak,
            matchState = matchState,
            breakLastBall = breakLastBall,
            showScorecard = showScorecard,
            showImpactUse = showImpactUse,
            userTeam = userTeam,
            recentCommentary = recentCommentary,
            services = services,
            impactPromptSkippedAt = impactPromptSkippedAt,
            showChangeBowler = showChangeBowler,
            stadium = stadium,
            onShowInningsBreak = { showInningsBreak = it },
            onShowScorecard = { showScorecard = it },
            onShowImpactUse = { showImpactUse = it },
            onMatchState = { matchState = it },
            onRecentCommentary = { recentCommentary = it },
            onImpactPromptSkippedAt = { impactPromptSkippedAt = it },
            onShowChangeBowler = { showChangeBowler = it }
        )
    ) {
        return
    }

    // undefined. These gates used to be written inline here; they are MatchGestureSurfaces
    // below now. Same pages, same words, same arguments, same order, same BackHandler wiring;
    // the run moved as it stood and only the values it borrows are passed in.
    if (MatchGestureSurfaces(
            showPitchingScreen = showPitchingScreen,
            showBattingScreen = showBattingScreen,
            matchState = matchState,
            bowlingSetupMemory = bowlingSetupMemory,
            settings = settings,
            pendingFootwork = pendingFootwork,
            services = services,
            director = director,
            // The local advanceOneBall takes optional decisions; it is not a (ResolvedBowlingDecision?) -> Unit
            // value, so each gesture hands its decision to it.
            advanceOneBall = { advanceOneBall(presetBowlingDecision = it) },
            advanceOneBallWithBatting = { delivery, decision ->
                advanceOneBall(presetBowlingDecision = delivery, presetBattingDecision = decision)
            },
            // Patch 678: never in a coach's match - he does not bowl and does not face a ball.
            onShowPitchingScreen = { if (!matchState.coachMode) showPitchingScreen = it },
            onShowBattingScreen = { if (!matchState.coachMode) showBattingScreen = it },
            onMatchState = { matchState = it },
            onBowlingSetupMemory = { bowlingSetupMemory = it },
            onPendingSwingNote = { pendingSwingNote = it }
        )
    ) {
        return
    }

    val isPowerplayNow = FieldingSystem.isRestrictedBall(matchState, matchState.score.overs * 6 + matchState.score.balls)
    val isUserBowling = matchState.bowlingTeam.id == userTeam.id
    // Career mode: the player takes over only when he is on strike or is the bowler; otherwise the game plays the ball.
    val careerId = matchState.careerPlayerId
    val autoTurn = careerId != null &&
        !(isUserBowling && matchState.currentBowler.id == careerId) &&
        !(!isUserBowling && matchState.currentBatsmen.first.id == careerId)

    // undefined. These gates used to be written inline here; they are MatchFieldGate
    // below now. Same pages, same words, same arguments, same order, same BackHandler wiring;
    // the run moved as it stood and only the values it borrows are passed in.
    if (MatchFieldGate(
            showFieldScreen = showFieldScreen,
            matchState = matchState,
            isPowerplayNow = isPowerplayNow,
            isUserBowling = isUserBowling,
            onShowFieldScreen = { showFieldScreen = it },
            onMatchState = { matchState = it },
            onFieldMessage = { fieldMessage = it }
        )
    ) {
        return
    }

    // The ordinary match screen: no sub-view open. Back here opens the
    // leave confirmation, exactly like tapping the Leave match button —
    // see the doc comment above for why this asks first rather than
    // leaving straight away.
    BackHandler(onBack = { confirmingLeave = true })

    val userFieldReason = if (isUserBowling) {
        FieldingSystem.getIllegalFieldReason(matchState.fieldPlacements, isPowerplayNow)
    } else {
        null
    }
    // Patch 626: the log carries more than balls now (an over, a fifty, a stand), so the last entry is the latest thing the
    // match said, not always the last delivery.
    val lastBallLine = recentCommentary.lastOrNull()?.let { "Latest: $it" } ?: "No ball bowled yet."

    // The heading's TalkBack actions now live in MatchHeading.kt (patch 170): building them here crashed this screen.

    // Patch 256: the match body. The ordinary match screen used to be written inline here; it is
    // MatchBody below now. Same children in the same order, same words, same wiring; only the
    // values it borrows are passed in.
    // Patch 678: a coach's match has no ordinary screen. He never faces a ball and never bowls one, so the page is his own: the match as it
    // stands, read out, and the controls that decide how fast he watches it. Every gate above (a pick, a review, a break, the result) still
    // comes first, so the decisions that are his are still asked of him by the pages the game already has.
    if (matchState.coachMode) {
        CoachMatchPanel(
            matchState = matchState,
            lastBallLine = lastBallLine,
            matchOver = matchOver,
            skipping = skipping,
            onNextBall = { advanceOneBall() },
            onNextOver = { stopAtOverEnd = true; skipping = true },
            onNextDecision = { stopAtOverEnd = false; skipping = true },
            onStopSkipping = { skipping = false; stopAtOverEnd = false },
            onSimulate = { showSimulate = true },
            onScorecard = { showScorecard = true },
            onLeave = { confirmingLeave = true },
            // Patch 681: the aggression is the coach's own call, kept on the match state so a saved match keeps it and the engine reads it
            // at the next decision. Batting and bowling are kept apart, so an all-rounder can be told one thing for each.
            onTeamLevel = { level -> matchState = matchState.copy(coachAggression = level) },
            onPlayerLevel = { id, kind, level ->
                val batting = matchState.coachBattingAggression.orEmpty().toMutableMap()
                val bowling = matchState.coachBowlingAggression.orEmpty().toMutableMap()
                val field = matchState.coachFieldAggression.orEmpty().toMutableMap()
                when (kind) {
                    "fielding" -> if (level == null) { field.remove(id) } else { field[id] = level }
                    "bowling" -> if (level == null) { bowling.remove(id) } else { bowling[id] = level }
                    else -> if (level == null) { batting.remove(id) } else { batting[id] = level }
                }
                matchState = matchState.copy(
                    coachBattingAggression = batting,
                    coachBowlingAggression = bowling,
                    coachFieldAggression = field
                )
            }
        )
        return
    }

    MatchBody(
        matchState = matchState,
        userTeam = userTeam,
        opponentTeam = opponentTeam,
        recentCommentary = recentCommentary,
        careerId = careerId,
        autoTurn = autoTurn,
        isUserBowling = isUserBowling,
        userFieldReason = userFieldReason,
        lastBallLine = lastBallLine,
        playNotice = playNotice,
        fieldMessage = fieldMessage,
        confirmingLeave = confirmingLeave,
        services = services,
        director = director,
        onConfirmingLeave = { confirmingLeave = it },
        onShowFieldScreen = { showFieldScreen = it },
        onPendingFootwork = { pendingFootwork = it },
        onShowBattingScreen = { showBattingScreen = it },
        onShowScorecard = { showScorecard = it },
        onShowMatchInfo = { showMatchInfo = it },
        onShowMatchView = { showMatchView = it },
        onShowSettings = { showSettings = it },
        onSkipping = { skipping = it },
        onShowPitchingScreen = { showPitchingScreen = it },
        onShowChangeBowler = { showChangeBowler = it },
        onMatchState = { matchState = it }
    )
}

/**
 * A reviewable dismissal held back while the Decision Review System
 * decides it. `before` is the match state the ball started from (what an
 * overturned ball is replayed from) and `result` is the ball as it was
 * simulated, wicket and all (what goes ahead if the dismissal stands).
 * See MatchScreen's "DECISION REVIEWS" doc paragraph.
 */
private class PendingReview(
    val before: MatchState,
    val result: BallResult,
    val drsCase: DrsCase,
    val userReviewing: Boolean,
    val reviewsRemaining: Int,
    val nextBatsmanNeeded: Boolean,
    // Patch 178: career mode, not the captain, a team-mate is out: the team takes the review decision itself.
    val autoDecide: Boolean = false
)

/** An LBW that has been bowled and simulated, waiting for the appeal and the umpire's decision. */
private class PendingAppeal(val before: MatchState, val result: BallResult, val userBowling: Boolean, val umpireOut: Boolean = true)

// The umpire turned an appeal down (patch 142): the fielding side may review. [original] is the ball as the game decided it, [notOut] the ball with the appeal turned down.
private class PendingFieldReview(
    val before: MatchState,
    val original: BallResult,
    val notOut: BallResult,
    val truthOut: Boolean,
    val userReviewing: Boolean,
    val left: Int
)

/** A catch waiting for the user's swipe: the state before the ball, the ball as simulated (a wicket), and the chance he is given. */
private class PendingCatch(val before: MatchState, val result: BallResult, val chance: com.cricketsim.logic.CatchChance)

/** A ball the user bats that is worth runs, waiting for his decision: the state before it, the ball as simulated, and what he is told about it. */
private class PendingRun(val before: MatchState, val result: BallResult, val chance: com.cricketsim.logic.RunChance)

/**
 * The single control that both starts the next ball AND commits
 * footwork in one gesture — the web plan's "single tap 'Next ball' /
 * double-tap-and-hold 'Next ball'" (see GESTURE_REDESIGN.md section 3),
 * folded into the SAME control that already read "Face next ball",
 * rather than a separate footwork step shown after it. An earlier pass
 * put footwork as BattingScreen's own first step with its own "Next
 * ball" control, which meant tapping this button and then immediately
 * being shown a second, near-identical "Next ball" control to tap or
 * hold. Folding the two together here means BattingScreen itself is
 * only ever shown once footwork (and, via `generateDelivery`, the ball
 * itself) is already decided, so it has no footwork step of its own and
 * no way to back out of one — see that file's "NO BACK ONCE THIS SCREEN
 * IS SHOWING".
 *
 * Built the same way as BattingScreen's other custom TalkBack-native
 * tap/press-and-hold controls: Compose's own `combinedClickable`
 * (TalkBack exposes click and long-click as distinct, natively
 * supported actions, so no custom gesture-detection code is needed here
 * the way the shot/intent swipe surfaces need it). Styled as a `Surface`
 * rather than a `Button`: `Button`'s own internal click handling would
 * intercept a tap before a `combinedClickable` layered on top of it
 * ever saw a chance to distinguish a long-press from it.
 */
/**
 * Patch 249: the pages that stand between one ball and the next - the Super Over nomination (and, in a career where he is not the captain, the page that only waits for
 * the captain), the drinks break, and the Test gates (the follow-on choice and the lunch, tea and stumps page) - as one small composable of their own.
 *
 * They were written inline in MatchScreen, and MatchScreen is one composable of about sixteen hundred lines. On 10 December Android's bytecode verifier rejected that method
 * at the TestState value it held there, so the whole match screen failed to load on the device. Here those values belong to this small method instead, and MatchScreen's own
 * method holds none of them across a branch any more.
 *
 * What is shown, in what order, the words and the TalkBack behaviour are exactly as they were: the same pages, called with the same arguments and the same callbacks.
 * Returns true when one of them was shown, so the match screen knows there is nothing more to draw this time round.
 */
@Composable
private fun BetweenPlayGates(
    matchState: MatchState,
    matchOver: Boolean,
    showInningsBreak: Boolean,
    breakLastBall: String,
    director: MatchAudioDirector?,
    services: GameServices?,
    onConfirmLeave: () -> Unit,
    onState: (MatchState) -> Unit,
    onSuperOverStarted: (MatchState) -> Unit,
    onNextTestInnings: (MatchState, String) -> Unit,
    onScorecard: () -> Unit
): Boolean {
    if (matchState.superOverNominating && matchState.careerPlayerId != null && !matchState.careerCaptain) {
        BackHandler(onBack = onConfirmLeave)
        SuperOverAutoNominationScreen(
            onReady = {
                val started = SuperOver.autoNominate(matchState)
                onState(started)
                onSuperOverStarted(started)
            }
        )
        return true
    }
    if (matchState.superOverNominating) {
        BackHandler(onBack = onConfirmLeave)
        SuperOverNominationScreen(
            introLines = SuperOver.introLines(matchState),
            batters = SuperOver.eligibleBatters(matchState),
            bowlers = SuperOver.eligibleBowlers(matchState),
            onConfirm = { batters, bowler ->
                val started = SuperOver.nominate(matchState, batters, bowler)
                onState(started)
                onSuperOverStarted(started)
            }
        )
        return true
    }
    val drinks = matchState.drinksBreak
    if (drinks != null) {
        BackHandler(onBack = onConfirmLeave)
        LaunchedEffect(drinks) {
            director?.onDrinksStarted()
            services?.announceSpoken(DrinksBreak.spokenLine(drinks))
        }
        DrinksBreakScreen(
            title = DrinksBreak.TITLE,
            lines = DrinksBreak.lines(drinks),
            onResume = {
                director?.onDrinksEnded()
                services?.announceSpoken("Play resumes.")
                onState(matchState.copy(drinksBreak = null))
            }
        )
        return true
    }
    val testNow = matchState.test ?: return false
    if (matchOver) return false
    if (testNow.followOnPending) {
        TestFollowOnScreen(
            lines = TestMatch.followOnLines(matchState),
            onEnforce = { onNextTestInnings(TestMatch.setFollowOn(matchState, true), breakLastBall) },
            onBatAgain = { onNextTestInnings(TestMatch.setFollowOn(matchState, false), breakLastBall) }
        )
        return true
    }
    if (testNow.breakPhase != 0 && !showInningsBreak) {
        TestBreakScreen(
            title = TestMatch.breakTitle(matchState),
            lines = TestMatch.screenLines(matchState),
            continueLabel = if (testNow.breakPhase == 1) "Continue" else "Resume play",
            onContinue = {
                if (testNow.breakPhase == 3) {
                    director?.onRainResumed(false)
                    services?.announceSpoken("Play resumes.")
                }
                onState(TestMatch.continueBreak(matchState))
            },
            onScorecard = onScorecard
        )
        return true
    }
    return false
}

// ---- Patch 251: the fielding and review gates, out of MatchScreen's own method ----
// Each of these used to sit inside MatchScreen as `if (x != null) { ...screen...; return }`.
// They are the same screens with the same arguments, the same callbacks in the same order, and
// the same effect on the frame: while one is showing, nothing below it in MatchScreen draws.
// Only the place the code is written has moved. The method they lived in had grown past what
// Android's bytecode verifier accepts (the crash of 10 December).

@Composable
private fun CatchGate(
    pendingCatch: PendingCatch?,
    stadium: Stadium,
    settings: GameSettings,
    onClear: () -> Unit,
    onAdvance: (BallResult) -> Unit,
    // The ball as it was simulated goes in, and what the fielding did to it comes back, so the
    // state the ball started from has to come in too: autoDropped(before, simulated).
    onAutoDrop: (MatchState, BallResult) -> BallResult
) {
    // A catch for the user to take (manual fielding): the phone says who and from where, then the buzzes, then his swipe.
    val catchNow = pendingCatch ?: return
    CatchScreen(
        chance = catchNow.chance,
        onResolved = { outcome ->
            onClear()
            val before = catchNow.before
            val original = catchNow.result
            when (outcome) {
                // He left it to the computer: for a catch its fielder may or may not drop it, as in automatic fielding; anything else stands as simulated.
                com.cricketsim.logic.CatchOutcome.COMPUTER ->
                    onAdvance(if (catchNow.chance.kind == com.cricketsim.logic.FieldingKind.CATCH) onAutoDrop(before, original) else original)
                // He did it or he did not. What that changes depends on what it was: a catch put down is not out; a missed stumping or run out is not out;
                // a stop that worked saves a run.
                else -> {
                    val changed = com.cricketsim.logic.FullFielding.outcomeFor(catchNow.chance, outcome, before, original.outcome)
                    if (changed == null) {
                        onAdvance(original)
                    } else {
                        onAdvance(
                            MatchSimulation.simulateOneBall(
                                before, stadium, settings.difficulty, original.bowlingDecision, original.battingDecision, outcomeOverride = changed
                            )
                        )
                    }
                }
            }

        }
    )
}

@Composable
private fun RunGate(
    pendingRun: PendingRun?,
    stadium: Stadium,
    settings: GameSettings,
    onClear: () -> Unit,
    onAdvance: (BallResult) -> Unit
) {
    // A run for the user to take (running between the wickets): the phone says where the ball went and who is closing in, then he swipes up (run) or down (stay) within five seconds.
    val runNow = pendingRun ?: return
    // Patch 473: the ball's own sector and the fielder's own depth, so the picture shows the run that was actually played.
    val ballSector = runNow.result.outcome.shotSector
    RunDecisionScreen(
        chance = runNow.chance,
        sector = ballSector,
        depth = runNow.chance.depth,
        byButtons = settings.runByButtons,
        onDone = { verdict ->
            onClear()
            val before = runNow.before
            val original = runNow.result
            val changed = com.cricketsim.logic.RunDecisions.finalOutcome(before, runNow.chance, original.outcome, verdict)
            if (changed == null) {
                onAdvance(original)
            } else {
                onAdvance(
                    MatchSimulation.simulateOneBall(
                        before, stadium, settings.difficulty, original.bowlingDecision, original.battingDecision, outcomeOverride = changed
                    )
                )
            }
        }
    )
}

@Composable
private fun AppealGate(
    pendingAppeal: PendingAppeal?,
    stadium: Stadium,
    settings: GameSettings,
    onClear: () -> Unit,
    onFieldReview: (PendingFieldReview) -> Unit,
    onBallNote: (String) -> Unit,
    onCommit: (MatchState, BallResult) -> Unit,
    onAdvance: (BallResult) -> Unit,
    onAdvanceResumed: (PendingAppeal) -> Unit
) {

    val appeal = pendingAppeal ?: return
    AppealScreen(
        userIsBowling = appeal.userBowling,
        bowlerName = appeal.before.currentBowler.name,
        kind = appeal.result.outcome.dismissalType ?: DismissalType.LBW,
        batterName = appeal.before.currentBatsmen.toList().firstOrNull { it.id == appeal.result.outcome.batsmanId }?.name
            ?: appeal.before.currentBatsmen.first.name,
        umpireOut = appeal.umpireOut,
        caughtBehind = com.cricketsim.logic.UmpireDecisions.isCaughtBehind(appeal.result.outcome),
        onDecided = { appealed ->
            onClear()
            val gameSaysOut = appeal.result.outcome.isWicket
            if (!appealed) {
                if (gameSaysOut) {
                    // No appeal: not out, play goes on (the same ball, without the wicket).
                    val notOut = MatchSimulation.overturnDismissal(
                        appeal.before,
                        appeal.result,
                        stadium,
                        settings.difficulty,
                        "Not out. There was no appeal, so play goes on."
                    )
                    onCommit(appeal.before, notOut)
                } else {
                    // A pad hit that was not appealed: play goes on as it was.
                    onCommit(appeal.before, appeal.result)
                }
            } else if (appeal.umpireOut) {
                if (gameSaysOut) {
                    // Given out: the batter may now review, as for any other dismissal.
                    onAdvanceResumed(appeal)
                } else {
                    // The umpire gave it out although it was not a wicket (patch 142): a wicket after all, which the batter may review.
                    val batter = appeal.before.currentBatsmen.toList().firstOrNull { it.id == appeal.result.outcome.batsmanId }
                        ?: appeal.before.currentBatsmen.first
                    val forced = MatchSimulation.forceLbw(appeal.before, appeal.result, stadium, settings.difficulty, batter.name)
                    onAdvanceResumed(PendingAppeal(appeal.before, forced, appeal.userBowling))
                }
            } else {
                // The umpire turned the appeal down: not out (patch 142). The fielding side may review it, if it has a review left.
                val notOut = if (gameSaysOut) {
                    MatchSimulation.overturnDismissal(
                        appeal.before, appeal.result, stadium, settings.difficulty,
                        "Not out. The umpire turned down the appeal."
                    )
                } else {
                    appeal.result
                }
                val left = DrsSystem.fieldingReviewsRemaining(appeal.before)
                if (left > 0) {
                    onFieldReview(PendingFieldReview(appeal.before, appeal.result, notOut, gameSaysOut, appeal.userBowling, left))
                } else {
                    onBallNote("Appeal turned down: not out.")
                    onCommit(appeal.before, notOut)
                }
            }
        }
    )
}

@Composable
private fun FieldingReviewGate(
    pendingFieldReview: PendingFieldReview?,
    onClear: () -> Unit,
    onBallNote: (String) -> Unit,
    onCommit: (MatchState, BallResult) -> Unit
) {
    // The fielding side's review of a not out decision (patch 142).
    val fieldReview = pendingFieldReview ?: return
    val reviewBatter = fieldReview.before.currentBatsmen.toList().firstOrNull { it.id == fieldReview.original.outcome.batsmanId }
        ?: fieldReview.before.currentBatsmen.first
    FieldingReviewScreen(
        userReviewing = fieldReview.userReviewing,
        kind = com.cricketsim.logic.UmpireDecisions.reviewKindOf(fieldReview.original.outcome) ?: com.cricketsim.logic.UmpireDecisions.ReviewKind.LBW,
        teamName = fieldReview.before.bowlingTeam.name,
        batterName = reviewBatter.name,
        bowlerName = fieldReview.before.currentBowler.name,
        reviewsRemaining = fieldReview.left,
        truthOut = fieldReview.truthOut,
        qualityTier = fieldReview.original.outcome.bowlingQualityTier,
        aiChance = com.cricketsim.logic.UmpireDecisions.aiFieldingReviewChance(
            fieldReview.truthOut,
            fieldReview.before.currentInningsData.batsmanStats.firstOrNull { it.playerId == reviewBatter.id }?.runs ?: 0,
            reviewBatter.battingRating,
            fieldReview.before,
            fieldReview.left
        ),
        onFinished = { requested, verdict ->
            onClear()
            val notOut = fieldReview.notOut
            if (!requested) {
                onBallNote("Not out. The appeal was turned down.")
                onCommit(fieldReview.before, notOut)
            } else {
                when (verdict) {
                    // Overturned: the wicket the game had decided stands after all. The batter cannot review it again.
                    DrsVerdict.OVERTURNED -> {
                        onBallNote("Review: overturned, given out.")
                        onCommit(fieldReview.before, fieldReview.original)
                    }
                    DrsVerdict.UMPIRES_CALL -> {
                        onBallNote("Review: umpire's call, so not out stands.")
                        onCommit(fieldReview.before, notOut)
                    }
                    DrsVerdict.STANDS -> {
                        onBallNote("Review: not out stands, and the review is lost.")
                        onCommit(
                            fieldReview.before,
                            notOut.copy(state = notOut.state.copy(drsFieldingReviewsUsed = notOut.state.drsFieldingReviewsUsed + 1))
                        )
                    }
                }
            }
        }
    )
}

@Composable
private fun DrsReviewGate(
    pendingReview: PendingReview?,
    stadium: Stadium,
    settings: GameSettings,
    onClear: () -> Unit,
    onCommit: (MatchState, BallResult) -> Unit
) {
    // A dismissal is being reviewed (see the class doc comment's
    // "DECISION REVIEWS"). The screen swallows the system back button itself.
    val review = pendingReview ?: return
    DrsReviewScreen(
        drsCase = review.drsCase,
        userIsReviewing = review.userReviewing,
        autoDecide = review.autoDecide,
        reviewsRemaining = review.reviewsRemaining,
        nextBatsmanNeeded = review.nextBatsmanNeeded,
        onFinished = { outcome ->
            onClear()
            val finalResult = when (outcome) {
                is DrsOutcome.Reviewed -> when (outcome.verdict) {
                    // Not out: replay the same ball without the wicket.
                    // The review is kept, so the count is untouched.
                    DrsVerdict.OVERTURNED -> MatchSimulation.overturnDismissal(
                        before = review.before,
                        original = review.result,
                        stadium = stadium,
                        difficulty = settings.difficulty,
                        commentary = if (outcome.noBall) {
                            DrsSystem.noBallCommentary(review.drsCase.batterName)
                        } else {
                            DrsSystem.overturnedCommentary(
                                review.drsCase.dismissalType,
                                review.drsCase.batterName,
                                review.drsCase.caughtBehind
                            )
                        },
                        noBall = outcome.noBall
                    )
                    // Out stays, but only because it was marginal: the
                    // review is kept.
                    DrsVerdict.UMPIRES_CALL -> review.result
                    // Out stays outright: the review is lost.
                    DrsVerdict.STANDS -> review.result.copy(
                        state = review.result.state.copy(
                            drsReviewsUsed = review.result.state.drsReviewsUsed + 1
                        )
                    )
                }
                // No review asked for (declined, timed out, or the AI
                // chose not to): the dismissal goes ahead, review kept.
                DrsOutcome.NotRequested -> review.result
            }
            onCommit(review.before, finalResult)
        }
    )
}

// undefined. A screen of its own since the match screen was split up: the same
// pages, in the same order, with the same words, called from the same place in MatchScreen.
@Composable
private fun MatchTopPanels(
    confirmingLeave: Boolean,
    milestoneQueue: List<com.cricketsim.logic.Milestones.Milestone>,
    sledgeNow: com.cricketsim.logic.CareerSledge.Sledge?,
    showSettings: Boolean,
    surgeNotice: String?,
    showSimulate: Boolean,
    showMatchInfo: Boolean,
    showMatchView: Boolean,
    confirmingDeclare: Boolean,
    showScorecard: Boolean,
    showImpactUse: Boolean,
    showInningsBreak: Boolean,
    matchOver: Boolean,
    matchState: MatchState,
    stadium: Stadium,
    autosave: Boolean,
    services: GameServices?,
    director: MatchAudioDirector?,
    recentCommentary: List<String>,
    inTournament: Boolean,
    onBack: () -> Unit,
    runFastForward: (com.cricketsim.logic.FastForwardRequest) -> Unit,
    finishTestInnings: (MatchState, Boolean, String) -> Unit,
    onConfirmingLeave: (Boolean) -> Unit,
    onMilestoneQueue: (List<com.cricketsim.logic.Milestones.Milestone>) -> Unit,
    onSledgeDone: () -> Unit,
    onShowSettings: (Boolean) -> Unit,
    onSurgeNotice: (String?) -> Unit,
    onShowSimulate: (Boolean) -> Unit,
    onShowMatchInfo: (Boolean) -> Unit,
    onShowMatchView: (Boolean) -> Unit,
    onConfirmingDeclare: (Boolean) -> Unit,
    onShowScorecard: (Boolean) -> Unit,
    onShowImpactUse: (Boolean) -> Unit,
    onMatchState: (MatchState) -> Unit,
    onRecentCommentary: (List<String>) -> Unit
): Boolean {
    if (confirmingLeave) {
        // Back here cancels, same as the Stay button — it never silently
        // discards a live match.
        BackHandler(onBack = { onConfirmingLeave(false)})
        ConfirmLeaveScreen(onStay = { onConfirmingLeave(false)}, onLeave = onBack, saved = autosave, inTournament = inTournament)
        return true
    }

    // A milestone (a 50, a 100, three wickets, a hat-trick...): the pop-up comes first, with the applause; OK shows what was next.
    val milestoneNow = milestoneQueue.firstOrNull()
    if (milestoneNow != null) {
        // No Back button on the pop-up, and the phone's Back does nothing here: only OK carries on, so Back can neither skip it nor leave the match.
        BackHandler { }
        MilestoneScreen(milestone = milestoneNow, onOk = { onMilestoneQueue(milestoneQueue.drop(1))})
        return true
    }

    // Career mode (patch 511): the opposition has a word and he answers it. A milestone comes first, because that is about the cricket;
    // this is about the talk. No Back button, like the milestone pop-up: "say nothing" is always one of the three answers, so there is
    // always a way past the page that costs him nothing.
    val sledge = sledgeNow
    if (sledge != null) {
        BackHandler { }
        SledgeScreen(
            sledge = sledge,
            speak = { line ->
                val d = director
                if (d != null) d.speakWhenQuiet(line) { services?.announceSpoken(it) } else services?.announceSpoken(line)
            },
            react = { director?.onSledgeReaction() },
            onDone = onSledgeDone
        )
        return true
    }

    if (showSettings) {
        BackHandler(onBack = { onShowSettings(false)})
        SettingsScreen(onBack = { onShowSettings(false)})
        return true
    }

    val surgePopup = surgeNotice
    if (surgePopup != null) {
        BackHandler(onBack = { onSurgeNotice(null)})
        PowerSurgeNoticeScreen(text = surgePopup, onContinue = { onSurgeNotice(null)})
        return true
    }

    // Simulate (Match info > Simulate match): the page where he chooses sessions or overs and balls.
    if (showSimulate) {
        BackHandler(onBack = { onShowSimulate(false)})
        SimulateMatchScreen(
            state = matchState,
            onBack = { onShowSimulate(false)},
            onSimulate = { request ->
                onShowSimulate(false)
                runFastForward(request)
            }
        )
        return true
    }

    if (showMatchInfo) {
        BackHandler(onBack = { onShowMatchInfo(false)})
        MatchInfoScreen(
            state = matchState,
            stadium = stadium,
            // The Impact Player choice lives in Match info; it opens the same screen the match screen used to.
            onUseImpact = {
                onShowMatchInfo(false)
                onShowImpactUse(true)
            },
            onUsePowerSurge = {
                val taken = PowerSurge.take(matchState)
                onMatchState(taken)
                val line = PowerSurge.announcement(taken, userBatting = true, automatic = false)
                onRecentCommentary((recentCommentary + line).takeLast(12))
                services?.announceSpoken(line)
                onShowMatchInfo(false)
            },
            onTakeNewBall = {
                val line = TestMatch.newBallLine(matchState)
                onMatchState(TestMatch.takeNewBall(matchState))
                director?.onTestNewBall()
                onShowMatchInfo(false)
                onRecentCommentary((recentCommentary + line).takeLast(12))
                services?.announceSpoken(line)
            },
            onDeclare = {
                onShowMatchInfo(false)
                onConfirmingDeclare(true)
            },
            onSimulate = {
                onShowMatchInfo(false)
                onShowSimulate(true)
            },
            onBack = { onShowMatchInfo(false)}
        )
        return true
    }

    // Patch 463: the visual match view, after Match info and before the declare prompt, so Back from it lands on the match screen
    // and never on a page the player did not open.
    // Patch 465: and shut again the moment Graphics is switched off, so the page cannot outlive the setting that offered it.
    if (showMatchView && services?.settings?.graphics == true) {
        BackHandler(onBack = { onShowMatchView(false)})
        MatchViewScreen(
            state = matchState,
            stadium = stadium,
            onBack = { onShowMatchView(false)}
        )
        return true
    }

    if (confirmingDeclare) {
        BackHandler(onBack = { onConfirmingDeclare(false)})
        TestDeclareConfirmScreen(
            text = "${matchState.battingTeam.name} are ${matchState.score.runs} for ${matchState.score.wickets} after ${matchState.score.overs}.${matchState.score.balls} overs. Declare and go out to bowl?",
            onDeclare = {
                onConfirmingDeclare(false)
                val line = TestMatch.declarationLine(matchState)
                onRecentCommentary((recentCommentary + line).takeLast(12))
                finishTestInnings(matchState, true, line)
            },
            onCancel = { onConfirmingDeclare(false)}
        )
        return true
    }

    if (showScorecard) {
        BackHandler(onBack = { onShowScorecard(false)})
        ScorecardScreen(
            state = matchState,
            startOnFirstInnings = showInningsBreak && !matchOver,
            onBack = { onShowScorecard(false)}
        )
        return true
    }
    return false
}

// undefined. A screen of its own since the match screen was split up: the same
// pages, in the same order, with the same words, called from the same place in MatchScreen.
@Composable
private fun MatchEndPanels(
    matchOver: Boolean,
    matchState: MatchState,
    resultText: String?,
    recentCommentary: List<String>,
    showScorecard: Boolean,
    matchContext: android.content.Context,
    userTeam: Team,
    opponentTeam: Team,
    stadium: Stadium,
    playNotice: String,
    services: GameServices?,
    director: MatchAudioDirector?,
    onMatchFinished: () -> Unit,
    onShowScorecard: (Boolean) -> Unit,
    onPlayNotice: (String) -> Unit,
    onMatchState: (MatchState) -> Unit
): Boolean {
    if (matchOver) {
        // No BackHandler here on purpose: the match is finished and
        // already cleared from autosave, so back falls through to
        // whatever the platform normally does, same as the Return to
        // home button's destination is reached through the button, not
        // by intercepting back into a redundant path.
        MatchResultScreen(
            resultText = resultText ?: "Match complete.",
            summaryLines = listOfNotNull(matchState.tournamentName?.let { "Tournament: $it." }) + MatchLines.resultSummaryLines(matchState) + ImpactPlayer.summaryLines(matchState),
            lastBall = recentCommentary.lastOrNull(),
            onScorecard = { onShowScorecard(true)},
            onHome = onMatchFinished,
            onShare = {
                ScorecardText.share(
                    matchContext,
                    (matchState.tournamentName?.let { "$it: " } ?: "") + "${userTeam.name} vs ${opponentTeam.name} scorecard",
                    ScorecardText.build(matchState, stadium, resultText)
                )
            },
            onCopy = { ScorecardText.copy(matchContext, ScorecardText.build(matchState, stadium, resultText)) },
            // Patch 479: the finished match itself, so the result can draw the two innings that were actually played.
            state = matchState
        )
        return true
    }

    // Rain has stopped play: nothing else can happen until it's dismissed.
    if (matchState.activeRainDelay != null) {
        val revised = matchState.currentInnings == 2 && matchState.secondInningsInterruption != null
        RainDelayScreen(
            format = matchState.format,
            newOversLimit = matchState.oversLimit,
            innings = matchState.currentInnings,
            dlsRevised = revised,
            revisedTarget = if (revised) matchState.target else null,
            onResume = {
                onPlayNotice(if (revised) "Play resumes. Revised target is ${matchState.target}." else "Play resumes.")
                services?.announceSpoken(playNotice)
                director?.onRainResumed(matchState.secondInningsInterruption != null)
                onMatchState(MatchStateMachine.resumeFromRainDelay(matchState))
            }
        )
        return true
    }

    // A drinks break (T20 after 10 overs, ODI after 25, Test every 15). The sound and the
    // commentary start when it appears and end when Resume is tapped.
    // After a tie: the user names their three batters and one bowler for the Super Over.
    // Patch 178: in career mode the player who is not the captain is not asked to name the Super Over side: his captain does.
    // Patch 249: the between-play gates - the Super Over nomination, the drinks break and the Test gates - are their own composable now (BetweenPlayGates, below).
    // The reason is the crash of 10 December: Android's bytecode verifier rejected this whole method at the TestState value it used to hold here, and this method is one
    return false
}

// undefined. A screen of its own since the match screen was split up: the same
// pages, in the same order, with the same words, called from the same place in MatchScreen.
@Composable
private fun MatchInningsPanels(
    showInningsBreak: Boolean,
    matchState: MatchState,
    breakLastBall: String,
    showScorecard: Boolean,
    showImpactUse: Boolean,
    userTeam: Team,
    recentCommentary: List<String>,
    services: GameServices?,
    impactPromptSkippedAt: Int,
    showChangeBowler: Boolean,
    stadium: Stadium,
    onShowInningsBreak: (Boolean) -> Unit,
    onShowScorecard: (Boolean) -> Unit,
    onShowImpactUse: (Boolean) -> Unit,
    onMatchState: (MatchState) -> Unit,
    onRecentCommentary: (List<String>) -> Unit,
    onImpactPromptSkippedAt: (Int) -> Unit,
    onShowChangeBowler: (Boolean) -> Unit
): Boolean {
    if (showInningsBreak) {
        if (matchState.test != null) {
            TestInningsBreakScreen(
                title = TestMatch.inningsBreakTitle(matchState),
                lines = TestMatch.inningsBreakLines(matchState, breakLastBall),
                startLabel = TestMatch.startLabel(matchState),
                onStart = { onShowInningsBreak(false)},
                onScorecard = { onShowScorecard(true)}
            )
            return true
        }
        InningsBreakScreen(
            state = matchState,
            lastBall = breakLastBall,
            onStart = { onShowInningsBreak(false)},
            onScorecard = { onShowScorecard(true)}
        )
        return true
    }

    // The Impact Player screen, opened from the match screen or from the wicket prompt.
    if (showImpactUse) {
        BackHandler(onBack = { onShowImpactUse(false)})
        ImpactUseScreen(
            state = matchState,
            teamId = userTeam.id,
            onConfirm = { inId, outId ->
                val next = ImpactPlayer.apply(matchState, userTeam.id, outId, inId)
                if (next != null) {
                    onMatchState(next)
                    val swap = next.impact?.swaps?.lastOrNull { it.teamId == userTeam.id }
                    if (swap != null) {
                        val line = ImpactPlayer.announcement(swap)
                        onRecentCommentary((recentCommentary + line).takeLast(12))
                        services?.announceSpoken(line)
                    }
                } else {
                    services?.announceSpoken("That change is not allowed right now.")
                }
                onShowImpactUse(false)
            },
            onBack = { onShowImpactUse(false)}
        )
        return true
    }

    // Picks the user's own side owes. These replace the whole screen,
    // like the gesture surfaces do. No BackHandler: a pending pick isn't
    // optional (the match cannot proceed without it), so there's nothing
    // for back to do here that isn't already handled by the match's own
    // top-level leave confirmation once this pick is resolved.
    if (matchState.needsOpenerSelection) {
        OpenerSelectionScreen(
            players = matchState.battingTeam.players,
            onConfirm = { striker, nonStriker ->
                onMatchState(MatchStateMachine.setOpeners(matchState, striker, nonStriker))
            }
        )
        return true
    }

    val dismissal = matchState.pendingDismissal
    if (dismissal != null) {
        // A wicket is a moment the Impact Player rule allows: ask once per wicket, before the next batter is chosen.
        val wicketKey = matchState.currentInnings * 100 + matchState.score.wickets
        if (ImpactPlayer.canUse(matchState, userTeam.id) && impactPromptSkippedAt != wicketKey) {
            ImpactPromptScreen(
                scoreLine = MatchLines.scoreLine(matchState),
                onUse = { onShowImpactUse(true)},
                onSkip = { onImpactPromptSkippedAt(wicketKey)}
            )
            return true
        }
        NewBatsmanScreen(
            dismissal = dismissal,
            scoreLine = MatchLines.scoreLine(matchState),
            players = MatchStateMachine.getAvailableBatsmen(matchState),
            onConfirm = { batsman ->
                onMatchState(MatchSimulation.completeWicketReplacement(matchState, batsman, stadium))
            }
        )
        return true
    }

    if (showChangeBowler) {
        BackHandler(onBack = { onShowChangeBowler(false)})
        BowlerSelectionScreen(
            title = "Change your bowler",
            players = MatchStateMachine.getBowlerChangeOptions(matchState),
            bowlerStats = matchState.currentInningsData.bowlerStats,
            maxOversPerBowler = MatchStateMachine.maxOversFor(matchState),
            staminaPercentages = MatchStateMachine.getBowlerChangeOptions(matchState).associate {
                it.id to StaminaSystem.percent(StaminaSystem.bowlerStamina(matchState, it))
            },
            onConfirm = { bowler ->
                onMatchState(MatchStateMachine.changeBowlerBeforeFirstBall(matchState, bowler))
                onShowChangeBowler(false)
                services?.announceSpoken("${bowler.name} will bowl this over.")
            }
        )
        return true
    }

    if (matchState.needsBowlerSelection) {
        val noBallsBowledYet = matchState.currentInningsData.totalBalls == 0 && matchState.currentInningsData.totalOvers == 0
        BowlerSelectionScreen(
            title = if (noBallsBowledYet) "Select your opening bowler" else "Select your next bowler",
            players = MatchSimulation.bowlerChoices(matchState),
            bowlerStats = matchState.currentInningsData.bowlerStats,
            maxOversPerBowler = MatchStateMachine.maxOversFor(matchState),
            staminaPercentages = MatchSimulation.bowlerChoices(matchState).associate {
                it.id to StaminaSystem.percent(StaminaSystem.bowlerStamina(matchState, it))
            },
            notes = MatchSimulation.bowlerNotes(matchState),
            onConfirm = { bowler ->
                onMatchState(MatchStateMachine.selectBowler(matchState, bowler))
            }
        )
        return true
    }
    return false
}

// undefined. A screen of its own since the match screen was split up: the same
// pages, in the same order, with the same words, called from the same place in MatchScreen.
@Composable
private fun MatchGestureSurfaces(
    showPitchingScreen: Boolean,
    showBattingScreen: Boolean,
    matchState: MatchState,
    bowlingSetupMemory: BowlingSetupMemory?,
    settings: GameSettings,
    pendingFootwork: FootworkType,
    services: GameServices?,
    director: MatchAudioDirector?,
    advanceOneBall: (ResolvedBowlingDecision?) -> Unit,
    advanceOneBallWithBatting: (ResolvedBowlingDecision?, BattingDecision?) -> Unit,
    onShowPitchingScreen: (Boolean) -> Unit,
    onShowBattingScreen: (Boolean) -> Unit,
    onMatchState: (MatchState) -> Unit,
    onBowlingSetupMemory: (BowlingSetupMemory?) -> Unit,
    onPendingSwingNote: (String?) -> Unit
): Boolean {
    if (showPitchingScreen) {
        BackHandler(onBack = { onShowPitchingScreen(false)})
        PitchingScreen(
            bowler = matchState.currentBowler,
            initialSetup = bowlingSetupMemory,
            onSetupChanged = { onBowlingSetupMemory(it)},
            freeHitFollowsNoBall = matchState.format != com.cricketsim.logic.MatchFormat.TEST,
            // The result page with its Continue button stays on Easy only (patch 183).
            showResult = settings.difficulty == com.cricketsim.logic.Difficulty.EASY,
            onDeliveryResolved = { decision ->
                onShowPitchingScreen(false)
                advanceOneBall(decision)
            },
            onBack = { onShowPitchingScreen(false)}
        )
        return true
    }

    if (showBattingScreen) {
        // BattingScreen itself takes no onBack — footwork (and so the
        // delivery reveal) is already committed by the time it's shown,
        // so there is nothing left inside it to safely back out of. This
        // BackHandler is what leaving a ball in progress actually means:
        // it discards this attempt and returns to the ordinary screen,
        // same as every other sub-view here.
        // Patch 466: with Graphics on, the batting screen stays up for a moment after the swing so the shot can be seen leaving the
        // bat. Only the exit waits. The ball is simulated and its result spoken by advanceOneBallWithBatting below, in the same
        // instant it always was, so the audio, the vibration and the timing are untouched. With Graphics off nothing here changes.
        var battingHold by remember { mutableStateOf(0) }
        LaunchedEffect(battingHold) {
            if (battingHold > 0) {
                kotlinx.coroutines.delay(SHOT_HOLD_MS)
                onShowBattingScreen(false)
            }
        }
        BackHandler(onBack = { onShowBattingScreen(false)})
        BattingScreen(
            batsman = matchState.currentBatsmen.first,
            footwork = pendingFootwork,
            menuMode = services?.settings?.menuBatting == true,
            // Called once, after the footwork commit: the AI captain reads
            // the situation, decides the delivery and sets its field for it
            // (all before the batter picks a shot), and the batter is told
            // the delivery and who moved where.
            generateDelivery = {
                val prepared = MatchSimulation.prepareAiDelivery(matchState, difficulty = settings.difficulty)
                onMatchState(prepared.state)
                director?.onFieldChanges(prepared.fieldChanges)
                DeliveryReveal(
                    prepared.bowling,
                    prepared.fieldChanges.joinToString(" "),
                    freeHit = prepared.state.freeHit,
                    // Patch 467: the field as it stands for this ball, so the batting screen can draw it.
                    fielders = prepared.state.fieldPlacements,
                    // Patch 468: and the score, for the strip above the picture.
                    score = if (settings.graphics) scoreStripData(prepared.state) else null
                )
            },
            // The swing is scored and the ball is played in one step — no
            // result screen in between. The early/late note rides along
            // into the last-ball summary (see "SWING NOTE" above).
            onBallPlayed = { delivery, decision, swingNote ->
                // Patch 466: the exit is what waits when Graphics is on (see the hold above), never the ball.
                if (settings.graphics) battingHold++ else onShowBattingScreen(false)
                onPendingSwingNote(swingNote)
                advanceOneBallWithBatting(delivery, decision)
            }
        )
        return true
    }
    return false
}

// undefined. A screen of its own since the match screen was split up: the same
// pages, in the same order, with the same words, called from the same place in MatchScreen.
@Composable
private fun MatchFieldGate(
    showFieldScreen: Boolean,
    matchState: MatchState,
    isPowerplayNow: Boolean,
    isUserBowling: Boolean,
    onShowFieldScreen: (Boolean) -> Unit,
    onMatchState: (MatchState) -> Unit,
    onFieldMessage: (String) -> Unit
): Boolean {
    if (showFieldScreen) {
        BackHandler(onBack = { onShowFieldScreen(false)})
        FieldingScreen(
            teamName = matchState.bowlingTeam.name,
            players = matchState.bowlingTeam.players,
            placements = matchState.fieldPlacements,
            isPowerplay = isPowerplayNow,
            isReadOnly = !isUserBowling || (matchState.careerPlayerId != null && !matchState.userSelects),
            onConfirm = { placements ->
                onMatchState(MatchStateMachine.setFieldPlacements(matchState, placements))
                onFieldMessage(fieldSetMessage(placements, isPowerplayNow))
                onShowFieldScreen(false)
            },
            onBack = { onShowFieldScreen(false)}
        )
        return true
    }
    return false
}

// Patch 256: the match body. A screen of its own since the match screen was split up: the same
// pages, in the same order, with the same words, called from the same place in MatchScreen.
@Composable
private fun MatchBody(
    matchState: MatchState,
    userTeam: Team,
    opponentTeam: Team,
    recentCommentary: List<String>,
    careerId: String?,
    autoTurn: Boolean,
    isUserBowling: Boolean,
    userFieldReason: String?,
    lastBallLine: String,
    playNotice: String,
    fieldMessage: String,
    confirmingLeave: Boolean,
    services: GameServices?,
    director: MatchAudioDirector?,
    onConfirmingLeave: (Boolean) -> Unit,
    onShowFieldScreen: (Boolean) -> Unit,
    onPendingFootwork: (FootworkType) -> Unit,
    onShowBattingScreen: (Boolean) -> Unit,
    onShowScorecard: (Boolean) -> Unit,
    onShowMatchInfo: (Boolean) -> Unit,
    onShowMatchView: (Boolean) -> Unit,
    onShowSettings: (Boolean) -> Unit,
    onSkipping: (Boolean) -> Unit,
    onShowPitchingScreen: (Boolean) -> Unit,
    onShowChangeBowler: (Boolean) -> Unit,
    onMatchState: (MatchState) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(Space.s24)
    ) {
        MatchHeading(
            title = "${userTeam.name} vs ${opponentTeam.name}",
            matchState = matchState,
            lastBallLine = lastBallLine,
            onScorecard = { onShowScorecard(true)},
            onMatchInfo = { onShowMatchInfo(true)},
            onSettings = { onShowSettings(true)},
            onLeave = { onConfirmingLeave(true)}
        )
        matchState.tournamentName?.let { tournament ->
            Spacer(modifier = Modifier.height(Space.s4))
            Text(text = tournament, style = MaterialTheme.typography.titleMedium)
        }
        // Patch 468: the score as a scoreboard, for a player who can see it. Cleared from the accessibility tree inside ScoreStrip, so
        // it adds no stop and no reading; with Graphics off it is not composed at all.
        if (services?.settings?.graphics == true) {
            Spacer(modifier = Modifier.height(Space.s12))
            ScoreStrip(data = scoreStripData(matchState))
            Spacer(modifier = Modifier.height(Space.s8))
            // Patch 469: this over's balls, the same strip the match view draws. Drawn with nothing to say, because these balls are
            // already spoken by the lines below it: no new stop, no new label, no new reading.
            OverStrip(balls = matchState.lastSixBalls, spoken = false)
            // Patch 470: the ball just bowled, drawn: the result, what the batter did with it and where it went. Cleared inside
            // LastBallCard, so it adds no stop and no reading.
            val lastBall = matchState.ballByBall.lastOrNull()
            if (lastBall != null) {
                Spacer(modifier = Modifier.height(Space.s8))
                LastBallCard(ball = lastBall)
            }
        }
        Spacer(modifier = Modifier.height(Space.s16))

        // Leave match / Settings / Scorecard: the three navigation
        // actions, reachable right after the heading without swiping
        // through any live match state first.
        Button(onClick = { onConfirmingLeave(true)}, modifier = Modifier.fillMaxWidth()) {
            Text("Leave match")
        }
        Spacer(modifier = Modifier.height(Space.s8))
        Button(onClick = { onShowScorecard(true)}, modifier = Modifier.fillMaxWidth()) {
            Text("Scorecard")
        }
        Spacer(modifier = Modifier.height(Space.s8))
        // Teams, ground, toss, weather, both XIs and (IPL) the Impact Player choice.
        Button(onClick = { onShowMatchInfo(true)}, modifier = Modifier.fillMaxWidth()) {
            Text("Match info")
        }
        Spacer(modifier = Modifier.height(Space.s8))
        // Patch 463: the picture of the match. A page of its own, so nothing is added to the batting screen.
        // Patch 465: offered only when Graphics is on, so a build that has never been asked has no new button and no new page.
        if (services?.settings?.graphics == true) {
            Button(onClick = { onShowMatchView(true)}, modifier = Modifier.fillMaxWidth()) {
                Text("Match view")
            }
            Spacer(modifier = Modifier.height(Space.s8))
        }
        // Sound, vibration, commentary and difficulty, changeable mid-match.
        Button(onClick = { onShowSettings(true)}, modifier = Modifier.fillMaxWidth()) {
            Text("Settings")
        }
        Spacer(modifier = Modifier.height(Space.s16))

        // A no-ball makes the NEXT ball a free hit. Said here, before the player acts, for
        // both roles (the batter also hears it as the delivery is revealed).
        if (matchState.freeHit) {
            Text(
                text = "Free hit! The batter cannot be out on the next ball.",
                style = MaterialTheme.typography.titleMedium
            )
            Spacer(modifier = Modifier.height(Space.s8))
        }

        if (autoTurn) {
            Text(
                text = "Your team is playing. You take over when you face the ball or bowl. The game plays on by itself.",
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            )
            Spacer(modifier = Modifier.height(Space.s12))
            Text(MatchLines.strikerLine(matchState), style = MaterialTheme.typography.bodyLarge)
            Text(MatchLines.nonStrikerLine(matchState), style = MaterialTheme.typography.bodyLarge)
            Text(MatchLines.bowlerLine(matchState), style = MaterialTheme.typography.bodyLarge)
            Spacer(modifier = Modifier.height(Space.s16))
            Button(onClick = { onSkipping(true)}, modifier = Modifier.fillMaxWidth()) {
                Text("Skip to my turn")
            }
            Spacer(modifier = Modifier.height(Space.s8))
            Button(onClick = { onShowFieldScreen(true)}, modifier = Modifier.fillMaxWidth()) {
                Text(if (isUserBowling && matchState.userSelects) "Set field" else "Hear the field")
            }
        } else if (isUserBowling) {
            // Set the field BEFORE bowling — it's a pre-delivery decision. (In career mode the captain sets it; you only hear it.)
            Button(onClick = { onShowFieldScreen(true)}, modifier = Modifier.fillMaxWidth()) {
                Text(if (careerId != null && !matchState.userSelects) "Hear the field" else "Set field")
            }
            Spacer(modifier = Modifier.height(Space.s16))

            Text(MatchLines.strikerLine(matchState), style = MaterialTheme.typography.bodyLarge)
            Text(MatchLines.nonStrikerLine(matchState), style = MaterialTheme.typography.bodyLarge)
            Text(MatchLines.bowlerLine(matchState), style = MaterialTheme.typography.bodyLarge)
            Spacer(modifier = Modifier.height(Space.s16))

            Button(
                onClick = {
                    if (careerId != null && !matchState.userSelects) {
                        // The captain sets the field for your over, and says what moved.
                        val prepared = MatchSimulation.prepareAiDelivery(matchState, difficulty = services?.settings?.difficulty)
                        onMatchState(prepared.state)
                        director?.onFieldChanges(prepared.fieldChanges)
                        if (prepared.fieldChanges.isNotEmpty()) services?.announceSpoken(prepared.fieldChanges.joinToString(" "))
                    }
                    onShowPitchingScreen(true)
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Bowl")
            }
            // Only until the first ball of this over has been bowled; after that the option is gone.
            if ((careerId == null || matchState.userSelects) && MatchStateMachine.canChangeBowler(matchState)) {
                Spacer(modifier = Modifier.height(Space.s8))
                Button(onClick = { onShowChangeBowler(true)}, modifier = Modifier.fillMaxWidth()) {
                    Text("Change bowler")
                }
            }
        } else {
            if (services?.settings?.menuBatting == true) {
                // Batting without gestures: no tap or long-press. One plain button opens the window
                // where footwork, shot and intent are chosen from lists.
                Button(
                    onClick = {
                        onPendingFootwork(FootworkType.FRONT_FOOT)
                        onShowBattingScreen(true)
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Face next ball")
                }
            } else if (services?.settings?.faceNextBall == false) {
                // "Face next ball" is switched off: the ball comes by itself, footwork by tilting the phone.
                AutoBowlPanel(
                    seconds = services?.settings?.autoBowlSeconds ?: 10,
                    holdTimer = confirmingLeave,
                    onBowl = { footwork ->
                        onPendingFootwork(footwork)
                        onShowBattingScreen(true)
                    }
                )
            } else {
                FaceNextBallControl(
                    onSelected = { footwork ->
                        onPendingFootwork(footwork)
                        onShowBattingScreen(true)
                    }
                )
            }
            Spacer(modifier = Modifier.height(Space.s16))

            Text(MatchLines.strikerLine(matchState), style = MaterialTheme.typography.bodyLarge)
            Text(MatchLines.nonStrikerLine(matchState), style = MaterialTheme.typography.bodyLarge)
            Text(MatchLines.bowlerLine(matchState), style = MaterialTheme.typography.bodyLarge)
            Spacer(modifier = Modifier.height(Space.s16))

            // Read-only field info — secondary to the actual action, so
            // it comes after it.
            Button(onClick = { onShowFieldScreen(true)}, modifier = Modifier.fillMaxWidth()) {
                Text("Hear the field")
            }
        }
        Spacer(modifier = Modifier.height(Space.s16))

        // Everything from here down comes after the primary action
        // button, for both roles.
        if (playNotice.isNotEmpty()) {
            Text(
                text = playNotice,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            )
            Spacer(modifier = Modifier.height(Space.s8))
        }
        if (fieldMessage.isNotEmpty()) {
            Text(
                text = fieldMessage,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            )
            Spacer(modifier = Modifier.height(Space.s8))
        }
        if (userFieldReason != null) {
            Text(
                text = "Your field is illegal. $userFieldReason Every delivery will be a no-ball until it is fixed.",
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(modifier = Modifier.height(Space.s8))
        }

        // The outcome of the ball just played and the new score are the two
        // things that change every delivery, so both are polite live
        // regions — the outcome first, so it is spoken before the score.
        Text(
            text = lastBallLine,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
        )
        Text(
            text = MatchLines.scoreLine(matchState),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
        )
        MatchLines.targetLine(matchState)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        MatchLines.runsNeededLine(matchState)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        Text(MatchLines.currentRunRateLine(matchState), style = MaterialTheme.typography.bodyMedium)
        MatchLines.requiredRunRateLine(matchState)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        MatchLines.winProbabilityLine(matchState)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        MatchLines.projectedScoreLine(matchState)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }

        if (recentCommentary.size > 1) {
            Spacer(modifier = Modifier.height(Space.s16))
            Text(
                text = "Earlier this innings",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.semantics { heading() }
            )
            Spacer(modifier = Modifier.height(Space.s8))
            // Everything except the last ball (already spoken above), newest first.
            recentCommentary.dropLast(1).reversed().forEach { line ->
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(vertical = Space.s4)
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FaceNextBallControl(onSelected: (FootworkType) -> Unit) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClickLabel = "Front foot",
                onLongClickLabel = "Back foot",
                role = Role.Button,
                onClick = { onSelected(FootworkType.FRONT_FOOT) },
                onLongClick = { onSelected(FootworkType.BACK_FOOT) }
            ),
        shape = ButtonDefaults.shape,
        color = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = Space.s12, horizontal = Space.s16),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("Face next ball", style = MaterialTheme.typography.labelLarge)
            Spacer(modifier = Modifier.height(Space.s4))
            Text(
                "Tap for front foot. Press and hold for back foot.",
                style = MaterialTheme.typography.labelSmall
            )
        }
    }
}
