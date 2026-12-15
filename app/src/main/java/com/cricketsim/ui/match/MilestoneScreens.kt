package com.cricketsim.ui.match

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.cricketsim.ui.accessibility.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.cricketsim.ui.theme.Corners
import com.cricketsim.ui.theme.LineWidth
import com.cricketsim.ui.theme.Space
import com.cricketsim.ui.theme.Touch
import com.cricketsim.audio.LocalGameServices
import com.cricketsim.logic.Milestones
import kotlinx.coroutines.delay

/**
 * The pop-up for a career milestone (patch 139; logic/Milestones.kt): the heading ("Fifty!", "Hat-trick!"), the figures, and one OK button.
 * As it appears the crowd applauds (the press conference's applause) and, a moment after the ball's own announcement so it does not cut it off,
 * the same words are spoken. Pressing OK (or Back) carries on with the match.
 */
@Composable
fun MilestoneScreen(milestone: Milestones.Milestone, onOk: () -> Unit) {
    val services = LocalGameServices.current
    LaunchedEffect(milestone) {
        services?.sound?.playPressRoom("press_applause")
        delay(1300L)
        services?.announceSpoken(milestone.spoken)
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(Space.s24)
    ) {
        Text(
            text = milestone.title,
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.semantics { heading() }
        )
        Spacer(modifier = Modifier.height(Space.s12))
        // Patch 481: the milestone, drawn, from the fields patch 480 records: the figure as the biggest thing on the card, what it is, and whose it is.
        // Cleared from the accessibility tree as a whole, so it adds no stop, no label and no reading; the heading and the lines below say all of it.
        // It is drawn only when Graphics is on and only for a milestone whose kind and figure are recorded - an online pop-up, which arrives as words
        // from the server, gets kind UNKNOWN and is left as words rather than guessed at.
        if (LocalGameServices.current?.settings?.graphics == true &&
            milestone.kind != Milestones.MilestoneKind.UNKNOWN && milestone.figure != null
        ) {
            MilestoneCard(milestone = milestone)
            Spacer(modifier = Modifier.height(Space.s16))
        }
        milestone.lines.forEach { line ->
            Text(text = line, style = MaterialTheme.typography.bodyLarge)
            Spacer(modifier = Modifier.height(Space.s8))
        }
        Spacer(modifier = Modifier.height(Space.s16))
        Button(onClick = onOk, modifier = Modifier.fillMaxWidth().heightIn(min = Touch.large)) { Text("OK") }
    }
}

/**
 * Patch 481: one milestone, drawn: the figure, what it counts, and whose it is.
 *
 * NOTHING IS INVENTED. The figure, the kind and the player are the fields patch 480 records when the milestone is made; this draws them and nothing else.
 *
 * IT SAYS NOTHING. The card is cleared from the accessibility tree as a whole, so it adds no stop, no label and no reading.
 *
 * COLOUR CARRIES NOTHING: every figure and every word is printed.
 */
@Composable
private fun MilestoneCard(milestone: Milestones.Milestone) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(Corners.large)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surfaceVariant)
            .border(LineWidth.hairline, colors.outlineVariant, shape)
            .padding(Space.s16)
            .clearAndSetSemantics { },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(text = milestone.figure.toString(), style = MaterialTheme.typography.displaySmall)
        Text(
            text = figureLabel(milestone.kind),
            style = MaterialTheme.typography.titleMedium,
            color = colors.onSurfaceVariant
        )
        milestone.playerName?.let { name ->
            Spacer(modifier = Modifier.height(Space.s8))
            Text(text = name, style = MaterialTheme.typography.titleLarge)
        }
    }
}

/** What the figure counts, in the engine's own terms rather than a second set of words written by hand. */
private fun figureLabel(kind: Milestones.MilestoneKind): String = when (kind) {
    Milestones.MilestoneKind.BATTING_RUNS -> "runs"
    Milestones.MilestoneKind.BOWLING_WICKETS -> "wickets"
    Milestones.MilestoneKind.HAT_TRICK -> "wickets in a row"
    Milestones.MilestoneKind.UNKNOWN -> ""
}
