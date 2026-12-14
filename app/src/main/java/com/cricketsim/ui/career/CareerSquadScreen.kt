package com.cricketsim.ui.career

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.cricketsim.ui.theme.Space
import com.cricketsim.audio.LocalGameServices
import com.cricketsim.logic.CareerSquad
import com.cricketsim.logic.Player
import com.cricketsim.logic.PlayerProfiles
import com.cricketsim.logic.SquadFormLine
import com.cricketsim.ui.accessibility.Button
import com.cricketsim.ui.accessibility.OutlinedButton
import com.cricketsim.ui.accessibility.TextButton
import com.cricketsim.ui.accessibility.QuickAction
import com.cricketsim.ui.accessibility.RegisterScreenActions
import com.cricketsim.ui.accessibility.toggleable

/**
 * The international captain's squad page (patch 184): choose 15 to 18 players for a series or tournament. Back first, then the heading, the count, the three
 * buttons (Auto select, Last squad, Confirm squad) and any message, and only then the list, grouped under headings; every player reads as one line with his
 * role, batting and bowling, and his last 15 matches.
 */
@Composable
fun SquadPickScreen(
    title: String,
    pool: List<Player>,
    myId: String,
    log: Map<String, List<SquadFormLine>>,
    lastSquadNames: List<String>?,
    onConfirm: (Set<String>) -> Unit,
    onBack: () -> Unit
) {
    val low = minOf(CareerSquad.MIN_SQUAD, pool.size)
    val high = minOf(CareerSquad.MAX_SQUAD, pool.size)
    var selected by remember { mutableStateOf(setOf(myId)) }
    var note by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf("") }
    val services = LocalGameServices.current

    val doAuto: () -> Unit = {
        selected = CareerSquad.auto(pool, myId, log, low).toSet()
        problem = ""
        note = "Auto select chose ${selected.size} players: the best of each kind, with recent form counted. Change anyone you like, then confirm."
    }
    val doLast: () -> Unit = {
        val names = lastSquadNames
        if (names != null) {
            selected = CareerSquad.fromLast(pool, names, myId, log)
            problem = ""
            note = "Your last squad is loaded: ${selected.size} players. Anyone who is no longer available was replaced. Change anyone you like, then confirm."
        }
    }
    val doConfirm: () -> Unit = {
        val why = CareerSquad.problem(pool, selected)
        if (why == null) {
            onConfirm(selected)
        } else {
            problem = why
        }
    }
    val toggle: (String) -> Unit = { id ->
        if (id != myId) {
            if (id in selected) {
                selected = selected - id
                problem = ""
            } else if (selected.size < high) {
                selected = selected + id
                problem = ""
            } else {
                note = "You already have $high players, the most allowed. Remove one first."
            }
        }
    }

    RegisterScreenActions(
        listOf(
            QuickAction("Auto select my squad") { doAuto() },
            QuickAction("Hear how many players are chosen") { services?.announceSpoken("${selected.size} chosen. Between $low and $high.") },
            QuickAction("Confirm squad") { doConfirm() }
        )
    )

    Column(modifier = Modifier.fillMaxSize().padding(Space.s24)) {
        TextButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("Back") }
        Spacer(modifier = Modifier.height(Space.s8))
        Text(
            text = "Choose your squad",
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() }
        )
        Text(text = title, style = MaterialTheme.typography.bodyMedium)
        Spacer(modifier = Modifier.height(Space.s4))
        Text(
            text = "As captain you name $low to $high players for this one. Your Playing XI for each match comes from them. Each player shows his last 15 matches.",
            style = MaterialTheme.typography.bodyMedium
        )
        Spacer(modifier = Modifier.height(Space.s8))
        Text(
            text = "${selected.size} chosen. Between $low and $high.",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
        )
        Spacer(modifier = Modifier.height(Space.s8))
        OutlinedButton(onClick = doAuto, modifier = Modifier.fillMaxWidth()) { Text("Auto select") }
        if (lastSquadNames != null) {
            Spacer(modifier = Modifier.height(Space.s8))
            OutlinedButton(onClick = doLast, modifier = Modifier.fillMaxWidth()) { Text("Last squad") }
        }
        Spacer(modifier = Modifier.height(Space.s8))
        Button(onClick = doConfirm, modifier = Modifier.fillMaxWidth()) { Text("Confirm squad") }
        if (problem.isNotEmpty()) {
            Spacer(modifier = Modifier.height(Space.s8))
            Text(
                text = problem,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive }
            )
        }
        if (note.isNotEmpty()) {
            Spacer(modifier = Modifier.height(Space.s8))
            Text(
                text = note,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            )
        }
        Spacer(modifier = Modifier.height(Space.s12))

        LazyColumn(modifier = Modifier.weight(1f)) {
            PlayerProfiles.grouped(pool).forEach { (groupTitle, groupPlayers) ->
                item(key = "group_$groupTitle") {
                    Text(
                        text = "$groupTitle (${groupPlayers.size})",
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier
                            .padding(top = Space.s12, bottom = Space.s4)
                            .semantics { heading() }
                    )
                }
                items(groupPlayers, key = { it.id }) { player ->
                    val isMine = player.id == myId
                    val isSelected = player.id in selected
                    SquadRow(
                        player = player,
                        mine = isMine,
                        isSelected = isSelected,
                        enabled = !isMine && (isSelected || selected.size < high),
                        form = log[player.name].orEmpty(),
                        onToggle = { toggle(player.id) }
                    )
                    Spacer(modifier = Modifier.height(Space.s4))
                }
            }
        }
    }
}

@Composable
private fun SquadRow(player: Player, mine: Boolean, isSelected: Boolean, enabled: Boolean, form: List<SquadFormLine>, onToggle: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(
                value = isSelected,
                enabled = enabled,
                onValueChange = { onToggle() },
                role = Role.Checkbox
            )
            .padding(vertical = Space.s12, horizontal = Space.s8),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked = isSelected, onCheckedChange = null, enabled = enabled)
        Spacer(modifier = Modifier.width(Space.s16))
        Column {
            Text(text = if (mine) "${player.name} (you, the captain)" else player.name, style = MaterialTheme.typography.titleMedium)
            Text(
                text = "${PlayerProfiles.roleLabel(PlayerProfiles.displayRole(player))}. ${PlayerProfiles.battingText(player)} ${PlayerProfiles.bowlingText(player)}",
                style = MaterialTheme.typography.bodySmall
            )
            Text(
                text = (if (mine) "Always in your squad. " else "") + CareerSquad.summary(form),
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}
