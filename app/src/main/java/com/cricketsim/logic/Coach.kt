package com.cricketsim.logic

/**
 * Patch 671: one saved coach of the Coach mode (Home > Coach mode), and the small world around him.
 *
 * WHAT THIS IS. Coach mode is the third way to play the game beside a match and My Player: he is the coach, he never bats, bowls or
 * fields, and the game is his judgement - who plays, who bowls when, how the side attacks, and what the board makes of the season.
 * This file holds only the coach himself: the name, the age, the country, the state, the club and the level he coaches at. The season,
 * the squad, the tactics and the record are later parts, and every one of them is a field here that starts empty, so the shape of a
 * saved coach never has to change under a coach already saved.
 *
 * WHY IT IS A SEPARATE CLASS FROM CareerProfile. Career mode's profile is a player's own career and `careers.json` is the one file in
 * the game that a player's time lives in; Coach mode writes `coaches.json` and never touches it. Nothing in this file or its store
 * reads, writes or repairs a career, so a bug here cannot cost anybody a career.
 *
 * WHY EVERY FIELD ADDED LATER IS NULLABLE. Gson builds these classes without running the constructor, so a field the saved JSON does
 * not have comes out null even when it is declared with a default (this is the crash that career mode's school fields caused). A
 * coach saved by this patch has no plan, no squad and no record, so every later field is declared `Type?` and read through a getter
 * that never returns null. [schemaVersion] is the other half: [com.cricketsim.persistence.CoachRepair] reads it before the coach is
 * read, and a coach saved by a NEWER version of the game is never written over by an older one.
 *
 * @param level "Club", "State" or "International" (see [CoachWorld.LEVELS]). A coach starts at club level: the same cricket career
 * mode starts at school, a coach starts at a district club, with the same international, league and domestic teams above him.
 * @param season the season he is in (1 = the first); 0 on a coach saved before the season existed means the first.
 * @param reputation 0 to 100: how the game's cricket thinks of him. It starts at 0 - an unknown club coach - and it is what opens
 * the next door. Nothing reads it yet; it is saved from the first patch so a coach's history is never lost when it does.
 * @param boardConfidence 0 to 100: the board's patience with him. It starts at 50 and the season moves it.
 */
data class CoachProfile(
    val id: String,
    val firstName: String,
    val lastName: String,
    val age: Int,
    val country: String,
    val state: String,
    val club: String,
    val level: String = CoachWorld.CLUB,
    val createdAt: Long = 0L,
    val season: Int = 0,
    val reputation: Int = 0,
    val boardConfidence: Int = 50,
    /** What the board wants from this season, one line each (later parts). */
    val objectives: List<String>? = null,
    /** The trophies and promotions he has won, oldest first (later parts). */
    val honours: List<String>? = null,
    /** The news feed about him, newest first (later parts). */
    val news: List<String>? = null,
    /** Patch 677: the eleven he picked, in batting order (player ids from his season's squad). Null until he picks one. */
    val xi: List<String>? = null,
    /** Patch 677: the captain he named (a player id in [xi]). Null until he names one. */
    val captainId: String? = null,
    /** Patch 691: how warm the press are towards him, from -30 to 30. Nothing else in the game reads it. */
    val pressMood: Int = 0,
    /** Patch 691: how many press conferences he has faced. Null means he has never been in the room. */
    val pressConferences: Int? = null,
    /** Patch 695: what each player has gained from training this season, by player id. Cleared when the season turns over. */
    val trainingGains: Map<String, Int>? = null,
    /** Patch 716: what each player thinks of him, from 0 to 100, by player id. Fifty is a man who does not know him yet. */
    val trust: Map<String, Int>? = null,
    /** Patch 714: his staff, by job (assistant, batting, bowling, fielding) to the quality of the man in post. */
    val staff: Map<String, Int>? = null,
    /** Patch 713: what he has to spend on players, in thousands. Goes down when he signs a man and up when he lets one go. */
    val budget: Int = CoachMarket.START_BUDGET,
    /** Patch 705: the dressing room, from -10 to 10. Moved by results and by one word, and worth at most one point of fielding. */
    val morale: Int = 0,
    /** Patch 671: the shape of this coach as it was saved (0 = saved before the number existed). [CoachRepair] reads it. */
    val schemaVersion: Int = 0
) {
    val fullName: String get() = "$firstName $lastName".trim()

    /** True while he coaches a district club. */
    val isClub: Boolean get() = level == CoachWorld.CLUB

    /** True while he coaches a state, county, province or regional side. */
    val isState: Boolean get() = level == CoachWorld.STATE

    /** True while he coaches a national side. */
    val isInternational: Boolean get() = level == CoachWorld.INTERNATIONAL

    /** The season he is in, never below one. */
    val seasonNumber: Int get() = maxOf(1, season)

    /** One spoken line about the coach himself: who he is and where he works. */
    fun describe(): String = "$fullName, age $age. Coach of $club, $state, $country."

    /** One spoken line about the level he coaches at and the season he is in. */
    fun levelLine(): String = when {
        isInternational -> "You coach the $country national side. Season $seasonNumber."
        isState -> "You coach the ${CoachWorld.stateSideName(country, state)} side. Season $seasonNumber."
        else -> "You coach $club at club level. Season $seasonNumber."
    }

    /** One spoken line about what the game's cricket makes of him, and how patient the board is. */
    fun standingLine(): String {
        val known = when {
            reputation >= 80 -> "Your reputation is national: the game's cricket knows you."
            reputation >= 50 -> "Your reputation is growing: people outside your own cricket know your name."
            reputation >= 20 -> "Your reputation is local: the clubs around you know your work."
            else -> "Nobody outside your own club knows you yet."
        }
        val board = when {
            boardConfidence >= 70 -> "The board is behind you."
            boardConfidence >= 40 -> "The board is watching the season."
            else -> "The board is losing patience."
        }
        return "$known $board"
    }

    /** The objectives the board set, one spoken line each; empty when none have been set yet. */
    fun objectiveLines(): List<String> = objectives?.filter { it.isNotBlank() } ?: emptyList()
}

/**
 * Patch 671: the levels a coach can work at, in order, and the small things every coach screen needs to say.
 *
 * The names are the ones career mode's cricket already uses (a district club, the state side, the national side), because a coach
 * moves through the same pyramid a player does: win the club competition and the state association comes, do well with the state and
 * the national board comes. The first letters are all different (C, S, I), which matters to a TalkBack user who navigates a list by
 * its first letter.
 */
object CoachWorld {

    /** How many coaches can be saved at once, the same five career mode allows. */
    const val MAX_COACHES = 5

    /** A coach is an adult who has played or worked in the game: the age is his, and it is only ever spoken. */
    const val MIN_AGE = 25
    const val MAX_AGE = 70

    const val MAX_NAME_LENGTH = 20

    const val CLUB = "Club"
    const val STATE = "State"
    const val INTERNATIONAL = "International"

    /** One level of the game, in order, with the line that says what a job there is. */
    data class Level(val label: String, val description: String)

    val LEVELS = listOf(
        Level(CLUB, "A district club. The cricket career mode starts at school, a coach starts here, with the state's players above him."),
        Level(STATE, "The state, county, province or regional side, in its domestic competitions."),
        Level(INTERNATIONAL, "The national side, in Test and white-ball cricket.")
    )

    fun findLevel(label: String?): Level? = LEVELS.find { it.label == label }

    /** The level above [level], or null at the top. Used when a promotion is offered. */
    fun next(level: String?): String? {
        val i = LEVELS.indexOfFirst { it.label == level }
        if (i < 0 || i >= LEVELS.size - 1) return null
        return LEVELS[i + 1].label
    }

    /** How the state side is named on screen: the state's first domestic team, or the state itself. */
    fun stateSideName(country: String, state: String): String =
        CareerWorld.findState(country, state)?.domesticTeams?.firstOrNull() ?: state

    /** The clubs a coach can start at, in his state: the same district clubs career mode's players join. */
    fun clubs(country: String, state: String): List<String> = CareerWorld.clubs(country, state)
}
