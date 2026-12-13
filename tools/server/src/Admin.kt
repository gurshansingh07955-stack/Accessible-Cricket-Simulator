package com.cricketsim.server

import com.google.gson.JsonSyntaxException
import com.sun.net.httpserver.HttpExchange
import java.nio.charset.StandardCharsets
import java.security.SecureRandom

/** What the app sends to claim the admin account. */
class ClaimBody(val code: String? = null)

/**
 * The admin side, part one (patch 363): who the admin is, and how he proves it the first time.
 *
 * There is at most one admin, ever: a boolean on the user row, set once by [claim] and never cleared from the app. Nothing
 * in this file can delete an account, change a rating or act as another player; those are refused by not existing.
 *
 * THE CODE. ADMIN_CODE in the server's environment is the code when it is set, and it never changes, so he sets it once in
 * the host's settings and never thinks about it again. When it is not set, a fresh code is made at every start and printed
 * in the log, so he is never locked out. Both paths use this one endpoint and these rules.
 *
 * The code is never in the repository, never in the app, and never in the database. A claim that succeeds erases it from
 * memory, and from then on the endpoint answers exactly as an unknown path does.
 *
 * THE TRAIL. [audit] writes one row per admin request. It is written before the answer, and a failure to write it is said
 * out loud in the log rather than swallowed, because a trail nobody can trust is worse than no trail.
 */
object Admin {
    private val random = SecureRandom()

    // No 0, 1, I or O, the same alphabet the recovery codes use, because this is read off a screen or a log and typed.
    private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private const val LENGTH = 10
    private const val WINDOW_MS = 15 * 60_000L

    /** Wrong codes allowed from one client in the window, and from everyone in one run. */
    private const val PER_CLIENT = 8
    private const val PER_RUN = 30

    @Volatile private var openCode: String? = null
    @Volatile private var fromEnvironment = false
    @Volatile private var shut = false

    /** Called once, at startup, before the server answers anything. */
    fun announce() {
        val env = System.getenv("ADMIN_CODE")?.trim().orEmpty()
        if (env.isNotEmpty()) {
            openCode = env
            fromEnvironment = true
            shut = false
            println("Admin claim: ADMIN_CODE is set, so that value is the code and it does not change. Nothing is printed here.")
            return
        }
        val fresh = freshCode()
        openCode = fresh
        fromEnvironment = false
        shut = false
        println("Admin claim code for this run: " + fresh.substring(0, 5) + "-" + fresh.substring(5))
        println("Admin claim: no ADMIN_CODE is set, so this code is new at every restart. The newest line in this log is the one that works.")
    }

    private fun freshCode(): String {
        val sb = StringBuilder()
        for (i in 0 until LENGTH) sb.append(ALPHABET[random.nextInt(ALPHABET.length)])
        return sb.toString()
    }

    /** Capitals, with dashes and spaces taken out, so a code typed any way matches. */
    fun normalize(text: String?): String = (text ?: "").uppercase().filter { it.isLetterOrDigit() }

    /** Is this account in the admin section at all? A read of one column, and false if the database cannot say. */
    fun isAdmin(userId: Long): Boolean = try {
        Db.use { c ->
            c.prepareStatement("select is_admin from users where id = ?").use { st ->
                st.setLong(1, userId)
                st.executeQuery().use { rs -> rs.next() && rs.getBoolean(1) }
            }
        }
    } catch (e: Exception) {
        false
    }

    /**
     * Patch 377: is this account the owner? The owner is the account the claim made, and the only one who can hand
     * ownership on. False if the database cannot say: a doubt never grants it.
     */
    fun isOwner(userId: Long): Boolean = try {
        Db.use { c ->
            c.prepareStatement("select is_admin_owner from users where id = ?").use { st ->
                st.setLong(1, userId)
                st.executeQuery().use { rs -> rs.next() && rs.getBoolean(1) }
            }
        }
    } catch (e: Exception) {
        false
    }

    /**
     * Patch 377: every power this account holds, read fresh on every request so that a change the owner makes takes effect
     * on the admin's very next one. The owner holds all of them, always. An account that is not an admin holds none.
     * A database that cannot answer grants nothing.
     */
    fun powersOf(userId: Long): Set<String> = try {
        Db.use { c ->
            c.prepareStatement("select is_admin, is_admin_owner, admin_powers from users where id = ?").use { st ->
                st.setLong(1, userId)
                st.executeQuery().use { rs ->
                    if (rs.next() && rs.getBoolean(1)) {
                        if (rs.getBoolean(2)) Powers.ALL.toSet() else Powers.parse(rs.getString(3))
                    } else {
                        emptySet()
                    }
                }
            }
        }
    } catch (e: Exception) {
        emptySet()
    }

    /**
     * Patch 377: the check every admin endpoint makes. Not "is this an admin" but "may this account do this one thing",
     * answered from the row rather than from anything the phone sent.
     */
    fun hasPower(userId: Long, power: String): Boolean = power in powersOf(userId)

    /** Patch 377: how many admins there are, or -1 if the database cannot say. The caller refuses on a doubt. */
    fun adminCount(): Int = try {
        Db.use { c ->
            c.createStatement().use { st ->
                st.executeQuery("select count(*) from users where is_admin = true").use { rs -> if (rs.next()) rs.getInt(1) else 0 }
            }
        }
    } catch (e: Exception) {
        -1
    }

    /** Patch 377: is there an owner already? If the database cannot say, the answer is yes: never hand out the owner on a doubt. */
    fun anyOwnerExists(): Boolean = try {
        Db.use { c ->
            c.createStatement().use { st ->
                st.executeQuery("select 1 from users where is_admin_owner = true limit 1").use { rs -> rs.next() }
            }
        }
    } catch (e: Exception) {
        true
    }

    /**
     * Is there an admin already? If the database cannot say, the answer is yes: never hand out admin on a doubt.
     *
     * Patch 376: public, because the hub has to know whether to offer the way in at all. It is the same answer the claim
     * itself uses, so what the hub offers and what the server allows cannot disagree.
     */
    fun anyAdminExists(): Boolean = try {
        Db.use { c ->
            c.createStatement().use { st ->
                st.executeQuery("select 1 from users where is_admin = true limit 1").use { rs -> rs.next() }
            }
        }
    } catch (e: Exception) {
        true
    }

    /** One row in the trail. Said out loud in the log if it cannot be written. */
    fun audit(actorId: Long, action: String, target: String, detail: String) {
        try {
            Db.use { c ->
                c.prepareStatement("insert into admin_actions (actor_id, action, target, detail) values (?, ?, ?, ?)").use { st ->
                    st.setLong(1, actorId)
                    st.setString(2, action.take(60))
                    st.setString(3, target.take(200))
                    st.setString(4, detail.take(500))
                    st.executeUpdate()
                }
            }
        } catch (e: Exception) {
            System.err.println("ADMIN ACTION NOT RECORDED: " + action + " by " + actorId + ": " + e.javaClass.simpleName + ": " + e.message)
        }
    }

    private fun deny(ex: HttpExchange, code: Int, error: String, message: String) =
        reply(ex, code, mapOf("ok" to false, "error" to error, "message" to message))

    private fun clientIp(ex: HttpExchange): String {
        val forwarded = ex.requestHeaders.getFirst("X-Forwarded-For")?.substringBefore(",")?.trim()
        return if (!forwarded.isNullOrEmpty()) forwarded else ex.remoteAddress.address.hostAddress
    }

    private fun readBody(ex: HttpExchange): ClaimBody? {
        val text = String(ex.requestBody.readNBytes(8192), StandardCharsets.UTF_8)
        return try { gson.fromJson(text, ClaimBody::class.java) } catch (e: JsonSyntaxException) { null }
    }

    /**
     * POST /api/admin/claim {code}
     *
     * Signed in first, so the flag lands on a real account and on nobody else's. 401 when not signed in, 404 when there is
     * no claim open, which is what a stranger sees whether the code was used, never printed or shut down. 400 for a wrong
     * code. 409 when an admin already exists, but only after the code was right, so it does not tell a guesser anything.
     */
    fun claim(ex: HttpExchange) {
        val me = Api.currentUser(ex)
        if (me == null) {
            deny(ex, 401, "not_signed_in", "Sign in first, then enter the code.")
            return
        }
        val expected = openCode
        if (shut || expected == null) {
            notFound(ex)
            return
        }
        if (!RateLimit.allow("adminclaim:" + clientIp(ex), PER_CLIENT, WINDOW_MS)) {
            deny(ex, 429, "too_many_attempts", "Too many wrong codes. Wait fifteen minutes and try again.")
            return
        }
        val given = normalize(readBody(ex)?.code)
        if (given.isEmpty()) {
            deny(ex, 400, "bad_code", "Type the code the server gave you.")
            return
        }
        if (!Passwords.constantTimeEquals(given, normalize(expected))) {
            RateLimit.hit("adminclaim-all", WINDOW_MS)
            if (RateLimit.count("adminclaim-all", WINDOW_MS) > PER_RUN) shut = true
            deny(
                ex, 400, "wrong_code",
                if (fromEnvironment) "That is not the code. Check ADMIN_CODE in the server's settings."
                else "That is not the code. The server prints a new one at every restart, so read the newest line in its log."
            )
            return
        }
        // Patch 377: the claim makes the owner, and is refused once an owner exists. A server claimed before owners
        // existed had its owner filled in at startup, so this cannot be used to gain admin a second time.
        if (anyOwnerExists() || anyAdminExists()) {
            openCode = null
            shut = true
            deny(ex, 409, "admin_exists", "This server already has an admin.")
            return
        }
        try {
            Db.use { c ->
                c.prepareStatement("update users set is_admin = true, is_admin_owner = true where id = ?").use { st ->
                    st.setLong(1, me.id)
                    st.executeUpdate()
                }
            }
        } catch (e: Exception) {
            deny(ex, 503, "database_unavailable", "The database is not reachable right now. Try again in a moment.")
            return
        }
        openCode = null
        shut = true
        audit(me.id, "claim", me.username, if (fromEnvironment) "claimed with the code from ADMIN_CODE" else "claimed with the code printed in the log")
        reply(
            ex, 200,
            mapOf(
                "ok" to true,
                "isAdmin" to true,
                "message" to "This account is now the server's admin, and the owner of the server. The owner has every power, and only the owner can make other people admins."
            )
        )
    }
}
