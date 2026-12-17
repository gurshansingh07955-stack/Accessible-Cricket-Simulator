package com.cricketsim.ui.match

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.cricketsim.ui.accessibility.Button
import androidx.compose.material3.MaterialTheme
import com.cricketsim.ui.accessibility.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.cricketsim.ui.theme.Space
import com.cricketsim.ui.theme.Touch
import com.cricketsim.audio.GameServices
import com.cricketsim.audio.LocalGameServices
import com.cricketsim.audio.UmpireLines
import com.cricketsim.logic.BowlingQualityTier
import com.cricketsim.logic.DrsSystem
import com.cricketsim.logic.DrsVerdict
import com.cricketsim.logic.UmpireDecisions
import kotlinx.coroutines.delay
import kotlin.random.Random

/**
 * The FIELDING side's review of a NOT OUT decision (patch 142). The umpire has turned down an appeal for an LBW, a catch behind the stumps or a stumping; the
 * side that was bowling may ask the third umpire.
 *
 *  - OFFER (the user is bowling): "Review" or "Accept the decision", ten seconds ([DrsSystem.USER_DECISION_WINDOW_MS]); running out of time is accepting.
 *  - AI_DECIDING (the computer is bowling): it thinks for a moment and asks, or not, by [aiChance] (UmpireDecisions.aiFieldingReviewChance).
 *  - PROCESS: the on-field umpire refers the decision, then the third umpire's checks, each spoken in HIS RECORDED VOICE (the same clips the batting review uses,
 *    and a few new ones; UmpireLines), one after the other, ending in the verdict, which was rolled when the screen opened ([UmpireDecisions.fieldingReviewVerdict])
 *    so the checks agree with it. Without a recording the phone's voice reads the line.
 *  - RESULT: OVERTURNED = the decision is changed to OUT (the review is kept); UMPIRE'S CALL = not out stands (kept); STANDS = not out stands (review lost).
 *
 * [onFinished] is told whether a review was asked for and the verdict (only meaningful if it was). The batting side's review is DrsScreens.kt, which is built
 * around the batter's side; this is its counterpart for the bowling side.
 */
private enum class FieldStage { OFFER, AI_DECIDING, PROCESS, RESULT }

/** One of the third umpire's lines in his recorded voice, or the phone's voice if the recording is missing. Returns when he has finished. */
private suspend fun speakThird(services: GameServices?, text: String) {
    // Patch 173: the TV director cues the view first, then the third umpire speaks.
    services?.directorCue(text)
    val clip = UmpireLines.thirdClipFor(text)
    if (services != null && clip != null && services.sound.playUmpire(clip)) {
        services.awaitUmpire()
        delay(350L)
    } else {
        services?.announceSpoken(text)
        delay(1500L)
    }
}

@Composable
fun FieldingReviewScreen(
    userReviewing: Boolean,
    kind: UmpireDecisions.ReviewKind,
    teamName: String,
    batterName: String,
    bowlerName: String,
    reviewsRemaining: Int,
    truthOut: Boolean,
    qualityTier: BowlingQualityTier?,
    aiChance: Double,
    // Patch 205: an online match's third umpire answers on the server, so the server sends its own verdict and this screen shows that one instead of rolling a second.
    // Left null, the screen rolls it itself, exactly as it always has, so offline play is untouched.
    serverVerdict: DrsVerdict? = null,
    // Patch 307: told the moment the decision is made, before the checks are played out, for the same reason as DrsReviewScreen's. Null offline.
    onDecision: ((Boolean) -> Unit)? = null,
    // Patch 418: the answer from the phone that is deciding this review, when this one is only watching it. Null everywhere else.
    remoteReview: RemoteReview? = null,
    // Patch 494: an online match withholds the third umpire's verdict, and whether the batter was really out, from the phone that has to decide until it has
    // decided. With this set, the checks do not start until the server's verdict is on the phone. False everywhere else.
    awaitServer: Boolean = false,
    onFinished: (requested: Boolean, verdict: DrsVerdict) -> Unit
) {
    BackHandler(onBack = {})
    val services = LocalGameServices.current
    val currentServices by rememberUpdatedState(services)
    val currentOnFinished by rememberUpdatedState(onFinished)
    // Patch 176: now and then the catch behind the stumps turns out not to be clean (the ball bounced, touched the ground, slipped out), so the not out stands.
    val catchFault = remember(serverVerdict) {
        if (serverVerdict != null) {
            // The server has already said what the third umpire found, so nothing here can contradict it.
            -1
        } else if (kind == UmpireDecisions.ReviewKind.CAUGHT_BEHIND && truthOut && Random.nextDouble() < DrsSystem.NOT_CLEAN_CATCH_CHANCE) {
            Random.nextInt(DrsSystem.CATCH_FAULTS.size)
        } else {
            -1
        }
    }
    val verdict = remember(serverVerdict) { serverVerdict ?: if (catchFault >= 0) DrsVerdict.STANDS else UmpireDecisions.fieldingReviewVerdict(kind, truthOut, qualityTier) }
    // Patch 418: the answer from the phone that is deciding this review, when this one is only watching it. Offline both are null and false,
    // and no dice are rolled for a review another phone is deciding: the answer guessed here was always "no", because an online match passes
    // an aiChance of zero, so the side watching a fielding review never saw one.
    val waitingForRemote = remoteReview != null
    val remoteAnswered = remoteReview?.requested
    val aiWants = remember { !waitingForRemote && Random.nextDouble() < aiChance }
    var stage by remember { mutableStateOf(if (userReviewing) FieldStage.OFFER else FieldStage.AI_DECIDING) }
    // Patch 494: a review has been asked for and the server's verdict has not arrived yet. The offer stays up, its buttons already spent, and the checks begin
    // the moment it does. Nothing new is said in between.
    var asked by remember { mutableStateOf(false) }
    LaunchedEffect(serverVerdict, asked) {
        if (awaitServer && asked && serverVerdict != null && stage == FieldStage.OFFER) stage = FieldStage.PROCESS
    }
    var secondsLeft by remember { mutableStateOf((DrsSystem.USER_DECISION_WINDOW_MS / 1000L).toInt()) }
    var step by remember { mutableStateOf("") }
    var done by remember { mutableStateOf(false) }
    val reviewsText = DrsSystem.reviewsText(reviewsRemaining)
    val who = if (userReviewing) "You" else teamName
    val label = when (kind) {
        UmpireDecisions.ReviewKind.LBW -> "LBW"
        UmpireDecisions.ReviewKind.CAUGHT_BEHIND -> "caught behind"
        UmpireDecisions.ReviewKind.STUMPED -> "stumping"
        UmpireDecisions.ReviewKind.RUN_OUT -> "run out"
    }

    fun finish(requested: Boolean) {
        if (done) return
        done = true
        currentServices?.sound?.stopDrsReviewAudio()
        currentOnFinished(requested, verdict)
    }

    // Patch 307: the decision goes to the caller once, the moment it is made, rather than only when the whole screen is finished.
    val decided = remember { booleanArrayOf(false) }
    fun tellDecision(requested: Boolean) {
        if (decided[0]) return
        decided[0] = true
        onDecision?.invoke(requested)
    }

    // The checks the third umpire makes, agreeing with the verdict that was rolled. Every text is exactly one of UmpireLines.THIRD, so it is spoken in his voice.
    val noBall = "Checking for a no-ball. The front foot is behind the line. Legal delivery."
    val steps: List<String> = when (kind) {
        UmpireDecisions.ReviewKind.LBW -> when (verdict) {
            DrsVerdict.OVERTURNED -> listOf(
                noBall, "Checking for an edge. No spike. No bat involved.", "Ball tracking. Pitching: in line.", "Impact: in line.", "Wickets: hitting."
            )
            DrsVerdict.UMPIRES_CALL -> listOf(
                noBall, "Checking for an edge. No spike. No bat involved.", "Ball tracking. Pitching: in line.", "Impact: in line.", "Wickets: umpire's call."
            )
            DrsVerdict.STANDS -> listOf(
                noBall,
                "Checking for an edge. No spike. No bat involved.",
                if (truthOut) "Ball tracking. Pitching: in line." else "Ball tracking. Pitching: outside leg.",
                if (truthOut) "Impact: in line." else "Impact: outside off, and the batter was playing a shot.",
                "Wickets: missing."
            )
        }
        UmpireDecisions.ReviewKind.CAUGHT_BEHIND -> when (verdict) {
            DrsVerdict.OVERTURNED -> listOf(
                noBall, "Checking for an edge. There is a spike. The bat is involved.", "Checking the catch. The ball has carried cleanly to the keeper."
            )
            else -> if (catchFault >= 0) {
                listOf(noBall, "Checking for an edge. There is a spike. The bat is involved.", DrsSystem.CATCH_FAULTS[catchFault].spoken)
            } else {
                listOf(
                    noBall,
                    if (truthOut) "Checking for an edge. The spike is not clear. There is no conclusive evidence." else "Checking for an edge. No spike. No bat involved.",
                    "Slow motion replay."
                )
            }
        }
        UmpireDecisions.ReviewKind.STUMPED -> when (verdict) {
            DrsVerdict.OVERTURNED -> listOf(
                noBall,
                "Checking the keeper. The ball was collected behind the stumps.",
                "The foot is in the air. The batter is out.",
                "The bails are removed with the ball in the keeper's glove."
            )
            else -> listOf(
                noBall,
                if (truthOut) "Checking the keeper. The ball was collected behind the stumps." else "Checking the keeper. The ball was taken in front of the stumps.",
                "The foot is grounded behind the line. The batter is in.",
                "Checking the evidence."
            )
        }
        // Patch 176: a run out the umpire gave not out: the replays, then whether the bat was short of the line.
        UmpireDecisions.ReviewKind.RUN_OUT -> when (verdict) {
            DrsVerdict.OVERTURNED -> listOf("Replay. Side-on view.", "Checking frame by frame.", "The bat is short of the line. The batter is out.")
            else -> listOf("Replay. Side-on view.", "Checking frame by frame.", "The bat is grounded behind the line. The batter is in.")
        }
    }
    val resultLine = when (verdict) {
        DrsVerdict.OVERTURNED -> "Out. The decision is overturned."
        DrsVerdict.UMPIRES_CALL -> "Umpire's call. The on-field decision stands. Not out."
        DrsVerdict.STANDS -> "Not out. The on-field decision stands."
    }
    val keptLine = if (verdict == DrsVerdict.STANDS) "The review is lost." else "The review is kept."

    // The offer's countdown, or the computer's decision.
    LaunchedEffect(stage) {
        if (stage == FieldStage.OFFER) {
            currentServices?.announceSpoken("The umpire has given $batterName not out. Do you review the $label decision? You have $reviewsText. You have ${DrsSystem.USER_DECISION_WINDOW_MS / 1000L} seconds.")
            var left = DrsSystem.USER_DECISION_WINDOW_MS
            while (left > 0L && stage == FieldStage.OFFER) {
                secondsLeft = ((left + 999L) / 1000L).toInt()
                delay(200L)
                left -= 200L
            }
            if (stage == FieldStage.OFFER) {
                tellDecision(false)
                finish(false)
            }
        } else if (stage == FieldStage.AI_DECIDING && !waitingForRemote) {
            currentServices?.announceSpoken("The umpire has given $batterName not out. $teamName are thinking about a review.")
            delay(DrsSystem.aiDecisionDelayMs())
            if (aiWants) {
                currentServices?.announceSpoken("$teamName have asked for a review.")
                delay(1200L)
                tellDecision(true)
                stage = FieldStage.PROCESS
            } else {
                currentServices?.announceSpoken("$teamName do not review.")
                delay(1200L)
                tellDecision(false)
                finish(false)
            }
        }
    }
    // Patch 418: a review another phone is deciding. This phone has nothing to roll and no answer to give: it says who is deciding, waits for the
    // server's answer, and then plays exactly what the deciding phone plays - or finishes when the answer is no. Offline, waitingForRemote is
    // false and none of this runs.
    val remoteWaitingSaid = remember { booleanArrayOf(false) }
    LaunchedEffect(stage, remoteAnswered) {
        if (!waitingForRemote || stage != FieldStage.AI_DECIDING) return@LaunchedEffect
        if (!remoteWaitingSaid[0]) {
            remoteWaitingSaid[0] = true
            currentServices?.announceSpoken("The umpire has given $batterName not out. $teamName are deciding whether to review.")
        }
        if (remoteAnswered == null) return@LaunchedEffect
        currentServices?.announceSpoken(if (remoteAnswered) "$teamName have asked for a review." else "$teamName do not review.")
        delay(1200L)
        tellDecision(remoteAnswered)
        if (remoteAnswered) stage = FieldStage.PROCESS else finish(false)
    }
    // The umpires' words: the on-field umpire refers it, the third umpire checks, one after the other, then the verdict.
    LaunchedEffect(stage) {
        if (stage == FieldStage.PROCESS) {
            val s = currentServices
            s?.sound?.playDrsReviewCheck()
            s?.sound?.startDrsReviewAudio()
            s?.umpireSay(listOf("um_review_field"), "The fielding side has asked for a review. I am referring the decision to the third umpire.")
            s?.awaitUmpire()
            for (line in steps) {
                step = line
                speakThird(s, line)
                // The ball is hitting the stumps: the bowled sound, as the third umpire's line ends.
                if (line == "Wickets: hitting.") {
                    s?.sound?.playBowledHit()
                    delay(900L)
                }
                // Patch 173: the bat is involved: your edge-of-bat sound.
                if (line.contains("There is a spike")) {
                    s?.sound?.playEdgeHit()
                    delay(900L)
                }
            }
            s?.sound?.stopDrsReviewAudio()
            stage = FieldStage.RESULT
        } else if (stage == FieldStage.RESULT) {
            val s = currentServices
            val favoursUser = (verdict == DrsVerdict.OVERTURNED) == userReviewing
            when (verdict) {
                DrsVerdict.UMPIRES_CALL -> if (userReviewing) s?.sound?.playDrsUmpiresCallAgainst() else s?.sound?.playDrsFirecracker()
                else -> if (favoursUser) s?.sound?.playDrsFirecracker() else s?.sound?.playDrsLose()
            }
            // The verdict in the third umpire's voice, then whether the review was kept.
            val clip = when (verdict) {
                DrsVerdict.OVERTURNED -> "tu_f_overturned"
                DrsVerdict.UMPIRES_CALL -> "tu_f_call"
                DrsVerdict.STANDS -> "tu_f_stands"
            }
            if (s != null && s.sound.playUmpire(clip)) {
                s.awaitUmpire()
            } else {
                s?.announceSpoken(resultLine)
                delay(1500L)
            }
            s?.announceSpoken(keptLine)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(Space.s24)
    ) {
        when (stage) {
            FieldStage.OFFER -> {
                Text("Review the not out?", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
                Spacer(modifier = Modifier.height(Space.s12))
                Text("The umpire has given $batterName not out. $bowlerName's side may ask the third umpire about the $label decision. You have $reviewsText.", style = MaterialTheme.typography.bodyLarge)
                Spacer(modifier = Modifier.height(Space.s16))
                // The two choices come first, so they are the first things reached with a screen reader.
                OutlinedButton(onClick = {
                    tellDecision(true)
                    asked = true
                    // Patch 494: with the server's verdict still to come, the checks wait for it (the effect above).
                    if (!awaitServer || serverVerdict != null) stage = FieldStage.PROCESS
                }, modifier = Modifier.fillMaxWidth().heightIn(min = Touch.large)) { Text("Review") }
                Spacer(modifier = Modifier.height(Space.s8))
                OutlinedButton(onClick = { tellDecision(false); finish(false) }, modifier = Modifier.fillMaxWidth().heightIn(min = Touch.large)) { Text("Accept the decision") }
                Spacer(modifier = Modifier.height(Space.s16))
                Text("Time left: $secondsLeft seconds.", style = MaterialTheme.typography.bodyLarge)
            }
            FieldStage.AI_DECIDING -> {
                Text("Not out", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
                Spacer(modifier = Modifier.height(Space.s12))
                Text("The umpire has given $batterName not out. $teamName are deciding whether to review.", style = MaterialTheme.typography.bodyLarge)
            }
            FieldStage.PROCESS -> {
                Text("Third umpire review", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
                Spacer(modifier = Modifier.height(Space.s12))
                Text("$who asked for a review of the not out $label decision.", style = MaterialTheme.typography.bodyLarge)
                Spacer(modifier = Modifier.height(Space.s12))
                Text(step, style = MaterialTheme.typography.titleMedium)
            }
            FieldStage.RESULT -> {
                Button(onClick = { finish(true) }, modifier = Modifier.fillMaxWidth().heightIn(min = Touch.large)) { Text("Continue") }
                Spacer(modifier = Modifier.height(Space.s24))
                Text(resultLine, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
                Spacer(modifier = Modifier.height(Space.s12))
                Text(keptLine, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}
