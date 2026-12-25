package com.cricketsim.online

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.cricketsim.ui.theme.Space
import com.cricketsim.audio.LocalGameServices
import com.cricketsim.audio.FieldingMode
import com.cricketsim.logic.BoundarySize
import com.cricketsim.logic.CatchChance
import com.cricketsim.logic.CatchDirection
import com.cricketsim.logic.BowlingQualityTier
import com.cricketsim.logic.BowlingStyle
import com.cricketsim.logic.DismissalType
import com.cricketsim.logic.DrsReport
import com.cricketsim.logic.DrsStep
import com.cricketsim.logic.DrsVerdict
import com.cricketsim.logic.FieldPlacement
import com.cricketsim.logic.FieldingDepth
import com.cricketsim.logic.RunChance
import com.cricketsim.logic.FieldingKind
import com.cricketsim.logic.FieldingSector
import com.cricketsim.logic.InningsData
import com.cricketsim.logic.MatchFormat
import com.cricketsim.logic.PitchType
import com.cricketsim.logic.Player
import com.cricketsim.logic.UmpireDecisions
import com.cricketsim.logic.PlayerRole
import com.cricketsim.logic.SlipGullyVariant
import com.cricketsim.logic.WeatherCondition
import com.cricketsim.ui.accessibility.QuickAction
import com.cricketsim.ui.accessibility.selectable
import com.cricketsim.ui.custom.PageColumn
import com.cricketsim.ui.custom.PageHeading
import com.cricketsim.ui.match.FieldingScreen
import com.cricketsim.ui.match.RemoteReview
import com.cricketsim.ui.match.ScorecardLines
import com.cricketsim.ui.match.ScorecardText
import com.cricketsim.ui.match.countOf
import com.google.gson.JsonObject
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The two pages an ordinary match has and an online match did not (patch 201): the scorecard and Match info.
 *
 * Both are opened from the online match screen (a button and a TalkBack action each), both start with "Back to match", and both are built the way the rest of the app is:
 * a heading with the page's own TalkBack actions, one self-contained sentence per line so each row is one swipe stop, and the spoken summary said when the page opens.
 * The wording is not new: the scorecard rows come from the same code an ordinary match's scorecard uses (ui/match/MatchLines.kt), and the Match info lines are worded
 * like ui/match/MatchInfoScreen.kt. Every fact shown is one the server sent; nothing is filled in.
 */

/** The scorecard's tables, in the order an ordinary match's scorecard offers them, limited to the three the server has the figures for. */
// Patch 217: the ordinary scorecard's own four tables, in its own order (ui/match/ScorecardScreen.kt, CardSection).
private val CARD_SECTIONS = listOf("batting" to "Batting", "bowling" to "Bowling", "partnerships" to "Partnerships", "wickets" to "Wickets")

private inline fun <reified E : Enum<E>> onlineEnum(name: String?): E? =
    if (name == null) null else enumValues<E>().firstOrNull { it.name == name }

/** The rows of one table of one innings, joined into one spoken run. */
private fun spokenRows(innings: List<InningsData>, index: Int, section: String, roles: Map<String, String>): String {
    val inn = if (index in innings.indices) innings[index] else innings.lastOrNull() ?: return "There is no innings yet."
    return OnlineCard.rows(inn, section, roles, null).joinToString(" ")
}

/**
 * Patch 217: "India: captain Virat Kohli, vice-captain Rohit Sharma, wicketkeeper Rishabh Pant.", worded exactly as the ordinary scorecard words it
 * (ScorecardText.leadersLine), for the batting table or the bowling table of the innings shown. Null until the elevens have been read, so nothing is guessed.
 */
private fun cardLeadersLine(innings: InningsData, section: String, squads: Map<String, JsonObject>): String? {
    if (section != "batting" && section != "bowling") return null
    val teamName = if (section == "bowling") innings.bowlingTeamName else innings.battingTeamName
    val team = squads[teamName] ?: return null
    val players = team.arr("players").objects()
    fun nameOf(id: String?): String =
        if (id == null) "not named" else players.firstOrNull { it.str("id") == id }?.str("name") ?: "not named"
    return "$teamName: captain ${nameOf(team.str("captainId"))}, vice-captain ${nameOf(team.str("viceCaptainId"))}, " +
        "wicketkeeper ${nameOf(team.str("wicketkeeperId"))}."
}

/** The lines of the named sections, joined into one spoken run. */
private fun spokenSections(sections: List<Pair<String, List<String>>>, titles: List<String>): String {
    val text = sections.filter { it.first in titles }
        .joinToString(" ") { (title, lines) -> "$title. " + lines.joinToString(" ") }
    return text.ifEmpty { "There is nothing to read yet." }
}

/**
 * The online match's scorecard. Reading order as in an ordinary match: Back to match, the heading, the innings switch (only once there are two), the innings total, the
 * table switch, then the rows. The card is read again every few seconds while the page is open, so it stays live; the speech is keyed on what was chosen, so a refresh
 * never talks over the reader.
 */
@Composable
internal fun OnlineScorecardPage(matchId: String, onBack: () -> Unit, base: String = "/api/match") {
    val services = LocalGameServices.current
    var card by remember(matchId) { mutableStateOf<JsonObject?>(null) }
    var problem by remember(matchId) { mutableStateOf("") }
    var pick by remember(matchId) { mutableStateOf(-1) }
    var section by remember(matchId) { mutableStateOf("batting") }
    BackHandler { onBack() }
    LaunchedEffect(matchId) {
        var failures = 0
        while (true) {
            // Patch 531: the same page for somebody watching, who reads it at /api/watch/card.
            val res = OnlineApi.call("GET", "$base/card?id=$matchId", null, 20_000)
            val json = res.json
            if (res.ok && json != null) {
                problem = ""
                card = json
                failures = 0
            } else {
                if (failures == 0) problem = res.message
                failures++
            }
            delay(if (failures == 0) 5000L else 15000L)
        }
    }
    val innings = remember(card) { card?.let { OnlineCard.inningsList(it) } ?: emptyList() }
    val roles = remember(card) { card?.let { OnlineCard.roles(it) } ?: emptyMap() }
    val index = if (innings.isEmpty()) -1 else if (pick in innings.indices) pick else innings.lastIndex
    val current = if (index >= 0) innings[index] else null
    // The "currently bowling" tag belongs to the innings being played now, and only while it is being played.
    val bowlerId = if (index == innings.lastIndex) card?.str("bowlerId") else null
    val rows = remember(current, section, roles, bowlerId) {
        current?.let { OnlineCard.rows(it, section, roles, bowlerId) } ?: emptyList()
    }
    // Patch 217: the two elevens, read once, for the captain, vice-captain and wicketkeeper line an ordinary scorecard puts above each table.
    var squads by remember(matchId) { mutableStateOf<Map<String, JsonObject>>(emptyMap()) }
    LaunchedEffect(matchId) {
        val res = OnlineApi.call("GET", "$base/info?id=$matchId", null, 20_000)
        val json = res.json
        if (res.ok && json != null) {
            val map = HashMap<String, JsonObject>()
            for (t in json.arr("teams").objects()) {
                val name = t.str("name") ?: continue
                map[name] = t
            }
            squads = map
        }
    }
    val leaders = remember(current, section, squads) {
        current?.let { cardLeadersLine(it, section, squads) }
    }
    val sectionLabel = CARD_SECTIONS.firstOrNull { it.first == section }?.second ?: "Batting"
    val actions = listOf(
        QuickAction("Hear the innings total") {
            services?.announceSpoken(current?.let { ScorecardLines.inningsHeader(it) } ?: "There is no innings yet.")
        },
        QuickAction("Hear the batting") { services?.announceSpoken(spokenRows(innings, index, "batting", roles)) },
        QuickAction("Hear the bowling") { services?.announceSpoken(spokenRows(innings, index, "bowling", roles)) },
        QuickAction("Hear the wickets") { services?.announceSpoken(spokenRows(innings, index, "wickets", roles)) },
        // Patch 266: the Partnerships table had no way to be heard while the other three did.
        QuickAction("Hear the partnerships") { services?.announceSpoken(spokenRows(innings, index, "partnerships", roles)) },
        QuickAction("Back to match") { onBack() }
    )
    // Said when the page opens and whenever the innings or the table changes: where you are, and what the innings adds up to.
    LaunchedEffect(index, section) {
        if (current != null) services?.announceSpoken("$sectionLabel. ${ScorecardLines.inningsHeader(current)}")
    }
    PageColumn {
        ActionButton("Back to match", emphasised = true) { onBack() }
        PageHeading("Scorecard", actions)
        Gap(8)
        Notice(problem, error = true)
        if (card == null) Notice(if (problem.isEmpty()) "Reading the scorecard." else "")
        if (innings.size > 1) {
            // Patch 217: the ordinary scorecard's own two tabs, in its own order: the innings being played first, the first innings second.
            Text("Innings", style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
            // Patch 266: the switch is the ordinary scorecard's own control, not two buttons (ui/match/ScorecardScreen.kt, TabStrip): a row of Role.Tab
            // items in a selectableGroup, so TalkBack says "Second innings, tab, selected" here exactly as it does in an ordinary match.
            OnlineTabs(listOf("Second innings", "First innings"), if (index == innings.lastIndex) 0 else 1) { chosen ->
                pick = if (chosen == 0) innings.lastIndex else 0
            }
            Gap(8)
        }
        current?.let {
            Text(ScorecardLines.inningsHeader(it), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        }
        Gap(8)
        // Patch 266: the table switch is the ordinary scorecard's own control too (TabStrip): Batting, Bowling, Partnerships and Wickets as tabs, in the
        // ordinary order, instead of four filled buttons.
        OnlineTabs(CARD_SECTIONS.map { it.second }, CARD_SECTIONS.indexOfFirst { it.first == section }) { chosen ->
            CARD_SECTIONS.getOrNull(chosen)?.let { section = it.first }
        }
        Gap(8)
        // Patch 217: the line an ordinary scorecard puts at the top of the batting and the bowling tables, naming the captain, the vice-captain and the wicketkeeper.
        leaders?.let { Text(it, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(vertical = Space.s8)) }
        for (row in rows) {
            Text(row, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(vertical = Space.s8))
        }
        // Patch 218: one Back to match, at the top, as an ordinary scorecard has it; the copy at the bottom is gone.
    }
}

/**
 * Patch 266: the ordinary scorecard's tab strip, written once for the online page (ui/match/ScorecardScreen.kt, TabStrip). Each label is a Role.Tab carrying its own selected
 * state, inside a selectableGroup, which is foundation's own accessible pattern: TalkBack announces "Second innings, tab, selected" and "Batting, tab, not selected", where a
 * filled button is announced only as a button with no state. The row scrolls sideways so a long label or a large font size is not squeezed. It is written here rather than
 * shared because the ordinary one is private to its own file, and the two must stay the same shape: same pattern, same spoken state.
 */
@Composable
private fun OnlineTabs(labels: List<String>, selectedIndex: Int, onSelect: (Int) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .selectableGroup()
    ) {
        labels.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                textDecoration = if (selected) TextDecoration.Underline else null,
                modifier = Modifier
                    .selectable(selected = selected, role = Role.Tab, onClick = { onSelect(index) })
                    .padding(horizontal = Space.s16, vertical = Space.s12)
            )
        }
    }
}

/**
 * The field (patches 202 and 203): the arrangement for the bowling side, shown in the ordinary field-setting screen. When this player is fielding he sets it himself, with the
 * same screen, the same positions and the same checks an ordinary match gives him; when he is batting he sees it and cannot touch it. The server keeps what he sets
 * (MatchStateMachine.setFieldPlacements) and answers with the ordinary match's own words about a legal or an illegal arrangement.
 */
@Composable
internal fun OnlineFieldPage(matchId: String, onBack: () -> Unit, onFieldSet: (String) -> Unit = {}) {
    val services = LocalGameServices.current
    val scope = rememberCoroutineScope()
    var sheet by remember(matchId) { mutableStateOf<JsonObject?>(null) }
    var problem by remember(matchId) { mutableStateOf("") }
    var busy by remember(matchId) { mutableStateOf(false) }
    BackHandler { onBack() }
    // The field changes at the start of an over and after a bowler change, so it is read again every few seconds while the page is open.
    LaunchedEffect(matchId) {
        var failures = 0
        while (true) {
            val res = OnlineApi.call("GET", "/api/match/field?id=$matchId", null, 20_000)
            val json = res.json
            if (res.ok && json != null) {
                problem = ""
                sheet = json
                failures = 0
            } else {
                if (failures == 0) problem = res.message
                failures++
            }
            delay(if (failures == 0) 5000L else 15000L)
        }
    }
    val f = sheet
    if (f == null) {
        PageColumn {
            ActionButton("Back to match", emphasised = true) { onBack() }
            PageHeading("The field")
            Gap(8)
            Notice(problem, error = true)
            Notice(if (problem.isEmpty()) "Reading the field." else "")
        }
        return
    }
    val players = remember(f) { fieldingPlayers(f) }
    val placements = remember(f) { fieldingPlacements(f) }
    if (players.isEmpty() || placements.isEmpty()) {
        // An older server sends neither the eleven nor the positions: say so plainly instead of showing an empty field.
        PageColumn {
            ActionButton("Back to match", emphasised = true) { onBack() }
            PageHeading("The field")
            Gap(8)
            Notice(problem, error = true)
            // Patch 359: "the server needs its next update" describes our plumbing, not his situation.
            Notice("The field is not ready yet. Try again in a moment.")
        }
        return
    }
    FieldingScreen(
        teamName = f.str("bowlingTeam") ?: "",
        players = players,
        placements = placements,
        isPowerplay = f.bool("powerplay") == true,
        isReadOnly = f.bool("youAreFielding") != true,
        onConfirm = { chosen ->
            if (!busy) {
                busy = true
                scope.launch {
                    val body = LinkedHashMap<String, Any?>()
                    body["id"] = matchId
                    body["placements"] = chosen.map { p ->
                        mapOf("playerId" to p.playerId, "sector" to p.sector.name, "depth" to p.depth.name, "variant" to p.variant?.name)
                    }
                    val res = OnlineApi.call("POST", "/api/match/field", body, 20_000)
                    busy = false
                    if (res.ok) {
                        // The server answers in the ordinary match's own words (fieldSetMessage): legal, or illegal and every delivery a no-ball until it is fixed. As in an
                        // ordinary match, setting the field takes him back to the match, and the words are shown there (patch 227) rather than spoken over a page that is
                        // closing, which is how an ordinary match says it.
                        val said = res.json?.str("message") ?: "Field set."
                        onFieldSet(said)
                        onBack()
                    } else {
                        problem = res.message
                        services?.announceSpoken(res.message)
                    }
                }
            }
        },
        onBack = onBack
    )
}

/** The eleven that can be placed, as the field-setting screen wants them. */
private fun fieldingPlayers(f: JsonObject): List<Player> =
    f.arr("bowlingXI").objects().map { p ->
        Player(
            id = p.str("id") ?: "",
            teamId = p.str("teamId") ?: "",
            name = p.str("name") ?: "Fielder",
            role = runCatching { PlayerRole.valueOf((p.str("role") ?: "").uppercase()) }.getOrDefault(PlayerRole.BOWLER),
            battingRating = p.int("battingRating") ?: 50,
            bowlingRating = p.int("bowlingRating") ?: 50,
            fieldingRating = p.int("fieldingRating") ?: 50,
            bowlingStyle = runCatching { BowlingStyle.valueOf((p.str("bowlingStyle") ?: "").uppercase()) }.getOrDefault(BowlingStyle.PACE)
        )
    }

/** The arrangement the match is holding, as the field-setting screen wants it. */
private fun fieldingPlacements(f: JsonObject): List<FieldPlacement> =
    f.arr("fielders").objects().mapNotNull { p ->
        val id = p.str("id") ?: return@mapNotNull null
        val sector = runCatching { FieldingSector.valueOf((p.str("sector") ?: "").uppercase()) }.getOrNull() ?: return@mapNotNull null
        val depth = runCatching { FieldingDepth.valueOf((p.str("depth") ?: "").uppercase()) }.getOrNull() ?: return@mapNotNull null
        val variant = p.str("variant")?.let { name -> runCatching { SlipGullyVariant.valueOf(name.uppercase()) }.getOrNull() }
        FieldPlacement(id, sector, depth, variant)
    }

/**
 * A fielding chance as the server sent it (patch 204), in the shape the ordinary catch screen already takes. Every fact is the server's; nothing is filled in here.
 */
internal fun chanceFrom(j: JsonObject?): CatchChance? {
    if (j == null) return null
    val id = j.str("fielderId") ?: return null
    return CatchChance(
        fielderId = id,
        fielderName = j.str("fielderName") ?: "Fielder",
        fielderRating = j.int("fielderRating") ?: 50,
        position = j.str("position"),
        bowlerCatch = j.bool("bowlerCatch") == true,
        direction = runCatching { CatchDirection.valueOf((j.str("direction") ?: "").uppercase()) }.getOrDefault(CatchDirection.STRAIGHT),
        pulses = j.int("pulses") ?: 5,
        intervalMs = j.dbl("intervalMs") ?: 300.0,
        window = j.dbl("window") ?: 0.25,
        kind = runCatching { FieldingKind.valueOf((j.str("kind") ?: "").uppercase()) }.getOrDefault(FieldingKind.CATCH),
        batterName = j.str("batterName") ?: ""
    )
}

/** Patch 224: the run chance the server offers (logic/RunDecisions.kt RunChance), so the ordinary run page can be shown with it. */
internal fun runChanceFrom(j: JsonObject?): RunChance? {
    if (j == null) return null
    val potential = j.int("potential") ?: return null
    val c = RunChance(
        potential = potential,
        dangerous = j.bool("dangerous") == true,
        partnerCall = j.bool("partnerCall") == true,
        strikerName = j.str("strikerName") ?: "",
        fielderName = j.str("fielderName") ?: "",
        fielderPosition = j.str("fielderPosition") ?: "",
        depth = runCatching { FieldingDepth.valueOf((j.str("depth") ?: "").uppercase()) }.getOrDefault(FieldingDepth.SHORT),
        fielderRating = j.int("fielderRating") ?: 50,
        wherePhrase = j.str("wherePhrase") ?: "",
        kind = j.int("kind") ?: 0,
        noBall = j.bool("noBall") == true
    )
    c.keeperName = j.str("keeperName") ?: "the keeper"
    c.relayName = j.str("relayName") ?: ""
    return c
}

/**
 * Patch 493: one step of the online run page, as the server keeps it. The page itself decides nothing: [n] is which answer the page is on (0 is the opening,
 * before any answer), [said] is the line to say for it, [over] says the page has ended and this is its last line, and the three counts are the server's own, for
 * the page's "Runs so far" line and for the overthrow label.
 */
internal class RunStep(
    val n: Int,
    val said: String,
    val over: Boolean,
    val runs: Int,
    val overthrows: Int,
    val overLeft: Int
)

/** Patch 493: the step the server sent, or null on a server that does not keep one (an older build). */
internal fun runStepFrom(j: JsonObject?): RunStep? {
    if (j == null) return null
    return RunStep(
        n = j.int("n") ?: 0,
        said = j.str("said") ?: "",
        over = j.bool("over") == true,
        runs = j.int("runs") ?: 0,
        overthrows = j.int("overthrows") ?: 0,
        overLeft = j.int("overLeft") ?: 0
    )
}

/** The kind of review the fielding side is being offered (patch 205), by the server's name for it. */
internal fun reviewKindOf(name: String?): UmpireDecisions.ReviewKind =
    runCatching { UmpireDecisions.ReviewKind.valueOf((name ?: "").trim().uppercase()) }.getOrDefault(UmpireDecisions.ReviewKind.LBW)

/** The third umpire's answer the server worked out (patch 205), or null when the screen should work it out itself. */
internal fun verdictOrNull(name: String?): DrsVerdict? =
    name?.let { n -> runCatching { DrsVerdict.valueOf(n.trim().uppercase()) }.getOrNull() }

/** The delivery's quality tier, when the server sent one. */
internal fun tierOrNull(name: String?): BowlingQualityTier? =
    name?.let { n -> runCatching { BowlingQualityTier.valueOf(n.trim().uppercase()) }.getOrNull() }

/**
 * Patch 418: the answer the other phone gave to a review this one is only watching, or null when the server does not send one at all.
 *
 * "waiting" is the state the watching phone needs most: without it, a phone with no answer to give cannot tell "nobody has decided yet" from "the
 * server does not say", and it used to fill that gap with a dice roll of its own. Absent means an older server, which is the old behaviour.
 */
internal fun remoteReviewOf(review: JsonObject?): RemoteReview? {
    val state = review?.str("answered") ?: return null
    return RemoteReview(
        when (state) {
            "yes" -> true
            "no" -> false
            else -> null
        }
    )
}

/** The batter's timing on the shot being reviewed, by the server's name for it: the review screen says it in words, so it has to be the real one. */
internal fun timingOf(name: String?): BowlingQualityTier =
    runCatching { BowlingQualityTier.valueOf((name ?: "").trim().uppercase()) }.getOrDefault(BowlingQualityTier.GOOD)

/** The dismissal an appeal or a review is about, by the server's name for it. */
internal fun dismissalOf(name: String?): DismissalType =
    runCatching { DismissalType.valueOf((name ?: "").trim().uppercase()) }.getOrDefault(DismissalType.LBW)

/**
 * The third umpire's report as the server worked it out (patch 203). The phone shows this very report instead of working out a second one of its own, so the review he hears
 * and the review the match applies are the same review. Null when the server sent none, and then the screen works it out itself, as it always has.
 */
internal fun reviewReport(r: JsonObject?): DrsReport? {
    val verdict = r?.str("verdict")?.let { name -> runCatching { DrsVerdict.valueOf(name.uppercase()) }.getOrNull() } ?: return null
    val steps = r.arr("steps").objects().map { st ->
        DrsStep(
            atMs = st.long("atMs") ?: 0L,
            title = st.str("title") ?: "",
            detail = st.str("detail") ?: "",
            spoken = st.str("spoken") ?: ""
        )
    }
    return DrsReport(
        verdict = verdict,
        steps = steps,
        headline = r.str("headline") ?: "",
        explanation = r.str("explanation") ?: "",
        noBall = r.bool("noBall") == true
    )
}

/**
 * The online match's Match info: the two sides and their elevens, the ground and its pitch, the toss and the weather this match was given, each fact its own line. It says
 * plainly that rain is off in an online match instead of showing a chance of rain that can never happen.
 */
@Composable
internal fun OnlineMatchInfoPage(matchId: String, onBack: () -> Unit, base: String = "/api/match") {
    val services = LocalGameServices.current
    var info by remember(matchId) { mutableStateOf<JsonObject?>(null) }
    var problem by remember(matchId) { mutableStateOf("") }
    BackHandler { onBack() }
    // Read again every few seconds, so "Right now" in the Teams section is still right when it is read.
    LaunchedEffect(matchId) {
        var failures = 0
        while (true) {
            val res = OnlineApi.call("GET", "$base/info?id=$matchId", null, 20_000)
            val json = res.json
            if (res.ok && json != null) {
                problem = ""
                info = json
                failures = 0
            } else {
                if (failures == 0) problem = res.message
                failures++
            }
            delay(if (failures == 0) 10_000L else 20_000L)
        }
    }
    // Patch 218: which fielding this player chose (Settings > Manual fielding), told here rather than on the match screen, exactly as an ordinary Match info page tells it.
    val fieldingMode = services?.settings?.fieldingMode
    val sections = remember(info, fieldingMode) { info?.let { onlineInfoSections(it, fieldingMode) } ?: emptyList() }
    val elevenTitles = sections.filter { it.first.endsWith("playing XI") }.map { it.first }
    val actions = listOf(
        QuickAction("Hear the teams") { services?.announceSpoken(spokenSections(sections, listOf("Teams"))) },
        QuickAction("Hear the ground") { services?.announceSpoken(spokenSections(sections, listOf("Venue"))) },
        QuickAction("Hear the toss") { services?.announceSpoken(spokenSections(sections, listOf("Toss"))) },
        QuickAction("Hear the weather") { services?.announceSpoken(spokenSections(sections, listOf("Weather today"))) },
        QuickAction("Hear the elevens") { services?.announceSpoken(spokenSections(sections, elevenTitles)) },
        QuickAction("Back to match") { onBack() }
    )
    PageColumn {
        ActionButton("Back to match", emphasised = true) { onBack() }
        PageHeading("Match info", actions)
        Gap(8)
        Notice(problem, error = true)
        if (info == null) Notice(if (problem.isEmpty()) "Reading the match information." else "")
        for ((title, lines) in sections) {
            Gap(16)
            Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
            Gap(4)
            for (line in lines) {
                Text(line, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(vertical = Space.s4))
            }
        }
        // Patch 218: one Back to match, at the top, as an ordinary Match info page has it; the copy at the bottom is gone.
    }
}

/** "India (you, Gurshan)" or "Australia (the computer)". */
private fun sideName(t: JsonObject): String {
    val name = t.str("name") ?: "A team"
    val who = if (t.bool("computer") == true) "the computer" else t.str("player")
    return if (who == null) name else "$name ($who)"
}

/** Match info's sections and lines, built only from what the server sent. */
private fun onlineInfoSections(info: JsonObject, fieldingMode: FieldingMode? = null): List<Pair<String, List<String>>> {
    val sections = ArrayList<Pair<String, List<String>>>()
    val teams = info.arr("teams").objects()
    val stadium = info.obj("stadium")
    val weather = info.obj("weather")

    // Patch 218: the fielding he has chosen, first, as an ordinary Match info page puts it.
    if (fieldingMode != null && fieldingMode != FieldingMode.AUTOMATIC) {
        val what = if (fieldingMode == FieldingMode.HALF_MANUAL) {
            "Half manual fielding: you take the catches."
        } else {
            "Full manual fielding: you take the catches, stop singles and doubles, stump and run out."
        }
        sections.add("Fielding" to listOf(what + " Your team's chances are yours to take."))
    }

    val teamLines = ArrayList<String>()
    // Patch 218: the ordinary page's own order in this section: the referee, then the two sides, then the format, then where the match stands.
    info.str("referee")?.let { teamLines.add("Match referee: $it.") }
    if (teams.size >= 2) teamLines.add("${sideName(teams[0])} versus ${sideName(teams[1])}.")
    val format = onlineEnum<MatchFormat>(info.str("format"))
    val overs = info.int("oversLimit")
    if (format != null) {
        val perInnings = if (format != MatchFormat.TEST && overs != null) ". ${countOf(overs, "over")} an innings." else "."
        teamLines.add("Format: ${ScorecardText.formatName(format)}$perInnings")
    }
    val score = info.obj("score")
    if (score != null) {
        teamLines.add(
            "Right now: Score: ${score.int("runs") ?: 0} for ${score.int("wickets") ?: 0} in " +
                "${score.int("overs") ?: 0}.${score.int("balls") ?: 0} overs."
        )
    }
    if (info.bool("opponentIsComputer") == true) teamLines.add("Your opponent is the computer.")
    sections.add("Teams" to teamLines)

    val venueLines = ArrayList<String>()
    if (stadium != null) {
        stadium.str("name")?.let { venueLines.add(it) }
        val city = stadium.str("city")
        val country = stadium.str("country")
        if (city != null && country != null) venueLines.add("$city, $country.")
        // Patch 662: whose ground came up. The two players each pick a ground and the server tosses a coin between them, so this says which of the two the match
        // is being played on rather than leaving him to wonder whether his own choice counted.
        stadium.str("host")?.let { host ->
            venueLines.add(if (host == info.str("you")) "This is your ground." else "This is " + host + "'s ground.")
        }
        // Patch 239: the home grounds may not be there at all, so the array is asked for the safe way. The build caught this line; nothing else in the patch was wrong.
        val home = info.arr("homeTeams")?.mapNotNull { runCatching { it.asString }.getOrNull() } ?: emptyList()
        if (home.isNotEmpty()) venueLines.add("Home ground of ${home.joinToString(" and ")}.")
        onlineEnum<PitchType>(stadium.str("pitch"))?.let { venueLines.add("Pitch: ${ScorecardText.pitchName(it)}.") }
        stadium.str("pitchDescription")?.let { venueLines.add(it) }
        val details = ArrayList<String>()
        onlineEnum<BoundarySize>(stadium.str("boundary"))?.let { details.add("Boundaries: ${ScorecardText.boundaryName(it)}.") }
        stadium.int("altitudeM")?.let { details.add("Altitude: $it metres.") }
        stadium.dbl("dewFactor")?.let { details.add(ScorecardText.dewName(it).replaceFirstChar { c -> c.uppercase() } + ".") }
        if (details.isNotEmpty()) venueLines.add(details.joinToString(" "))
        stadium.int("averageFirstInnings")?.let { venueLines.add("Average T20 first innings score here: $it.") }
        stadium.str("climate")?.let { venueLines.add(it) }
    }
    sections.add("Venue" to venueLines)

    val tossText = tossLine(info)
    if (tossText.isNotEmpty()) sections.add("Toss" to listOf(tossText))

    val weatherLines = ArrayList<String>()
    if (weather != null) {
        val condition = onlineEnum<WeatherCondition>(weather.str("condition"))
        val temperature = weather.int("temperatureC")
        val humidity = weather.int("humidityPercent")
        val wind = weather.int("windKph")
        // Rain is off in an online match, so a light-rain sky is said as overcast, exactly as an ordinary match says it when its rules turn rain off.
        val shown = if (info.bool("rain") != true && condition == WeatherCondition.LIGHT_RAIN) WeatherCondition.OVERCAST else condition
        if (shown != null && temperature != null && humidity != null && wind != null) {
            weatherLines.add(
                "${ScorecardText.weatherName(shown)}, $temperature degrees Celsius, humidity $humidity percent, " +
                    "wind $wind kilometres an hour."
            )
        }
        weatherLines.add("Rain is off in an online match, so the weather never stops play.")
        // Patch 218: the ordinary page names the time of day when the match was given one, and falls back to day or day-night when it was not.
        weatherLines.add(
            when (onlineEnum<com.cricketsim.logic.MatchTime>(weather.str("timeOfDay"))) {
                com.cricketsim.logic.MatchTime.MORNING -> "A morning match."
                com.cricketsim.logic.MatchTime.AFTERNOON -> "An afternoon match."
                com.cricketsim.logic.MatchTime.EVENING -> "An evening match, under lights."
                null -> if (weather.bool("isDayNight") == true) "A day-night match, under lights for at least the second innings." else "A day match."
            }
        )
    }
    if (weatherLines.isNotEmpty()) sections.add("Weather today" to weatherLines)

    for (t in teams) {
        val players = t.arr("players").objects()
        val captainId = t.str("captainId")
        val viceId = t.str("viceCaptainId")
        val keeperId = t.str("wicketkeeperId")
        fun nameOf(id: String?): String? = if (id == null) null else players.firstOrNull { it.str("id") == id }?.str("name")
        val lines = ArrayList<String>()
        lines.add(
            "Captain: ${nameOf(captainId) ?: "not named"}. Vice-captain: ${nameOf(viceId) ?: "not named"}. " +
                "Wicketkeeper: ${nameOf(keeperId) ?: "not named"}."
        )
        players.forEachIndexed { position, p ->
            val id = p.str("id")
            val role = onlineEnum<PlayerRole>(p.str("role"))?.let { ScorecardText.roleName(it) } ?: "player"
            val tags = ArrayList<String>()
            if (id != null && id == captainId) tags.add("captain")
            if (id != null && id == viceId) tags.add("vice-captain")
            if (id != null && id == keeperId) tags.add("wicketkeeper")
            val tagText = if (tags.isEmpty()) "" else ", " + tags.joinToString(", ")
            lines.add("${position + 1}. ${p.str("name")}, $role$tagText")
        }
        sections.add("${t.str("name") ?: "Team"} playing XI" to lines)
    }
    return sections
}
