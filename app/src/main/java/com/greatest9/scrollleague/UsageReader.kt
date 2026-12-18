package com.greatest9.scrollleague

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Process

object UsageReader {
    private val groups = mapOf(
        "ig" to setOf("com.instagram.android", "com.instagram.lite"),
        "tt" to setOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill", "com.zhiliaoapp.musically.go"),
        "wa" to setOf("com.whatsapp", "com.whatsapp.w4b"),
        "yt" to setOf("com.google.android.youtube"),
    )

    private fun groupOf(pkg: String) = groups.entries.firstOrNull { pkg in it.value }?.key

    fun hasAccess(ctx: Context): Boolean {
        val ops = ctx.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        return ops.unsafeCheckOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName
        ) == AppOpsManager.MODE_ALLOWED
    }

    /** Seconds per group (ig, tt, wa, yt) between [from] and [to] (epoch ms). */
    fun read(ctx: Context, from: Long, to: Long): Map<String, Int> {
        val usm = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val events = usm.queryEvents(from, to)
        val e = UsageEvents.Event()
        val total = HashMap<String, Long>()
        data class Act(val pkg: String, val cls: String)
        val stack = ArrayList<Act>()
        var last = from
        var screenOff = false

        fun addInterval(toT: Long) {
            if (screenOff) return
            val top = stack.lastOrNull() ?: return
            val g = groupOf(top.pkg) ?: return
            total[g] = (total[g] ?: 0L) + maxOf(0L, toT - last)
        }

        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            val t = e.timeStamp.coerceIn(from, to)
            addInterval(t)
            when (e.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED ->
                    stack.add(Act(e.packageName, e.className))
                UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.ACTIVITY_STOPPED -> {
                    val i = stack.indexOfLast { it.pkg == e.packageName && it.cls == e.className }
                    if (i >= 0) stack.removeAt(i)
                }
                UsageEvents.Event.SCREEN_NON_INTERACTIVE -> screenOff = true
                UsageEvents.Event.SCREEN_INTERACTIVE -> screenOff = false
            }
            last = t
        }
        addInterval(minOf(to, System.currentTimeMillis()))

        // Android's own foreground totals (also what Digital Wellbeing uses).
        // Cross-check with events and keep the higher value so lock/unlock gaps
        // where no RESUMED event arrives don't lose time.
        val statsTotal = HashMap<String, Long>()
        usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, from, to)?.forEach { s ->
            val g = groupOf(s.packageName) ?: return@forEach
            statsTotal[g] = (statsTotal[g] ?: 0L) + s.totalTimeInForeground
        }
        return groups.keys.associateWith { key ->
            (maxOf(total[key] ?: 0L, statsTotal[key] ?: 0L) / 1000).toInt()
        }
    }
}
