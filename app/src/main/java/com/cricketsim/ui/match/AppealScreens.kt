package com.cricketsim.ui.match

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import com.cricketsim.ui.accessibility.Button
import androidx.compose.material3.MaterialTheme
import com.cricketsim.ui.accessibility.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.cricketsim.ui.theme.Space
import com.cricketsim.audio.LocalGameServices
import com.cricketsim.logic.DismissalType
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The APPEAL, which comes before the umpire's decision (and before any review), for EVERY kind of dismissal:
 * LBW, caught, caught and bowled, stumped, run out and bowled.
 *
 *  - You are BOWLING and a wicket has fallen: this screen describes what happened and asks you to appeal. You have
 *    fifteen seconds. Appeal and the fielders' appeal sound plays, then the umpire gives it out (the batter may then review,
 *    where the review rules allow it). Do not appeal and the umpire says not out and play goes on: the batter survives that ball.
 *  - You are BATTING: the computer side appeals by itself (the appeal sound), the umpire gives you out, and you may review as before.
 *  - BOWLED (the stumps are hit) is never in doubt: it is appealed automatically, for you as well.
 *
 * The umpire speaks in his own recorded voice (audio/UmpireLines.kt, "um_out" and the like).
 */
const val APPEAL_WINDOW_MS = 15_000L

private fun describe(kind: DismissalType, batter: String, bowler: String): String = when (kind) {
    DismissalType.LBW -> "The ball has hit $batter on the pad."
    DismissalType.CAUGHT -> "$batter has hit it in the air and the fielders have taken a catch."
    DismissalType.CAUGHT_AND_BOWLED -> "$batter has hit it straight back and $bowler has taken the catch."
    DismissalType.STUMPED -> "$batter has missed it, stepped out of the crease, and the keeper has whipped off the bails."
    DismissalType.RUN_OUT -> "A direct hit! $batter looks short of the crease."
    DismissalType.BOWLED -> "The stumps are hit! $batter is bowled."
    // Patch 600: a retirement is not appealable, so this screen is never opened for one. If it ever is, it says the plain
    // truth rather than guessing at an appeal.
    DismissalType.RETIRED_HURT -> "$batter has retired hurt."
}

private fun titleFor(kind: DismissalType, userChooses: Boolean): String = when (kind) {
    DismissalType.LBW -> "Appeal for LBW"
    DismissalType.CAUGHT -> "Appeal for a catch"
    DismissalType.CAUGHT_AND_BOWLED -> "Appeal for caught and bowled"
    DismissalType.STUMPED -> "Appeal for a stumping"
    DismissalType.RUN_OUT -> "Appeal for a run out"
    DismissalType.BOWLED -> if (userChooses) "Bowled" else "Bowled!"
    // Patch 600: not appealable, so this title is never shown for a retirement. Plain if it ever is.
    DismissalType.RETIRED_HURT -> "Retired hurt"
}

@Composable
fun AppealScreen(
    userIsBowling: Boolean,
    kind: DismissalType,
    bowlerName: String,
    batterName: String,
    onDecided: (appealed: Boolean) -> Unit,
    // Patch 142: the umpire's answer to an appeal, decided before the screen opens (UmpireDecisions): out, or not out.
    // Patch 494: null when the server has not sent it yet. An online match withholds it from the side that has to decide until that side has decided, so the
    // screen waits for it before it speaks. An ordinary match, and the phone that is only watching, always have it.
    umpireOut: Boolean? = true,
    // Patch 142: the catch is the keeper's, behind the stumps: an appeal for caught behind.
    caughtBehind: Boolean = false,
    // Patch 494: the umpire's line has been played out, so an online match may apply the appeal now. Null in an ordinary match, which needs no telling.
    onPlayed: (() -> Unit)? = null
) {
    BackHandler(onBack = {})
    val services = LocalGameServices.current
    val currentServices by rememberUpdatedState(services)
    val currentOnDecided by rememberUpdatedState(onDecided)
    val currentOnPlayed by rememberUpdatedState(onPlayed)
    val currentUmpireOut by rememberUpdatedState(umpireOut)
    val scope = rememberCoroutineScope()
    var decided by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var secondsLeft by remember { mutableStateOf((APPEAL_WINDOW_MS / 1000L).toInt()) }
    // The user chooses only when he is bowling and the dismissal is open to doubt.
    val userChooses = userIsBowling && kind != DismissalType.BOWLED
    val what = if (caughtBehind) "The ball has passed the bat and the keeper has taken it. Was there an edge?" else describe(kind, batterName, bowlerName)

    // Patch 494: the umpire's answer, when it has not arrived yet. It is on the phone before the screen opens in an ordinary match, so this returns at once
    // there; online it comes back with the answer to the appeal, which is a round trip later. Ten seconds is only what happens when the server says nothing.
    suspend fun awaitUmpireOut(): Boolean? {
        var waited = 0L
        while (currentUmpireOut == null && waited < 10_000L) {
            delay(100L)
            waited += 100L
        }
        return currentUmpireOut
    }

    fun decide(appealed: Boolean) {
        if (decided) return
        decided = true
        scope.launch {
            val s = currentServices
            if (appealed) {
                status = "Howzat! The fielders appeal."
                s?.sound?.playAppeal()
                delay(1700L)
                if (currentUmpireOut == null) {
                    // Patch 494: an online match does not put the umpire's answer on this phone until this side has answered, so the answer goes first and
                    // the umpire's line waits for it. The words, and the order they are said in, are the same as they have always been; only the moment moves.
                    currentOnDecided(true)
                    when (awaitUmpireOut()) {
                        true -> s?.umpireSay(listOf(listOf("um_out", "um_out2").random()), "Out!")
                        false -> s?.umpireSay(listOf(listOf("um_not_out", "um_not_out2").random()), "Not out. The appeal is turned down.")
                        // The server never said: nothing is guessed here, and the match's own next screen says what happened.
                        null -> Unit
                    }
                    s?.awaitUmpire()
                    currentOnPlayed?.invoke()
                    return@launch
                }
                if (currentUmpireOut == true) {
                    s?.umpireSay(listOf(listOf("um_out", "um_out2").random()), "Out!")
                } else {
                    s?.umpireSay(listOf(listOf("um_not_out", "um_not_out2").random()), "Not out. The appeal is turned down.")
                }
                s?.awaitUmpire()
            } else {
                status = "No appeal."
                s?.umpireSay(listOf(listOf("um_not_out", "um_not_out2").random()), "Not out.")
                s?.awaitUmpire()
            }
            currentOnDecided(appealed)
        }
    }

    LaunchedEffect(Unit) {
        if (userChooses) {
            currentServices?.announceSpoken("$what Appeal, or let it go. You have ${APPEAL_WINDOW_MS / 1000L} seconds.")
            var left = APPEAL_WINDOW_MS
            while (left > 0L && !decided) {
                secondsLeft = ((left + 999L) / 1000L).toInt()
                delay(200L)
                left -= 200L
            }
            // The window closed with no appeal.
            decide(false)
        } else {
            currentServices?.announceSpoken(what + " The fielding side appeal.")
            delay(400L)
            decide(true)
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(Space.s24)) {
        Text(
            text = if (caughtBehind) "Appeal for caught behind" else titleFor(kind, userChooses),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() }
        )
        Spacer(modifier = Modifier.height(Space.s12))
        if (userChooses) {
            Text("$what Do you appeal?", style = MaterialTheme.typography.bodyLarge)
            Spacer(modifier = Modifier.height(Space.s16))
            // The two choices come first, so they are the first things reached with a screen reader.
            Button(onClick = { decide(true) }, enabled = !decided, modifier = Modifier.fillMaxWidth()) { Text("Appeal!") }
            Spacer(modifier = Modifier.height(Space.s8))
            OutlinedButton(onClick = { decide(false) }, enabled = !decided, modifier = Modifier.fillMaxWidth()) {
                Text("Don't appeal")
            }
            Spacer(modifier = Modifier.height(Space.s16))
            Text("Time left: $secondsLeft seconds.", style = MaterialTheme.typography.bodyLarge)
        } else {
            Text("$what The fielding side appeal. The umpire is deciding.", style = MaterialTheme.typography.bodyLarge)
        }
        if (status.isNotEmpty()) {
            Spacer(modifier = Modifier.height(Space.s16))
            Text(status, style = MaterialTheme.typography.titleMedium)
        }
    }
}
