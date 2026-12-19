package com.greatest9.scrollleague

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Detector build: samples YouTube's view hierarchy so we can find the view ids
 * that distinguish Shorts from long videos on the actual device/YouTube version.
 * No seconds are counted yet; capture mode is chosen in the app UI.
 */
class ShortsService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private var ticker = Runnable {}
    private var lastSample = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        schedule()
    }

    private fun schedule() {
        handler.removeCallbacks(ticker)
        ticker = Runnable {
            try { sample() } finally { schedule() }
        }
        handler.postDelayed(ticker, SAMPLE_MS)
    }

    private fun sample() {
        val mode = ShortsStore.captureMode(this)
        if (mode == ShortsStore.MODE_OFF) return
        val now = System.currentTimeMillis()
        if (now - lastSample < SAMPLE_MS) return
        lastSample = now
        val root = rootInActiveWindow ?: return
        if (root.packageName != YT_PKG) return
        val ids = HashSet<String>()
        collect(root, ids, 0)
        ShortsStore.addSignatures(this, mode, ids)
        ShortsStore.setDebug(this, ids.isNotEmpty())
    }

    private fun collect(node: AccessibilityNodeInfo?, out: MutableSet<String>, depth: Int) {
        if (node == null || depth > MAX_DEPTH || out.size >= MAX_IDS) return
        val id = node.viewIdResourceName
        if (id != null) out.add("id:$id") else node.className?.let { out.add("cls:$it") }
        // Short labels only (button names), never titles or comments.
        node.contentDescription?.toString()
            ?.takeIf { it.isNotBlank() && it.length <= 30 }
            ?.let { out.add("desc:$it") }
        for (i in 0 until node.childCount) collect(node.getChild(i), out, depth + 1)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
        super.onDestroy()
    }

    companion object {
        private const val YT_PKG = "com.google.android.youtube"
        private const val SAMPLE_MS = 600L
        private const val MAX_DEPTH = 40
        private const val MAX_IDS = 1500
    }
}
