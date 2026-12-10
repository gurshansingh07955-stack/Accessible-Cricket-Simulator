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
 *   GET  /selftest       plays a few full T20 matches with the engine and reports how long each took (?matches=1..12)
 *   /api/...             accounts (Api.kt): register, login, logout, me, recover, dbcheck. Friends and matches come next.
 * Configuration comes from environment variables: PORT (set by Render), DATABASE_URL (the Neon database; see Db.kt), PBKDF2_ITERATIONS (optional).
 */
private val STARTED = System.currentTimeMillis()
internal val gson = GsonBuilder().disableHtmlEscaping().create()

/** The engine keeps a little global state (for example FieldingSystem.powerplayDeepCap), so only one thread may use it at a time. */
val ENGINE_LOCK = Any()

private fun buildInfo(): String =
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

private fun health(): Map<String, Any> {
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
                path == "/selftest" -> selftest(ex)
                path.startsWith("/api/") -> Api.handle(ex)
                else -> reply(ex, 404, mapOf("ok" to false, "error" to "not_found", "message" to "Unknown request."))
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
    server.executor = Executors.newFixedThreadPool(96)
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
