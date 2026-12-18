package com.greatest9.scrollleague

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class Api(ctx: Context) {
    private val p = ctx.getSharedPreferences("sl", Context.MODE_PRIVATE)
    private val base = BuildConfig.SUPABASE_URL
    private val key = BuildConfig.SUPABASE_ANON_KEY

    val joined get() = p.getBoolean("joined", false)

    private fun call(path: String, body: JSONObject, token: String? = null): String {
        val c = URL(base + path).openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.doOutput = true
        c.setRequestProperty("apikey", key)
        c.setRequestProperty("Content-Type", "application/json")
        c.setRequestProperty("Authorization", "Bearer ${token ?: key}")
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        val code = c.responseCode
        val text = (if (code < 400) c.inputStream else c.errorStream).bufferedReader().readText()
        if (code >= 400) error("HTTP $code: $text")
        return text
    }

    @Synchronized
    private fun token(): String {
        val now = System.currentTimeMillis() / 1000
        val cached = p.getString("at", null)
        if (cached != null && p.getLong("exp", 0) > now + 60) return cached
        val rt = p.getString("rt", null)
        val j = JSONObject(
            if (rt != null) call("/auth/v1/token?grant_type=refresh_token", JSONObject().put("refresh_token", rt))
            else call("/auth/v1/signup", JSONObject())
        )
        p.edit()
            .putString("rt", j.getString("refresh_token"))
            .putString("at", j.getString("access_token"))
            .putLong("exp", j.getLong("expires_at"))
            .apply()
        return j.getString("access_token")
    }

    private fun rpc(fn: String, args: JSONObject) = call("/rest/v1/rpc/$fn", args, token())

    fun join(code: String, name: String) {
        rpc("join_group", JSONObject().put("p_code", code).put("p_name", name))
        p.edit().putBoolean("joined", true).apply()
    }

    fun upsert(day: String, r: Map<String, Int>, shorts: Int, detectionOff: Boolean) {
        val yt = r.getValue("yt")
        rpc(
            "upsert_daily",
            JSONObject().put("p_day", day).put("p_ig", r.getValue("ig")).put("p_tt", r.getValue("tt"))
                .put("p_wa", r.getValue("wa")).put("p_yt", yt)
                .put("p_shorts", minOf(shorts, yt))
                .put("p_detection_off", detectionOff)
        )
    }

    fun leaderboard(weekStart: String): JSONArray =
        JSONArray(rpc("leaderboard", JSONObject().put("p_week_start", weekStart)))
}
