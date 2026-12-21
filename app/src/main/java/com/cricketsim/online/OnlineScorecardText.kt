package com.cricketsim.online

import com.cricketsim.logic.InningsData
import com.cricketsim.ui.match.ScorecardLines
import com.cricketsim.ui.match.countOf
import com.google.gson.JsonObject
import java.util.Locale

/**
 * Patch 221: the finished online match as the plain text an ordinary match shares and copies (ui/match/ScorecardText.kt).
 *
 * He asked for the Share scorecard and Copy scorecard buttons on the result screen, and accepted that this means a second builder on the phone: an online match has no
 * [com.cricketsim.logic.MatchState] here, only the server's own answer. So the same lines are written from the server's facts, in the same order, with the same words
 * and the same helpers an ordinary match uses (ScorecardLines, countOf), and the sharing itself is the ordinary match's own code (ScorecardText.share, ScorecardText.copy),
 * so the sheet, the subject line and the "The scorecard is copied. You can paste it anywhere." toast are identical.
 *
 * What an ordinary scorecard carries and an online one has no facts for is left out rather than made up: there is no tournament line, no Super Over section (until the
 * server plays one), and no Impact Players section, because an online match has none of those.
 */
internal object OnlineScorecardText {

    private fun one(v: Double): String = String.format(Locale.US, "%.1f", v)
    private fun two(v: Double): String = String.format(Locale.US, "%.2f", v)

    /** "T20", "5 overs", "1 over", as an ordinary match names the format it played. */
    private fun formatName(key: String, oversLimit: Int): String = when (key) {
        "T20" -> "T20"
        "T10" -> "T10"
        "TEST" -> "Test"
        "ODI" -> "ODI"
        "FIVE_OVERS" -> "5 overs"
        "ONE_OVER" -> "1 over"
        else -> if (oversLimit > 0) "$oversLimit overs" else key
    }

    /** A short side label for shared/read-aloud results, including the online player who represented it. */
    private fun sideName(team: JsonObject?, fallback: String): String {
        val name = team?.str("name") ?: fallback
        val player = if (team?.bool("computer") == true) "the computer" else team?.str("player")?.takeIf { it.isNotBlank() }
        return if (player == null) name else "$name ($player)"
    }

    /** "India (Yashwant) vs Australia (Sanjeev)", the match identity shared with the scorecard. */
    fun matchup(info: JsonObject): String {
        val teams = info.arr("teams").objects()
        return "${sideName(teams.getOrNull(0), "Your side")} vs ${sideName(teams.getOrNull(1), "the other side")}"
    }

    /** "India: captain Rohit Sharma, vice-captain Virat Kohli, wicketkeeper KL Rahul.", as an ordinary scorecard says it. */
    private fun leadersLine(team: JsonObject): String {
        val players = team.arr("players").objects().associateBy { it.str("id") ?: "" }
        fun nameOf(id: String?): String = id?.let { players[it]?.str("name") } ?: "not named"
        return "${team.str("name") ?: "The side"}: captain ${nameOf(team.str("captainId"))}, " +
            "vice-captain ${nameOf(team.str("viceCaptainId"))}, wicketkeeper ${nameOf(team.str("wicketkeeperId"))}."
    }

    /** The share-sheet subject names both teams and the players who represented them. */
    fun subject(info: JsonObject): String = "${matchup(info)} scorecard"

    /** The whole finished match: teams, ground, toss, result, then each innings in full. [result] is the match view's own "result" object. */
    fun build(card: JsonObject, info: JsonObject, result: JsonObject?): String {
        val teams = info.arr("teams").objects()
        val mine = teams.getOrNull(0)
        val theirs = teams.getOrNull(1)
        val roles = OnlineCard.roles(card)
        val sb = StringBuilder()
        sb.append("SCORECARD\n")
        sb.append(matchup(info)).append("\n")
        val stadium = info.obj("stadium")
        sb.append(formatName(info.str("format") ?: "", info.int("oversLimit") ?: 0)).append(" match at ")
            .append(stadium?.str("name") ?: "the ground")
        stadium?.str("city")?.let { sb.append(", ").append(it) }
        stadium?.str("country")?.let { sb.append(", ").append(it) }
        sb.append("\n")
        // The toss, in the ordinary words: "India won the toss and chose to bat."
        val tossWinner = info.str("tossWinner")
        if (tossWinner != null) {
            val winnerTeam = if (info.bool("youWonToss") == true) mine?.str("name") else theirs?.str("name")
            val choice = info.str("tossChoice")
            sb.append(winnerTeam ?: tossWinner).append(" won the toss")
            if (choice != null) sb.append(" and chose to ").append(choice)
            sb.append(".\n")
        }
        result?.str("text")?.let { if (it.isNotBlank()) sb.append("Result: ").append(it).append("\n") }
        result?.obj("playerOfTheMatch")?.let { pom ->
            pom.str("name")?.let { name ->
                sb.append("Player of the match: ").append(name)
                pom.str("teamName")?.let { t -> sb.append(" (").append(t).append(")") }
                pom.str("summary")?.let { s -> sb.append(", ").append(s) }
                sb.append(".\n")
            }
        }

        sb.append("\nTEAM LEADERS\n")
        mine?.let { sb.append(leadersLine(it)).append("\n") }
        theirs?.let { sb.append(leadersLine(it)).append("\n") }

        val ordinals = listOf("FIRST INNINGS", "SECOND INNINGS")
        OnlineCard.inningsList(card).forEachIndexed { i, inn ->
            appendInnings(sb, ordinals.getOrElse(i) { "NEXT INNINGS" }, inn, roles)
        }
        // Patch 223: the section an ordinary scorecard text carries for a Super Over, in its own words (SuperOver.summaryLines).
        val rounds = card.arr("superOverResults")?.objects() ?: emptyList()
        if (rounds.isNotEmpty()) {
            sb.append("\nSUPER OVER\n")
            for (row in rounds) {
                sb.append("Super Over ${row.int("round") ?: 0}: ${row.str("firstBattingTeam") ?: ""} ${row.int("firstRuns") ?: 0} for ${row.int("firstWickets") ?: 0}, ")
                sb.append("${row.str("secondBattingTeam") ?: ""} ${row.int("secondRuns") ?: 0} for ${row.int("secondWickets") ?: 0}.\n")
            }
        }
        sb.append("\nShared from the Accessible Cricket Simulator.")
        return sb.toString()
    }

    /** One innings, in the ordinary order and words: batting, extras, total, bowling, fall of wickets. */
    private fun appendInnings(sb: StringBuilder, title: String, inn: InningsData, roles: Map<String, String>) {
        sb.append("\n").append(title).append("\n")
        sb.append(inn.battingTeamName).append(": ").append(inn.totalRuns).append("/").append(inn.totalWickets)
            .append(" in ").append(inn.totalOvers).append(".").append(inn.totalBalls).append(" overs\n\n")

        sb.append("Batting\n")
        inn.batsmanStats.forEachIndexed { i, b ->
            val status = if (b.isOut) ScorecardLines.dismissalPhrase(b.dismissalType, b.dismissedBy, b.caughtBy, b.caughtAt) else "not out"
            sb.append(i + 1).append(". ").append(ScorecardLines.named(b.playerName, b.playerId, roles)).append(" - ").append(status)
                .append(" - ").append(b.runs).append(" off ").append(countOf(b.ballsFaced, "ball"))
                .append(", ").append(countOf(b.fours, "four")).append(", ").append(countOf(b.sixes, "six", "sixes"))
                .append(", strike rate ").append(one(b.strikeRate)).append("\n")
        }
        sb.append("Extras: ").append(inn.extras.total).append(" (")
            .append(countOf(inn.extras.wides, "wide")).append(", ").append(countOf(inn.extras.noBalls, "no ball"))
            .append(if (inn.extras.byes > 0) ", " + countOf(inn.extras.byes, "bye") else "")
            .append(if (inn.extras.legByes > 0) ", " + countOf(inn.extras.legByes, "leg bye") else "").append(")\n")
        sb.append("Total: ").append(inn.totalRuns).append(" for ").append(inn.totalWickets)
            .append(" in ").append(inn.totalOvers).append(".").append(inn.totalBalls).append(" overs\n\n")

        sb.append("Bowling\n")
        inn.bowlerStats.forEachIndexed { i, b ->
            sb.append(i + 1).append(". ").append(ScorecardLines.named(b.playerName, b.playerId, roles)).append(" - ")
                .append(b.overs).append(".").append(b.balls).append(" overs, ")
                .append(countOf(b.maidens, "maiden")).append(", ")
                .append(countOf(b.runsConceded, "run")).append(", ")
                .append(countOf(b.wickets, "wicket")).append(", economy ").append(two(b.economy)).append("\n")
        }

        if (inn.fallOfWickets.isNotEmpty()) {
            sb.append("\nFall of wickets\n")
            inn.fallOfWickets.forEach { w ->
                sb.append(w.wicketNumber).append("-").append(w.teamRuns).append(" (").append(ScorecardLines.named(w.batsmanName, w.batsmanId, roles))
                    .append(", ").append(w.overs).append(".").append(w.balls).append(" overs)\n")
            }
        }
    }
}
