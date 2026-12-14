package com.cricketsim.ui.setup

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.cricketsim.ui.theme.Space
import com.cricketsim.logic.MatchTime
import com.cricketsim.ui.custom.BackButton
import com.cricketsim.ui.custom.OptionButton
import com.cricketsim.ui.custom.PageColumn
import com.cricketsim.ui.custom.PageHeading

/**
 * "When is the match played?" (patch 165): Morning, Afternoon or Evening; for a Test only Morning (a day match) or Day-night.
 * It comes before the Playing XI of a quick match and when Play match is pressed in a series or a tournament; never in career mode.
 * Back first, then the heading, then plain buttons that read what each choice means.
 */
@Composable
fun MatchTimeScreen(isTest: Boolean, onChosen: (MatchTime) -> Unit, onBack: () -> Unit) {
    PageColumn {
        BackButton(onBack)
        Spacer(modifier = Modifier.height(Space.s16))
        PageHeading("When is the match played?")
        Spacer(modifier = Modifier.height(Space.s8))
        Text(
            text = if (isTest) "Choose a day match or a day-night match."
            else "Choose the time of day. It changes the weather, and an evening match is played under lights.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(Space.s16))
        if (isTest) {
            OptionButton("Morning", "A day Test: played in daylight, with no dew.", true, false) { onChosen(MatchTime.MORNING) }
            Spacer(modifier = Modifier.height(Space.s12))
            OptionButton("Day-night", "A day-night Test, played under lights, with dew for the side batting later.", true, false) { onChosen(MatchTime.EVENING) }
        } else {
            OptionButton("Morning", "A day match: cooler and more humid, with no dew.", true, false) { onChosen(MatchTime.MORNING) }
            Spacer(modifier = Modifier.height(Space.s12))
            OptionButton("Afternoon", "A day match in the afternoon heat: hotter and drier, with no dew.", true, false) { onChosen(MatchTime.AFTERNOON) }
            Spacer(modifier = Modifier.height(Space.s12))
            OptionButton(
                "Evening",
                "A day-night match under lights. The side batting second gets the dew, which makes the ball harder to grip and easier to time.",
                true, false
            ) { onChosen(MatchTime.EVENING) }
        }
    }
}
