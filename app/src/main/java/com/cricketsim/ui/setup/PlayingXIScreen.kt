package com.cricketsim.ui.setup

import com.cricketsim.ui.accessibility.clickable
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
import com.cricketsim.ui.accessibility.toggleable
import com.cricketsim.ui.accessibility.Button
import com.cricketsim.ui.accessibility.OutlinedButton
import com.cricketsim.ui.accessibility.TextButton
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
import com.cricketsim.logic.CricketData
import com.cricketsim.logic.Player
import com.cricketsim.logic.PlayerProfiles
import com.cricketsim.logic.PlayerRole
import com.cricketsim.logic.Team
import com.cricketsim.persistence.LastXIStore
import com.cricketsim.ui.accessibility.QuickAction
import com.cricketsim.ui.accessibility.RegisterScreenActions

/**
 * Step 4 of the pre-match setup flow: pick the user's Playing XI from
 * their full squad, then designate Captain, Vice-Captain, and
 * Wicketkeeper from that XI (matches the web app's playing-XI step —
 * see CricketData.buildMatchSquad and CricketData.autoSelectPlayingXI,
 * which this screen's manual flow is the user-driven counterpart to).
 * The opponent side isn't shown here at all — the AI opponent's XI is
 * auto-picked (autoSelectPlayingXI) by the caller once this screen
 * completes, same as the original design intent.
 *
 * Four sequential sub-steps, each its own flat single-swipe list:
 * squad multi-select, then three single-picks (captain, vice-captain,
 * wicketkeeper). Splitting what could be one long screen into four
 * short ones keeps every list a manageable size to swipe through and
 * keeps each step's TalkBack announcement focused on one decision at a
 * time.
 *
 * The squad step uses `Modifier.toggleable(..., role = Role.Checkbox)`
 * — a genuine multi-select where multiple items stay selected at once
 * on the same screen, unlike every other list in the setup flow so
 * far. The live "N of 11 selected" counter is marked
 * `liveRegion = LiveRegionMode.Polite` so a screen-reader user hears
 * the running count update as they check/uncheck players, without
 * needing to navigate back up to it after every toggle.
 */
@Composable
fun PlayingXIScreen(userTeam: Team, onXIConfirmed: (Team) -> Unit, onBack: () -> Unit, fixedCaptainId: String? = null) {
    var step by remember { mutableStateOf(XIStep.SQUAD) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var captainId by remember { mutableStateOf<String?>(null) }
    var viceCaptainId by remember { mutableStateOf<String?>(null) }
    // Set when the user taps "Auto-pick": the picked XI plus its captain, vice-captain and keeper.
    var autoPick by remember { mutableStateOf<CricketData.AutoXIResult?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current
    // Patch 178: the Playing XI this team used in its last match, offered next to Auto-pick when all its players are still in the squad.
    // Patch 664: the saved eleven is read back onto this start's squad by its players' names, so it survives a restart.
    val lastXi = remember(userTeam.id) { LastXIStore.load(context, userTeam) }
    val lastIds = lastXi?.playerIds?.toSet()
    var usingLastXi by remember { mutableStateOf(false) }
    val autoPickIds = autoPick?.players?.map { it.id }?.toSet()
    // Spoken/shown after an auto-pick, and again if the user then changes the XI.
    val autoNote: String? = autoPick?.let { a ->
        if (selectedIds == autoPickIds) {
            fun nameOf(id: String) = a.players.find { it.id == id }?.name ?: ""
            "Auto-picked your Playing XI. Captain ${nameOf(captainOf(a, fixedCaptainId))}, vice-captain ${nameOf(a.viceCaptainId)}, " +
                "wicketkeeper ${nameOf(a.wicketkeeperId)}. Tap Continue to go on, or change players below."
        } else {
            "You changed the Playing XI, so you will choose captain, vice-captain and wicketkeeper next."
        }
    }

    // The last XI's captain and vice-captain; a career captain (patch 157) stays captain when he is in it.
    val lastCaptainId: String? = lastXi?.let { if (fixedCaptainId != null && fixedCaptainId in it.playerIds) fixedCaptainId else it.captainId }
    val lastViceId: String? = lastXi?.let { if (it.viceCaptainId == lastCaptainId) it.captainId else it.viceCaptainId }
    // Spoken/shown after "Play with your last match's Playing XI", and again if the user then changes the XI.
    val lastNote: String? = if (usingLastXi && lastXi != null) {
        if (selectedIds == lastIds) {
            fun nameOf(id: String?) = userTeam.players.find { it.id == id }?.name ?: ""
            "Using your last match's Playing XI. Captain ${nameOf(lastCaptainId)}, vice-captain ${nameOf(lastViceId)}, wicketkeeper ${nameOf(lastXi.wicketkeeperId)}. " +
                "Tap Continue to go on, or change players below."
        } else {
            "You changed the Playing XI, so you will choose captain, vice-captain and wicketkeeper next."
        }
    } else {
        null
    }
    fun saveLastXi(ids: List<String>, captain: String, vice: String, keeper: String) = LastXIStore.save(context, userTeam, ids, captain, vice, keeper)
    fun useLastXi() {
        // Patch 181: a plain null check. The earlier `val saved = lastXi ?: return` crashed the game (ClassCastException: LastXIStore.Saved cannot be cast to Void) when this local
        // function ran inside the composable: the elvis-return in a local function of a composable is miscompiled. Do not write `?: return` here.
        val saved = lastXi
        if (saved != null) {
            usingLastXi = true
            autoPick = null
            selectedIds = saved.playerIds.toSet()
            captainId = lastCaptainId
            viceCaptainId = lastViceId
        }
    }

    when (step) {
        XIStep.SQUAD -> SquadSelectionStep(
            team = userTeam,
            selectedIds = selectedIds,
            onToggle = { id -> selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id },
            autoNote = autoNote ?: lastNote,
            onLastXi = if (lastXi != null) { { useLastXi() } } else null,
            onAutoPick = {
                // Same picker the AI side uses: the usual XI, with a keeper and enough bowlers.
                val auto = CricketData.autoSelectPlayingXI(userTeam)
                autoPick = auto
                usingLastXi = false
                selectedIds = auto.players.map { it.id }.toSet()
                captainId = captainOf(auto, fixedCaptainId)
                viceCaptainId = auto.viceCaptainId
            },
            onContinue = {
                val auto = autoPick
                // Patch 185: the "untouched last XI" test is a plain function now. The long smart-cast condition that stood here crashed the game on the phone
                // (ClassCastException: LastXIStore.Saved cannot be cast to Void) when Continue was tapped. Do not put that test back inline.
                val ready = LastXIStore.untouched(lastXi, usingLastXi, selectedIds, lastIds, lastCaptainId, lastViceId, fixedCaptainId)
                if (ready != null) {
                    // Untouched last-match XI: its captain, vice-captain and keeper come with it.
                    LastXIStore.save(context, userTeam, ready.playerIds, ready.captainId, ready.viceCaptainId, ready.wicketkeeperId)
                    onXIConfirmed(
                        CricketData.buildMatchSquad(
                            fullTeam = userTeam,
                            selectedPlayerIds = ready.playerIds,
                            captainId = ready.captainId,
                            viceCaptainId = ready.viceCaptainId,
                            wicketkeeperId = ready.wicketkeeperId
                        )
                    )
                } else if (auto != null && selectedIds == autoPickIds) {
                    // Untouched auto XI: its captain, vice-captain and keeper are already chosen.
                    saveLastXi(auto.players.map { it.id }, captainOf(auto, fixedCaptainId), auto.viceCaptainId, auto.wicketkeeperId)
                    onXIConfirmed(
                        CricketData.buildMatchSquad(
                            fullTeam = userTeam,
                            selectedPlayerIds = auto.players.map { it.id },
                            captainId = captainOf(auto, fixedCaptainId),
                            viceCaptainId = auto.viceCaptainId,
                            wicketkeeperId = auto.wicketkeeperId
                        )
                    )
                } else if (fixedCaptainId != null && fixedCaptainId in selectedIds) {
                    // A career captain is the captain already (patch 157): only the vice-captain and the wicketkeeper are asked.
                    captainId = fixedCaptainId
                    step = XIStep.VICE_CAPTAIN
                } else {
                    step = XIStep.CAPTAIN
                }
            },
            onBack = onBack
        )
        XIStep.CAPTAIN -> {
            val xiPlayers = remember(selectedIds) { userTeam.players.filter { it.id in selectedIds } }
            RoleSelectionStep(
                title = "Choose your captain",
                players = xiPlayers,
                onSelected = { id ->
                    captainId = id
                    step = XIStep.VICE_CAPTAIN
                },
                onBack = { step = XIStep.SQUAD }
            )
        }
        XIStep.VICE_CAPTAIN -> {
            val xiPlayers = remember(selectedIds, captainId) {
                userTeam.players.filter { it.id in selectedIds && it.id != captainId }
            }
            RoleSelectionStep(
                title = "Choose your vice-captain",
                players = xiPlayers,
                onSelected = { id ->
                    viceCaptainId = id
                    step = XIStep.WICKETKEEPER
                },
                onBack = { step = if (fixedCaptainId != null && captainId == fixedCaptainId) XIStep.SQUAD else XIStep.CAPTAIN }
            )
        }
        XIStep.WICKETKEEPER -> {
            val xiPlayers = remember(selectedIds) { userTeam.players.filter { it.id in selectedIds } }
            // Prefer a genuine wicketkeeper from the chosen XI; only
            // fall back to the full XI if the user somehow picked a
            // squad with no specialist keeper in it at all.
            val keeperCandidates = remember(xiPlayers) {
                xiPlayers.filter { it.role == PlayerRole.WICKETKEEPER }.ifEmpty { xiPlayers }
            }
            RoleSelectionStep(
                title = "Choose your wicketkeeper",
                players = keeperCandidates,
                onSelected = { id ->
                    val finalCaptainId = requireNotNull(captainId) { "captainId must be set before reaching the wicketkeeper step" }
                    val finalViceCaptainId = requireNotNull(viceCaptainId) { "viceCaptainId must be set before reaching the wicketkeeper step" }
                    saveLastXi(selectedIds.toList(), finalCaptainId, finalViceCaptainId, id)
                    val finalTeam = CricketData.buildMatchSquad(
                        fullTeam = userTeam,
                        selectedPlayerIds = selectedIds.toList(),
                        captainId = finalCaptainId,
                        viceCaptainId = finalViceCaptainId,
                        wicketkeeperId = id
                    )
                    onXIConfirmed(finalTeam)
                },
                onBack = { step = XIStep.VICE_CAPTAIN }
            )
        }
    }
}

private enum class XIStep { SQUAD, CAPTAIN, VICE_CAPTAIN, WICKETKEEPER }

private const val PLAYING_XI_SIZE = 11

/** The captain of an auto-picked XI: a career captain (patch 157) is the captain already, so he stays captain when he is in the XI. */
private fun captainOf(auto: CricketData.AutoXIResult, fixedCaptainId: String?): String =
    if (fixedCaptainId != null && auto.players.any { it.id == fixedCaptainId }) fixedCaptainId else auto.captainId

@Composable
private fun SquadSelectionStep(
    team: Team,
    selectedIds: Set<String>,
    onToggle: (String) -> Unit,
    autoNote: String?,
    onAutoPick: () -> Unit,
    // Patch 178: null when this team has no saved last-match XI that still fits the squad.
    onLastXi: (() -> Unit)?,
    onContinue: () -> Unit,
    onBack: () -> Unit
) {
    // TalkBack actions (patch 171): auto-pick, and hear the selection, from anywhere on the page.
    val xiServices = com.cricketsim.audio.LocalGameServices.current
    RegisterScreenActions(
        listOf(
            QuickAction("Auto-pick my Playing XI") { onAutoPick() },
            QuickAction("Hear how many players are selected") { xiServices?.announceSpoken("${selectedIds.size} of $PLAYING_XI_SIZE selected.") },
            QuickAction("Hear my Playing XI so far") {
                val names = team.players.filter { it.id in selectedIds }.map { it.name }
                xiServices?.announceSpoken(if (names.isEmpty()) "No players selected yet." else "Selected: " + names.joinToString(", ") + ".")
            }
        ) + (if (onLastXi != null) listOf(QuickAction("Use my last match's Playing XI") { onLastXi() }) else emptyList()) +
            (if (selectedIds.size == PLAYING_XI_SIZE) listOf(QuickAction("Continue") { onContinue() }) else emptyList())
    )
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(Space.s24)
    ) {
        Text(
            text = "Pick your Playing XI",
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() }
        )
        Spacer(modifier = Modifier.height(Space.s8))
        Text(
            text = "${selectedIds.size} of $PLAYING_XI_SIZE selected",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
        )
        Spacer(modifier = Modifier.height(Space.s8))
        // Skips the long pick: fills in a sensible XI (and its captain and keeper). The user can
        // still change any player afterwards.
        OutlinedButton(onClick = onAutoPick, modifier = Modifier.fillMaxWidth()) {
            Text("Auto-pick my Playing XI")
        }
        // Patch 178: the same XI (and captain, vice-captain and keeper) this team played its last match with.
        if (onLastXi != null) {
            Spacer(modifier = Modifier.height(Space.s8))
            OutlinedButton(onClick = onLastXi, modifier = Modifier.fillMaxWidth()) {
                Text("Play with your last match's Playing XI")
            }
        }
        if (autoNote != null) {
            Spacer(modifier = Modifier.height(Space.s8))
            Text(
                text = autoNote,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            )
        }
        Spacer(modifier = Modifier.height(Space.s16))

        LazyColumn(modifier = Modifier.weight(1f)) {
            // Split under headings (Batsmen, Wicketkeepers, All-rounders, Bowlers), like a squad
            // page: a screen-reader user can jump from heading to heading.
            PlayerProfiles.grouped(team.players).forEach { (title, groupPlayers) ->
                item(key = "group_$title") {
                    Text(
                        text = "$title (${groupPlayers.size})",
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier
                            .padding(top = Space.s12, bottom = Space.s4)
                            .semantics { heading() }
                    )
                }
                items(groupPlayers, key = { it.id }) { player ->
                    val isSelected = player.id in selectedIds
                    // Once 11 are checked, unchecked players are disabled
                    // rather than hidden, so a screen-reader user can tell WHY
                    // they cannot add a 12th player.
                    val enabled = isSelected || selectedIds.size < PLAYING_XI_SIZE
                    PlayerCheckRow(
                        player = player,
                        isSelected = isSelected,
                        enabled = enabled,
                        onToggle = { onToggle(player.id) }
                    )
                    Spacer(modifier = Modifier.height(Space.s4))
                }
            }
        }

        Spacer(modifier = Modifier.height(Space.s8))
        Button(
            onClick = onContinue,
            enabled = selectedIds.size == PLAYING_XI_SIZE,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Continue")
        }
        Spacer(modifier = Modifier.height(Space.s8))
        TextButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) {
            Text("Back")
        }
    }
}

@Composable
private fun PlayerCheckRow(player: Player, isSelected: Boolean, enabled: Boolean, onToggle: () -> Unit) {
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
        // onCheckedChange = null: the toggle is handled by the
        // enclosing Row's toggleable() above, same whole-row-as-tap-
        // target reasoning as FormatSelectionScreen's RadioButton rows.
        Checkbox(checked = isSelected, onCheckedChange = null, enabled = enabled)
        Spacer(modifier = Modifier.width(Space.s16))
        Column {
            Text(text = player.name, style = MaterialTheme.typography.titleMedium)
            Text(
                text = "${PlayerProfiles.roleLabel(PlayerProfiles.displayRole(player))}. ${PlayerProfiles.battingText(player)}",
                style = MaterialTheme.typography.bodySmall
            )
            Text(
                text = PlayerProfiles.bowlingText(player),
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

private fun roleLabel(role: PlayerRole): String = when (role) {
    PlayerRole.BATSMAN -> "Batsman"
    PlayerRole.BOWLER -> "Bowler"
    PlayerRole.ALL_ROUNDER -> "All-rounder"
    PlayerRole.WICKETKEEPER -> "Wicketkeeper"
}

/**
 * A single-pick-and-advance list, same `Modifier.clickable(..., role =
 * Role.Button)` pattern as StadiumSelectionScreen/TeamSelectionScreen —
 * picking a captain/vice-captain/wicketkeeper here immediately
 * navigates to the next sub-step rather than leaving a persistent
 * selection visible next to unchosen alternatives, so a one-way
 * navigation Button is the right role, not a RadioButton.
 */
@Composable
private fun RoleSelectionStep(title: String, players: List<Player>, onSelected: (String) -> Unit, onBack: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(Space.s24)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() }
        )
        Spacer(modifier = Modifier.height(Space.s16))

        LazyColumn(modifier = Modifier.weight(1f)) {
            items(players, key = { it.id }) { player ->
                Text(
                    text = player.name,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(
                            onClickLabel = "Select ${player.name}",
                            role = Role.Button,
                            onClick = { onSelected(player.id) }
                        )
                        .padding(vertical = Space.s16, horizontal = Space.s8)
                )
            }
        }

        Spacer(modifier = Modifier.height(Space.s8))
        TextButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) {
            Text("Back")
        }
    }
}
