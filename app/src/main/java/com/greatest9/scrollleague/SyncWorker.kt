package com.greatest9.scrollleague

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

val LAGOS: ZoneId = ZoneId.of("Africa/Lagos")

/** Re-reads today and the previous two days, then merges them into the server. */
fun syncNow(ctx: Context) {
    if (!UsageReader.hasAccess(ctx)) return
    val api = Api(ctx)
    if (!api.joined) return
    val today = LocalDate.now(LAGOS)
    for (i in 0L..2L) {
        val d = today.minusDays(i)
        val from = d.atStartOfDay(LAGOS).toInstant().toEpochMilli()
        val to = d.plusDays(1).atStartOfDay(LAGOS).toInstant().toEpochMilli()
        val r = UsageReader.read(ctx, from, to)
        val s = ShortsStore.state(ctx, d.toString())
        api.upsert(d.toString(), r, s.seconds, s.detectionOff)
    }
}

class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try { syncNow(applicationContext); Result.success() } catch (e: Exception) { Result.retry() }
    }
}
