package com.cricketsim.online

import com.cricketsim.logic.BatsmanStats
import com.cricketsim.logic.BowlerStats
import com.cricketsim.logic.DismissalType
import com.cricketsim.logic.Extras
import com.cricketsim.logic.FallOfWicket
import com.cricketsim.logic.InningsData
import com.cricketsim.logic.Partnership
import com.cricketsim.ui.match.ScorecardLines
import com.google.gson.JsonObject

/**
 * The online match's scorecard (patch 201), turned back into the ordinary match's own [InningsData] so the rows are worded by the same code an ordinary match's scorecard
 * uses (ui/match/MatchLines.kt, ScorecardLines) and read the same way. Nothing is invented: a row appears only when the server sent the figures for it, and a phone talking
 * to a server that does not send a scorecard yet gets an empty page with the server's own message rather than a made-up one.
 */
internal object OnlineCard {

    private fun dismissal(name: String?): DismissalType? =
        if (name == null) null else enumValues<DismissalType>().firstOrNull { it.name == name }

    fun innings(o: JsonObject): InningsData {
        val batting = o.arr("batting").objects().map { b ->
            BatsmanStats(
                playerId = b.str("id") ?: "",
                playerName = b.str("name") ?: "",
                runs = b.int("runs") ?: 0,
                ballsFaced = b.int("balls") ?: 0,
                fours = b.int("fours") ?: 0,
                sixes = b.int("sixes") ?: 0,
                strikeRate = b.dbl("strikeRate") ?: 0.0,
                isOut = b.bool("isOut") == true,
                dismissalType = dismissal(b.str("dismissalType")),
                dismissedBy = b.str("dismissedBy"),
                isCurrentlyBatting = b.bool("batting") == true,
                caughtBy = b.str("caughtBy"),
                caughtAt = b.str("caughtAt")
            )
        }
        val bowling = o.arr("bowling").objects().map { b ->
            BowlerStats(
                playerId = b.str("id") ?: "",
                playerName = b.str("name") ?: "",
                overs = b.int("overs") ?: 0,
                balls = b.int("balls") ?: 0,
                maidens = b.int("maidens") ?: 0,
                runsConceded = b.int("runs") ?: 0,
                wickets = b.int("wickets") ?: 0,
                economy = b.dbl("economy") ?: 0.0,
                wides = b.int("wides") ?: 0,
                noBalls = b.int("noBalls") ?: 0
            )
        }
        val extrasJson = o.obj("extras")
        val extras = Extras(
            wides = extrasJson?.int("wides") ?: 0,
            noBalls = extrasJson?.int("noBalls") ?: 0,
            total = extrasJson?.int("total") ?: 0,
            byes = extrasJson?.int("byes") ?: 0,
            legByes = extrasJson?.int("legByes") ?: 0
        )
        val wickets = o.arr("fallOfWickets").objects().map { w ->
            FallOfWicket(
                wicketNumber = w.int("wicketNumber") ?: 0,
                batsmanId = w.str("batsmanId") ?: "",
                batsmanName = w.str("batsmanName") ?: "",
                batsmanRuns = w.int("batsmanRuns") ?: 0,
                batsmanBalls = w.int("batsmanBalls") ?: 0,
                teamRuns = w.int("teamRuns") ?: 0,
                overs = w.int("overs") ?: 0,
                balls = w.int("balls") ?: 0,
                dismissalType = dismissal(w.str("dismissalType")) ?: DismissalType.BOWLED,
                dismissedBy = w.str("dismissedBy") ?: "",
                caughtBy = w.str("caughtBy"),
                caughtAt = w.str("caughtAt")
            )
        }
        return InningsData(
            battingTeamId = "",
            battingTeamName = o.str("battingTeam") ?: "",
            bowlingTeamId = "",
            bowlingTeamName = o.str("bowlingTeam") ?: "",
            batsmanStats = batting,
            bowlerStats = bowling,
            // Patch 217: the partnerships the server sends, in the ordinary scorecard's own shape.
            partnerships = o.arr("partnerships").objects().map { partnershipOf(it) },
            currentPartnership = o.obj("currentPartnership")?.let { partnershipOf(it) } ?: Partnership("", "", 0, "", "", 0, 0, 0),
            totalRuns = o.int("runs") ?: 0,
            totalWickets = o.int("wickets") ?: 0,
            totalOvers = o.int("overs") ?: 0,
            totalBalls = o.int("balls") ?: 0,
            extras = extras,
            fallOfWickets = wickets
        )
    }

    /** One partnership, as the server sent it (patch 217). */
    private fun partnershipOf(p: JsonObject): Partnership = Partnership(
        batsman1Id = p.str("batsman1Id") ?: "",
        batsman1Name = p.str("batsman1Name") ?: "",
        batsman1Runs = p.int("batsman1Runs") ?: 0,
        batsman2Id = p.str("batsman2Id") ?: "",
        batsman2Name = p.str("batsman2Name") ?: "",
        batsman2Runs = p.int("batsman2Runs") ?: 0,
        totalRuns = p.int("totalRuns") ?: 0,
        balls = p.int("balls") ?: 0,
        extras = p.int("extras") ?: 0
    )

    /** Both innings of the match so far, the first innings first. */
    fun inningsList(card: JsonObject): List<InningsData> = card.arr("innings").objects().map { innings(it) }

    /** The rows of one section, worded exactly as an ordinary match's scorecard words them. */
    fun rows(innings: InningsData, section: String, roles: Map<String, String>, currentBowlerId: String?): List<String> = when (section) {
        "bowling" -> ScorecardLines.bowlingRows(innings, currentBowlerId, roles)
        // Patch 217: the Partnerships table the ordinary scorecard has, worded by its own code (ScorecardLines.partnershipRows).
        "partnerships" -> ScorecardLines.partnershipRows(innings, roles)
        "wickets" -> ScorecardLines.wicketRows(innings, roles)
        else -> ScorecardLines.battingRows(innings, roles)
    }

    /** The captain, vice-captain and wicketkeeper tags the server sent, by player id. */
    fun roles(card: JsonObject): Map<String, String> {
        val map = HashMap<String, String>()
        val r = card.obj("roles") ?: return map
        for (key in r.keySet()) {
            val value = r.str(key)
            if (value != null) map[key] = value
        }
        return map
    }
}
