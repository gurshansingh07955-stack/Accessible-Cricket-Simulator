package com.cricketsim.ui.coach

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.cricketsim.logic.CoachSelection
import com.cricketsim.logic.Player
import com.cricketsim.logic.PlayerRole
import com.cricketsim.logic.Team
import com.cricketsim.ui.accessibility.Button
import com.cricketsim.ui.accessibility.OutlinedButton
import com.cricketsim.ui.custom.BackButton
import com.cricketsim.ui.custom.OptionButton
import com.cricketsim.ui.custom.PageColumn
import com.cricketsim.ui.custom.PageHeading
import com.cricketsim.ui.theme.Space
import com.cricketsim.ui.theme.Touch

private enum class PickStep { XI, Order, Captain }

private fun roleWord(role: PlayerRole): String = when (role) {
    PlayerRole.BATSMAN -> "batsman"
    PlayerRole.BOWLER -> "bowler"
    PlayerRole.WICKETKEEPER -> "wicketkeeper"
    else -> "all-rounder"
}

private fun playerLine(p: Player): String =
    "${roleWord(p.role)}. Batting ${p.battingRating}, bowling ${p.bowlingRating}, fielding ${p.fieldingRating}."

/**
 * Patch 677: the coach picks his eleven, sets the batting order and names his captain - one page at a time, the way career mode asks
 * its questions.
 *
 * THE THREE PAGES.
 *  1. Your eleven: every man in the squad as one row, reading his name, his role and his three ratings, with whether he is in the side
 *     said in the same breath. Tapping him puts him in or takes him out; the count is spoken after every change. Auto pick fills it with
 *     the side the game itself would pick, which is a starting point rather than a rule.
 *  2. Your batting order: the eleven as numbered lines. Tapping a man moves him up one place and says where he now bats, so a coach who
 *     wants his opener at six taps him five times and hears each move.
 *  3. Your captain: the eleven again, and tapping one names him. That saves the lot and goes back to the hub.
 *
 * WHAT IS REFUSED, AND WHAT IS NOT. The eleven must be eleven men from the squad (CoachSelection.problem), and the reason is read out as
 * a live region. Nothing else is refused: no keeper, one bowler, five all-rounders - the coach's judgement, and his to get wrong.
 */
@Composable
fun CoachPickFlow(
    team: Team,
    startXi: List<String>?,
    startCaptain: String?,
    onSave: (List<String>, String) -> Unit,
    onBack: () -> Unit
) {
    var step by remember { mutableStateOf(PickStep.XI) }
    // A saved eleven that no longer fits the squad (a rebuilt squad) falls back to the game's own pick.
    val validStart = remember(team, startXi) {
        val saved = startXi ?: emptyList()
        if (CoachSelection.problem(team, saved) == null) saved else CoachSelection.auto(team)
    }
    var xi by remember { mutableStateOf(validStart) }
    var order by remember { mutableStateOf(CoachSelection.battingOrder(team, validStart)) }
    var captainId by remember { mutableStateOf(startCaptain) }
    var message by remember { mutableStateOf<String?>(null) }

    val toggle: (String) -> Unit = { id ->
        message = null
        xi = if (id in xi) xi - id else if (xi.size < CoachSelection.XI_SIZE) xi + id else xi
    }

    when (step) {
        PickStep.XI -> {
            BackHandler(onBack = onBack)
            PageColumn {
                BackButton(onBack)
                Spacer(modifier = Modifier.height(Space.s16))
                PageHeading("Your eleven")
                Spacer(modifier = Modifier.height(Space.s8))
                Text(
                    text = "Choose eleven from ${team.players.size}. You have chosen ${xi.size}.",
                    style = MaterialTheme.typography.bodyLarge
                )
                message?.let {
                    Spacer(modifier = Modifier.height(Space.s8))
                    Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
                Spacer(modifier = Modifier.height(Space.s16))
                Button(
                    onClick = {
                        xi = CoachSelection.auto(team)
                        message = "Auto pick chose eleven: the side the game itself would pick. Change anyone you like."
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)
                ) { Text("Auto pick") }
                Spacer(modifier = Modifier.height(Space.s16))
                team.players.forEach { p ->
                    val chosen = p.id in xi
                    OptionButton(
                        title = p.name,
                        description = (if (chosen) "In the side. " else "") + playerLine(p),
                        enabled = chosen || xi.size < CoachSelection.XI_SIZE,
                        emphasised = chosen
                    ) { toggle(p.id) }
                    Spacer(modifier = Modifier.height(Space.s8))
                }
                Spacer(modifier = Modifier.height(Space.s16))
                val problem = CoachSelection.problem(team, xi)
                if (problem != null) {
                    Text(problem, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    Spacer(modifier = Modifier.height(Space.s8))
                }
                Button(
                    onClick = {
                        order = CoachSelection.battingOrder(team, xi)
                        step = PickStep.Order
                    },
                    enabled = problem == null,
                    modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)
                ) { Text("Set the batting order") }
            }
        }

        PickStep.Order -> {
            val back = { step = PickStep.XI }
            BackHandler(onBack = back)
            PageColumn {
                BackButton(back)
                Spacer(modifier = Modifier.height(Space.s16))
                PageHeading("Your batting order")
                Spacer(modifier = Modifier.height(Space.s8))
                Text(
                    text = "Batsmen first, then the all-rounders, then the bowlers. Tap a man to move him up one place; he will say where he bats now.",
                    style = MaterialTheme.typography.bodyLarge
                )
                message?.let {
                    Spacer(modifier = Modifier.height(Space.s8))
                    Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
                Spacer(modifier = Modifier.height(Space.s16))
                order.forEachIndexed { index, id ->
                    val p = team.players.firstOrNull { it.id == id } ?: return@forEachIndexed
                    OptionButton(
                        title = "${index + 1}. ${p.name}",
                        description = playerLine(p),
                        enabled = index > 0,
                        emphasised = false
                    ) {
                        order = CoachSelection.move(order, index, index - 1)
                        message = "${p.name} now bats at ${index}."
                    }
                    Spacer(modifier = Modifier.height(Space.s8))
                }
                Spacer(modifier = Modifier.height(Space.s16))
                Button(
                    onClick = { step = PickStep.Captain },
                    modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)
                ) { Text("Name the captain") }
            }
        }

        PickStep.Captain -> {
            val back = { step = PickStep.Order }
            BackHandler(onBack = back)
            PageColumn {
                BackButton(back)
                Spacer(modifier = Modifier.height(Space.s16))
                PageHeading("Your captain")
                Spacer(modifier = Modifier.height(Space.s8))
                Text("Choose the captain from your eleven.", style = MaterialTheme.typography.bodyLarge)
                Spacer(modifier = Modifier.height(Space.s16))
                order.forEach { id ->
                    val p = team.players.firstOrNull { it.id == id } ?: return@forEach
                    OptionButton(
                        title = p.name,
                        description = (if (id == captainId) "Your captain. " else "") + playerLine(p),
                        enabled = true,
                        emphasised = id == captainId
                    ) {
                        captainId = id
                        onSave(order, id)
                    }
                    Spacer(modifier = Modifier.height(Space.s8))
                }
                Spacer(modifier = Modifier.height(Space.s16))
                Text(
                    text = CoachSelection.describe(team, order, captainId),
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(modifier = Modifier.height(Space.s8))
                OutlinedButton(
                    onClick = back,
                    modifier = Modifier.fillMaxWidth().heightIn(min = Touch.comfortable)
                ) { Text("Back to the order") }
            }
        }
    }
}
