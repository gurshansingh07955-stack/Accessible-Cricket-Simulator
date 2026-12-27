package com.cricketsim.logic

/**
 * Patch 664: the Playing XI a team used in its last match, written down and read back - the half of LastXIStore that is a
 * question about players rather than a question about a phone.
 *
 * It is here, in the game's own logic and with no Android in it, because it is the half that was wrong and the half a test can
 * hold: the eleven used to be written down as player IDS, and an id is a fresh UUID made when a process builds the squads
 * (CricketData.createPlayer), so the ids written down by one start of the app were never seen again by the next one and the
 * saved eleven could not be found after a restart. It is written down as the players' NAMES now: a game team's players cannot
 * be renamed (Customisation.saveEdit keys an edit by the name), and a name is the same on every start and on both sides of an
 * online match.
 *
 * Nothing here throws and nothing here guesses. A saved eleven that cannot be read exactly - a name that is not in this
 * squad, a name that is in it twice, the wrong number of parts, or the ids an older build wrote - comes back as null, so the
 * screen simply does not offer "Play with your last match's Playing XI" rather than offering an eleven nobody picked.
 */
object LastXI {

    const val SEP = "|"
    const val XI_SIZE = 11

    /** Patch 178's saved eleven, now held here so that the reading of it needs no phone: eleven ids of THIS start, and the three jobs. */
    class Saved(val playerIds: List<String>, val captainId: String, val viceCaptainId: String, val wicketkeeperId: String) {
        /** True only if all eleven are still in this squad (a tournament squad or a career team can differ) and the three roles are in the XI. */
        fun isValidFor(team: Team): Boolean {
            val squad = team.players.map { it.id }.toSet()
            return playerIds.size == XI_SIZE && playerIds.toSet().size == XI_SIZE && playerIds.all { it in squad } &&
                captainId in playerIds && viceCaptainId in playerIds && wicketkeeperId in playerIds && captainId != viceCaptainId
        }
    }

    /**
     * The eleven as it is written down: the players' names, then the captain's, the vice-captain's and the wicketkeeper's,
     * separated by [SEP]. Null when one of the ids is not in this squad (a tournament or career side that has changed) or when a
     * name carries the separator itself, because either way the line could not be read back as the same eleven.
     */
    fun encode(team: Team, playerIds: List<String>, captainId: String, viceCaptainId: String, wicketkeeperId: String): String? {
        val names = ArrayList<String>(XI_SIZE + 3)
        for (id in playerIds + listOf(captainId, viceCaptainId, wicketkeeperId)) {
            val name = team.players.firstOrNull { it.id == id }?.name ?: return null
            if (name.contains(SEP)) return null
            names.add(name)
        }
        return names.joinToString(SEP)
    }

    /**
     * The eleven a saved line names, on THIS start's squad: the ids are looked up by name, so the eleven survives a restart, a
     * new build of the app, and the online match that runs in another process. Null unless the line is exactly eleven names and
     * three jobs, every one of them naming one player of this squad, with the three jobs in the eleven.
     */
    fun decode(raw: String?, team: Team): Saved? {
        val parts = raw?.split(SEP) ?: return null
        if (parts.size != XI_SIZE + 3) return null
        val ids = ArrayList<String>(XI_SIZE + 3)
        for (name in parts) {
            val matches = team.players.filter { it.name.trim().equals(name.trim(), ignoreCase = true) }
            if (matches.size != 1) return null
            ids.add(matches[0].id)
        }
        val saved = Saved(ids.take(XI_SIZE), ids[XI_SIZE], ids[XI_SIZE + 1], ids[XI_SIZE + 2])
        return if (saved.isValidFor(team)) saved else null
    }
}
