package com.greatest9.scrollleague

import android.content.Context
import android.provider.Settings
import java.time.LocalDate

object ShortsStore {
    private const val PREFS = "shorts"
    private fun p(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    const val MODE_OFF = "off"
    const val MODE_SHORTS = "shorts"
    const val MODE_LECTURE = "lecture"
    const val MODE_HOME = "home"

    private fun bucket(mode: String): String? = when (mode) {
        MODE_SHORTS -> "sig_shorts"
        MODE_LECTURE -> "sig_lecture"
        MODE_HOME -> "sig_home"
        else -> null
    }

    fun today(): String = LocalDate.now(LAGOS).toString()

    data class State(
        val seconds: Int,
        val detectionOff: Boolean,
        val detected: Boolean,
        val mode: String,
        val shortsIds: String,
        val lectureIds: String,
        val homeIds: String,
        val shortsOnly: String,
        val enabled: Boolean
    )

    @Synchronized
    fun state(ctx: Context, day: String = today()): State = State(
        seconds = p(ctx).getInt("shorts_s_$day", 0),
        detectionOff = p(ctx).getBoolean("detection_off_$day", true),
        detected = p(ctx).getBoolean("detected", false),
        mode = captureMode(ctx),
        shortsIds = signatureText(ctx, MODE_SHORTS),
        lectureIds = signatureText(ctx, MODE_LECTURE),
        homeIds = signatureText(ctx, MODE_HOME),
        shortsOnly = shortsOnly(ctx),
        enabled = serviceEnabled(ctx)
    )

    @Synchronized
    fun addTick(ctx: Context) {
        val key = "shorts_s_${today()}"
        p(ctx).edit().putInt(key, p(ctx).getInt(key, 0) + 1).apply()
    }

    @Synchronized
    fun markDetectionActive(ctx: Context) {
        p(ctx).edit().putBoolean("detection_off_${today()}", false).apply()
    }

    @Synchronized
    fun markDetectionOff(ctx: Context, day: String = today()) {
        p(ctx).edit().putBoolean("detection_off_$day", true).apply()
    }

    @Synchronized
    fun setDebug(ctx: Context, detected: Boolean) {
        p(ctx).edit().putBoolean("detected", detected).apply()
    }

    @Synchronized
    fun setCaptureMode(ctx: Context, mode: String) {
        val e = p(ctx).edit().putString("capture_mode", mode)
        bucket(mode)?.let { e.remove(it) }
        e.apply()
    }

    @Synchronized
    fun captureMode(ctx: Context): String = p(ctx).getString("capture_mode", MODE_OFF) ?: MODE_OFF

    /** Union newly observed tokens into the active capture bucket. */
    @Synchronized
    fun addSignatures(ctx: Context, mode: String, ids: Collection<String>) {
        if (ids.isEmpty()) return
        val key = bucket(mode) ?: return
        val next = HashSet(p(ctx).getStringSet(key, emptySet<String>()) ?: emptySet())
        next.addAll(ids)
        p(ctx).edit().putStringSet(key, next).apply()
    }

    private fun set(ctx: Context, mode: String): Set<String> =
        bucket(mode)?.let { p(ctx).getStringSet(it, emptySet<String>()) } ?: emptySet()

    fun signatureText(ctx: Context, mode: String): String = set(ctx, mode).sorted().joinToString("\n")

    /** Tokens seen while capturing Shorts that never appeared in the lecture or home captures. */
    fun shortsOnly(ctx: Context): String =
        (set(ctx, MODE_SHORTS) - set(ctx, MODE_LECTURE) - set(ctx, MODE_HOME)).sorted().joinToString("\n")

    fun serviceEnabled(ctx: Context): Boolean {
        val list = Settings.Secure.getString(
            ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        val own = "${ctx.packageName}/${ShortsService::class.java.name}"
        return list.split(':').any { it.equals(own, ignoreCase = true) }
    }
}
