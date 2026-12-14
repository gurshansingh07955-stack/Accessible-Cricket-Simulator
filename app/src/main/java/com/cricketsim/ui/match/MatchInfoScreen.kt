package com.cricketsim.ui.match

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.cricketsim.ui.accessibility.Button
import com.cricketsim.ui.accessibility.OutlinedButton
import com.cricketsim.ui.accessibility.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.cricketsim.ui.theme.Space
import com.cricketsim.logic.ImpactPlayer
import com.cricketsim.logic.PowerSurge
import com.cricketsim.logic.MatchFastForward
import com.cricketsim.logic.MatchFormat
import com.cricketsim.logic.MatchState
import com.cricketsim.logic.Stadium
import com.cricketsim.logic.TestMatch

/**
 * Match info: everything about the match in one place, opened from the match screen's Match info button.
 * Back to match comes FIRST (a long page, so it is never swipes away), then the Impact Player button when
 * the rule allows it right now (the Impact Player choice lives here, not on the match screen), then the
 * heading, the teams, the ground, the toss, the weather, both Playing XIs with captain, vice-captain and
 * wicketkeeper, and the Impact Player substitutes. Every fact is its own line, so each is one swipe stop.
 */
@Composable
fun MatchInfoScreen(
    state: MatchState,
    stadium: Stadium,
    onUseImpact: () -> Unit,
    onUsePowerSurge: () -> Unit = {},
    onDeclare: () -> Unit = {},
    onTakeNewBall: () -> Unit = {},
    // Simulate match (patch 133): null = not offered.
    onSimulate: (() -> Unit)? = null,
    onBack: () -> Unit
) {
    val user = state.userTeam
    val opponent = state.opponentTeam
    val impact = state.impact
    val canUseImpact = ImpactPlayer.canUse(state, user.id)
    val overseas = impact?.overseasIds.orEmpty().toSet()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(Space.s24)
    ) {
        // Patch 430: Back is the quietest control here, the same as on Settings and the match screen. It stays first
        // and full width, so on a long page it is still one tap away.
        TextButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("Back to match") }
        if (canUseImpact) {
            Spacer(modifier = Modifier.height(Space.s8))
            OutlinedButton(onClick = onUseImpact, modifier = Modifier.fillMaxWidth()) { Text("Impact Player") }
        }
        // The Big Bash League's Power Surge: offered only when the user is batting at the start of an over from the 11th.
        if (state.battingTeam.id == user.id && PowerSurge.canTakeNow(state)) {
            Spacer(modifier = Modifier.height(Space.s8))
            OutlinedButton(onClick = onUsePowerSurge, modifier = Modifier.fillMaxWidth()) { Text("Power Surge") }
        }
        if (TestMatch.canTakeNewBall(state)) {
            Spacer(modifier = Modifier.height(Space.s8))
            OutlinedButton(onClick = onTakeNewBall, modifier = Modifier.fillMaxWidth()) { Text("Take the new ball") }
        }
        if (TestMatch.canDeclare(state)) {
            Spacer(modifier = Modifier.height(Space.s8))
            OutlinedButton(onClick = onDeclare, modifier = Modifier.fillMaxWidth()) { Text("Declare innings") }
        }
        if (onSimulate != null && MatchFastForward.canSimulate(state)) {
            Spacer(modifier = Modifier.height(Space.s8))
            OutlinedButton(onClick = onSimulate, modifier = Modifier.fillMaxWidth()) { Text("Simulate match") }
        }
        Spacer(modifier = Modifier.height(Space.s12))
        Text(
            text = "Match info",
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() }
        )

        // Which fielding the user has chosen (Settings > Manual fielding). It is told here, on Match info, and not on the match screen, where it got in the way.
        val fieldingMode = com.cricketsim.audio.LocalGameServices.current?.settings?.fieldingMode
        if (fieldingMode != null && fieldingMode != com.cricketsim.audio.FieldingMode.AUTOMATIC) {
            MatchInfoHeading("Fielding")
            MatchInfoLine(
                when (fieldingMode) {
                    com.cricketsim.audio.FieldingMode.HALF_MANUAL -> "Half manual fielding: you take the catches."
                    else -> "Full manual fielding: you take the catches, stop singles and doubles, stump and run out."
                } + (if (state.careerPlayerId != null) " In career mode only the chances that come to your own player." else " Your team's chances are yours to take.")
            )
        }

        MatchInfoHeading("Teams")
        state.tournamentName?.let { MatchInfoLine("Tournament: $it.") }
        state.referee?.let { MatchInfoLine("Match referee: $it.") }
        MatchInfoLine("${user.name} (your team) versus ${opponent.name}.")
        val overs = if (state.format == MatchFormat.TEST) "" else " ${countOf(state.oversLimit, "over")} an innings."
        MatchInfoLine("Format: ${ScorecardText.formatNameFor(state)}.$overs")
        MatchInfoLine("Right now: ${MatchLines.scoreLine(state)}")
        TestMatch.statusLines(state).forEach { MatchInfoLine(it) }

        MatchInfoHeading("Venue")
        MatchInfoLine(stadium.name)
        MatchInfoLine("${stadium.city}, ${stadium.country}.")
        val homeNames = listOf(user, opponent).filter { it.id in stadium.homeTeamIds }.map { it.name }
        if (homeNames.isNotEmpty()) MatchInfoLine("Home ground of ${homeNames.joinToString(" and ")}.")
        MatchInfoLine("Pitch: ${ScorecardText.pitchName(stadium.pitchType)}.")
        MatchInfoLine(stadium.pitchDescription)
        MatchInfoLine("Boundaries: ${ScorecardText.boundaryName(stadium.boundarySize)}. Altitude: ${stadium.altitudeM} metres. ${ScorecardText.dewName(stadium.dewFactor).replaceFirstChar { it.uppercase() }}.")
        MatchInfoLine("Average T20 first innings score here: ${stadium.avgT20FirstInningsScore}.")
        MatchInfoLine(stadium.climate.description)

        MatchInfoHeading("Toss")
        MatchInfoLine(ScorecardText.tossLine(state))

        MatchInfoHeading("Weather today")
        val w = state.weather
        // A tournament without rain (the domestic competitions) never shows rain in the weather.
        val shownCondition = if ((state.rules?.rainEnabled == false || state.noRain) && w.condition == com.cricketsim.logic.WeatherCondition.LIGHT_RAIN) com.cricketsim.logic.WeatherCondition.OVERCAST else w.condition
        MatchInfoLine("${ScorecardText.weatherName(shownCondition)}, ${w.temperatureC} degrees Celsius, humidity ${w.humidityPercent} percent, wind ${w.windKph} kilometres an hour.")
        if (state.rules?.rainEnabled != false && !state.noRain) MatchInfoLine("Chance of rain: ${w.rainChancePercent} percent.")
        MatchInfoLine(
            when (w.timeOfDay) {
                com.cricketsim.logic.MatchTime.MORNING -> "A morning match."
                com.cricketsim.logic.MatchTime.AFTERNOON -> "An afternoon match."
                com.cricketsim.logic.MatchTime.EVENING -> "An evening match, under lights."
                null -> if (w.isDayNight) "A day-night match, under lights for at least the second innings." else "A day match."
            }
        )

        listOf(user, opponent).forEach { team ->
            val lead = ScorecardText.leaders(team)
            MatchInfoHeading("${team.name} playing XI")
            MatchInfoLine(
                "Captain: ${lead.captain?.name ?: "not named"}. " +
                    "Vice-captain: ${lead.vice?.name ?: "not named"}. " +
                    "Wicketkeeper: ${lead.keeper?.name ?: "not named"}."
            )
            team.players.forEachIndexed { index, p ->
                val tags = buildList {
                    if (p.id == lead.captain?.id) add("captain")
                    if (p.id == lead.vice?.id) add("vice-captain")
                    if (p.id == lead.keeper?.id) add("wicketkeeper")
                    if (p.id in overseas) add("overseas player")
                }
                val tagText = if (tags.isEmpty()) "" else ", " + tags.joinToString(", ")
                MatchInfoLine("${index + 1}. ${p.name}, ${ScorecardText.roleName(p.role)}$tagText")
            }
        }

        if (impact != null) {
            MatchInfoHeading("Impact Players")
            MatchInfoLine(ImpactPlayer.statusLine(state, user.id))
            listOf(user, opponent).forEach { team ->
                val subs = ImpactPlayer.substitutes(state, team.id)
                MatchInfoLine("${team.name} substitutes: ${if (subs.isEmpty()) "none" else subs.joinToString(", ") { it.name }}.")
            }
            impact.swaps.filter { it.teamId != user.id }.forEach { MatchInfoLine(ImpactPlayer.announcement(it)) }
        }
        Spacer(modifier = Modifier.height(Space.s16))
    }
}

@Composable
private fun MatchInfoHeading(text: String) {
    Spacer(modifier = Modifier.height(Space.s24))
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.semantics { heading() }
    )
    Spacer(modifier = Modifier.height(Space.s4))
}

@Composable
private fun MatchInfoLine(text: String) {
    Text(text = text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(vertical = Space.s4))
}
