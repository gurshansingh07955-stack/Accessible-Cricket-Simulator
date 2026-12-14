package com.cricketsim.server

/**
 * Patch 377: what an admin is allowed to do.
 *
 * An admin is a set of powers and nothing more. The owner holds every one of them always and they cannot be taken away, so
 * there is always exactly one account that can put the server back in order.
 *
 * Stored as plain words in one column (users.admin_powers, comma separated), not as a bitmask: a row read in a database
 * console says what it means, a power added later is a word rather than a bit nobody remembers, and a word this build does
 * not know is simply ignored instead of granting something.
 */
object Powers {
    const val BAN = "ban"
    const val END_MATCH = "end_match"
    const val CLEAR_QUEUE = "clear_queue"
    const val MAINTENANCE = "maintenance"
    const val READ = "read"
    const val MAKE_ADMIN = "make_admin"

    /** Patch 392: sending notices to players, in text or as a recorded voice message. */
    const val NOTICES = "notices"

    /** Every power, in the order the admin screens read them out. */
    val ALL = listOf(BAN, END_MATCH, CLEAR_QUEUE, MAINTENANCE, READ, MAKE_ADMIN, NOTICES)

    /** One power in the words a person hears, for the trail and for the phone. */
    fun words(power: String): String = when (power) {
        BAN -> "block and unblock accounts"
        END_MATCH -> "end a match that is being played"
        CLEAR_QUEUE -> "clear the queue"
        MAINTENANCE -> "turn maintenance on and off"
        READ -> "read the trail and the flags"
        MAKE_ADMIN -> "make other people admins"
        NOTICES -> "send notices to players"
        else -> power
    }

    /** A stored list back into a set. Anything unrecognised is dropped, never guessed at. */
    fun parse(text: String?): Set<String> =
        (text ?: "").split(",").map { it.trim().lowercase() }.filter { it in ALL }.toSet()

    /** A set back into the stored list, always in the same order, so a row reads the same way twice. */
    fun write(set: Set<String>): String = ALL.filter { it in set }.joinToString(",")
}
