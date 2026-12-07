package com.cricketsim.server

import java.net.URI
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Semaphore

/**
 * The database (Neon Postgres). DATABASE_URL (set in Render's environment, never in the repo) looks like postgresql://user:password@host/dbname?sslmode=require.
 * A small pool of connections is kept (at most POOL_SIZE at once); Neon puts its compute to sleep after 5 idle minutes, so a connection from the pool is checked
 * before use and the first connection after a quiet spell is slower.
 */
object Db {
    private const val POOL_SIZE = 4
    private val pool = ArrayBlockingQueue<Connection>(POOL_SIZE)
    private val permits = Semaphore(POOL_SIZE)
    private var jdbcUrl: String? = null
    private var user: String = ""
    private var password: String = ""

    @Volatile var ready = false
    @Volatile var lastError = ""

    fun configured(): Boolean = System.getenv("DATABASE_URL")?.isNotBlank() == true

    fun status(): String = when {
        !configured() -> "not configured"
        ready -> "ready"
        lastError.isNotEmpty() -> "error: $lastError"
        else -> "starting"
    }

    @Synchronized
    private fun parse() {
        if (jdbcUrl != null) return
        val raw = System.getenv("DATABASE_URL") ?: throw IllegalStateException("DATABASE_URL is not set")
        val uri = URI(raw.trim())
        val info = (uri.userInfo ?: "").split(":", limit = 2)
        user = info[0]
        password = if (info.size > 1) info[1] else ""
        val port = if (uri.port > 0) uri.port else 5432
        jdbcUrl = "jdbc:postgresql://${uri.host}:$port${uri.path}?sslmode=require&connectTimeout=15&socketTimeout=30&tcpKeepAlive=true"
    }

    private fun open(): Connection {
        parse()
        val c = DriverManager.getConnection(jdbcUrl, user, password)
        c.autoCommit = true
        return c
    }

    private fun closeQuietly(c: Connection) {
        try { c.close() } catch (e: Exception) { /* nothing to do */ }
    }

    /** Runs [block] with a connection from the pool. */
    fun <T> use(block: (Connection) -> T): T {
        permits.acquire()
        var conn: Connection? = null
        var healthy = false
        try {
            conn = pool.poll()
            if (conn != null) {
                val valid = try { conn.isValid(2) } catch (e: Exception) { false }
                if (!valid) {
                    closeQuietly(conn)
                    conn = null
                }
            }
            if (conn == null) conn = open()
            val result = block(conn)
            healthy = true
            return result
        } catch (e: SQLException) {
            // A refused insert (a unique or other constraint, state 23...) leaves the connection fine.
            if (e.sqlState != null && e.sqlState.startsWith("23")) healthy = true
            throw e
        } finally {
            if (conn != null) {
                if (healthy) {
                    if (!pool.offer(conn)) closeQuietly(conn)
                } else {
                    closeQuietly(conn)
                }
            }
            permits.release()
        }
    }

    /** Creates the tables if they are not there (safe to run every start). */
    @Synchronized
    fun ensureReady() {
        if (ready) return
        use { c ->
            c.createStatement().use { st ->
                st.execute(
                    "create table if not exists users (" +
                        "id bigserial primary key, " +
                        "username text not null, " +
                        "username_lower text not null unique, " +
                        "display_name text not null, " +
                        "pass_hash text not null, " +
                        "recovery_hash text not null, " +
                        "google_sub text unique, " +
                        "banned boolean not null default false, " +
                        "created_at timestamptz not null default now(), " +
                        "last_seen timestamptz)"
                )
                st.execute(
                    "create table if not exists sessions (" +
                        "token_hash text primary key, " +
                        "user_id bigint not null references users(id) on delete cascade, " +
                        "device text, " +
                        "created_at timestamptz not null default now(), " +
                        "last_used timestamptz not null default now())"
                )
                st.execute("create index if not exists sessions_user_idx on sessions(user_id)")
                // Patch 194: friends, blocks and notification events.
                st.execute(
                    "create table if not exists friendships (" +
                        "user_a bigint not null references users(id) on delete cascade, " +
                        "user_b bigint not null references users(id) on delete cascade, " +
                        "status text not null, " +
                        "requested_by bigint not null, " +
                        "created_at timestamptz not null default now(), " +
                        "primary key (user_a, user_b), check (user_a < user_b))"
                )
                st.execute("create index if not exists friendships_b_idx on friendships(user_b)")
                st.execute(
                    "create table if not exists blocks (" +
                        "blocker bigint not null references users(id) on delete cascade, " +
                        "blocked bigint not null references users(id) on delete cascade, " +
                        "created_at timestamptz not null default now(), " +
                        "primary key (blocker, blocked))"
                )
                st.execute(
                    "create table if not exists events (" +
                        "id bigserial primary key, " +
                        "user_id bigint not null references users(id) on delete cascade, " +
                        "kind text not null, " +
                        "data text not null default '{}', " +
                        "created_at timestamptz not null default now())"
                )
                st.execute("create index if not exists events_user_idx on events(user_id, id)")
            }
        }
        ready = true
        lastError = ""
    }
}
