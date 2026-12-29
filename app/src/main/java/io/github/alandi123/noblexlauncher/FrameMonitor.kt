package io.github.alandi123.noblexlauncher

import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.view.FrameMetrics
import android.view.Window

/**
 * Counts slow frames with the platform's FrameMetrics. It costs nothing while the screen is still,
 * because Android only reports frames that were really drawn, and it runs outside the UI thread.
 */
class FrameMonitor(private val window: Window, frameIntervalNanos: Long, private val onWindow: (total: Int, slow: Int) -> Unit) {
    private val slowThreshold = frameIntervalNanos * 3 / 2
    private var thread: HandlerThread? = null
    private var total = 0
    private var slow = 0

    private val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
        // Layout-heavy first frames are expected to be slow and say nothing about animation smoothness.
        if (metrics.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 1L) return@OnFrameMetricsAvailableListener
        total++
        if (metrics.getMetric(FrameMetrics.TOTAL_DURATION) > slowThreshold) slow++
        if (total >= WINDOW_FRAMES) {
            val frames = total
            val late = slow
            total = 0
            slow = 0
            onWindow(frames, late)
        }
    }

    /** Must be called on the main thread. */
    fun start() {
        if (thread != null || !window.decorView.isHardwareAccelerated) return
        total = 0
        slow = 0
        val worker = HandlerThread("noblex-frames", Process.THREAD_PRIORITY_BACKGROUND).apply { start() }
        thread = worker
        window.addOnFrameMetricsAvailableListener(listener, Handler(worker.looper))
    }

    fun stop() {
        val worker = thread ?: return
        thread = null
        try {
            window.removeOnFrameMetricsAvailableListener(listener)
        } catch (_: IllegalArgumentException) {
            // The window was already torn down.
        }
        worker.quitSafely()
    }

    companion object {
        const val WINDOW_FRAMES = 60
    }
}
