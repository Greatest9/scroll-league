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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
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
    var code by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var rows by remember { mutableStateOf(listOf<String>()) }
    var msg by remember { mutableStateOf("") }
    var debug by remember { mutableStateOf("") }

    fun run(block: () -> Unit) = scope.launch {
        msg = ""
        try { withContext(Dispatchers.IO) { block() } } catch (e: Exception) { msg = e.message ?: "error" }
    }

    Column(Modifier.fillMaxSize().padding(24.dp)) {
        Text("ScrollLeague v0.1", style = MaterialTheme.typography.headlineSmall)
        if (!access) {
            Text("Usage Access is needed to read your screen time.")
            Button(onClick = { ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }) { Text("Open settings") }
            Button(onClick = { access = UsageReader.hasAccess(ctx) }) { Text("I turned it on") }
        }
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
            LazyColumn { itemsIndexed(rows) { i, r -> Text("${i + 1}. $r") } }
            Button(onClick = {
                run {
                    val today = LocalDate.now(LAGOS)
                    debug = (0L..1L).joinToString("\n") { i ->
                        val d = today.minusDays(i)
                        val from = d.atStartOfDay(LAGOS).toInstant().toEpochMilli()
                        val to = d.plusDays(1).atStartOfDay(LAGOS).toInstant().toEpochMilli()
                        val r = UsageReader.read(ctx, from, to)
                        "$d  ig=${r.getValue("ig")}s  tt=${r.getValue("tt")}s  wa=${r.getValue("wa")}s  yt=${r.getValue("yt")}s"
                    }
                }
            }) { Text("Debug raw usage") }
            if (debug.isNotEmpty()) Text(debug)
        }
        if (msg.isNotEmpty()) Text(msg, color = MaterialTheme.colorScheme.error)
    }
}
