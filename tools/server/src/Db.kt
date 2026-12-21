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
                // Patch 195: ratings and the record of matches.
                st.execute("alter table users add column if not exists rating int not null default 1000")
                st.execute("alter table users add column if not exists wins int not null default 0")
                st.execute("alter table users add column if not exists losses int not null default 0")
                // Patch 363: the admin flag. Patch 377: more than one account can hold it, one of them is the owner, and
                // what each admin may do is a list of powers on the row.
                st.execute("alter table users add column if not exists is_admin boolean not null default false")
                st.execute("alter table users add column if not exists is_admin_owner boolean not null default false")
                st.execute("alter table users add column if not exists admin_powers text not null default ''")
                // Patch 377: a server claimed before owners existed has an admin and no owner, which would leave nobody able
                // to make another admin. The earliest admin becomes the owner, once; the guard makes this a no-op after that.
                st.execute(
                    "update users set is_admin_owner = true where id = (select min(id) from users where is_admin = true) " +
                        "and not exists (select 1 from users where is_admin_owner = true)"
                )
                st.execute("alter table users add column if not exists ties int not null default 0")
                st.execute("alter table users add column if not exists matches_played int not null default 0")
                st.execute(
                    "create table if not exists matches (" +
                        "id text primary key, " +
                        "format text not null, " +
                        "rated boolean not null default false, " +
                        "player_a bigint, " +
                        "player_b bigint, " +
                        "name_a text not null, " +
                        "name_b text not null, " +
                        "team_a text not null, " +
                        "team_b text not null, " +
                        "winner_id bigint, " +
                        "result text not null default '', " +
                        "forfeit boolean not null default false, " +
                        "delta_a int not null default 0, " +
                        "delta_b int not null default 0, " +
                        "created_at timestamptz not null default now(), " +
                        "finished_at timestamptz)"
                )
                st.execute("create index if not exists matches_a_idx on matches(player_a)")
                st.execute("create index if not exists matches_b_idx on matches(player_b)")
                st.execute("create index if not exists users_rating_idx on users(rating desc)")
                st.execute(
                    "create table if not exists flags (" +
                        "id bigserial primary key, " +
                        "user_id bigint not null, " +
                        "match_id text, " +
                        "reason text not null, " +
                        "created_at timestamptz not null default now())"
                )
                // Patch 363: the trail. One row per admin request, the reads included, because there is no other record of
                // what the admin did. Nothing in the app can write here or remove anything from it.
                st.execute(
                    "create table if not exists admin_actions (" +
                        "id bigserial primary key, " +
                        "actor_id bigint not null, " +
                        "action text not null, " +
                        "target text not null default '', " +
                        "detail text not null default '', " +
                        "created_at timestamptz not null default now())"
                )
                st.execute("create index if not exists admin_actions_created_idx on admin_actions(created_at desc)")
                // Patch 377: maintenance, one row, in the database so that every server pointed at it agrees. It used to be a
                // boolean in one process, which stops being true the moment there are two. until_ms is epoch milliseconds and
                // 0 means no deadline.
                st.execute(
                    "create table if not exists maintenance (" +
                        "id int primary key, " +
                        "on_flag boolean not null default false, " +
                        "message text not null default '', " +
                        "until_ms bigint not null default 0, " +
                        "by_user bigint)"
                )
                st.execute("insert into maintenance (id, on_flag, message, until_ms) values (1, false, '', 0) on conflict (id) do nothing")
                // Patch 392: notices, the channel the admin uses to tell players something. One row is seen by many, which is
                // the opposite of the events table, so it has its own. author_name is written at the time of sending so a
                // deleted account does not turn an old notice anonymous.
                st.execute(
                    "create table if not exists notices (" +
                        "id bigserial primary key, " +
                        "author_id bigint not null, " +
                        "author_name text not null default '', " +
                        "kind text not null default 'notice', " +
                        "body text not null default '', " +
                        "audio_path text not null default '', " +
                        "audio_seconds int not null default 0, " +
                        "audience text not null default 'all', " +
                        "audience_user bigint, " +
                        "payload text not null default '', " +
                        "created_at timestamptz not null default now(), " +
                        "expires_at timestamptz not null default now())"
                )
                st.execute("create index if not exists notices_expiry_idx on notices(expires_at)")
                // The recording is a megabyte at most, so it lives here rather than on the server's disk, which a deploy
                // wipes and a second instance would not share.
                st.execute(
                    "create table if not exists notice_audio (" +
                        "notice_id bigint primary key, " +
                        "bytes bytea not null, " +
                        "content_type text not null default 'audio/mp4')"
                )
                // One row per person per notice: when they read it, and whether they hid it from their own list.
                st.execute(
                    "create table if not exists notice_reads (" +
                        "notice_id bigint not null, " +
                        "user_id bigint not null, " +
                        "read_at timestamptz not null default now(), " +
                        "hidden boolean not null default false, " +
                        "primary key (notice_id, user_id))"
                )
                // Patch 536: the reports. One row per report a player or a watcher sends about somebody else, with the
                // words themselves copied into it. Nothing here is a foreign key, and both names are written at the time
                // of reporting: a report is a record of what happened, and deleting an account must not delete the
                // record of what it was reported for. message_id is the line's own number in its room, 0 for a report
                // about a person rather than a message; message_text is the server's copy of what was said, or empty for
                // a voice message, whose sender, length and time are what is kept instead.
                st.execute(
                    "create table if not exists reports (" +
                        "id bigserial primary key, " +
                        "reporter_id bigint not null, " +
                        "reporter_name text not null default '', " +
                        "reported_id bigint not null default 0, " +
                        "reported_name text not null default '', " +
                        "match_id text not null default '', " +
                        "room text not null default 'players', " +
                        "message_id bigint not null default 0, " +
                        "message_kind text not null default 'person', " +
                        "message_text text not null default '', " +
                        "message_seconds int not null default 0, " +
                        "message_at timestamptz, " +
                        "reason text not null default '', " +
                        "handled boolean not null default false, " +
                        "handled_by bigint not null default 0, " +
                        "handled_at timestamptz, " +
                        "created_at timestamptz not null default now())"
                )
                st.execute("create index if not exists reports_created_idx on reports(created_at desc)")
            }
        }
        ready = true
        lastError = ""
    }
}
