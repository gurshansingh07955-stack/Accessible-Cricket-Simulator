package com.cricketsim.online

import android.content.Context
import android.content.SharedPreferences

/** Who is signed in on this phone (patch 196): the token the server gave and the username, kept in the app's private preferences. */
object OnlineSession {
    private const val PREFS = "cricket_online"
    private var prefs: SharedPreferences? = null

    @Volatile var username: String? = null

    /** Safe to call again and again. Must run before anything reads the session. */
    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        OnlineApi.token = p.getString("token", null)
        username = p.getString("username", null)
    }

    fun signedIn(): Boolean = OnlineApi.token != null

    fun save(token: String, name: String) {
        prefs?.edit()?.putString("token", token)?.putString("username", name)?.apply()
        OnlineApi.token = token
        username = name
    }

    fun clear() {
        prefs?.edit()?.remove("token")?.remove("username")?.remove("lastEvent")?.apply()
        OnlineApi.token = null
        username = null
    }

    /** The last notification this phone has heard about (-1: none yet, so the first poll only learns the latest number). */
    var lastEventId: Long
        get() = prefs?.getLong("lastEvent", -1L) ?: -1L
        set(value) {
            prefs?.edit()?.putLong("lastEvent", value)?.apply()
        }
}
