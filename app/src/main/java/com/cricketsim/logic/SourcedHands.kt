package com.cricketsim.logic

/**
 * The batting hands that came from a source, kept out of [PlayerProfiles]' own table.
 *
 * WHY THIS IS NOT IN THE TABLE. The table in PlayerProfiles.kt is a Kotlin source file, so a
 * hand added to it is a line of code: 1,586 more of them would make that file mostly data, and
 * the whole set would ride in one patch as source text. They are not code. They are facts that
 * came from somewhere else, and they are also the part that changes when somebody looks up
 * another name. So they live in one text file in the app's assets (player_hands.txt), which a
 * patch can replace whole without touching a line of Kotlin.
 *
 * The table still wins where it has a hand, because the two never disagree: every name the
 * table already answers for was checked against the same sources, and the six that were wrong
 * are corrected there, where the wrong value was written.
 *
 * NOTHING HERE CAN BREAK AN OLD INSTALL. Nothing is read until [attach] has been given a way to
 * read the file, and a read that fails (an install whose APK has no such asset, a phone with a
 * full disk, a unit test that never starts the app) leaves this empty and the game exactly as it
 * was: [handOf] returns null and [PlayerProfiles.handOf] falls back to the table.
 */
object SourcedHands {
    /** The asset the hands are read from. Its format is described in its own header lines. */
    const val FILE = "player_hands.txt"

    /** How to read the file: given once at startup by the app, which is the only part that knows about assets. */
    @Volatile
    private var reader: (() -> String?)? = null

    /** The file, parsed once. An empty map means "read it and there was nothing usable in it". */
    @Volatile
    private var hands: Map<String, Char>? = null

    /** Hands the app a way to read the file. Called from MainActivity before any team is read. */
    fun attach(read: () -> String?) {
        reader = read
    }

    /** The hand for a name already folded by PlayerProfiles.key(), or null when the file has no entry for it. */
    fun handOf(key: String): Char? = map()[key]

    private fun map(): Map<String, Char> {
        hands?.let { return it }
        synchronized(this) {
            hands?.let { return it }
            val text = try { reader?.invoke() } catch (e: Exception) { null }
            val parsed = if (text == null) emptyMap<String, Char>() else parse(text)
            hands = parsed
            return parsed
        }
    }

    /**
     * `key|hand|confidence`, one per line. A blank line, a comment line, or a line whose hand is
     * not R or L is skipped: a name this file cannot answer for stays unanswered, which is the
     * same as it not being here.
     */
    private fun parse(text: String): Map<String, Char> {
        val m = HashMap<String, Char>(2048)
        for (line in text.lineSequence()) {
            val t = line.trim()
            if (t.isEmpty() || t[0] == '#') continue
            val bar = t.indexOf('|')
            if (bar <= 0 || bar + 1 >= t.length) continue
            val hand = t[bar + 1]
            if (hand == 'R' || hand == 'L') m[t.substring(0, bar)] = hand
        }
        return m
    }
}
