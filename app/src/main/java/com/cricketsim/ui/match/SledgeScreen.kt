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
import com.cricketsim.logic.CareerSledge
import com.cricketsim.ui.accessibility.Button
import com.cricketsim.ui.custom.OptionButton
import com.cricketsim.ui.theme.Space
import com.cricketsim.ui.theme.Touch

/**
 * CAREER MODE: the opposition has a word, and he answers it (patch 511; logic/CareerSledge.kt).
 *
 * TWO STEPS, ONE PAGE. First the sledge, read out as the page appears, and three answers to choose between - each one says its
 * tone, the way a press-conference answer does, because the tone is the choice as much as the words are. Then what he said and
 * what came back to it, in one announcement, and one button to carry on with the match. The silence answer is always there, so
 * there is always a way past the page that costs him nothing.
 *
 * WHAT IT SOUNDS LIKE. The words go through [speak], which the match screen points at the match's own voice path, so a sledge
 * waits for the commentary to finish rather than landing on top of the ball it is about. Nothing here is a recording: the
 * lines are written in the app (logic/CareerSledge.kt) and said by the phone, which is the same route a career milestone or a
 * press-conference line takes when its clip is not in the pack.
 *
 * NOTHING IN THE MATCH CHANGES: this is talk. No run, no wicket, no rating, no confidence, no selection.
 */
@Composable
fun SledgeScreen(sledge: CareerSledge.Sledge, speak: (String) -> Unit, onDone: () -> Unit) {
    var chosen by remember(sledge) { mutableStateOf<CareerSledge.Reply?>(null) }
    // The sledge itself, once, as the page appears.
    LaunchedEffect(sledge) { speak(sledge.spoken) }
    // His answer and what came back to it, once, as one announcement.
    LaunchedEffect(chosen) { chosen?.let { speak(it.spoken) } }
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
