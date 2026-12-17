package com.cricketsim.online

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.cricketsim.audio.LocalGameServices
import com.cricketsim.logic.IntentDirection
import com.cricketsim.logic.RunChance
import com.cricketsim.logic.RunDecisions
import com.cricketsim.ui.accessibility.Button
import com.cricketsim.ui.accessibility.OutlinedButton
import com.cricketsim.ui.match.RunGroundView
import com.cricketsim.ui.match.detectRunSwipe
import com.cricketsim.ui.theme.Space
import com.cricketsim.ui.theme.Touch
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

// Patch 493: the same swipe distance and the same running sound as the ordinary page (ui/match/RunScreens.kt), so the two pages are the same page to a hand and to an ear.
private val RUN_SWIPE_THRESHOLD_DP = Space.s24
private const val RUN_STEPS_MS = 1900L

/**
 * Patch 493: the run page in an online match, where the SERVER makes the throw.
 *
 * The ordinary page (ui/match/RunScreens.kt) rolls the throw itself: the phone decides whether the fielder hits the stumps, how many overthrows there are and
 * whether the batter is out, and only then tells the server. That meant a phone could claim a run out it never got, or wave away the one it did, and the server
 * had no way to know. Here the phone says one thing only - he is going for the next run, or he is staying - and the server makes the throw (OnlineMatch.runAttempt)
 * and says what happened. Every line after the opening one is the server's own words, in the ordinary page's own voice, because the server words them with the
 * same functions this page used to call (RunDecisions.afterRun, overthrowPrompt, overthrowEnd).
 *
 * The page is the ordinary one, line for line: the same box, the same two buttons, the same five-second clock, the same spoken lines and the same labels, because
 * he hears this page rather than seeing it and nothing about it may change under him. What is different is only WHEN it speaks: after "Yes!" and the sound of the
 * batters running, the throw's line waits for the server, which is the moment the ordinary page spends working the throw out on the phone.
 *
 * [step] is the server's state for the page: which answer it is on, what to say, and whether the page is over. It is null only on an older server, and the caller
 * draws its own page for that.
 */
@Composable
internal fun OnlineRunPage(
    chance: RunChance,
    byButtons: Boolean,
    step: RunStep?,
    onAnswer: (Boolean) -> Unit,
    onPlayed: () -> Unit
) {
    val services = LocalGameServices.current
    val sound = services?.sound
    val scope = rememberCoroutineScope()
    val currentAnswer by rememberUpdatedState(onAnswer)
    val currentPlayed by rememberUpdatedState(onPlayed)
    // What is on the page, in the ordinary page's own words: the opening line from the chance, then the server's line for each answer.
    var shown by remember(chance) { mutableStateOf(RunDecisions.opening(chance, byButtons)) }
    var secondsLeft by remember(chance) { mutableStateOf(0) }
    // The answer has been given and the page is waiting on the server, so the five seconds do not run on under it.
    var deciding by remember(chance) { mutableStateOf(false) }
    var finished by remember(chance) { mutableStateOf(false) }
    // The step whose words have already been said, so a view that arrives again does not say the same line twice.
    var saidStep by remember(chance) { mutableStateOf(-1) }
    val n = step?.n ?: 0
    val over = step?.over == true
    val runs = step?.runs ?: 0
    val overthrows = step?.overthrows ?: 0
    val overLeft = step?.overLeft ?: 0

    // [maxMs]: the lines that end the page are only waited for briefly (patch 150): the page used to sit still until the whole sentence had been spoken.
    suspend fun say(text: String, maxMs: Long = 15_000L) {
        val phone = services?.phoneSpeech ?: return
        withTimeoutOrNull(maxMs) {
            suspendCancellableCoroutine<Unit> { cont ->
                phone.speak(text) { if (cont.isActive) cont.resume(Unit) }
                cont.invokeOnCancellation { phone.stop() }
            }
        }
    }

    // The recorded "Yes!" / "No!" (run_yes and run_no in the audio pack, the player's voice); the phone's own voice says [fallback] if the clip is missing
    // or sound effects are off. Waits until the clip has finished, so the next line does not cut it off.
    suspend fun call(clip: String, fallback: String) {
        if (sound != null && sound.playPress(clip)) {
            val until = System.currentTimeMillis() + 2500L
            delay(150L)
            while (sound.isPressSpeaking() && System.currentTimeMillis() < until) delay(50L)
        } else {
            say(fallback)
        }
    }

    fun answer(attempt: Boolean, timedOut: Boolean) {
        if (finished || deciding) return
        deciding = true
        scope.launch {
            if (!attempt) {
                val line = if (timedOut) "Time is up. No run." else "No!"
                sound?.vibrate(350)
                shown = line
                if (timedOut) say(line, 2000L) else call("run_no", line)
                finished = true
                currentAnswer(false)
                return@launch
            }
            sound?.vibrate(60, 40, 160)
            shown = "Yes!"
            call("run_yes", "Yes!")
            // Patch 176: the batters run, before the throw is described. It covers the moment the server takes to make the throw.
            if (sound?.playRunSteps() == true) delay(RUN_STEPS_MS)
            currentAnswer(true)
        }
    }

    BackHandler { }

    // The words for this step. The opening is the page's own (the ordinary page says the same line from the same chance); every line after it is the server's.
    // A page that is over says its last line, then tells the server it has been played, and the ball behind it is counted then.
    LaunchedEffect(n, over) {
        if (saidStep == n) return@LaunchedEffect
        saidStep = n
        deciding = false
        val text = if (n == 0) RunDecisions.opening(chance, byButtons) else (step?.said ?: "")
        if (text.isNotEmpty()) {
            shown = text
            say(text, if (over) 2500L else 15_000L)
        }
        if (over) {
            finished = true
            currentPlayed()
            return@LaunchedEffect
        }
        if (finished || deciding) return@LaunchedEffect
        secondsLeft = 0
        for (s in RunDecisions.DECISION_SECONDS downTo 1) {
            secondsLeft = s
            delay(1000L)
            if (finished || deciding) return@LaunchedEffect
        }
        secondsLeft = 0
        // No answer in five seconds is no run, exactly as the ordinary page has it.
        answer(false, true)
    }

    // Swipes only when he chose gestures; with buttons chosen the page ignores touches outside the buttons.
    val swipeModifier = if (byButtons) Modifier else Modifier.pointerInput(chance) {
        detectRunSwipe(RUN_SWIPE_THRESHOLD_DP.toPx()) { direction ->
            when (direction) {
                IntentDirection.UP -> answer(true, false)
                IntentDirection.DOWN -> answer(false, false)
                else -> Unit
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(Space.s16)) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .then(swipeModifier)
                .semantics {
                    contentDescription = when {
                        overLeft > 0 && byButtons -> "Overthrow! The ball is loose. Choose Run or Stay."
                        overLeft > 0 -> "Overthrow! The ball is loose. Swipe up with two fingers to run again, down with two fingers to stay."
                        byButtons && chance.partnerCall -> "Your partner calls for a run. Choose Accept the run or Refuse the run."
                        byButtons -> "Running decision. Choose Run or Stay."
                        chance.partnerCall -> "Your partner calls for a run. Swipe up with two fingers to accept, down with two fingers to refuse."
                        else -> "Running decision. Swipe up with two fingers to run, down with two fingers to stay."
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            // Purely visual: the phone's voice does the talking, so a screen reader must not read this a second time.
            Column(
                modifier = Modifier.clearAndSetSemantics { },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Space.s8)
            ) {
                // Patch 473: the drawing, as the ordinary page draws it. An online match sends no sector, so the ball is not drawn - the same as before this patch.
                if (services?.settings?.graphics == true) {
                    RunGroundView(sector = null, depth = chance.depth)
                }
                Text(
                    if (overLeft > 0) "Overthrow! Run again?" else if (chance.partnerCall) "Your partner calls" else "Take a run?",
                    style = MaterialTheme.typography.headlineMedium
                )
                Text("Runs so far: ${runs + overthrows}", style = MaterialTheme.typography.titleMedium)
                Text(shown, style = MaterialTheme.typography.titleMedium)
                Text(if (secondsLeft > 0) "Time left: $secondsLeft" else "", style = MaterialTheme.typography.headlineSmall)
            }
        }
        if (byButtons) {
            Spacer(modifier = Modifier.height(Space.s8))
            Button(
                onClick = { answer(true, false) },
                modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)
            ) { Text(if (chance.partnerCall) "Accept the run" else "Run") }
            Spacer(modifier = Modifier.height(Space.s8))
            OutlinedButton(
                onClick = { answer(false, false) },
                modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)
            ) { Text(if (chance.partnerCall) "Refuse the run" else "Stay, no run") }
        }
    }
}
