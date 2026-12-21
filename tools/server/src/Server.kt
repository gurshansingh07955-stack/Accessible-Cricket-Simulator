package com.cricketsim.server

import com.google.gson.GsonBuilder
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.concurrent.Executors

/**
 * The online-mode game server. Plain JDK web server, no web framework, so it starts fast on the free host's tiny CPU. It contains the SAME match engine as the app
 * (the engine's source files are compiled into this jar by tools/build_server.sh).
 *   GET  /health         what is running, since when, how much memory and CPU, and whether the database is ready
 *   GET  /selftest       plays a few full T20 matches with the engine and reports how long each took (?matches=1..12).
 *                        Patch 362: only with the admin token (see below). Without one it answers exactly as an unknown path does.
 *   /api/...             accounts (Api.kt): register, login, logout, me, recover, dbcheck. Friends and matches come next.
 * Configuration comes from environment variables: PORT (set by Render), DATABASE_URL (the Neon database; see Db.kt), PBKDF2_ITERATIONS (optional).
 *
 * Patch 362: ADMIN_TOKEN is optional and there is no default. It is the only key to the two endpoints that are not for the
 * world, /selftest and /api/dbcheck. With it unset, which is how this ships, both answer exactly as an unknown path does,
 * so a stranger cannot tell they exist. It is a lock with no key cut yet: when the admin section is built it can share it.
 */
private val STARTED = System.currentTimeMillis()
internal val gson = GsonBuilder().disableHtmlEscaping().create()

/** The engine keeps a little global state (for example FieldingSystem.powerplayDeepCap), so only one thread may use it at a time. */
val ENGINE_LOCK = Any()

internal fun buildInfo(): String =
    try { File("build_info.txt").readText().trim() } catch (e: Exception) { "no build_info.txt (not a packaged build)" }

internal fun reply(ex: HttpExchange, code: Int, body: Any) {
    val bytes = gson.toJson(body).toByteArray(StandardCharsets.UTF_8)
    val head = ex.requestMethod == "HEAD"
    ex.responseHeaders.set("Content-Type", "application/json; charset=utf-8")
    ex.responseHeaders.set("Cache-Control", "no-store")
    ex.sendResponseHeaders(code, if (head) -1L else bytes.size.toLong())
    if (!head) ex.responseBody.use { it.write(bytes) }
    ex.close()
}

internal fun query(ex: HttpExchange): Map<String, String> =
    (ex.requestURI.rawQuery ?: "").split("&").filter { it.contains("=") }.associate { it.substringBefore("=") to it.substringAfter("=") }

/** The one answer an unknown path gets. Patch 362: a closed endpoint gives exactly this, so its existence is not advertised. */
internal fun notFound(ex: HttpExchange) =
    reply(ex, 404, mapOf("ok" to false, "error" to "not_found", "message" to "Unknown request."))

/**
 * Patch 362: is this request carrying the admin token?
 *
 * /selftest plays up to twelve full matches with the engine on a free host's single small CPU, and /api/dbcheck reports how
 * many accounts exist. Both were open to anyone who guessed the path. They now need ADMIN_TOKEN, from the host's
 * environment and nowhere else, compared in constant time. With the variable unset there is no token, so nothing passes:
 * that is the state this ships in, and it is why both endpoints answer 404 rather than 403 to a stranger.
 */
internal fun adminAllowed(ex: HttpExchange): Boolean {
    // Patch 364: the admin's own account is a key too, so the two endpoints he reaches from the game need no token.
    if (AdminRead.isAdminRequest(ex)) return true
    val expected = System.getenv("ADMIN_TOKEN")?.trim().orEmpty()
    if (expected.isEmpty()) return false
    val header = ex.requestHeaders.getFirst("Authorization")?.trim().orEmpty()
    val given = if (header.startsWith("Bearer ", ignoreCase = true)) header.substring(7).trim() else header
    return given.isNotEmpty() && Passwords.constantTimeEquals(given, expected)
}

internal fun health(): Map<String, Any> {
    val rt = Runtime.getRuntime()
    return mapOf(
        "ok" to true,
        "service" to "Accessible Cricket Simulator online server",
        "build" to buildInfo(),
        "startedAt" to Instant.ofEpochMilli(STARTED).toString(),
        "now" to Instant.now().toString(),
        "uptimeSeconds" to (System.currentTimeMillis() - STARTED) / 1000,
        "javaVersion" to System.getProperty("java.version"),
        "cpus" to rt.availableProcessors(),
        "maxMemoryMb" to rt.maxMemory() / (1024 * 1024),
        "usedMemoryMb" to (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024),
        "database" to Db.status()
    )
}

private fun selftest(ex: HttpExchange) {
    val n = (query(ex)["matches"]?.toIntOrNull() ?: 4).coerceIn(1, 12)
    val t0 = System.nanoTime()
    val results = ArrayList<Map<String, Any>>()
    synchronized(ENGINE_LOCK) {
        for (i in 0 until n) results.add(EngineRunner.playOne(i, i % 2 == 0))
    }
    val totalMs = (System.nanoTime() - t0) / 1_000_000
    reply(ex, 200, mapOf("ok" to true, "matches" to n, "totalMs" to totalMs, "averageMs" to totalMs / n, "results" to results))
}

fun main() {
    val port = (System.getenv("PORT") ?: "10000").toInt()
    val server = HttpServer.create(InetSocketAddress(port), 0)
    server.createContext("/") { ex ->
        try {
            val path = ex.requestURI.path
            when {
                path == "/" || path == "/health" -> reply(ex, 200, health())
                path == "/selftest" -> if (adminAllowed(ex)) selftest(ex) else notFound(ex)
                // Patch 524: the voice call. Its own file (CallApi.kt), because a call is not a match and has nothing to do with one.
                path.startsWith("/api/call") -> CallApi.handle(ex)
                path.startsWith("/api/") -> Api.handle(ex)
                else -> notFound(ex)
            }
        } catch (e: Throwable) {
            System.err.println("Request failed: ${ex.requestMethod} ${ex.requestURI.path}: ${e.javaClass.simpleName}: ${e.message}")
            try {
                reply(ex, 500, mapOf("ok" to false, "error" to "server_error", "message" to "Something went wrong on the server."))
            } catch (inner: Throwable) {
                ex.close()
            }
        }
    }
    // Patch 237: thirty-two threads, not six, because a phone's question about its match is now sometimes kept open for a few seconds. At most sixteen questions are ever
    // held (MatchApi.STATE_WAITERS), so at least sixteen threads are always free for everything else, and a held thread is asleep: it uses no processor time.
    // Patch 240: ninety-six threads and forty held questions, which is twenty matches on the held path rather than eight. Fifty-six threads stay free for everything else,
    // and a held thread is asleep, so the extra threads cost no processor time; a thread's stack is reserved when it starts and committed only as it is used.
    // Patch 533: one hundred and twenty-eight threads, not ninety-six, because watching a match holds a question open the way playing one does. Ten watchers a match
    // and eighty on the server, with thirty-two of their questions held beside the players' forty, is seventy-two held threads at the very worst, which leaves the same
    // fifty-six free for acting and for the match clock that the players have on their own today. A held thread is asleep and costs no processor time.
    server.executor = Executors.newFixedThreadPool(128)
    // Patch 363: the admin claim code is settled before the server can answer a request.
    Admin.announce()
    server.start()
    println("Online server started on port $port at ${Instant.now()}. Build: ${buildInfo()}")
    Matches.startScheduler()
    // Make the database tables ready in the background (the first connection also wakes the sleeping database).
    Thread {
        try {
            if (Db.configured()) Db.ensureReady()
        } catch (e: Throwable) {
            Db.lastError = e.javaClass.simpleName + ": " + (e.message ?: "").take(200)
            System.err.println("Database start-up failed: ${Db.lastError}")
        }
    }.start()
}
