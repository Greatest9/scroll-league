package com.greatest9.scrollleague

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import java.util.concurrent.TimeUnit

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { App(this) } }
    }
}

private fun schedule(ctx: Context) {
    val req = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES).build()
    WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("sync", ExistingPeriodicWorkPolicy.KEEP, req)
}

@Composable
fun App(ctx: Context) {
    val api = remember { Api(ctx) }
    val scope = rememberCoroutineScope()
    var joined by remember { mutableStateOf(api.joined) }
    var access by remember { mutableStateOf(UsageReader.hasAccess(ctx)) }
    var a11y by remember { mutableStateOf(ShortsStore.serviceEnabled(ctx)) }
    var shorts by remember { mutableStateOf(ShortsStore.state(ctx)) }
    var code by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var rows by remember { mutableStateOf(listOf<String>()) }
    var msg by remember { mutableStateOf("") }
    var debug by remember { mutableStateOf("") }

    fun refresh() {
        access = UsageReader.hasAccess(ctx)
        a11y = ShortsStore.serviceEnabled(ctx)
        shorts = ShortsStore.state(ctx)
    }

    fun run(block: () -> Unit) = scope.launch {
        msg = ""
        try { withContext(Dispatchers.IO) { block() } } catch (e: Exception) { msg = e.message ?: "error" }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp)) {
        Text("ScrollLeague v0.1", style = MaterialTheme.typography.headlineSmall)
        if (!access) {
            Text("Usage Access is needed to read your screen time.")
            Button(onClick = { ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }) { Text("Open usage settings") }
            Button(onClick = { refresh() }) { Text("I turned it on") }
        }
        Text("Shorts detection: ${if (a11y) "on" else "off"} (capture mode: ${shorts.mode})")
        if (!a11y) {
            Text("For sideloaded apps on Android 13+, tap Allow restricted settings in the service details before enabling.")
            Button(onClick = { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) { Text("Open accessibility settings") }
            Button(onClick = { refresh() }) { Text("I enabled it") }
        }
        Text("Detector mode — open YouTube after choosing a mode, then come back and tap Debug.")
        Button(onClick = { ShortsStore.setCaptureMode(ctx, ShortsStore.MODE_SHORTS); refresh() }) { Text("Capture SHORTS view ids") }
        Button(onClick = { ShortsStore.setCaptureMode(ctx, ShortsStore.MODE_LECTURE); refresh() }) { Text("Capture LECTURE view ids") }
        Button(onClick = { ShortsStore.setCaptureMode(ctx, ShortsStore.MODE_HOME); refresh() }) { Text("Capture HOME/SEARCH view ids") }
        Button(onClick = { ShortsStore.setCaptureMode(ctx, ShortsStore.MODE_OFF); refresh() }) { Text("Stop capture") }
        if (!joined) {
            OutlinedTextField(code, { code = it.trim() }, label = { Text("Group code") })
            OutlinedTextField(name, { name = it.trim() }, label = { Text("Your name") })
            Button(onClick = {
                run { api.join(code, name); schedule(ctx) }
                joined = true
            }, enabled = code.length >= 4 && name.isNotEmpty()) { Text("Join") }
        } else if (access) {
            Button(onClick = {
                run {
                    syncNow(ctx)
                    val monday = LocalDate.now(LAGOS).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                    val arr = api.leaderboard(monday.toString())
                    rows = (0 until arr.length()).map {
                        val o = arr.getJSONObject(it)
                        "${o.getString("name")}: ${o.getInt("avg_score") / 60} min/day (${o.getInt("days")} days)"
                    }
                }
            }) { Text("Sync and refresh") }
            rows.forEachIndexed { i, r -> Text("${i + 1}. $r") }
            Button(onClick = {
                run {
                    val today = LocalDate.now(LAGOS)
                    val raw = (0L..2L).joinToString("\n") { i ->
                        val d = today.minusDays(i)
                        val from = d.atStartOfDay(LAGOS).toInstant().toEpochMilli()
                        val to = d.plusDays(1).atStartOfDay(LAGOS).toInstant().toEpochMilli()
                        val r = UsageReader.read(ctx, from, to)
                        "$d  ig=${r.getValue("ig")}s  tt=${r.getValue("tt")}s  wa=${r.getValue("wa")}s  yt=${r.getValue("yt")}s"
                    }
                    val s = ShortsStore.state(ctx)
                    debug = raw + "\nShorts service=${s.enabled}  mode=${s.mode}  detected=${s.detected}" +
                        "\nshorts_s=${s.seconds}  detection_off=${s.detectionOff}" +
                        "\n--- SHORTS ONLY (not in lecture/home) ---\n${s.shortsOnly.ifEmpty { "(none)" }}" +
                        "\n--- SHORTS IDs ---\n${s.shortsIds.ifEmpty { "(none captured)" }}" +
                        "\n--- HOME IDs ---\n${s.homeIds.ifEmpty { "(none captured)" }}" +
                        "\n--- LECTURE IDs ---\n${s.lectureIds.ifEmpty { "(none captured)" }}"
                }
            }) { Text("Debug raw usage + view ids") }
            if (debug.isNotEmpty()) Text(debug)
        }
        if (msg.isNotEmpty()) Text(msg, color = MaterialTheme.colorScheme.error)
    }
}
