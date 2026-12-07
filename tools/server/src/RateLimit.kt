package com.cricketsim.server

/** Small in-memory rate limiter (it starts again from zero when the server restarts, which is fine for guarding against guessing). */
object RateLimit {
    private val hits = HashMap<String, ArrayDeque<Long>>()

    @Synchronized
    private fun trimmed(key: String, windowMs: Long, now: Long): ArrayDeque<Long> {
        val queue = hits.getOrPut(key) { ArrayDeque() }
        while (queue.isNotEmpty() && now - queue.first() > windowMs) queue.removeFirst()
        return queue
    }

    /** How many hits there were for [key] in the last [windowMs]. */
    @Synchronized
    fun count(key: String, windowMs: Long): Int = trimmed(key, windowMs, System.currentTimeMillis()).size

    /** Records one hit. */
    @Synchronized
    fun hit(key: String, windowMs: Long) {
        val now = System.currentTimeMillis()
        trimmed(key, windowMs, now).addLast(now)
        if (hits.size > 20_000) hits.entries.removeIf { it.value.isEmpty() || now - it.value.last() > windowMs }
    }

    /** Records a hit and says whether it is within [max] in the window. */
    @Synchronized
    fun allow(key: String, max: Int, windowMs: Long): Boolean {
        if (count(key, windowMs) >= max) return false
        hit(key, windowMs)
        return true
    }

    @Synchronized
    fun clear(key: String) {
        hits.remove(key)
    }
}
