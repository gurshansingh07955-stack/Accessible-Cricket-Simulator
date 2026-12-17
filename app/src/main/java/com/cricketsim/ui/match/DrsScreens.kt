package com.cricketsim.ui.match

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.cricketsim.ui.accessibility.Button
import com.cricketsim.ui.accessibility.OutlinedButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.cricketsim.ui.theme.Space
import com.cricketsim.audio.LocalGameServices
import com.cricketsim.audio.UmpireLines
import com.cricketsim.logic.CommentaryCategory
import com.cricketsim.logic.DrsCase
import com.cricketsim.logic.DrsReport
import com.cricketsim.logic.DrsSystem
import com.cricketsim.logic.DrsVerdict
import kotlinx.coroutines.delay

/**
 * How a review flow ended, handed back to MatchScreen, which owns what
 * that means for the match (see MatchScreen's pendingReview handling).
 */
sealed interface DrsOutcome {
    /**
     * No review happened: the user let the 10 seconds run out or chose to
     * move on, or the AI decided not to ask. The decision stands and no
     * review is used.
     */
    object NotRequested : DrsOutcome

    /** A review was asked for and played out to this verdict. */
    data class Reviewed(val verdict: DrsVerdict, val noBall: Boolean = false) : DrsOutcome
}

private enum class DrsStage { OFFER, AI_DECIDING, PROCESS, RESULT }

/**
 * Patch 418: a review that another phone is deciding, and the answer it gave.
 *
 * In an online match the side that is not deciding a review has no dice to roll and no answer to give: it waits for the server's answer and then
 * plays exactly what the deciding phone plays, or finishes when the answer is no. [requested] is null while the other side's window is still open.
 * Absent - the default everywhere, including every offline path - these screens behave exactly as they always have, so nothing offline changes.
 */
data class RemoteReview(val requested: Boolean?)

/**
 * The whole Decision Review System flow for one dismissal, as a single
 * screen that moves through its stages itself:
 *
 *   USER out:  OFFER (10 seconds to ask, or move on) -> PROCESS -> RESULT
 *   AI out:    AI_DECIDING (under 5 seconds) -> PROCESS -> RESULT
 *              (or straight out, if the AI decides not to review)
 *
 * The result of a review is rolled ONCE, when this screen first appears
 * (DrsSystem.resolve), but nothing about it is shown or used until a
 * review is actually requested, so declining or timing out simply throws
 * it away. See DrsSystem for the rules, including why the chance depends
 * on the BATTER's timing.
 *
 * SPEECH. Each tracking step is spoken through `announceSpoken` (a
 * TalkBack announcement when a screen reader is running, otherwise the
 * game's own voice) using the step's SHORT `spoken` text, because steps
 * arrive 1.5 seconds apart and longer speech would fall behind. The full
 * `detail` text is on screen. Nothing here is also a live region, so
 * TalkBack doesn't read anything twice. Every stage swallows the system
 * back button: there is no leaving a review half way, and no back button
 * drawn either.
 *
 * TIME. Every clock here is SystemClock.elapsedRealtime, not a counter of
 * delays, so a slow frame or a busy TalkBack never stretches the 10
 * seconds. All of this is UNTESTED on a device with TalkBack.
 *
 * AUDIO (see SoundEngine's "Decision Review System" section). The ten
 * seconds of checks open with a short third-umpire tone and a heartbeat
 * plus a deliberately quiet music bed underneath it (SoundEngine
 * .startDrsReviewAudio, stopped again the moment the process ends), and
 * one line of commentary (CommentaryCategory.REVIEW_REQUESTED). The
 * verdict plays its own commentary line (REVIEW_OVERTURNED /
 * REVIEW_UMPIRES_CALL / REVIEW_STANDS, chosen purely by what happened,
 * same convention as every other category in CommentaryLibrary) and a
 * sound effect chosen by who the verdict FAVORS rather than what it is: a
 * firecracker when it favors the user, a different sound when it doesn't,
 * and a third, distinct sound for an Umpire's Call that goes against the
 * user — see DrsResultStage.
 *
 * @param reviewsRemaining the batting side's reviews left BEFORE this one.
 * @param nextBatsmanNeeded false when the dismissal ended the innings, so
 *   there is no "choose next batsman" to offer.
 */

@Composable
fun DrsReviewScreen(
    drsCase: DrsCase,
    userIsReviewing: Boolean,
    reviewsRemaining: Int,
    nextBatsmanNeeded: Boolean,
    // Patch 178: career mode, the player is not the captain and a team-mate is out: the team decides by itself whether to review (the computer's rule), nobody is asked.
    autoDecide: Boolean = false,
    // Patch 203: an online match's third umpire answers on the server, so the server sends its own report and this screen shows that one instead of working out a second answer
    // of its own. Left null, the screen works the report out itself, exactly as it always has, so offline play is untouched.
    serverReport: DrsReport? = null,
    // Patch 307: told the moment the decision is made, before the checks are played out. An online match has to answer a server, and the server's
    // clock is the ordinary match's own decision window, so the answer has to go when the person answers rather than when the whole screen is
    // finished. Null in an ordinary match, which has nobody to tell.
    onDecision: ((Boolean) -> Unit)? = null,
    // Patch 418: the answer from the phone that is deciding this review, when this one is only watching it. Null everywhere else.
    remoteReview: RemoteReview? = null,
    // Patch 494: an online match withholds the third umpire's report from the phone that has to decide until it has decided. With this set, the screen does
    // not roll a report of its own to fill the gap (it would be a different report, because DrsSystem.resolve rolls dice), and the checks wait for the
    // server's report instead. False everywhere else, so an ordinary match is untouched.
    awaitServer: Boolean = false,
    onFinished: (DrsOutcome) -> Unit
) {
    BackHandler(onBack = {})

    val currentOnFinished by rememberUpdatedState(onFinished)
    var stage by remember { mutableStateOf(if (userIsReviewing && !autoDecide) DrsStage.OFFER else DrsStage.AI_DECIDING) }
    val report = remember(drsCase, serverReport) { serverReport ?: if (awaitServer) null else DrsSystem.resolve(drsCase) }
    // Patch 494: a review has been asked for and the server's report has not arrived yet. The offer screen stays up, its buttons already spent, and the checks
    // begin the moment the report does - which is a round trip later, and nothing new is said in between.
    var asked by remember { mutableStateOf(false) }
    LaunchedEffect(report, asked) {
        if (asked && report != null && stage == DrsStage.OFFER) stage = DrsStage.PROCESS
    }

    // Guards against the button and the timer both finishing the flow.
    val finished = remember { booleanArrayOf(false) }
    // Set the instant a review is asked for, so the 10-second timer
    // expiring in the same frame can't override the request with "move on".
    val requested = remember { booleanArrayOf(false) }
    fun finish(outcome: DrsOutcome) {
        if (finished[0]) return
        finished[0] = true
        currentOnFinished(outcome)
    }

    when (stage) {
        DrsStage.OFFER -> DrsOfferStage(
            drsCase = drsCase,
            reviewsRemaining = reviewsRemaining,
            nextBatsmanNeeded = nextBatsmanNeeded,
            onRequestReview = {
                if (!finished[0]) {
                    requested[0] = true
                    // Patch 307: the decision goes out now, at the moment the ordinary match's window ends at, not at the end of the whole flow.
                    onDecision?.invoke(true)
                    asked = true
                    // Patch 494: with the server's report still to come, the checks wait for it (the effect above).
                    if (report != null) stage = DrsStage.PROCESS
                }
            },
            onMoveOn = {
                if (!requested[0]) {
                    onDecision?.invoke(false)
                    finish(DrsOutcome.NotRequested)
                }
            }
        )
        DrsStage.AI_DECIDING -> DrsAiDecidingStage(
            drsCase = drsCase,
            reviewsRemaining = reviewsRemaining,
            // Patch 418: a review another phone is deciding. Nothing is rolled here: this phone waits for the server's answer.
            remoteRequested = remoteReview?.requested,
            waitingForRemote = remoteReview != null,
            onDecided = { wantsReview ->
                // Patch 307: the same moment as the person's, so a caller hears about every review the same way.
                onDecision?.invoke(wantsReview)
                if (wantsReview) stage = DrsStage.PROCESS else finish(DrsOutcome.NotRequested)
            }
        )
        DrsStage.PROCESS -> {
            val r = report
            if (r != null) {
                DrsProcessStage(
                    drsCase = drsCase,
                    report = r,
                    onComplete = { stage = DrsStage.RESULT }
                )
            }
        }
        DrsStage.RESULT -> {
            val r = report
            if (r != null) {
                DrsResultStage(
                    drsCase = drsCase,
                    report = r,
                    userIsReviewing = userIsReviewing,
                    reviewsRemaining = reviewsRemaining,
                    nextBatsmanNeeded = nextBatsmanNeeded,
                    autoDecide = autoDecide,
                    onContinue = { finish(DrsOutcome.Reviewed(r.verdict, r.noBall)) }
                )
            }
        }
    }
}

/** The user's own batter is out: DRS or move on, within 10 seconds. */
@Composable
private fun DrsOfferStage(
    drsCase: DrsCase,
    reviewsRemaining: Int,
    nextBatsmanNeeded: Boolean,
    onRequestReview: () -> Unit,
    onMoveOn: () -> Unit
) {
    val services = LocalGameServices.current
    val currentServices by rememberUpdatedState(services)
    val currentOnMoveOn by rememberUpdatedState(onMoveOn)
    val windowSeconds = (DrsSystem.USER_DECISION_WINDOW_MS / 1000L).toInt()
    var secondsLeft by remember { mutableStateOf(windowSeconds) }
    val label = DrsSystem.labelFor(drsCase)
    val moveOnText = if (nextBatsmanNeeded) "Choose next batsman" else "Accept decision"

    LaunchedEffect(Unit) {
        currentServices?.announceSpoken(
            "${drsCase.batterName} is out, $label. Request a review, or " +
                (if (nextBatsmanNeeded) "choose the next batsman" else "accept the decision") +
                ". You have $windowSeconds seconds."
        )
        val start = SystemClock.elapsedRealtime()
        var halfwayAnnounced = false
        while (true) {
            val left = DrsSystem.USER_DECISION_WINDOW_MS - (SystemClock.elapsedRealtime() - start)
            if (left <= 0L) break
            secondsLeft = ((left + 999L) / 1000L).toInt()
            if (!halfwayAnnounced && left <= 5_000L) {
                halfwayAnnounced = true
                currentServices?.announceSpoken("5 seconds left.")
            }
            delay(200)
        }
        // The window closed with no review asked for.
        currentOnMoveOn()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(Space.s24)
    ) {
        Text(
            text = "${drsCase.batterName} is out, $label",
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() }
        )
        Spacer(modifier = Modifier.height(Space.s16))

        // The two choices come first, so they are the first things reached
        // with a screen reader while the clock is running.
        OutlinedButton(onClick = onRequestReview, modifier = Modifier.fillMaxWidth()) {
            Text("DRS review, ${DrsSystem.reviewsText(reviewsRemaining)} left")
        }
        Spacer(modifier = Modifier.height(Space.s8))
        OutlinedButton(onClick = onMoveOn, modifier = Modifier.fillMaxWidth()) {
            Text(moveOnText)
        }
        Spacer(modifier = Modifier.height(Space.s16))

        Text("Time left: ${countOf(secondsLeft, "second")}.", style = MaterialTheme.typography.bodyLarge)
        Text(
            "Your timing on that shot was ${DrsSystem.timingWord(drsCase.timingTier)}.",
            style = MaterialTheme.typography.bodyMedium
        )
        Text("Bowler: ${drsCase.bowlerName}.", style = MaterialTheme.typography.bodyMedium)
    }
}

/** The AI's batter is out: it takes a few seconds, under five, to decide. */
@Composable
private fun DrsAiDecidingStage(
    drsCase: DrsCase,
    reviewsRemaining: Int,
    // Patch 418: the answer from the phone that is deciding this review, or null while its window is still open. waitingForRemote is false
    // offline, where the computer's own rule decides here, and that path is untouched.
    remoteRequested: Boolean? = null,
    waitingForRemote: Boolean = false,
    onDecided: (Boolean) -> Unit
) {
    val services = LocalGameServices.current
    val currentServices by rememberUpdatedState(services)
    val currentOnDecided by rememberUpdatedState(onDecided)
    // Both settled up front, so what happens is fixed the moment the wait begins. No dice are rolled for a review another phone is deciding:
    // the answer guessed here used to contradict the server, and this phone announced "No review." over a review that was really happening.
    val wantsReview = remember { !waitingForRemote && com.cricketsim.logic.UmpireDecisions.aiBatterWantsReview(drsCase, reviewsRemaining) }
    val delayMs = remember { DrsSystem.aiDecisionDelayMs() }
    val label = DrsSystem.labelFor(drsCase)

    LaunchedEffect(Unit) {
        currentServices?.announceSpoken(
            "${drsCase.batterName} is out, $label. ${drsCase.reviewingTeamName} are deciding whether to review."
        )
        if (waitingForRemote) return@LaunchedEffect
        delay(delayMs)
        currentServices?.announceSpoken(
            if (wantsReview) "${drsCase.reviewingTeamName} have asked for a review." else "No review."
        )
        currentOnDecided(wantsReview)
    }
    // Patch 418: the other phone's answer arrives after this screen has drawn, so it is watched as well as read.
    LaunchedEffect(remoteRequested) {
        if (!waitingForRemote || remoteRequested == null) return@LaunchedEffect
        currentServices?.announceSpoken(
            if (remoteRequested) "${drsCase.reviewingTeamName} have asked for a review." else "No review."
        )
        currentOnDecided(remoteRequested)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(Space.s24)
    ) {
        Text(
            text = "${drsCase.batterName} is out, $label",
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() }
        )
        Spacer(modifier = Modifier.height(Space.s16))
        Text(
            "${drsCase.reviewingTeamName} are deciding whether to review.",
            style = MaterialTheme.typography.bodyLarge
        )
        Text(
            "${DrsSystem.reviewsText(reviewsRemaining)} left.",
            style = MaterialTheme.typography.bodyMedium
        )
    }
}

/** The ten seconds of checks: each step appears, and is spoken, in turn. */
@Composable
private fun DrsProcessStage(
    drsCase: DrsCase,
    report: DrsReport,
    onComplete: () -> Unit
) {
    val services = LocalGameServices.current
    val currentServices by rememberUpdatedState(services)
    val currentOnComplete by rememberUpdatedState(onComplete)
    var elapsedMs by remember { mutableStateOf(0L) }
    val label = DrsSystem.labelFor(drsCase)

    LaunchedEffect(Unit) {
        // The moment a review actually begins: the third umpire's checking
        // tone, the heartbeat and the (deliberately quiet) music bed, and
        // one line of commentary. All three sounds are stopped together
        // when the process ends, a few lines down.
        currentServices?.sound?.playDrsReviewCheck()
        currentServices?.sound?.startDrsReviewAudio()
        currentServices?.sound?.enqueueCommentary(CommentaryCategory.REVIEW_REQUESTED)

        // The on-field umpire refers the decision, then the third umpire speaks each check in his own voice, one after
        // the other: a step appears as its line begins and the next waits until he has finished (so the voice and the
        // screen never fall out of step). With no recording the phone's voice reads the line, 1.5 seconds apart.
        currentServices?.umpireSay(listOf("um_review"), "The decision has been referred to the third umpire.")
        currentServices?.awaitUmpire()
        val steps = report.steps
        for ((index, step) in steps.withIndex()) {
            elapsedMs = (index + 1) * DrsSystem.REVIEW_DURATION_MS / steps.size
            // Patch 173: the TV director cues the view first ("Front on view, showing in three, two, one."), then the third umpire speaks what it shows.
            currentServices?.directorCue(step.spoken)
            val clip = UmpireLines.thirdClipFor(step.spoken)
            val services = currentServices
            if (services != null && clip != null && services.sound.playUmpire(clip)) {
                services.awaitUmpire()
                delay(350)
            } else {
                services?.announceSpoken(step.spoken)
                delay(1500)
            }
            // The ball is hitting the stumps: the bowled sound, as the third umpire's line ends.
            if (step.spoken == "Wickets: hitting.") {
                currentServices?.sound?.playBowledHit()
                delay(900)
            }
            // Patch 173: the bat is involved (a spike, in an LBW or a caught-behind review): your edge-of-bat sound, the way the bowled sound plays at "hitting".
            if (step.spoken.contains("There is a spike")) {
                currentServices?.sound?.playEdgeHit()
                delay(900)
            }
            // Patch 173: the rare no ball: the on-field umpire signals it.
            if (report.noBall && step.spoken.contains("No ball!")) {
                currentServices?.umpireSay(listOf("um_no_ball"), "No ball!")
                currentServices?.awaitUmpire()
            }
        }
        elapsedMs = DrsSystem.REVIEW_DURATION_MS
        currentServices?.sound?.stopDrsReviewAudio()
        currentOnComplete()
    }

    val secondsLeft = ((DrsSystem.REVIEW_DURATION_MS - elapsedMs + 999L) / 1000L).toInt()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(Space.s24)
    ) {
        Text(
            text = "Decision review",
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() }
        )
        Text(
            "$label decision against ${drsCase.batterName}.",
            style = MaterialTheme.typography.bodyLarge
        )
        Spacer(modifier = Modifier.height(Space.s12))
        DrsProgressBar(fraction = elapsedMs.toFloat() / DrsSystem.REVIEW_DURATION_MS.toFloat())
        Spacer(modifier = Modifier.height(Space.s4))
        Text("Time remaining: ${countOf(secondsLeft, "second")}.", style = MaterialTheme.typography.bodyMedium)
        Spacer(modifier = Modifier.height(Space.s16))

        // Patch 475: where the ball pitched, drawn, while the review plays out. It is the delivery's own line and its own length band, so the
        // picture shows what the tracking is talking about and nothing else. AimPitchView clears itself from the accessibility tree, so it adds
        // no stop, no label and no reading; the steps below say what the tracking found. With Graphics off it is not composed at all.
        val reviewDelivery = drsCase.delivery
        val reviewLength = reviewDelivery?.let { lengthFractionOf(it.actualLength) }
        if (services?.settings?.graphics == true && reviewDelivery != null && reviewLength != null) {
            AimPitchView(line = reviewDelivery.line, lengthFraction = reviewLength)
            Spacer(modifier = Modifier.height(Space.s16))
        }

        report.steps.filter { it.atMs <= elapsedMs }.forEach { step ->
            Text(step.title, style = MaterialTheme.typography.titleSmall)
            Text(step.detail, style = MaterialTheme.typography.bodyMedium)
            Spacer(modifier = Modifier.height(Space.s12))
        }
    }
}

/**
 * Patch 475: a length band's place on the pitch, as the fraction the aim drawing takes. The band is the engine's own; this only asks it where it
 * sits, so a good length is drawn where the engine says a good length is. A mis-executed length (a full toss, a long hop) belongs to no band, and
 * then nothing is drawn rather than a guess.
 */
private fun lengthFractionOf(length: com.cricketsim.logic.DeliveryLength): Float? =
    com.cricketsim.logic.BowlingSystem.LENGTH_BANDS
        .firstOrNull { it.value == length }
        ?.let { ((it.rangeStart + it.rangeEnd) / 2.0).toFloat() }

/** The verdict, what it means for the reviews, and the one way forward. */
@Composable
private fun DrsResultStage(
    drsCase: DrsCase,
    report: DrsReport,
    userIsReviewing: Boolean,
    reviewsRemaining: Int,
    nextBatsmanNeeded: Boolean,
    autoDecide: Boolean = false,
    onContinue: () -> Unit
) {
    val services = LocalGameServices.current
    val currentServices by rememberUpdatedState(services)

    // Only a decision that stands outright costs a review.
    val remainingAfter = if (report.verdict == DrsVerdict.STANDS) reviewsRemaining - 1 else reviewsRemaining
    // "You" only when the user made the decision himself; a review the team took for him (patch 178) is named after the team. The sounds still follow userIsReviewing (who it favours).
    val you = userIsReviewing && !autoDecide
    val who = if (you) "You" else drsCase.reviewingTeamName
    val keep = if (you) "You keep" else "${drsCase.reviewingTeamName} keep"
    val left = if (you) "You have" else "${drsCase.reviewingTeamName} have"
    val reviewLine = when (report.verdict) {
        DrsVerdict.OVERTURNED ->
            "Review successful. ${drsCase.batterName} is not out. $keep the review. " +
                "$left ${countOf(remainingAfter, "review")} left."
        DrsVerdict.UMPIRES_CALL ->
            "Umpire's call. $keep the review. $left ${countOf(remainingAfter, "review")} left."
        DrsVerdict.STANDS ->
            "Review unsuccessful. $who lose the review. $left ${countOf(remainingAfter, "review")} left."
    }

    // The user faces the next ball if they survive; otherwise picks a
    // replacement (unless that was the last wicket). The AI's side just continues.
    val buttonText = if (you && report.verdict != DrsVerdict.OVERTURNED && nextBatsmanNeeded) {
        "Choose next batsman"
    } else {
        "Continue"
    }

    LaunchedEffect(Unit) {
        // The commentary category reflects what HAPPENED (same convention
        // as every other category in CommentaryLibrary — a wicket line
        // plays the same regardless of which side is happy about it); the
        // sound effect reflects who it FAVORS, which is what the user
        // asked to hear distinctly. Out stands and benefits whichever side
        // is bowling; overturned benefits whichever side is batting.
        val sound = currentServices?.sound
        sound?.enqueueCommentary(
            when (report.verdict) {
                DrsVerdict.OVERTURNED -> CommentaryCategory.REVIEW_OVERTURNED
                DrsVerdict.UMPIRES_CALL -> CommentaryCategory.REVIEW_UMPIRES_CALL
                DrsVerdict.STANDS -> CommentaryCategory.REVIEW_STANDS
            }
        )
        when (report.verdict) {
            DrsVerdict.OVERTURNED -> if (userIsReviewing) sound?.playDrsFirecracker() else sound?.playDrsLose()
            DrsVerdict.STANDS -> if (userIsReviewing) sound?.playDrsLose() else sound?.playDrsFirecracker()
            DrsVerdict.UMPIRES_CALL -> if (userIsReviewing) sound?.playDrsUmpiresCallAgainst() else sound?.playDrsFirecracker()
        }
        // The third umpire gives the verdict in his own voice; the explanation and the review count follow in the phone's voice.
        val verdictClip = when (report.verdict) {
            DrsVerdict.OVERTURNED -> "tu_overturned"
            DrsVerdict.UMPIRES_CALL -> "tu_umpires_call"
            DrsVerdict.STANDS -> "tu_stands"
        }
        val verdictServices = currentServices
        if (verdictServices != null && verdictServices.sound.playUmpire(verdictClip)) {
            verdictServices.awaitUmpire()
            verdictServices.announceSpoken("${report.explanation} $reviewLine")
        } else {
            verdictServices?.announceSpoken("${report.headline} ${report.explanation} $reviewLine")
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(Space.s24)
    ) {
        Text(
            text = report.headline,
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() }
        )
        Spacer(modifier = Modifier.height(Space.s8))
        Text(report.explanation, style = MaterialTheme.typography.bodyLarge)
        Spacer(modifier = Modifier.height(Space.s8))
        Text(reviewLine, style = MaterialTheme.typography.bodyMedium)
        Spacer(modifier = Modifier.height(Space.s24))
        Button(onClick = onContinue, modifier = Modifier.fillMaxWidth()) {
            Text(buttonText)
        }
    }
}

/** A plain filled bar. Its semantics are cleared so a screen reader never chatters about progress. */
@Composable
private fun DrsProgressBar(fraction: Float) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(Space.s8)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clearAndSetSemantics { }
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .fillMaxHeight()
                .background(MaterialTheme.colorScheme.primary)
        )
    }
}
