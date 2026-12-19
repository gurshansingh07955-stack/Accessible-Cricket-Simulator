package com.cricketsim.ui.match

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.cricketsim.audio.AiCommentaryMode
import com.cricketsim.audio.LocalGameServices
import com.cricketsim.logic.CareerSledge
import com.cricketsim.ui.accessibility.Button
import com.cricketsim.ui.custom.OptionButton
import com.cricketsim.ui.theme.Space
import com.cricketsim.ui.theme.Touch
import kotlinx.coroutines.delay

/**
 * CAREER MODE: the opposition has a word, and he answers it (patch 511; logic/CareerSledge.kt).
 *
 * TWO STEPS, ONE PAGE. First the sledge, read out as the page appears, and three answers to choose between - each one says its
 * tone, the way a press-conference answer does, because the tone is the choice as much as the words are. Then his answer, and the
 * box's reaction to it, and one button to carry on with the match. The silence answer is always there, so there is always a way
 * past the page that costs him nothing.
 *
 * WHO ANSWERS, PATCH 512. With the commentary on, the two men in the box answer: the page calls [react] a beat after he chooses,
 * and MatchAudioDirector plays the reaction family - the lead calls the moment and the co-commentator adds the colour - in their
 * own recorded voices. His own words are not read back to him, because he has just heard them as the button he pressed, and one
 * voice at a time is the whole rule of this screen. With the commentary off there is no box to answer, so his answer and the
 * opponent's reply to it are spoken by the phone instead, exactly as patch 511 did it.
 *
 * NOTHING IN THE MATCH CHANGES: this is talk. No run, no wicket, no rating, no confidence, no selection.
 */
@Composable
fun SledgeScreen(
    sledge: CareerSledge.Sledge,
    speak: (String) -> Unit,
    react: () -> Unit,
    onDone: () -> Unit
) {
    val services = LocalGameServices.current
    // Patch 512: whether the box can answer for the opponent (see this screen's doc comment).
    val commentaryOn = services?.settings?.aiCommentaryMode != AiCommentaryMode.OFF
    var chosen by remember(sledge) { mutableStateOf<CareerSledge.Reply?>(null) }
    // The sledge itself, once, as the page appears.
    LaunchedEffect(sledge) { speak(sledge.spoken) }
    LaunchedEffect(chosen) {
        val answer = chosen ?: return@LaunchedEffect
        if (commentaryOn) {
            // Patch 512: a beat after the button, so the reaction does not land on the last word of the sledge itself.
            delay(REACTION_DELAY_MS)
            react()
        } else {
            speak(answer.spoken)
        }
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(Space.s24)
    ) {
        Text(
            text = "The opposition has a word",
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() }
        )
        Spacer(modifier = Modifier.height(Space.s12))
        Text(text = sledge.spoken, style = MaterialTheme.typography.bodyLarge)
        Spacer(modifier = Modifier.height(Space.s16))
        val answer = chosen
        if (answer == null) {
            Text(text = "Choose your answer.", style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(Space.s8))
            sledge.replies.forEach { reply ->
                OptionButton(
                    title = if (reply.isSilence) "Say nothing." else reply.words,
                    description = "Tone: ${reply.tone}.",
                    enabled = true,
                    emphasised = false
                ) { chosen = reply }
                Spacer(modifier = Modifier.height(Space.s8))
            }
        } else {
            Text(
                text = if (answer.isSilence) "You say nothing." else "You say: ${answer.words}",
                style = MaterialTheme.typography.bodyLarge
            )
            Spacer(modifier = Modifier.height(Space.s8))
            Text(text = "He says: ${answer.comeback}", style = MaterialTheme.typography.bodyLarge)
            Spacer(modifier = Modifier.height(Space.s16))
            Button(onClick = onDone, modifier = Modifier.fillMaxWidth().heightIn(min = Touch.large)) {
                Text("Back to the match")
            }
        }
    }
}

/** Patch 512: how long the button has to settle before the box answers. The page is paused, so a beat too long is better than talking over him. */
private const val REACTION_DELAY_MS = 700L
